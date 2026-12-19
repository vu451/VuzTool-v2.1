"""HTTP Gateway serving frozen /hook, /notify, /zalo/webhook, /healthz, /metrics.

Defaults to binding strictly to ``127.0.0.1``. Exposing externally should only
be done behind HTTPS/tunnel with explicit user intent.
"""
from __future__ import annotations

import hashlib
import hmac
import json
import threading
import time
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Deque, Dict, Mapping, Optional, Tuple

from . import SCHEMA_VERSION, VERSION
from .channels import WEBCHAT_HTML, WebChatHandler, ZaloClient, verify_zalo_signature
from .utils.config import resolve_secret
from .utils.redact import log, redact


class Gateway(threading.Thread):
    """Loopback-first HTTP gateway preserving the frozen VuzTool app contract."""

    def __init__(self, core: Any, cfg: Dict[str, Any], state: Any) -> None:
        super().__init__(daemon=True, name="vuzbot-gateway")
        self.core = core
        self.cfg = cfg
        self.state = state
        self.zalo = (
            ZaloClient(cfg["zalo"], vault_getter=core.vault_getter)
            if cfg["zalo"]["enabled"]
            else None
        )
        if self.zalo:
            core.register_channel("zalo", self.zalo.send_text)
        self.webchat = WebChatHandler(core, cfg) if (cfg.get("webchat") or {}).get("enabled") else None
        self.seen: Deque[str] = deque(maxlen=500)
        gw = self

        class Handler(BaseHTTPRequestHandler):
            server_version = "VuzBot"

            def log_message(self, *args: Any) -> None:
                pass

            def _reply(self, code: int, obj: Dict[str, Any]) -> None:
                body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def _reply_html(self, code: int, html_text: str) -> None:
                body = html_text.encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("X-Content-Type-Options", "nosniff")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def do_GET(self) -> None:  # noqa: N802
                clean_path = self.path.split("?")[0]
                if clean_path == "/healthz":
                    return self._reply(
                        200,
                        {"ok": True, "version": VERSION, "schema_version": SCHEMA_VERSION},
                    )
                if clean_path == "/metrics":
                    return self._reply(
                        200,
                        {
                            "ok": True,
                            "version": VERSION,
                            "schema_version": SCHEMA_VERSION,
                            "uptime_sec": int(time.time() - gw.core.started),
                            "stats": dict(gw.core.stats),
                            "adapters": gw.state.data.get("adapters", {}),
                            "channels": sorted(gw.core.channels.keys()),
                            "ai_model": gw.cfg["ai"].get("model", "auto"),
                            "tools_enabled": bool(gw.cfg["tools"].get("enabled", False)),
                            "ai_usage_today": gw.core.ai.cost.get_daily_usage(),
                            "rag_docs": gw.core.rag.count(),
                            "plugins_loaded": len(gw.core.plugins.plugins),
                        },
                    )
                if gw.webchat is not None and clean_path == (gw.cfg.get("webchat") or {}).get("path", "/chat"):
                    return self._reply_html(200, WEBCHAT_HTML)
                return self._reply(404, {"ok": False})

            def do_POST(self) -> None:  # noqa: N802
                try:
                    n = int(self.headers.get("Content-Length", "0") or 0)
                except ValueError:
                    n = 0
                if n <= 0 or n > 1_000_000:
                    return self._reply(413, {"ok": False, "error": "bad_size"})
                body = self.rfile.read(n)
                path = self.path.split("?")[0]
                if gw.webchat is not None and path == "/api/chat":
                    try:
                        payload = json.loads(body)
                        if not isinstance(payload, dict):
                            raise ValueError
                    except ValueError:
                        return self._reply(400, {"ok": False, "error": "JSON không hợp lệ"})
                    return self._reply(*gw.webchat.handle_post(payload, self.headers))
                if gw.zalo and path == gw.cfg["zalo"]["path"]:
                    return self._reply(*gw.on_zalo(body, self.headers))
                if gw.cfg["webhook"]["enabled"] and path == gw.cfg["webhook"]["path"]:
                    return self._reply(*gw.on_hook(body, self.headers))
                if gw.cfg["webhook"]["enabled"] and path == gw.cfg["webhook"]["notify_path"]:
                    return self._reply(*gw.on_notify(body, self.headers))
                return self._reply(404, {"ok": False})

        host = str(cfg["gateway"].get("host") or "127.0.0.1")
        port = int(cfg["gateway"].get("port", 8790))
        if host not in ("127.0.0.1", "localhost", "::1"):
            log(f"CẢNH BÁO: Gateway đang bind tới {host} (không phải loopback). Hãy đặt sau HTTPS/tunnel.")
        self.httpd = ThreadingHTTPServer((host, port), Handler)
        self.port = int(self.httpd.server_address[1])

    def run(self) -> None:
        self.state.adapter(
            "gateway",
            ok=True,
            last_error="",
            listen=f"{self.httpd.server_address[0]}:{self.port}",
        )
        self.httpd.serve_forever(poll_interval=0.5)

    def stop(self) -> None:
        self.httpd.shutdown()
        self.httpd.server_close()

    def on_zalo(self, body: bytes, headers: Mapping[str, str]) -> Tuple[int, Dict[str, Any]]:
        if not verify_zalo_signature(body, headers, self.cfg["zalo"], self.core.vault_getter):
            self.core.audit_log.append("zalo", "?", "bad_signature", False)
            return 403, {"ok": False, "error": "bad_signature"}
        try:
            ev = json.loads(body)
        except ValueError:
            return 400, {"ok": False}
        if ev.get("event_name") == "user_send_text":
            msg = ev.get("message") or {}
            mid = msg.get("msg_id")
            if mid and mid in self.seen:
                return 200, {"ok": True, "dup": True}
            if mid:
                self.seen.append(str(mid))
            uid = (ev.get("sender") or {}).get("id")
            text = msg.get("text")
            if uid and text:
                threading.Thread(
                    target=self._zalo_work,
                    args=(str(uid), str(text)),
                    daemon=True,
                ).start()
        return 200, {"ok": True}

    def _zalo_work(self, uid: str, text: str) -> None:
        try:
            reply = self.core.handle("zalo", uid, text)
            if reply and self.zalo is not None:
                self.zalo.send_text(uid, reply)
            self.state.adapter("zalo", ok=True, last_error="")
        except Exception as exc:
            self.state.adapter("zalo", ok=False, last_error=redact(str(exc))[:120])

    def _verify_hook(
        self,
        body: bytes,
        headers: Mapping[str, str],
    ) -> Tuple[Optional[Dict[str, Any]], Optional[Tuple[int, Dict[str, Any]]]]:
        w = self.cfg["webhook"]
        secret = str(resolve_secret(w.get("secret", ""), self.core.vault_getter) or "")
        if not secret:
            return None, (403, {"ok": False, "error": "chưa cấu hình webhook.secret"})
        sig = str(headers.get("X-Signature") or "").strip().lower()
        good = hmac.new(secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(good, sig):
            self.core.audit_log.append("webhook", "?", "bad_signature", False)
            return None, (403, {"ok": False, "error": "bad_signature"})
        try:
            j = json.loads(body)
            if not isinstance(j, dict):
                raise ValueError
        except ValueError:
            return None, (400, {"ok": False, "error": "body phải là JSON object"})
        skew = int(w.get("max_skew", 300))
        if skew > 0:
            try:
                fresh = abs(time.time() - float(j["ts"])) <= skew
            except (KeyError, ValueError, TypeError):
                fresh = False
            if not fresh:
                self.core.audit_log.append("webhook", "?", "stale_or_missing_ts", False)
                return None, (403, {"ok": False, "error": "thiếu hoặc quá hạn 'ts' (unix giây)"})
        return j, None

    def on_hook(self, body: bytes, headers: Mapping[str, str]) -> Tuple[int, Dict[str, Any]]:
        j, err = self._verify_hook(body, headers)
        if err is not None:
            return err
        assert j is not None
        try:
            user, text = str(j["user"]), str(j["text"])
        except (KeyError, TypeError):
            return 400, {"ok": False, "error": "cần {user, text, ts}"}
        return 200, {"ok": True, "reply": self.core.handle("webhook", user, text)}

    def on_notify(self, body: bytes, headers: Mapping[str, str]) -> Tuple[int, Dict[str, Any]]:
        j, err = self._verify_hook(body, headers)
        if err is not None:
            return err
        assert j is not None
        text = str(j.get("text") or "").strip()
        if not text:
            return 400, {"ok": False, "error": "cần {text, ts}"}
        if not self.core.rl.allow("notify:gateway"):
            return 429, {"ok": False, "error": "rate_limited"}
        plats = j.get("platforms")
        plat_list = [str(p) for p in plats] if isinstance(plats, list) else None
        res = self.core.broadcast(text[:3500], plat_list)
        ok = bool(res) and all(v["failed"] == 0 for v in res.values())
        return 200, {"ok": ok, "result": res}
