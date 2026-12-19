#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
vzbot_server.py - Local API + Telegram Bot cho Vuz Tool (Termux, Android arm64).

Một tiến trình, hai luồng:
  1) Local HTTP API  : chỉ bind 127.0.0.1 (mặc định cổng 8765)
  2) Telegram Bot    : long-polling getUpdates (không cần webhook/HTTPS)

Chỉ dùng thư viện chuẩn Python 3.8+ (không cần pip, không wheel C/Rust).
Cấu hình: file .env cạnh script (chmod 600). KHÔNG hardcode token.

CLI:
  python vzbot_server.py            # chạy server
  python vzbot_server.py setenv KEY VALUE   # ghi 1 khóa vào .env (app dùng qua RUN_COMMAND)
  python vzbot_server.py show-config        # xem cấu hình (đã che bí mật)
  python vzbot_server.py version
"""
from __future__ import annotations

import hmac
import json
import logging
import os
import platform
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from logging.handlers import RotatingFileHandler
from urllib.parse import parse_qs, urlparse

VERSION = "1.0.0"
HOME = os.environ.get("VZBOT_HOME", os.path.expanduser("~/.vuz-workstation/bot"))
ENV_PATH = os.path.join(HOME, ".env")
LOG_PATH = os.path.join(HOME, "bot.log")
PID_PATH = os.path.join(HOME, "bot.pid")
ROUTER_URL = "http://127.0.0.1:20128/v1/models"   # 9Router
RESERVED_PORTS = {20128}
MAX_BODY = 16 * 1024
TG_LIMIT = 4096
START_TS = time.time()
STOP = threading.Event()

DEFAULTS = {"BOT_TOKEN": "", "ALLOWED_CHAT_IDS": "", "LOCAL_PORT": "8765", "LOCAL_API_SECRET": ""}
TOKEN_RE = re.compile(r"^\d{6,12}:[A-Za-z0-9_-]{30,}$")
TOKEN_ANY = re.compile(r"\d{6,12}:[A-Za-z0-9_-]{30,}")
BOT_URL_RE = re.compile(r"bot\d+:[A-Za-z0-9_-]+")


# --------------------------------------------------------------------------- .env
def read_env_file(path):
    out = {}
    try:
        with open(path, "r", encoding="utf-8") as f:
            for raw in f:
                line = raw.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                k, _, v = line.partition("=")
                v = v.strip()
                if len(v) >= 2 and v[0] == v[-1] and v[0] in "\"'":
                    v = v[1:-1]
                out[k.strip()] = v
    except FileNotFoundError:
        pass
    except Exception:
        pass
    return out


def write_env_file(path, updates):
    """Ghi/cập nhật khóa trong .env, giữ comment, chmod 600, ghi nguyên tử."""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    lines, seen = [], set()
    try:
        with open(path, "r", encoding="utf-8") as f:
            existing = f.read().splitlines()
    except FileNotFoundError:
        existing = []
    for raw in existing:
        k = raw.split("=", 1)[0].strip() if "=" in raw and not raw.lstrip().startswith("#") else None
        if k in updates:
            lines.append("%s=%s" % (k, updates[k]))
            seen.add(k)
        else:
            lines.append(raw)
    for k, v in updates.items():
        if k not in seen:
            lines.append("%s=%s" % (k, v))
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(path), prefix=".env.")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
        os.chmod(tmp, 0o600)
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)
    try:
        os.chmod(path, 0o600)
    except Exception:
        pass


class Config:
    def __init__(self):
        self.lock = threading.RLock()
        self.values = dict(DEFAULTS)
        self.reload()

    def reload(self):
        vals = dict(DEFAULTS)
        for k in DEFAULTS:                       # env làm mặc định
            if os.environ.get(k):
                vals[k] = os.environ[k]
        vals.update({k: v for k, v in read_env_file(ENV_PATH).items() if k in DEFAULTS})  # .env thắng
        with self.lock:
            self.values = vals
            for s in (vals["BOT_TOKEN"], vals["LOCAL_API_SECRET"]):
                if s:
                    SEEN_SECRETS.add(s)

    @property
    def token(self):
        with self.lock:
            return self.values["BOT_TOKEN"].strip()

    @property
    def secret(self):
        with self.lock:
            return self.values["LOCAL_API_SECRET"].strip()

    @property
    def port(self):
        try:
            p = int(self.values["LOCAL_PORT"])
            return p if 1024 <= p <= 65535 and p not in RESERVED_PORTS else 8765
        except Exception:
            return 8765

    @property
    def allowed_ids(self):
        ids = set()
        for part in re.split(r"[,\s;]+", self.values["ALLOWED_CHAT_IDS"]):
            if re.fullmatch(r"-?\d{3,20}", part or ""):
                ids.add(int(part))
        return ids


SEEN_SECRETS = set()
CFG = Config()


# --------------------------------------------------------------------------- logging + redact
def redact(text):
    s = str(text)
    for secret in sorted(SEEN_SECRETS, key=len, reverse=True):
        if secret and len(secret) >= 6:
            s = s.replace(secret, "***")
    s = BOT_URL_RE.sub("bot***", s)
    s = TOKEN_ANY.sub("***", s)
    return s


class RedactFilter(logging.Filter):
    def filter(self, record):
        try:
            record.msg = redact(record.getMessage())
            record.args = ()
        except Exception:
            pass
        return True


def setup_logging():
    os.makedirs(HOME, exist_ok=True)
    log = logging.getLogger("vzbot")
    log.setLevel(logging.INFO)
    log.handlers.clear()
    fh = RotatingFileHandler(LOG_PATH, maxBytes=512 * 1024, backupCount=3, encoding="utf-8")
    fmt = logging.Formatter("%(asctime)s %(levelname)s %(message)s")
    fh.setFormatter(fmt)
    fh.addFilter(RedactFilter())
    log.addHandler(fh)
    if sys.stderr.isatty():
        sh = logging.StreamHandler()
        sh.setFormatter(fmt)
        sh.addFilter(RedactFilter())
        log.addHandler(sh)
    try:
        os.chmod(LOG_PATH, 0o600)
    except Exception:
        pass
    return log


LOG = logging.getLogger("vzbot")


# --------------------------------------------------------------------------- system info (an toàn trên Android)
def read_meminfo():
    try:
        d = {}
        with open("/proc/meminfo") as f:
            for line in f:
                k, _, v = line.partition(":")
                parts = v.split()
                if parts:
                    d[k] = int(parts[0])
        total = d.get("MemTotal")
        avail = d.get("MemAvailable", d.get("MemFree"))
        if not total or avail is None:
            return None
        return {"total_mb": total // 1024, "available_mb": avail // 1024,
                "used_percent": round((total - avail) * 100.0 / total, 1)}
    except Exception:
        return None


def read_loadavg():
    try:
        with open("/proc/loadavg") as f:
            p = f.read().split()
        return [float(p[0]), float(p[1]), float(p[2])]
    except Exception:
        return None


def read_disk():
    try:
        u = shutil.disk_usage(HOME if os.path.isdir(HOME) else os.path.expanduser("~"))
        return {"total_gb": round(u.total / 1e9, 2), "free_gb": round(u.free / 1e9, 2),
                "used_percent": round((u.total - u.free) * 100.0 / u.total, 1)}
    except Exception:
        return None


def read_battery():
    if not shutil.which("termux-battery-status"):
        return {"available": False, "reason": "termux-api chưa cài"}
    try:
        r = subprocess.run(["termux-battery-status"], capture_output=True, text=True, timeout=4)
        j = json.loads(r.stdout or "{}")
        if "percentage" in j:
            return {"available": True, "percentage": j.get("percentage"),
                    "status": j.get("status"), "plugged": j.get("plugged")}
        return {"available": False, "reason": "không đọc được (kiểm tra app Termux:API)"}
    except subprocess.TimeoutExpired:
        return {"available": False, "reason": "timeout (kiểm tra app Termux:API)"}
    except Exception:
        return {"available": False, "reason": "lỗi đọc pin"}


def check_router():
    try:
        with urllib.request.urlopen(ROUTER_URL, timeout=2) as r:
            return {"reachable": True, "http": r.status}
    except urllib.error.HTTPError as e:      # 401/403... vẫn là đang chạy
        return {"reachable": True, "http": e.code}
    except Exception:
        return {"reachable": False}


def fmt_uptime(sec):
    sec = int(sec)
    d, r = divmod(sec, 86400)
    h, r = divmod(r, 3600)
    m, s = divmod(r, 60)
    return ("%dd " % d if d else "") + "%02d:%02d:%02d" % (h, m, s)


# --------------------------------------------------------------------------- Telegram
class BotError(Exception):
    pass


class Telegram:
    def __init__(self):
        self.running = False
        self.last_error = None

    def api(self, method, payload, timeout=35):
        token = CFG.token
        if not token:
            raise BotError("chưa có BOT_TOKEN")
        req = urllib.request.Request(
            "https://api.telegram.org/bot%s/%s" % (token, method),
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                data = json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            raise BotError("HTTP %d" % e.code)
        except Exception as e:
            raise BotError(type(e).__name__)      # không đưa URL (có token) vào lỗi
        if not data.get("ok"):
            raise BotError(str(data.get("description", "lỗi Telegram"))[:120])
        return data.get("result")

    def send(self, chat_id, text, timeout=10):
        text = str(text)
        for i in range(0, max(len(text), 1), TG_LIMIT):
            self.api("sendMessage", {"chat_id": chat_id, "text": text[i:i + TG_LIMIT]}, timeout=timeout)

    # ---- lệnh
    def handle(self, update):
        msg = update.get("message") or {}
        chat = (msg.get("chat") or {}).get("id")
        text = (msg.get("text") or "").strip()
        if chat is None or not text.startswith("/"):
            return
        cmd = text.split()[0].split("@")[0].lower()
        allowed = CFG.allowed_ids

        if cmd == "/start":
            if not allowed:
                self.send(chat, "👋 Vuz Tool Bot\nChat ID của bạn: %s\nDán số này vào ô Allowed Chat ID "
                                "trong tab Bot của Vuz Tool rồi bấm Đồng bộ." % chat)
            elif chat in allowed:
                self.send(chat, "👋 Vuz Tool Bot sẵn sàng.\nGõ /help để xem lệnh.")
            else:
                self.send(chat, "⛔ Bạn không nằm trong danh sách được phép.")
            return

        if chat not in allowed:
            LOG.warning("từ chối lệnh %s từ chat_id lạ", cmd)
            self.send(chat, "⛔ Không có quyền.")
            return

        if cmd == "/help":
            self.send(chat, "Lệnh:\n/start - chào\n/help - danh sách lệnh\n/ping - kiểm tra sống\n"
                            "/status - RAM, ổ đĩa, pin, 9Router\n/diag - chẩn đoán Termux + Local API")
        elif cmd == "/ping":
            lag = max(0.0, time.time() - float(msg.get("date", time.time())))
            self.send(chat, "🏓 pong - trễ ~%.1fs - uptime %s" % (lag, fmt_uptime(time.time() - START_TS)))
        elif cmd == "/status":
            self.send(chat, status_text())
        elif cmd == "/diag":
            self.send(chat, diag_text())
        else:
            self.send(chat, "Lệnh không rõ. Gõ /help.")

    def poll_loop(self):
        offset, backoff, last_token = None, 1, None
        while not STOP.is_set():
            token = CFG.token
            if not token:
                self.running = False
                self.last_error = "chưa có BOT_TOKEN"
                STOP.wait(2)
                continue
            if token != last_token:
                offset, last_token = None, token
            try:
                params = {"timeout": 25, "allowed_updates": ["message"]}
                if offset is not None:
                    params["offset"] = offset
                updates = self.api("getUpdates", params, timeout=35) or []
                self.running, self.last_error, backoff = True, None, 1
                for u in updates:
                    offset = u["update_id"] + 1
                    try:
                        self.handle(u)
                    except BotError as e:
                        LOG.warning("gửi trả lời lỗi: %s", e)
                    except Exception as e:
                        LOG.warning("lỗi xử lý lệnh: %s", type(e).__name__)
            except BotError as e:
                self.running, self.last_error = False, str(e)
                LOG.warning("polling lỗi: %s (thử lại sau %ss)", e, backoff)
                wait = 30 if "401" in str(e) or "Unauthorized" in str(e) else min(backoff, 60)
                STOP.wait(wait)
                backoff = min(backoff * 2, 60)
            except Exception as e:
                self.running, self.last_error = False, type(e).__name__
                STOP.wait(min(backoff, 60))
                backoff = min(backoff * 2, 60)
        self.running = False


TG = Telegram()


def status_snapshot():
    return {
        "ok": True, "version": VERSION,
        "uptime_sec": int(time.time() - START_TS),
        "bot_running": TG.running, "bot_error": TG.last_error,
        "port": CFG.port,
        "ram": read_meminfo(), "disk": read_disk(), "battery": read_battery(),
        "loadavg": read_loadavg(), "router_9": check_router(),
    }


def status_text():
    s = status_snapshot()
    ram, disk, bat, r = s["ram"], s["disk"], s["battery"], s["router_9"]
    L = ["📊 Vuz Tool - trạng thái", "⏱ Uptime: " + fmt_uptime(s["uptime_sec"])]
    L.append("🧠 RAM: %s%% dùng (%s/%s MB trống)" % (ram["used_percent"], ram["available_mb"], ram["total_mb"])
             if ram else "🧠 RAM: không đọc được")
    L.append("💾 Ổ đĩa: %s GB trống (%s%% dùng)" % (disk["free_gb"], disk["used_percent"])
             if disk else "💾 Ổ đĩa: không đọc được")
    L.append("🔋 Pin: %s%% (%s)" % (bat["percentage"], bat.get("status")) if bat.get("available")
             else "🔋 Pin: n/a - " + bat.get("reason", ""))
    L.append("🤖 Bot: " + ("đang chạy" if s["bot_running"] else "chưa kết nối Telegram"))
    L.append("🔀 9Router (20128): " + ("đang chạy (HTTP %s)" % r.get("http") if r["reachable"] else "không phản hồi"))
    return "\n".join(L)


def diag_text():
    L = ["🩺 Chẩn đoán",
         "Python %s - %s" % (platform.python_version(), platform.machine()),
         "tmux: " + ("có" if shutil.which("tmux") else "chưa cài"),
         "termux-api: " + ("có" if shutil.which("termux-battery-status") else "chưa cài"),
         "Local API: 127.0.0.1:%s" % CFG.port,
         "BOT_TOKEN: " + ("đã cấu hình" if CFG.token else "CHƯA"),
         "Chat ID cho phép: %d" % len(CFG.allowed_ids),
         "API secret: " + ("đã đặt" if CFG.secret else "CHƯA (endpoint bảo vệ bị khóa)"),
         "Log: %s KB" % (os.path.getsize(LOG_PATH) // 1024 if os.path.exists(LOG_PATH) else 0)]
    return "\n".join(L)


# --------------------------------------------------------------------------- Local HTTP API
SERVER = None


def request_stop():
    STOP.set()
    if SERVER is not None:
        threading.Thread(target=SERVER.shutdown, daemon=True).start()


def tail_log(n):
    try:
        with open(LOG_PATH, "rb") as f:
            f.seek(0, os.SEEK_END)
            size = f.tell()
            f.seek(max(0, size - 256 * 1024))
            data = f.read().decode("utf-8", "replace")
        return [redact(l) for l in data.splitlines()[-n:]]
    except FileNotFoundError:
        return []


class Handler(BaseHTTPRequestHandler):
    server_version = "VzBot/" + VERSION

    def log_message(self, fmt, *args):       # tắt log truy cập mặc định (tránh lộ query)
        return

    def _json(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _host_ok(self):
        host = (self.headers.get("Host") or "").split(":")[0].lower()
        return host in ("127.0.0.1", "localhost", "")

    def _auth(self):
        secret = CFG.secret
        if not secret:
            self._json(503, {"ok": False, "error": "LOCAL_API_SECRET chưa được cấu hình"})
            return False
        got = (self.headers.get("X-Local-Secret") or "").encode("utf-8")
        if not hmac.compare_digest(got, secret.encode("utf-8")):
            time.sleep(0.4)                  # làm chậm dò secret
            LOG.warning("sai X-Local-Secret trên %s", urlparse(self.path).path)
            self._json(401, {"ok": False, "error": "sai hoặc thiếu X-Local-Secret"})
            return False
        return True

    def _body(self):
        try:
            n = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            n = -1
        if n < 0 or n > MAX_BODY:
            self._json(413, {"ok": False, "error": "body quá lớn"})
            return None
        try:
            data = json.loads(self.rfile.read(n).decode("utf-8") or "{}")
            if not isinstance(data, dict):
                raise ValueError
            return data
        except Exception:
            self._json(400, {"ok": False, "error": "JSON không hợp lệ"})
            return None

    def do_GET(self):
        if not self._host_ok():
            return self._json(403, {"ok": False, "error": "host không hợp lệ"})
        u = urlparse(self.path)
        if u.path == "/health":
            return self._json(200, {"ok": True, "bot_running": TG.running,
                                    "uptime_sec": int(time.time() - START_TS),
                                    "port": CFG.port, "version": VERSION})
        if u.path == "/status":
            if self._auth():
                self._json(200, status_snapshot())
            return
        if u.path == "/logs":
            if not self._auth():
                return
            try:
                n = int(parse_qs(u.query).get("lines", ["50"])[0])
            except ValueError:
                n = 50
            n = max(1, min(n, 500))
            return self._json(200, {"ok": True, "lines": tail_log(n)})
        self._json(404, {"ok": False, "error": "không có endpoint này"})

    def do_POST(self):
        if not self._host_ok():
            return self._json(403, {"ok": False, "error": "host không hợp lệ"})
        path = urlparse(self.path).path
        if path not in ("/notify", "/config", "/shutdown"):
            return self._json(404, {"ok": False, "error": "không có endpoint này"})
        if not self._auth():
            return
        if path == "/shutdown":
            self._json(200, {"ok": True, "message": "đang tắt"})
            LOG.info("nhận lệnh /shutdown")
            return request_stop()
        body = self._body()
        if body is None:
            return
        if path == "/notify":
            return self._notify(body)
        return self._config(body)

    def _notify(self, body):
        text = body.get("text")
        if not isinstance(text, str) or not text.strip():
            return self._json(400, {"ok": False, "error": "thiếu 'text'"})
        text = text[:TG_LIMIT]
        allowed = CFG.allowed_ids
        if not allowed:
            return self._json(400, {"ok": False, "error": "ALLOWED_CHAT_IDS đang trống"})
        targets = sorted(allowed)
        if body.get("chat_id") not in (None, ""):
            try:
                cid = int(body["chat_id"])
            except (TypeError, ValueError):
                return self._json(400, {"ok": False, "error": "chat_id không hợp lệ"})
            if cid not in allowed:
                return self._json(403, {"ok": False, "error": "chat_id không nằm trong ALLOWED_CHAT_IDS"})
            targets = [cid]
        if body.get("dry_run") is True:
            return self._json(200, {"ok": True, "dry_run": True, "targets": len(targets), "chars": len(text)})
        if not CFG.token:
            return self._json(400, {"ok": False, "error": "chưa có BOT_TOKEN"})
        sent, failed = 0, []
        for cid in targets:
            try:
                TG.send(cid, text)
                sent += 1
            except BotError as e:
                failed.append(str(e))
        code = 200 if sent else 502
        self._json(code, {"ok": sent > 0, "sent": sent, "failed": len(failed),
                          "error": failed[0] if failed and not sent else None})

    def _config(self, body):
        upd = {}
        for k, v in body.items():
            k = str(k).upper()
            if k not in DEFAULTS:
                continue
            if k == "BOT_TOKEN":
                v = str(v).strip()
                if v and not TOKEN_RE.match(v):
                    return self._json(400, {"ok": False, "error": "BOT_TOKEN sai định dạng"})
            elif k == "ALLOWED_CHAT_IDS":
                items = v if isinstance(v, list) else re.split(r"[,\s;]+", str(v))
                ids = []
                for it in items:
                    it = str(it).strip()
                    if not it:
                        continue
                    if not re.fullmatch(r"-?\d{3,20}", it):
                        return self._json(400, {"ok": False, "error": "ALLOWED_CHAT_IDS phải là số"})
                    ids.append(it)
                v = ",".join(ids)
            elif k == "LOCAL_PORT":
                try:
                    p = int(v)
                except (TypeError, ValueError):
                    return self._json(400, {"ok": False, "error": "LOCAL_PORT không hợp lệ"})
                if not 1024 <= p <= 65535 or p in RESERVED_PORTS:
                    return self._json(400, {"ok": False, "error": "LOCAL_PORT ngoài 1024-65535 hoặc trùng 20128"})
                v = str(p)
            elif k == "LOCAL_API_SECRET":
                v = str(v).strip()
                if len(v) < 16 or re.search(r"[\r\n]", v):
                    return self._json(400, {"ok": False, "error": "LOCAL_API_SECRET tối thiểu 16 ký tự"})
            upd[k] = str(v)
        if not upd:
            return self._json(400, {"ok": False, "error": "không có khóa hợp lệ để cập nhật"})
        for secret_key in ("BOT_TOKEN", "LOCAL_API_SECRET"):
            if upd.get(secret_key):
                SEEN_SECRETS.add(upd[secret_key])
        write_env_file(ENV_PATH, upd)
        CFG.reload()
        LOG.info("cập nhật cấu hình: %s", ",".join(sorted(upd)))
        self._json(200, {"ok": True, "updated": sorted(upd),
                         "restart_required": CFG.port != SERVER.server_address[1]})


# --------------------------------------------------------------------------- main
def cmd_setenv(argv):
    if len(argv) != 2 or argv[0] not in DEFAULTS:
        print("Dùng: vzbot_server.py setenv {%s} GIÁ_TRỊ" % "|".join(DEFAULTS))
        return 2
    k, v = argv
    if re.search(r"[\r\n]", v):
        print("Giá trị không hợp lệ")
        return 2
    write_env_file(ENV_PATH, {k: v})
    print("Đã ghi %s vào %s (chmod 600)" % (k, ENV_PATH))
    return 0


def cmd_show():
    CFG.reload()
    mask = lambda s: ("***" + s[-4:]) if len(s) > 8 else ("(đã đặt)" if s else "(trống)")
    print("BOT_TOKEN        =", mask(CFG.token))
    print("ALLOWED_CHAT_IDS =", sorted(CFG.allowed_ids))
    print("LOCAL_PORT       =", CFG.port)
    print("LOCAL_API_SECRET =", mask(CFG.secret))
    return 0


def main():
    global SERVER, LOG
    args = sys.argv[1:]
    if args[:1] == ["version"]:
        print(VERSION)
        return 0
    if args[:1] == ["setenv"]:
        return cmd_setenv(args[1:])
    if args[:1] == ["show-config"]:
        return cmd_show()
    LOG = setup_logging()
    CFG.reload()
    try:
        SERVER = ThreadingHTTPServer(("127.0.0.1", CFG.port), Handler)   # CHỈ loopback
    except OSError as e:
        LOG.error("không bind được 127.0.0.1:%s (%s) - đã có server đang chạy?", CFG.port, e.strerror)
        print("Không mở được cổng %s: %s" % (CFG.port, e.strerror), file=sys.stderr)
        return 2
    SERVER.daemon_threads = True
    with open(PID_PATH, "w") as f:
        f.write(str(os.getpid()))
    for sig in (signal.SIGTERM, signal.SIGINT):
        signal.signal(sig, lambda *_: request_stop())
    LOG.info("VzBot %s khởi động - 127.0.0.1:%s - token:%s - %d chat được phép",
             VERSION, CFG.port, "có" if CFG.token else "chưa", len(CFG.allowed_ids))
    threading.Thread(target=TG.poll_loop, name="telegram", daemon=True).start()
    try:
        SERVER.serve_forever(poll_interval=0.5)
    finally:
        STOP.set()
        SERVER.server_close()
        try:
            os.unlink(PID_PATH)
        except OSError:
            pass
        LOG.info("đã tắt")
    return 0


if __name__ == "__main__":
    sys.exit(main())
