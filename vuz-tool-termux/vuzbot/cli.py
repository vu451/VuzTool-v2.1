"""Runtime coordinator and CLI entry point for VuzBot v2."""
from __future__ import annotations

import argparse
import getpass
import hashlib
import hmac
import json
import os
import signal
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from typing import Any, Dict, List, Optional

from . import SCHEMA_VERSION, VERSION
from .automation import acquire_wake_lock, release_wake_lock
from .channels import DiscordAdapter, EmailAdapter, MatrixAdapter, SmsAdapter, TelegramAdapter
from .core import Core, State
from .gateway import Gateway
from .security import AuditLog, SecretVault, VaultError
from .security.injection import scan_untrusted_text
from .tui import run_tui
from .utils.config import (
    DEFAULT_CONFIG,
    deep_merge,
    ensure_home,
    get_home,
    load_config,
    resolve_secret,
    write_private_json,
)
from .utils.http import http_json, reachable
from .utils.redact import log, redact


class Runtime:
    """Lifecycle manager wiring Core, TelegramAdapter, Gateway, and heartbeat."""

    def __init__(self, cfg: Dict[str, Any], vault_getter=None) -> None:
        self.cfg = cfg
        self.state = State()
        self.core = Core(cfg, self.state, vault_getter=vault_getter)
        self.stop_evt = threading.Event()
        self.threads: List[threading.Thread] = []
        self.gateway: Optional[Gateway] = None

    def start(self) -> None:
        ensure_home()
        c = self.cfg
        if (c.get("watchdog") or {}).get("wake_lock"):
            acquire_wake_lock()
        if c["telegram"]["enabled"]:
            self.state.adapter("telegram", ok=False, last_error="đang kết nối")
            t = TelegramAdapter(self.core, c, self.state, self.stop_evt)
            t.start()
            self.threads.append(t)
        if (c.get("discord") or {}).get("enabled"):
            DiscordAdapter(self.core, c, self.state)
        if (c.get("matrix") or {}).get("enabled"):
            m = MatrixAdapter(self.core, c, self.state, self.stop_evt)
            m.start()
            self.threads.append(m)
        if (c.get("email") or {}).get("enabled"):
            em = EmailAdapter(self.core, c, self.state, self.stop_evt)
            em.start()
            self.threads.append(em)
        if (c.get("sms") or {}).get("enabled"):
            sm = SmsAdapter(self.core, c, self.state, self.stop_evt)
            sm.start()
            self.threads.append(sm)
        if c["zalo"]["enabled"] or c["webhook"]["enabled"] or (c.get("webchat") or {}).get("enabled"):
            try:
                self.gateway = Gateway(self.core, c, self.state)
                self.gateway.start()
                if c["zalo"]["enabled"]:
                    self.state.adapter("zalo", ok=True, last_error="", path=c["zalo"]["path"])
                if (c.get("webchat") or {}).get("enabled"):
                    self.state.adapter("webchat", ok=True, last_error="", path=c["webchat"].get("path", "/chat"))
            except OSError as exc:
                self.gateway = None
                self.state.adapter("gateway", ok=False, last_error=f"không mở được cổng: {exc}")
                log(f"Gateway lỗi: {exc} (đổi gateway.port trong config?)")
        self.core.scheduler.start()
        threading.Thread(target=self._heartbeat, daemon=True, name="vuzbot-heartbeat").start()
        self.state.flush(self.core.stats)

    def _heartbeat(self) -> None:
        while not self.stop_evt.wait(10.0):
            self.state.flush(self.core.stats)

    def stop(self) -> None:
        self.stop_evt.set()
        self.core.scheduler.stop()
        if self.gateway is not None:
            self.gateway.stop()
        if (self.cfg.get("watchdog") or {}).get("wake_lock"):
            release_wake_lock()
        self.state.data["adapters"] = {}
        self.state.flush(self.core.stats)


def _pid_path() -> str:
    return os.path.join(get_home(), "bot.pid")


def _state_path() -> str:
    return os.path.join(get_home(), "state.json")


def _config_path() -> str:
    return os.path.join(get_home(), "config.json")


def pid_alive(pid: int) -> bool:
    try:
        os.kill(pid, 0)
        return True
    except (OSError, ProcessLookupError):
        return False


def read_pid() -> Optional[int]:
    try:
        with open(_pid_path(), encoding="utf-8") as fh:
            pid = int(fh.read().strip())
        return pid if pid_alive(pid) else None
    except (OSError, ValueError):
        return None


def _vault_passphrase(required: bool = True) -> str:
    pw = os.environ.get("VUZBOT_VAULT_PASSPHRASE", "")
    if pw:
        return pw
    if sys.stdin.isatty() and required:
        return getpass.getpass("Mật khẩu chính của két (vault passphrase): ")
    return ""


def cmd_init(_a: argparse.Namespace) -> int:
    ensure_home()
    cfg_path = _config_path()
    if os.path.exists(cfg_path):
        print(f"Đã có config: {cfg_path}")
        return 0
    write_private_json(cfg_path, DEFAULT_CONFIG)
    print(
        f"Đã tạo config mẫu (schema v{SCHEMA_VERSION}): {cfg_path}\n"
        "Hãy điền owner_ids, lưu token vào két ('vuzbot vault set ...') hoặc @env:, rồi chạy: vuzbot start"
    )
    return 0


def cmd_run(_a: argparse.Namespace) -> int:
    cfg = load_config()
    rt = Runtime(cfg)
    ensure_home()
    pid_path = _pid_path()
    with open(pid_path, "w", encoding="utf-8") as fh:
        fh.write(str(os.getpid()))
    done = threading.Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: done.set())
    rt.start()
    log(f"VuzBot v{VERSION} (schema v{SCHEMA_VERSION}) đã chạy. Ctrl+C để dừng.")
    done.wait()
    rt.stop()
    try:
        os.remove(pid_path)
    except OSError:
        pass
    return 0


def cmd_start(_a: argparse.Namespace) -> int:
    if read_pid():
        print("Bot đang chạy rồi.")
        return 0
    ensure_home()
    log_path = os.path.join(get_home(), "bot.log")
    entry = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "vuzbot.py"))
    with open(log_path, "ab") as out:
        subprocess.Popen(
            [sys.executable, entry, "run"],
            stdout=out,
            stderr=out,
            stdin=subprocess.DEVNULL,
            start_new_session=True,
        )
    time.sleep(1.0)
    alive = read_pid()
    print("Đã khởi động." if alive else "Không khởi động được, xem bot.log.")
    return 0 if alive else 1


def cmd_stop(_a: argparse.Namespace) -> int:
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


def cmd_status(a: argparse.Namespace) -> int:
    pid = read_pid()
    state: Dict[str, Any] = {}
    try:
        with open(_state_path(), encoding="utf-8") as fh:
            state = json.load(fh)
    except (OSError, ValueError):
        pass
    out = {
        "running": bool(pid),
        "pid": pid,
        "version": VERSION,
        "schema_version": SCHEMA_VERSION,
        "adapters": state.get("adapters", {}) if pid else {},
        "stats": state.get("stats", {}) if pid else {},
        "started": state.get("started") if pid else None,
    }
    if a.json:
        print(json.dumps(out, ensure_ascii=False))
    else:
        print(("🟢 Đang chạy" if pid else "🔴 Đã dừng") + (f" (pid {pid})" if pid else ""))
    return 0


def cmd_doctor(a: argparse.Namespace) -> int:
    checks: List[Dict[str, Any]] = []

    def add(cid: str, ok: bool, msg: str, fix: str = "") -> None:
        checks.append({"id": cid, "ok": bool(ok), "message": msg, "fix": fix})

    try:
        cfg = load_config()
        add("config", True, f"Đọc config thành công (schema v{cfg.get('schema_version', 1)}).")
    except Exception as exc:
        add("config", False, f"Config lỗi: {exc}", "Chạy 'vuzbot init' để tạo lại config mẫu.")
        cfg = deep_merge(DEFAULT_CONFIG, {})

    owners = sum(len(v) for v in cfg["owner_ids"].values())
    add(
        "owners",
        owners > 0,
        "Đã có owner_ids." if owners else "Chưa có chủ bot nào (bot sẽ từ chối tất cả).",
        "Gửi /id cho bot rồi thêm ID vào owner_ids.",
    )
    base = str(cfg["ai"]["base_url"]).rstrip("/")
    add(
        "ai",
        reachable(base + "/models"),
        f"AI endpoint {base}",
        "Bật AI Router/9Router hoặc sửa ai.base_url / ai.providers.",
    )
    if cfg["telegram"]["enabled"]:
        tok = resolve_secret(cfg["telegram"]["token"])
        ok = False
        if tok:
            try:
                ok = bool(http_json(f"{cfg['telegram']['api_base'].rstrip('/')}/bot{tok}/getMe", timeout=6).get("ok"))
            except Exception:
                ok = False
        add(
            "telegram",
            ok,
            "Token Telegram hợp lệ." if ok else "Token Telegram thiếu hoặc sai/không có mạng.",
            "Lấy token từ @BotFather và lưu bằng 'vuzbot vault set telegram_token'.",
        )
    if cfg["zalo"]["enabled"]:
        z = cfg["zalo"]
        okz = bool(z["app_id"] and resolve_secret(z["oa_secret_key"]) and resolve_secret(z["oa_access_token"]))
        add(
            "zalo",
            okz,
            "Đủ app_id/secret/access_token." if okz else "Thiếu app_id, oa_secret_key hoặc oa_access_token.",
            "Lấy từ Zalo Developers (OA). Cần URL HTTPS công khai trỏ về gateway.",
        )
    if cfg["webhook"]["enabled"]:
        okw = bool(resolve_secret(cfg["webhook"]["secret"]))
        add(
            "webhook",
            okw,
            "Webhook/notify đã có secret." if okw else "webhook.enabled nhưng chưa có secret.",
            "Đặt webhook.secret (@env:VUZBOT_SECRET hoặc @vault:webhook_secret).",
        )
    audit_ok, audit_count, audit_err = AuditLog(os.path.join(get_home(), "audit.jsonl")).verify_chain()
    add(
        "audit_chain",
        audit_ok,
        f"Chuỗi băm audit hợp lệ ({audit_count} bản ghi)." if audit_ok else f"Audit lỗi: {audit_err}",
        "Kiểm tra xem audit.jsonl có bị sửa ngoài luồng không.",
    )
    gw_host = str(cfg["gateway"].get("host", "127.0.0.1"))
    add(
        "gateway_bind",
        gw_host in ("127.0.0.1", "localhost", "::1"),
        f"Gateway bind an toàn ({gw_host})." if gw_host in ("127.0.0.1", "localhost", "::1") else f"CẢNH BÁO gateway bind {gw_host}.",
        "Đặt gateway.host='127.0.0.1' và dùng tunnel HTTPS nếu cần truy cập từ ngoài.",
    )
    add("tools", True, "Tool " + ("BẬT" if cfg["tools"]["enabled"] else "TẮT (an toàn mặc định)"))

    all_ok = all(c["ok"] for c in checks)
    print(
        json.dumps(
            {"ok": all_ok, "version": VERSION, "schema_version": SCHEMA_VERSION, "checks": checks},
            ensure_ascii=False,
            indent=None if a.json else 2,
        )
    )
    return 0 if all_ok else 1


def cmd_notify(a: argparse.Namespace) -> int:
    cfg = load_config()
    w, gw = cfg["webhook"], cfg["gateway"]
    secret = str(resolve_secret(w.get("secret", "")) or "")
    if not (w["enabled"] and secret):
        print("Cần webhook.enabled=true và webhook.secret trong config.", file=sys.stderr)
        return 2
    body = json.dumps({"text": " ".join(a.text), "ts": int(time.time())}, ensure_ascii=False).encode("utf-8")
    sig = hmac.new(secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
    host = "127.0.0.1" if gw["host"] in ("0.0.0.0", "::") else gw["host"]
    req = urllib.request.Request(
        f"http://{host}:{int(gw['port'])}{w['notify_path']}",
        data=body,
        method="POST",
        headers={"Content-Type": "application/json", "X-Signature": sig},
    )
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            print(resp.read().decode("utf-8"))
        return 0
    except urllib.error.HTTPError as exc:
        print(exc.read().decode("utf-8", "replace"), file=sys.stderr)
    except Exception as exc:
        print(f"Không gọi được bot (đã chạy chưa?): {redact(str(exc))}", file=sys.stderr)
    return 1


def cmd_console(_a: argparse.Namespace) -> int:
    core = Core(load_config())
    print("VuzBot console. Gõ /help. Ctrl+D để thoát.", file=sys.stderr)
    for line in sys.stdin:
        reply = core.handle("console", "console", line)
        if reply:
            print(reply, flush=True)
    return 0


def cmd_vault(a: argparse.Namespace) -> int:
    vault = SecretVault(path=os.path.join(get_home(), "vault.enc"))
    try:
        if a.vault_cmd == "list":
            rows = vault.list()
            if a.json:
                print(json.dumps({"ok": True, "entries": rows}, ensure_ascii=False))
            elif not rows:
                print("Két bí mật đang trống.")
            else:
                for row in rows:
                    print(f"• {row['name']} ({row['alg']})")
            return 0

        pw = _vault_passphrase(required=True)
        if a.vault_cmd == "set":
            val = a.value
            if val is None:
                val = getpass.getpass(f"Giá trị cho '{a.name}': ") if sys.stdin.isatty() else sys.stdin.read().strip()
            meta = vault.set(a.name, val, passphrase=pw)
            if a.json:
                print(json.dumps({"ok": True, **meta}, ensure_ascii=False))
            else:
                print(f"✅ Đã lưu '@vault:{meta['name']}' ({meta['alg']}).")
            return 0

        if a.vault_cmd == "get":
            found = vault.get(a.name, passphrase=pw)
            if found is None:
                print(f"Không tìm thấy '{a.name}' trong két.", file=sys.stderr)
                return 1
            print(found)
            return 0

        if a.vault_cmd == "delete":
            removed = vault.delete(a.name, passphrase=pw)
            if not removed:
                print(f"Không tìm thấy '{a.name}' trong két.", file=sys.stderr)
                return 1
            print(f"🗑️ Đã xóa '{a.name}' khỏi két.")
            return 0
    except VaultError as exc:
        print(f"Lỗi két bí mật: {exc}", file=sys.stderr)
        return 2
    return 1


def cmd_audit(a: argparse.Namespace) -> int:
    log_obj = AuditLog(os.path.join(get_home(), "audit.jsonl"))
    ok, count, err = log_obj.verify_chain()
    payload = {"ok": ok, "count": count, "error": err}
    if a.json:
        print(json.dumps(payload, ensure_ascii=False))
    else:
        print(f"✅ Hash-chain hợp lệ ({count} bản ghi)." if ok else f"❌ Hash-chain lỗi: {err}")
    return 0 if ok else 1


def main(argv: Optional[List[str]] = None) -> int:
    p = argparse.ArgumentParser(prog="vuzbot", description="VuzBot v2 - siêu bot đa nền tảng cho VuzTool")
    sub = p.add_subparsers(dest="cmd", required=True)
    for name, fn in (
        ("init", cmd_init),
        ("run", cmd_run),
        ("start", cmd_start),
        ("stop", cmd_stop),
        ("console", cmd_console),
    ):
        sub.add_parser(name).set_defaults(fn=fn)

    for name, fn in (("status", cmd_status), ("doctor", cmd_doctor)):
        sp = sub.add_parser(name)
        sp.add_argument("--json", action="store_true")
        sp.set_defaults(fn=fn)

    sp_notify = sub.add_parser("notify", help="đẩy thông báo tới chủ bot trên mọi kênh")
    sp_notify.add_argument("text", nargs="+")
    sp_notify.set_defaults(fn=cmd_notify)

    sp_ver = sub.add_parser("version")
    sp_ver.set_defaults(fn=lambda _a: (print(VERSION) or 0))

    sp_audit = sub.add_parser("audit", help="kiểm tra chuỗi băm nhật ký audit")
    asub = sp_audit.add_subparsers(dest="audit_cmd", required=True)
    sp_av = asub.add_parser("verify")
    sp_av.add_argument("--json", action="store_true")
    sp_av.set_defaults(fn=cmd_audit)

    sp_vault = sub.add_parser("vault", help="quản lý két bí mật mã hóa (vault.enc)")
    vsub = sp_vault.add_subparsers(dest="vault_cmd", required=True)
    sp_vs = vsub.add_parser("set")
    sp_vs.add_argument("name")
    sp_vs.add_argument("value", nargs="?")
    sp_vs.add_argument("--json", action="store_true")
    sp_vs.set_defaults(fn=cmd_vault)

    sp_vg = vsub.add_parser("get")
    sp_vg.add_argument("name")
    sp_vg.set_defaults(fn=cmd_vault)

    sp_vl = vsub.add_parser("list")
    sp_vl.add_argument("--json", action="store_true")
    sp_vl.set_defaults(fn=cmd_vault)

    sp_vd = vsub.add_parser("delete")
    sp_vd.add_argument("name")
    sp_vd.set_defaults(fn=cmd_vault)

    sp_tui = sub.add_parser("tui", help="mở Cyber dashboard TUI (curses hoặc ANSI)")
    sp_tui.set_defaults(fn=lambda _a: run_tui(Core(load_config()), {"adapters": {}}))

    sp_scan = sub.add_parser("scan", help="quét văn bản phát hiện prompt-injection")
    sp_scan.add_argument("text", nargs="+")
    sp_scan.add_argument("--json", action="store_true")

    def _cmd_scan(a: argparse.Namespace) -> int:
        res = scan_untrusted_text(" ".join(a.text))
        payload = {"score": res.score, "level": res.level, "signals": res.signals, "safe_for_ai": res.safe_for_ai}
        if a.json:
            print(json.dumps(payload, ensure_ascii=False))
        else:
            print(f"🛡️ {res.level} ({res.score}/100) · signals={res.signals or ['none']}")
        return 0 if res.safe_for_ai else 1

    sp_scan.set_defaults(fn=_cmd_scan)

    args = p.parse_args(argv)
    return int(args.fn(args))
