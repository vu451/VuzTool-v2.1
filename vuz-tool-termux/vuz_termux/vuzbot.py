#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
VuzBot - "siêu bot" đa nền tảng cho VuzTool.

Kênh hỗ trợ : Telegram (long polling), Zalo OA (webhook), Webhook chung (HMAC), Console.
Đẩy thông báo: app/script gọi `vuzbot.py notify "nội dung"` hoặc POST /notify (HMAC) -> bot nhắn cho chủ
              trên mọi kênh đang bật. Thêm kênh mới: viết adapter rồi core.register_channel(tên, hàm_gửi).
Bộ não      : mọi endpoint OpenAI-compatible (AI Router / 9Router / Ollama / Gemini proxy...).
Phụ thuộc   : CHỈ thư viện chuẩn Python 3.8+  ->  chạy thẳng trong Termux, không cần pip.

Nguyên tắc an toàn (không thương lượng):
  - Chỉ chủ bot (owner_ids) mới được ra lệnh. Người lạ chỉ dùng được /id.
  - Tool chạy lệnh máy mặc định TẮT; lệnh nằm trong config (chat không thể chèn lệnh).
  - Lệnh rủi ro cần xác nhận bằng mã /confirm, có hạn 60 giây.
  - Không log nội dung chat. Audit chỉ ghi tên hành động. Token/secret luôn được che.
  - Webhook/notify bắt buộc chữ ký HMAC + dấu thời gian "ts" (chống phát lại, lệch tối đa max_skew giây).
"""
from __future__ import annotations

import argparse
import copy
import hashlib
import hmac
import json
import os
import re
import secrets
import shlex
import signal
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import defaultdict, deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

VERSION = "1.2.0"
HOME = os.environ.get("VUZBOT_HOME", os.path.expanduser("~/.vuztool/bot"))
CONFIG_PATH = os.path.join(HOME, "config.json")
STATE_PATH = os.path.join(HOME, "state.json")
PID_PATH = os.path.join(HOME, "bot.pid")
AUDIT_PATH = os.path.join(HOME, "audit.jsonl")
ZALO_TOKEN_PATH = os.path.join(HOME, "zalo_token.json")

DEFAULT_CONFIG = {
    # Chỉ ID trong danh sách này mới được ra lệnh. "*" áp dụng cho mọi nền tảng.
    "owner_ids": {"telegram": [], "zalo": [], "webhook": [], "*": []},
    "ai": {
        "base_url": "http://127.0.0.1:20128/v1",
        "model": "auto",
        "api_key": "",  # có thể dùng "@env:TÊN" hoặc "@file:/đường/dẫn"
        "timeout": 60,
        "max_history": 8,
        "system_prompt": (
            "Bạn là VuzBot, trợ lý của app VuzTool trên Android/Termux. "
            "Trả lời ngắn gọn, đúng ngôn ngữ người dùng đang dùng. "
            "Không bao giờ yêu cầu hoặc tiết lộ khóa, token, mật khẩu."
        ),
    },
    "telegram": {
        "enabled": False,
        "token": "",
        "api_base": "https://api.telegram.org",
        "poll_timeout": 30,
    },
    "zalo": {
        "enabled": False,
        "app_id": "",
        "oa_secret_key": "",
        "oa_access_token": "",
        "oa_refresh_token": "",
        "verify_signature": True,
        "api_base": "https://openapi.zalo.me",
        "oauth_base": "https://oauth.zaloapp.com",
        "path": "/zalo/webhook",
    },
    "webhook": {"enabled": False, "secret": "", "path": "/hook", "notify_path": "/notify", "max_skew": 300},
    "gateway": {"host": "127.0.0.1", "port": 8790},
    "tools": {
        "enabled": False,
        "timeout": 30,
        "commands": {
            "bridge_ping": {"cmd": "vuz --bridge-ping", "confirm": False, "desc": "Kiểm tra cầu nối Termux"},
            "kit_status": {"cmd": "vuz --kit-status --json", "confirm": False, "desc": "Trạng thái VuzKit"},
            "x11_status": {"cmd": "vuz --x11-status --json", "confirm": False, "desc": "Trạng thái Desktop X11"},
            "sys_diag": {"cmd": "vuz --diag --json", "confirm": False, "desc": "Chẩn đoán CPU/RAM/Pin"},
            "py_tools": {"cmd": "vuz --py-tools --json", "confirm": False, "desc": "Liệt kê công cụ Python"},
            "net_probe": {"cmd": "python3 ~/.vuztool/py_tools/net_probe.py --host cloudflare.com --json", "confirm": False, "desc": "Kiểm tra DNS/TLS/HTTP nhanh"},
            "kit_start": {"cmd": "vuz --kit-start", "confirm": True, "desc": "Bật VuzKit"},
            "kit_stop": {"cmd": "vuz --kit-stop", "confirm": True, "desc": "Tắt VuzKit"},
            "x11_stop": {"cmd": "vuz --x11-stop --json", "confirm": True, "desc": "Dừng và dọn Desktop X11"},
        },
    },
    "rate_limit": {"per_minute": 20},
}


class BotError(Exception):
    pass


# --------------------------------------------------------------------------- tiện ích
def log(msg: str) -> None:
    sys.stderr.write(time.strftime("%H:%M:%S ") + redact(str(msg)) + "\n")
    sys.stderr.flush()


_REDACT_KV = re.compile(r"(?i)(token|secret|password|passphrase|api[_-]?key|authorization)(\"?\s*[:=]\s*\"?)([^\s\"',}]+)")
_REDACT_TG = re.compile(r"\b\d{6,}:[A-Za-z0-9_-]{30,}\b")


def redact(text: str) -> str:
    text = _REDACT_TG.sub("***", text)
    return _REDACT_KV.sub(r"\1\2***", text)


def resolve_secret(value):
    """'@env:NAME' đọc biến môi trường, '@file:/path' đọc file; còn lại giữ nguyên."""
    if not isinstance(value, str):
        return value
    if value.startswith("@env:"):
        return os.environ.get(value[5:], "")
    if value.startswith("@file:"):
        try:
            with open(os.path.expanduser(value[6:]), encoding="utf-8") as f:
                return f.read().strip()
        except OSError:
            return ""
    return value


def deep_merge(base: dict, extra: dict) -> dict:
    out = copy.deepcopy(base)
    for k, v in (extra or {}).items():
        if k == "commands" and isinstance(v, dict):
            out[k] = v  # người dùng tự định nghĩa lại toàn bộ danh sách tool
        elif isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = deep_merge(out[k], v)
        else:
            out[k] = v
    return out


def load_config(path: str = CONFIG_PATH) -> dict:
    user = {}
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            user = json.load(f)
    return deep_merge(DEFAULT_CONFIG, user)


def ensure_home() -> None:
    os.makedirs(HOME, exist_ok=True)
    try:
        os.chmod(HOME, 0o700)
    except OSError:
        pass


def write_private_json(path: str, data) -> None:
    ensure_home()
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    try:
        os.chmod(tmp, 0o600)
    except OSError:
        pass
    os.replace(tmp, path)


def audit(platform: str, user: str, action: str, ok: bool = True, detail: str = "") -> None:
    """Ghi dấu vết hành động (KHÔNG ghi nội dung chat)."""
    try:
        ensure_home()
        rec = {"ts": int(time.time()), "platform": platform, "user": str(user),
               "action": action, "ok": ok, "detail": redact(detail)[:200]}
        with open(AUDIT_PATH, "a", encoding="utf-8") as f:
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")
    except OSError:
        pass


def split_text(text: str, limit: int) -> list:
    text = (text or "").strip() or "…"
    out = []
    while len(text) > limit:
        cut = text.rfind("\n", 0, limit)
        if cut < limit // 2:
            cut = limit
        out.append(text[:cut].rstrip())
        text = text[cut:].lstrip("\n")
    out.append(text)
    return out


def http_json(url, payload=None, headers=None, timeout=30):
    h = {"Content-Type": "application/json", "User-Agent": "VuzBot/" + VERSION}
    h.update(headers or {})
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, headers=h, method="POST" if data is not None else "GET")
    with urllib.request.urlopen(req, timeout=timeout) as r:
        raw = r.read().decode("utf-8") or "{}"
    return json.loads(raw)


def http_form(url, form: dict, headers=None, timeout=30):
    h = {"Content-Type": "application/x-www-form-urlencoded", "User-Agent": "VuzBot/" + VERSION}
    h.update(headers or {})
    data = urllib.parse.urlencode(form).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=h, method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8") or "{}")


def human_duration(sec: float) -> str:
    sec = int(sec)
    d, r = divmod(sec, 86400)
    h, r = divmod(r, 3600)
    m, s = divmod(r, 60)
    if d:
        return f"{d}d {h}h"
    if h:
        return f"{h}h {m}m"
    return f"{m}m {s}s"


def run_command(cmd: str, timeout: int = 30) -> str:
    """Chạy lệnh ĐÃ KHAI BÁO trong config (không qua shell, không nhận tham số từ chat)."""
    try:
        p = subprocess.run(shlex.split(cmd), capture_output=True, text=True, timeout=timeout)
    except FileNotFoundError:
        return f"❌ Không tìm thấy lệnh '{shlex.split(cmd)[0]}'. Bot cần chạy trong Termux và đã cài script vuz."
    except subprocess.TimeoutExpired:
        return f"⏱️ Lệnh chạy quá {timeout}s nên đã bị dừng."
    out = redact((p.stdout + ("\n" + p.stderr if p.stderr.strip() else "")).strip())
    out = out[:1500] if out else "(không có đầu ra)"
    return ("✅" if p.returncode == 0 else f"⚠️ exit {p.returncode}") + "\n" + out


# --------------------------------------------------------------------------- state
class State:
    def __init__(self):
        self.lock = threading.Lock()
        self.data = {"version": VERSION, "pid": os.getpid(), "started": int(time.time()), "adapters": {}, "stats": {}}

    def adapter(self, name: str, **kw) -> None:
        with self.lock:
            self.data["adapters"].setdefault(name, {}).update(kw)

    def flush(self, stats: dict | None = None) -> None:
        with self.lock:
            self.data["updated"] = int(time.time())
            if stats is not None:
                self.data["stats"] = dict(stats)
            try:
                write_private_json(STATE_PATH, self.data)
            except OSError:
                pass


# --------------------------------------------------------------------------- AI
class AIClient:
    def __init__(self, cfg: dict):
        self.cfg = cfg

    def chat(self, messages: list) -> str:
        c = self.cfg
        headers = {}
        key = resolve_secret(c.get("api_key", ""))
        if key:
            headers["Authorization"] = "Bearer " + key
        url = c["base_url"].rstrip("/") + "/chat/completions"
        res = http_json(url, {"model": c["model"], "messages": messages, "stream": False},
                        headers, timeout=c.get("timeout", 60))
        try:
            return (res["choices"][0]["message"]["content"] or "").strip() or "(AI trả về rỗng)"
        except (KeyError, IndexError, TypeError):
            raise BotError("AI trả về dữ liệu không đúng định dạng OpenAI.")


class RateLimiter:
    def __init__(self, per_min: int):
        self.per = max(1, int(per_min))
        self.h = defaultdict(deque)
        self.lock = threading.Lock()

    def allow(self, key: str) -> bool:
        now = time.time()
        with self.lock:
            q = self.h[key]
            while q and now - q[0] > 60:
                q.popleft()
            if len(q) >= self.per:
                return False
            q.append(now)
            return True


# --------------------------------------------------------------------------- BỘ NÃO
class Core:
    """Nhận (nền tảng, user, text) -> trả lời. Mọi kênh dùng chung một bộ não."""

    def __init__(self, cfg: dict, state: State | None = None, runner=None):
        self.cfg = cfg
        self.state = state or State()
        self.ai = AIClient(cfg["ai"])
        self.rl = RateLimiter(cfg["rate_limit"]["per_minute"])
        self.history = defaultdict(lambda: deque(maxlen=max(2, cfg["ai"].get("max_history", 8) * 2)))
        self.pending = {}
        self.runner = runner or run_command
        self.stats = {"handled": 0, "denied": 0, "errors": 0}
        self.started = time.time()
        self.channels = {}  # tên nền tảng -> hàm gửi(user_id, text); adapter tự đăng ký

    def register_channel(self, platform: str, send_fn) -> None:
        self.channels[platform] = send_fn

    def broadcast(self, text: str, platforms=None) -> dict:
        """Gửi text cho CHỦ BOT trên các kênh đã đăng ký. Chỉ dùng owner_ids riêng từng nền tảng
        (không dùng "*" vì ID mỗi nền tảng khác nhau)."""
        result = {}
        for plat, fn in self.channels.items():
            if platforms and plat not in platforms:
                continue
            ok = fail = 0
            for uid in dict.fromkeys(str(i) for i in self.cfg["owner_ids"].get(plat, [])):
                try:
                    fn(uid, text)
                    ok += 1
                except Exception as e:
                    fail += 1
                    log(f"broadcast {plat} lỗi: {e}")
            result[plat] = {"sent": ok, "failed": fail}
        audit("system", "-", "broadcast", all(v["failed"] == 0 for v in result.values()) and bool(result))
        return result

    # ---- quyền
    def is_owner(self, platform: str, user: str) -> bool:
        if platform == "console":  # truy cập cục bộ trên máy = chủ
            return True
        ids = list(self.cfg["owner_ids"].get(platform, [])) + list(self.cfg["owner_ids"].get("*", []))
        return str(user) in {str(i) for i in ids}

    # ---- vào chính
    def handle(self, platform: str, user, text: str) -> str:
        user = str(user)
        text = (text or "").strip()
        if not text:
            return ""
        if not self.rl.allow(f"{platform}:{user}"):
            return "⏳ Bạn gửi nhanh quá, chờ một chút nhé."
        cmd, arg = "", text
        if text.startswith("/"):
            head, _, arg = text.partition(" ")
            cmd, arg = head.lower().split("@")[0], arg.strip()

        if cmd == "/id" or (cmd == "/start" and not self.is_owner(platform, user)):
            return (f"🆔 Nền tảng: {platform}\nID của bạn: {user}\n"
                    "Đưa ID này cho chủ bot để được cấp quyền (owner_ids).")
        if not self.is_owner(platform, user):
            self.stats["denied"] += 1
            audit(platform, user, "denied", False)
            return "🔒 Bạn chưa được cấp quyền dùng bot này. Gửi /id rồi đưa ID cho chủ bot."

        self.stats["handled"] += 1
        try:
            if cmd:
                return self._command(platform, user, cmd, arg)
            return self._ask(platform, user, arg)
        except Exception as e:  # không để bot chết vì một tin nhắn
            self.stats["errors"] += 1
            audit(platform, user, "error", False, str(e))
            return "⚠️ Có lỗi khi xử lý: " + redact(str(e))[:200]

    # ---- lệnh
    def _command(self, platform, user, cmd, arg) -> str:
        key = (platform, user)
        if cmd in ("/start", "/help"):
            return HELP_TEXT
        if cmd == "/ping":
            return "pong 🏓"
        if cmd == "/ask":
            return self._ask(platform, user, arg) if arg else "Dùng: /ask <câu hỏi>"
        if cmd == "/reset" or cmd == "/clear":
            self.history.pop(key, None)
            return "🧹 Đã xóa ngữ cảnh cuộc trò chuyện."
        if cmd == "/whoami":
            return (
                f"👤 Platform: {platform} · ID: {user}\n"
                f"🤖 Model: {self.cfg['ai']['model']} · Uptime: {human_duration(time.time() - self.started)}\n"
                f"🛠️ Tools: {'BẬT' if self.cfg['tools']['enabled'] else 'TẮT'}"
            )
        if cmd == "/stats":
            channels = ", ".join(sorted(self.channels.keys())) or "(none)"
            return (
                f"📊 VuzBot v{VERSION} · Uptime {human_duration(time.time() - self.started)}\n"
                f"• Handled: {self.stats['handled']} | Denied: {self.stats['denied']} | Errors: {self.stats['errors']}\n"
                f"• Channels: {channels}"
            )
        if cmd == "/alert":
            if not arg:
                return "Dùng: /alert <nội dung phát sóng tới mọi kênh>"
            res = self.broadcast(arg[:3500])
            audit(platform, user, "alert_broadcast", bool(res))
            if not res:
                return "⚠️ Chưa có kênh hoặc owner_ids nào hoạt động để phát sóng."
            summary = ", ".join(f"{k}:{v['sent']}/{v['failed']}" for k, v in res.items())
            return f"📣 Đã phát sóng ({summary})."
        if cmd == "/model":
            if arg:
                self.cfg["ai"]["model"] = arg
                audit(platform, user, "model_set", True, arg)
                return f"🤖 Đã đổi model (tạm thời, đến khi khởi động lại): {arg}"
            return f"🤖 Model hiện tại: {self.cfg['ai']['model']}"
        if cmd == "/status":
            return self._status()
        if cmd == "/tools":
            return self._tools_list()
        if cmd == "/run":
            return self._run_tool(platform, user, arg)
        if cmd == "/confirm":
            return self._confirm(platform, user, arg)
        if cmd == "/audit":
            return self._audit_tail()
        if cmd == "/webtask":
            parts = arg.split(None, 1)
            if not parts:
                return "Dùng: /webtask <url> [mô tả công việc, vd: điền sbd 01023456 lấy điểm]"
            url_t = parts[0]
            desc_t = parts[1] if len(parts) > 1 else ""
            res = _webtask_run_lookup(url_t, desc_t)
            audit(platform, user, "webtask", not res.startswith(("⛔", "⚠️")), url_t[:80])
            return res
        return "❓ Lệnh không có. Gõ /help để xem danh sách."

    def _ask(self, platform, user, text) -> str:
        key = (platform, user)
        msgs = [{"role": "system", "content": self.cfg["ai"]["system_prompt"]}]
        msgs += list(self.history[key]) + [{"role": "user", "content": text}]
        try:
            reply = self.ai.chat(msgs)
        except urllib.error.HTTPError as e:
            self.stats["errors"] += 1
            return f"⚠️ AI Router báo lỗi HTTP {e.code}. Kiểm tra key/model trong config."
        except urllib.error.URLError:
            self.stats["errors"] += 1
            return f"⚠️ Không kết nối được AI tại {self.cfg['ai']['base_url']}. Hãy bật AI Router rồi thử lại."
        except TimeoutError:
            self.stats["errors"] += 1
            return "⏱️ AI trả lời quá chậm. Thử lại hoặc đổi model."
        self.history[key].append({"role": "user", "content": text})
        self.history[key].append({"role": "assistant", "content": reply})
        return reply

    def _status(self) -> str:
        ad = self.state.data.get("adapters", {})
        lines = [f"VuzBot v{VERSION} · chạy {human_duration(time.time() - self.started)}",
                 f"Đã xử lý {self.stats['handled']} · từ chối {self.stats['denied']} · lỗi {self.stats['errors']}"]
        for name, info in ad.items():
            mark = "✅" if info.get("ok") else "⚠️"
            err = f" ({info['last_error']})" if info.get("last_error") else ""
            lines.append(f"{mark} {name}{err}")
        lines.append(f"AI: {self.cfg['ai']['model']} @ {self.cfg['ai']['base_url']}")
        lines.append("Tool: " + ("BẬT" if self.cfg["tools"]["enabled"] else "TẮT"))
        return "\n".join(lines)

    def _tools_list(self) -> str:
        t = self.cfg["tools"]
        head = "🛠️ Tool đang " + ("BẬT" if t["enabled"] else "TẮT (đặt tools.enabled=true trong config để dùng)")
        rows = [f"• {n}{' 🔐' if c.get('confirm') else ''} – {c.get('desc', '')}" for n, c in t["commands"].items()]
        return head + "\n" + "\n".join(rows) + "\n\nDùng: /run <tên>   (🔐 = cần /confirm)"

    def _run_tool(self, platform, user, name) -> str:
        t = self.cfg["tools"]
        if not t["enabled"]:
            return "🔒 Tool đang tắt. Bật bằng tools.enabled=true trong config rồi khởi động lại bot."
        spec = t["commands"].get(name)
        if not spec:
            return "❓ Không có tool đó. Gõ /tools để xem danh sách."
        if spec.get("confirm"):
            code = str(secrets.randbelow(9000) + 1000)
            self.pending[(platform, user)] = (name, code, time.time() + 60)
            audit(platform, user, "tool_request", True, name)
            return f"🔐 Sắp chạy '{name}'. Gõ /confirm {code} trong 60 giây để xác nhận."
        return self._exec(platform, user, name, spec)

    def _confirm(self, platform, user, code) -> str:
        p = self.pending.pop((platform, user), None)
        if not p or time.time() > p[2]:
            return "⌛ Không có yêu cầu nào đang chờ (hoặc đã hết hạn)."
        if not hmac.compare_digest(p[1], code.strip()):
            audit(platform, user, "tool_confirm_bad_code", False, p[0])
            return "❌ Sai mã xác nhận. Yêu cầu đã bị hủy."
        return self._exec(platform, user, p[0], self.cfg["tools"]["commands"][p[0]])

    def _exec(self, platform, user, name, spec) -> str:
        out = self.runner(spec["cmd"], self.cfg["tools"].get("timeout", 30))
        audit(platform, user, "tool_run", out.startswith("✅"), name)
        return f"🛠️ {name}\n{out}"

    def _audit_tail(self) -> str:
        try:
            with open(AUDIT_PATH, encoding="utf-8") as f:
                rows = f.read().splitlines()[-10:]
        except OSError:
            return "Chưa có nhật ký."
        out = []
        for r in rows:
            try:
                j = json.loads(r)
                out.append(f"{time.strftime('%d/%m %H:%M', time.localtime(j['ts']))} {j['platform']} {j['action']} {'✓' if j['ok'] else '✗'}")
            except (ValueError, KeyError):
                continue
        return "📜 10 hành động gần nhất:\n" + ("\n".join(out) or "(trống)")


HELP_TEXT = (
    f"🤖 VuzBot v{VERSION} – lệnh:\n"
    "• Nhắn bình thường hoặc /ask <câu hỏi> – hỏi AI\n"
    "• /reset (/clear) – xóa ngữ cảnh   • /model [tên] – xem/đổi model\n"
    "• /status · /stats · /whoami · /ping\n"
    "• /alert <nội dung> – phát sóng thông báo tới mọi kênh\n"
    "• /tools – danh sách tool   • /run <tên> – chạy tool   • /confirm <mã>\n"
    "• /webtask <url> <mô tả> – vào web điền form & lấy kết quả\n"
    "• /audit – nhật ký hành động   • /id – xem ID của bạn"
)



# --------------------------------------------------------------------------- web task (an toàn, chỉ đọc/truy vấn)
def _is_safe_webtask_url(url: str) -> tuple[bool, str]:
    import ipaddress, socket
    try:
        parsed = urllib.parse.urlparse(url.strip())
    except Exception:
        return False, "URL không hợp lệ"
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        return False, "Chỉ hỗ trợ http:// hoặc https://"
    host = parsed.hostname.lower()
    if host in ("127.0.0.1", "localhost", "::1"):
        return True, url.strip()
    try:
        infos = socket.getaddrinfo(host, parsed.port or (443 if parsed.scheme == "https" else 80))
        for info in infos:
            ip = ipaddress.ip_address(info[4][0])
            if ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_multicast or ip.is_reserved:
                return False, f"Đã chặn địa chỉ nội bộ ({host})"
    except Exception:
        pass
    return True, url.strip()


def _webtask_strip_html(raw: str) -> list[str]:
    import html as _html
    s = re.sub(r"(?is)<(script|style|noscript|svg|iframe)[^>]*>.*?</\1>", " ", raw)
    s = re.sub(r"(?s)<!--.*?-->", " ", s)
    s = re.sub(r"(?i)</?(p|div|br|li|tr|h[1-6]|section|article|pre)[^>]*>", "\n", s)
    s = re.sub(r"(?is)<[^>]+>", " ", s)
    s = _html.unescape(s)
    out = []
    for ln in s.splitlines():
        clean = re.sub(r"[ \t\r\f]+", " ", ln).strip()
        if len(clean) >= 2 and clean not in out:
            out.append(clean)
    return out


def _webtask_run_lookup(url: str, desc: str) -> str:
    ok, clean_url = _is_safe_webtask_url(url)
    if not ok:
        return f"⛔ {clean_url}"
    # Trích tham số key=val hoặc sbd/mssv từ mô tả công việc
    pairs = {}
    for m in re.finditer(r"([a-zA-Z0-9_]+)\s*[:=]\s*([^\s,;]+)", desc):
        k, v = m.group(1).lower(), m.group(2).strip("\"'")
        if k not in ("http", "https"):
            pairs[k] = v
    if "sbd" not in pairs:
        m = re.search(r"(?:sbd|số báo danh|so bao danh|roll)\s*(?:là|=|:|\s)\s*([A-Za-z0-9\-_]{3,24})", desc, re.I)
        if m:
            pairs["sbd"] = m.group(1)
    if "mssv" not in pairs:
        m = re.search(r"(?:mssv|mã học sinh|ma hoc sinh|mã sinh viên)\s*(?:là|=|:|\s)\s*([A-Za-z0-9\-_]{3,24})", desc, re.I)
        if m:
            pairs["mssv"] = m.group(1)

    req_headers = {"User-Agent": "Mozilla/5.0 (Linux; Android 14) VuzBot/1.2"}
    import http.cookiejar
    cj = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
    try:
        req = urllib.request.Request(clean_url, headers=req_headers)
        with opener.open(req, timeout=12) as resp:
            page = resp.read(262144).decode("utf-8", errors="replace")
            final_url = resp.geturl()
    except Exception as e:
        return f"⚠️ Không tải được trang: {e}"

    if "captcha" in page.lower() or "recaptcha" in page.lower():
        return "⚠️ Trang có CAPTCHA — hãy mở trực tiếp trên trình duyệt để xác minh thủ công."

    # Nếu có form và có dữ liệu điền thì tự gửi biểu mẫu GET/POST (giữ nguyên hidden CSRF token)
    fm = re.search(r"(?is)<form\b([^>]*)>(.*?)</form>", page)
    if fm and pairs:
        f_attrs, f_body = fm.group(1), fm.group(2)
        m_act = re.search(r'action\s*=\s*["\']([^"\']*)["\']', f_attrs, re.I)
        m_meth = re.search(r'method\s*=\s*["\']([^"\']*)["\']', f_attrs, re.I)
        action = urllib.parse.urljoin(final_url, m_act.group(1) if m_act else final_url)
        method = (m_meth.group(1) if m_meth else "GET").upper()
        ok_a, clean_action = _is_safe_webtask_url(action)
        if not ok_a:
            return f"⛔ Form action bị chặn: {clean_action}"
        fields = {}
        first_text = None
        for im in re.finditer(r"(?is)<input\b([^>]*)/?>", f_body):
            ia = im.group(1)
            nm = re.search(r'name\s*=\s*["\']([^"\']+)["\']', ia, re.I)
            if not nm:
                continue
            fname = nm.group(1)
            tm = re.search(r'type\s*=\s*["\']([^"\']+)["\']', ia, re.I)
            ftype = (tm.group(1) if tm else "text").lower()
            vm = re.search(r'value\s*=\s*["\']([^"\']*)["\']', ia, re.I)
            fval = vm.group(1) if vm else ""
            if ftype == "hidden":
                fields[fname] = fval
            elif ftype in ("text", "search", "number", "tel") and first_text is None:
                first_text = fname
            for k, v in pairs.items():
                if k in fname.lower() or fname.lower() in k:
                    fields[fname] = v
        if not any(v in fields.values() for v in pairs.values()) and first_text:
            fields[first_text] = next(iter(pairs.values()))
        try:
            if method == "POST":
                data = urllib.parse.urlencode(fields).encode("utf-8")
                req2 = urllib.request.Request(clean_action, data=data, headers=req_headers, method="POST")
            else:
                sep = "&" if "?" in clean_action else "?"
                req2 = urllib.request.Request(clean_action + sep + urllib.parse.urlencode(fields), headers=req_headers)
            with opener.open(req2, timeout=15) as resp2:
                page = resp2.read(262144).decode("utf-8", errors="replace")
        except Exception as e:
            return f"⚠️ Gửi biểu mẫu thất bại: {e}"

    lines = _webtask_strip_html(page)
    kws = ["điểm", "tổng", "toán", "văn", "anh", "kết quả", "sbd", "score", "result", "total"]
    kws += [v.lower() for v in pairs.values() if len(v) >= 3]
    matched = [ln for ln in lines if any(k in ln.lower() for k in kws)]
    chosen = (matched or lines)[:12]
    return "🌐 Kết quả Web Task:\n" + "\n".join(f"• {ln}" for ln in chosen)


# --------------------------------------------------------------------------- kênh: Telegram
class TelegramAdapter(threading.Thread):
    name = "telegram"

    def __init__(self, core: Core, cfg: dict, state: State, stop: threading.Event):
        super().__init__(daemon=True, name="vuzbot-telegram")
        self.core, self.cfg, self.state, self.stop_evt = core, cfg["telegram"], state, stop
        self.token = resolve_secret(self.cfg.get("token", ""))
        self.base = self.cfg["api_base"].rstrip("/")
        self.poll = int(self.cfg.get("poll_timeout", 30))
        core.register_channel("telegram", self.send)  # chat riêng: chat_id == user_id

    def api(self, method, payload, timeout=40):
        res = http_json(f"{self.base}/bot{self.token}/{method}", payload, timeout=timeout)
        if not res.get("ok"):
            raise BotError(res.get("description", "Telegram báo lỗi"))
        return res["result"]

    def send(self, chat_id, text):
        for chunk in split_text(text, 4000):
            self.api("sendMessage", {"chat_id": chat_id, "text": chunk, "disable_web_page_preview": True})

    def _handle(self, msg, frm, text):
        try:
            reply = self.core.handle("telegram", frm.get("id"), text)
            if reply:
                self.send(msg["chat"]["id"], reply)
        except Exception as e:
            log(f"telegram gửi lỗi: {e}")

    def run(self):
        if not self.token:
            self.state.adapter(self.name, ok=False, last_error="thiếu token")
            return
        try:  # nếu trước đó từng đặt webhook thì getUpdates sẽ bị lỗi 409 -> gỡ trước
            self.api("deleteWebhook", {"drop_pending_updates": False}, timeout=15)
            self.api("setMyCommands", {"commands": [
                {"command": "help", "description": "Danh sách lệnh"},
                {"command": "status", "description": "Tình trạng bot"},
                {"command": "tools", "description": "Danh sách tool"},
                {"command": "reset", "description": "Xóa ngữ cảnh"},
                {"command": "id", "description": "Xem ID của bạn"}]}, timeout=15)
        except Exception as e:
            log(f"telegram khởi tạo: {e}")
        offset, backoff = None, 1
        while not self.stop_evt.is_set():
            try:
                params = {"timeout": self.poll, "allowed_updates": ["message"]}
                if offset:
                    params["offset"] = offset
                updates = self.api("getUpdates", params, timeout=self.poll + 10)
                backoff = 1
                self.state.adapter(self.name, ok=True, last_error="")
                for u in updates:
                    offset = u["update_id"] + 1
                    m = u.get("message") or {}
                    frm = m.get("from") or {}
                    if m.get("text") and not frm.get("is_bot"):
                        threading.Thread(target=self._handle, args=(m, frm, m["text"]), daemon=True).start()
            except Exception as e:
                self.state.adapter(self.name, ok=False, last_error=redact(str(e))[:120])
                self.stop_evt.wait(backoff)
                backoff = min(backoff * 2, 60)


# --------------------------------------------------------------------------- kênh: Zalo OA
class ZaloClient:
    """Gửi tin Zalo OA. Tự làm mới access token nếu có refresh token."""

    def __init__(self, zcfg: dict):
        self.z = zcfg
        self.lock = threading.Lock()
        self.access = resolve_secret(zcfg.get("oa_access_token", ""))
        self.refresh = resolve_secret(zcfg.get("oa_refresh_token", ""))
        try:
            with open(ZALO_TOKEN_PATH, encoding="utf-8") as f:
                saved = json.load(f)
            self.access = saved.get("access_token") or self.access
            self.refresh = saved.get("refresh_token") or self.refresh
        except (OSError, ValueError):
            pass

    def _refresh(self) -> bool:
        if not self.refresh:
            return False
        with self.lock:
            try:
                res = http_form(self.z["oauth_base"].rstrip("/") + "/v4/oa/access_token",
                                {"refresh_token": self.refresh, "app_id": self.z["app_id"], "grant_type": "refresh_token"},
                                {"secret_key": resolve_secret(self.z.get("oa_secret_key", ""))})
            except Exception as e:
                log(f"zalo refresh lỗi: {e}")
                return False
            if not res.get("access_token"):
                return False
            self.access, self.refresh = res["access_token"], res.get("refresh_token", self.refresh)
            write_private_json(ZALO_TOKEN_PATH, {"access_token": self.access, "refresh_token": self.refresh})
            return True

    def send_text(self, user_id: str, text: str) -> None:
        for chunk in split_text(text, 1900):
            self._send(user_id, chunk, True)

    def _send(self, uid, chunk, retry):
        res = http_json(self.z["api_base"].rstrip("/") + "/v3.0/oa/message/cs",
                        {"recipient": {"user_id": uid}, "message": {"text": chunk}},
                        {"access_token": self.access})
        if res.get("error", 0) != 0:
            if retry and self._refresh():
                return self._send(uid, chunk, False)
            raise BotError(f"Zalo trả lỗi {res.get('error')}: {res.get('message')}")


def verify_zalo_signature(body: bytes, headers, zcfg: dict) -> bool:
    """mac = sha256(app_id + body + timestamp + oa_secret_key). Thiếu cấu hình -> TỪ CHỐI."""
    if not zcfg.get("verify_signature", True):
        return True
    secret = resolve_secret(zcfg.get("oa_secret_key", ""))
    app_id = zcfg.get("app_id", "")
    sig = (headers.get("X-ZEvent-Signature") or "").strip()
    if sig.lower().startswith("mac="):
        sig = sig[4:]
    if not (secret and app_id and sig):
        return False
    try:
        ts = str(json.loads(body)["timestamp"])
    except (ValueError, KeyError, TypeError):
        return False
    expected = hashlib.sha256((app_id + body.decode("utf-8") + ts + secret).encode("utf-8")).hexdigest()
    return hmac.compare_digest(expected, sig.lower())


# --------------------------------------------------------------------------- Gateway HTTP (Zalo + webhook chung)
class Gateway(threading.Thread):
    def __init__(self, core: Core, cfg: dict, state: State):
        super().__init__(daemon=True, name="vuzbot-gateway")
        self.core, self.cfg, self.state = core, cfg, state
        self.zalo = ZaloClient(cfg["zalo"]) if cfg["zalo"]["enabled"] else None
        if self.zalo:
            core.register_channel("zalo", self.zalo.send_text)
        self.seen = deque(maxlen=500)
        gw = self

        class Handler(BaseHTTPRequestHandler):
            server_version = "VuzBot"

            def log_message(self, *a):  # im lặng, không lộ đường dẫn
                pass

            def _reply(self, code, obj):
                body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def do_GET(self):
                clean_path = self.path.split("?")[0]
                if clean_path == "/healthz":
                    return self._reply(200, {"ok": True, "version": VERSION})
                if clean_path == "/metrics":
                    return self._reply(200, {
                        "ok": True,
                        "version": VERSION,
                        "uptime_sec": int(time.time() - gw.core.started),
                        "stats": dict(gw.core.stats),
                        "adapters": gw.state.data.get("adapters", {}),
                        "channels": sorted(gw.core.channels.keys()),
                        "ai_model": gw.cfg["ai"].get("model", "auto"),
                        "tools_enabled": bool(gw.cfg["tools"].get("enabled", False)),
                    })
                self._reply(404, {"ok": False})

            def do_POST(self):
                try:
                    n = int(self.headers.get("Content-Length", "0") or 0)
                except ValueError:
                    n = 0
                if n <= 0 or n > 1_000_000:
                    return self._reply(413, {"ok": False, "error": "bad_size"})
                body = self.rfile.read(n)
                path = self.path.split("?")[0]
                if gw.zalo and path == gw.cfg["zalo"]["path"]:
                    return self._reply(*gw.on_zalo(body, self.headers))
                if gw.cfg["webhook"]["enabled"] and path == gw.cfg["webhook"]["path"]:
                    return self._reply(*gw.on_hook(body, self.headers))
                if gw.cfg["webhook"]["enabled"] and path == gw.cfg["webhook"]["notify_path"]:
                    return self._reply(*gw.on_notify(body, self.headers))
                self._reply(404, {"ok": False})

        host, port = cfg["gateway"]["host"], int(cfg["gateway"]["port"])
        self.httpd = ThreadingHTTPServer((host, port), Handler)
        self.port = self.httpd.server_address[1]

    def run(self):
        self.state.adapter("gateway", ok=True, last_error="", listen=f"{self.httpd.server_address[0]}:{self.port}")
        self.httpd.serve_forever(poll_interval=0.5)

    def stop(self):
        self.httpd.shutdown()
        self.httpd.server_close()

    # Zalo: phản hồi 200 ngay, xử lý nền (Zalo yêu cầu trả lời nhanh)
    def on_zalo(self, body: bytes, headers):
        if not verify_zalo_signature(body, headers, self.cfg["zalo"]):
            audit("zalo", "?", "bad_signature", False)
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
                self.seen.append(mid)
            uid, text = (ev.get("sender") or {}).get("id"), msg.get("text")
            if uid and text:
                threading.Thread(target=self._zalo_work, args=(str(uid), text), daemon=True).start()
        return 200, {"ok": True}

    def _zalo_work(self, uid, text):
        try:
            reply = self.core.handle("zalo", uid, text)
            if reply:
                self.zalo.send_text(uid, reply)
            self.state.adapter("zalo", ok=True, last_error="")
        except Exception as e:
            self.state.adapter("zalo", ok=False, last_error=redact(str(e))[:120])

    # Webhook chung: header X-Signature = hex(HMAC-SHA256(secret, body)); body {"user","text","ts"}
    def _verify_hook(self, body: bytes, headers):
        """Trả về (json_body, None) nếu hợp lệ, ngược lại (None, (mã, phản_hồi))."""
        w = self.cfg["webhook"]
        secret = resolve_secret(w.get("secret", ""))
        if not secret:
            return None, (403, {"ok": False, "error": "chưa cấu hình webhook.secret"})
        sig = (headers.get("X-Signature") or "").strip().lower()
        good = hmac.new(secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(good, sig):
            audit("webhook", "?", "bad_signature", False)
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
                audit("webhook", "?", "stale_or_missing_ts", False)
                return None, (403, {"ok": False, "error": "thiếu hoặc quá hạn 'ts' (unix giây)"})
        return j, None

    def on_hook(self, body: bytes, headers):
        j, err = self._verify_hook(body, headers)
        if err:
            return err
        try:
            user, text = str(j["user"]), str(j["text"])
        except (KeyError, TypeError):
            return 400, {"ok": False, "error": "cần {user, text, ts}"}
        return 200, {"ok": True, "reply": self.core.handle("webhook", user, text)}

    # Đẩy thông báo từ app -> chủ bot: body {"text","ts","platforms"?: ["telegram","zalo"]}
    def on_notify(self, body: bytes, headers):
        j, err = self._verify_hook(body, headers)
        if err:
            return err
        text = str(j.get("text") or "").strip()
        if not text:
            return 400, {"ok": False, "error": "cần {text, ts}"}
        if not self.core.rl.allow("notify:gateway"):
            return 429, {"ok": False, "error": "rate_limited"}
        plats = j.get("platforms")
        plats = [str(p) for p in plats] if isinstance(plats, list) else None
        res = self.core.broadcast(text[:3500], plats)
        return 200, {"ok": bool(res) and all(v["failed"] == 0 for v in res.values()), "result": res}


# --------------------------------------------------------------------------- điều phối
class Runtime:
    def __init__(self, cfg: dict):
        self.cfg = cfg
        self.state = State()
        self.core = Core(cfg, self.state)
        self.stop_evt = threading.Event()
        self.threads = []
        self.gateway = None

    def start(self):
        ensure_home()
        c = self.cfg
        if c["telegram"]["enabled"]:
            self.state.adapter("telegram", ok=False, last_error="đang kết nối")
            t = TelegramAdapter(self.core, c, self.state, self.stop_evt)
            t.start()
            self.threads.append(t)
        if c["zalo"]["enabled"] or c["webhook"]["enabled"]:
            try:
                self.gateway = Gateway(self.core, c, self.state)
                self.gateway.start()
                if c["zalo"]["enabled"]:
                    self.state.adapter("zalo", ok=True, last_error="", path=c["zalo"]["path"])
            except OSError as e:
                self.gateway = None
                self.state.adapter("gateway", ok=False, last_error=f"không mở được cổng: {e}")
                log(f"Gateway lỗi: {e} (đổi gateway.port trong config?)")
        threading.Thread(target=self._heartbeat, daemon=True).start()
        self.state.flush(self.core.stats)

    def _heartbeat(self):
        while not self.stop_evt.wait(10):
            self.state.flush(self.core.stats)

    def stop(self):
        self.stop_evt.set()
        if self.gateway:
            self.gateway.stop()
        self.state.data["adapters"] = {}
        self.state.flush(self.core.stats)


# --------------------------------------------------------------------------- CLI
def pid_alive(pid: int) -> bool:
    try:
        os.kill(pid, 0)
        return True
    except (OSError, ProcessLookupError):
        return False


def read_pid():
    try:
        with open(PID_PATH) as f:
            pid = int(f.read().strip())
        return pid if pid_alive(pid) else None
    except (OSError, ValueError):
        return None


def cmd_init(_a) -> int:
    ensure_home()
    if os.path.exists(CONFIG_PATH):
        print(f"Đã có config: {CONFIG_PATH}")
        return 0
    write_private_json(CONFIG_PATH, DEFAULT_CONFIG)
    print(f"Đã tạo config mẫu: {CONFIG_PATH}\nHãy điền token và owner_ids rồi chạy: vuzbot.py start")
    return 0


def cmd_run(_a) -> int:
    cfg = load_config()
    rt = Runtime(cfg)
    ensure_home()
    with open(PID_PATH, "w") as f:
        f.write(str(os.getpid()))
    done = threading.Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: done.set())
    rt.start()
    log(f"VuzBot v{VERSION} đã chạy. Ctrl+C để dừng.")
    done.wait()
    rt.stop()
    try:
        os.remove(PID_PATH)
    except OSError:
        pass
    return 0


def cmd_start(_a) -> int:
    if read_pid():
        print("Bot đang chạy rồi.")
        return 0
    ensure_home()
    out = open(os.path.join(HOME, "bot.log"), "ab")
    subprocess.Popen([sys.executable, os.path.abspath(__file__), "run"], stdout=out, stderr=out,
                     stdin=subprocess.DEVNULL, start_new_session=True)
    time.sleep(1.0)
    print("Đã khởi động." if read_pid() else "Không khởi động được, xem bot.log.")
    return 0 if read_pid() else 1


def cmd_stop(_a) -> int:
    pid = read_pid()
    if not pid:
        print("Bot không chạy.")
        return 0
    os.kill(pid, signal.SIGTERM)
    for _ in range(30):
        if not pid_alive(pid):
            break
        time.sleep(0.2)
    print("Đã dừng.")
    return 0


def cmd_status(a) -> int:
    pid = read_pid()
    state = {}
    try:
        with open(STATE_PATH, encoding="utf-8") as f:
            state = json.load(f)
    except (OSError, ValueError):
        pass
    out = {"running": bool(pid), "pid": pid, "version": VERSION,
           "adapters": state.get("adapters", {}) if pid else {}, "stats": state.get("stats", {}) if pid else {},
           "started": state.get("started") if pid else None}
    print(json.dumps(out, ensure_ascii=False) if a.json else
          ("🟢 Đang chạy" if pid else "🔴 Đã dừng") + (f" (pid {pid})" if pid else ""))
    return 0


def _reachable(url: str, timeout: float = 3.0) -> bool:
    try:
        urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "VuzBot"}), timeout=timeout)
        return True
    except urllib.error.HTTPError:
        return True  # server có phản hồi (401/404...) = đang chạy
    except Exception:
        return False


def cmd_doctor(a) -> int:
    checks = []

    def add(cid, ok, msg, fix=""):
        checks.append({"id": cid, "ok": bool(ok), "message": msg, "fix": fix})

    try:
        cfg = load_config()
        add("config", True, "Đọc config thành công.")
    except Exception as e:
        add("config", False, f"Config lỗi: {e}", "Chạy 'vuzbot.py init' để tạo lại config mẫu.")
        cfg = deep_merge(DEFAULT_CONFIG, {})
    owners = sum(len(v) for v in cfg["owner_ids"].values())
    add("owners", owners > 0, "Đã có owner_ids." if owners else "Chưa có chủ bot nào (bot sẽ từ chối tất cả).",
        "Gửi /id cho bot rồi thêm ID vào owner_ids.")
    base = cfg["ai"]["base_url"].rstrip("/")
    add("ai", _reachable(base + "/models"), f"AI endpoint {base}",
        "Bật AI Router/9Router hoặc sửa ai.base_url.")
    if cfg["telegram"]["enabled"]:
        tok = resolve_secret(cfg["telegram"]["token"])
        ok = False
        if tok:
            try:
                ok = bool(http_json(f"{cfg['telegram']['api_base'].rstrip('/')}/bot{tok}/getMe", timeout=6).get("ok"))
            except Exception:
                ok = False
        add("telegram", ok, "Token Telegram hợp lệ." if ok else "Token Telegram thiếu hoặc sai/không có mạng.",
            "Lấy token từ @BotFather và điền telegram.token.")
    if cfg["zalo"]["enabled"]:
        z = cfg["zalo"]
        okz = bool(z["app_id"] and resolve_secret(z["oa_secret_key"]) and resolve_secret(z["oa_access_token"]))
        add("zalo", okz, "Đủ app_id/secret/access_token." if okz else "Thiếu app_id, oa_secret_key hoặc oa_access_token.",
            "Lấy từ Zalo Developers (Official Account). Cần URL HTTPS công khai trỏ về gateway.")
    if cfg["webhook"]["enabled"]:
        okw = bool(resolve_secret(cfg["webhook"]["secret"]))
        add("webhook", okw, "Webhook/notify đã có secret." if okw else "webhook.enabled nhưng chưa có secret.",
            "Đặt webhook.secret (chuỗi ngẫu nhiên dài, nên dùng @env:VUZBOT_SECRET).")
    add("tools", True, "Tool " + ("BẬT" if cfg["tools"]["enabled"] else "TẮT (an toàn mặc định)"))
    allok = all(c["ok"] for c in checks)
    print(json.dumps({"ok": allok, "version": VERSION, "checks": checks}, ensure_ascii=False, indent=None if a.json else 2))
    return 0 if allok else 1


def cmd_notify(a) -> int:
    """App/script gọi: vuzbot.py notify "nội dung"  -> bot nhắn cho chủ trên mọi kênh."""
    cfg = load_config()
    w, gw = cfg["webhook"], cfg["gateway"]
    secret = resolve_secret(w.get("secret", ""))
    if not (w["enabled"] and secret):
        print("Cần webhook.enabled=true và webhook.secret trong config.", file=sys.stderr)
        return 2
    body = json.dumps({"text": " ".join(a.text), "ts": int(time.time())}, ensure_ascii=False).encode("utf-8")
    sig = hmac.new(secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
    host = "127.0.0.1" if gw["host"] in ("0.0.0.0", "::") else gw["host"]
    req = urllib.request.Request(f"http://{host}:{int(gw['port'])}{w['notify_path']}", data=body, method="POST",
                                 headers={"Content-Type": "application/json", "X-Signature": sig})
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            print(r.read().decode("utf-8"))
        return 0
    except urllib.error.HTTPError as e:
        print(e.read().decode("utf-8", "replace"), file=sys.stderr)
    except Exception as e:
        print(f"Không gọi được bot (đã chạy chưa?): {redact(str(e))}", file=sys.stderr)
    return 1


def cmd_console(_a) -> int:
    core = Core(load_config())
    print("VuzBot console. Gõ /help. Ctrl+D để thoát.", file=sys.stderr)
    for line in sys.stdin:
        r = core.handle("console", "console", line)
        if r:
            print(r, flush=True)
    return 0


def main(argv=None) -> int:
    p = argparse.ArgumentParser(prog="vuzbot", description="VuzBot - siêu bot cho VuzTool")
    sub = p.add_subparsers(dest="cmd", required=True)
    for name, fn in (("init", cmd_init), ("run", cmd_run), ("start", cmd_start), ("stop", cmd_stop),
                     ("console", cmd_console)):
        sub.add_parser(name).set_defaults(fn=fn)
    for name, fn in (("status", cmd_status), ("doctor", cmd_doctor)):
        sp = sub.add_parser(name)
        sp.add_argument("--json", action="store_true")
        sp.set_defaults(fn=fn)
    sp = sub.add_parser("notify", help="đẩy thông báo tới chủ bot trên mọi kênh")
    sp.add_argument("text", nargs="+")
    sp.set_defaults(fn=cmd_notify)
    sub.add_parser("version").set_defaults(fn=lambda _a: print(VERSION) or 0)
    a = p.parse_args(argv)
    return a.fn(a)


if __name__ == "__main__":
    sys.exit(main())
