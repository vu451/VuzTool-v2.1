"""VuzBot Core orchestrator combining AI Router, SQLite history, audit chain, and tools."""
from __future__ import annotations

import hmac
import os
import secrets
import shlex
import subprocess
import threading
import time
from typing import Any, Callable, Dict, List, Optional, Tuple

from . import SCHEMA_VERSION, VERSION
from .ai import AICache, AIRouter, AIRouterError, BudgetExceededError, CostTracker
from .automation import CronScheduler, SelfWatchdog, TaskQueue, WorkflowEngine
from .history import HistoryStore
from .monitoring import check_dns, check_http_uptime, check_ssl_expiry
from .plugins import PluginManager
from .rag import OfflineRagStore
from .security import AuditLog, RateLimiter
from .security.injection import scan_untrusted_text
from .utils.config import SecretVaultGetter, get_home, write_private_json
from .utils.redact import log, redact
from .utils_bot import PersonalToolkit, convert_unit, disk_summary
from .webtask import run_webtask_lookup

CommandRunner = Callable[[str, int], str]
ChannelSender = Callable[[str, str], None]

HELP_TEXT = (
    f"🤖 VuzBot v{VERSION} – lệnh:\n"
    "• Nhắn bình thường hoặc /ask <câu hỏi> – hỏi AI (tự chèn RAG offline nếu khớp)\n"
    "• /reset (/clear) – xóa ngữ cảnh   • /model [tên] – xem/đổi model\n"
    "• /status · /stats · /usage · /channels · /watchdog · /ping\n"
    "• /alert <nội dung> – phát sóng thông báo tới mọi kênh\n"
    "• /tools · /run <tên> · /confirm <mã> – chạy tool allowlist\n"
    "• /webtask <url> <mô tả> – vào web điền form & quét prompt-injection\n"
    "• /rag add <id> <tiêu đề>|<nội dung> · /rag search <từ khóa>\n"
    "• /note <nội dung> · /notes · /todo <việc> · /todos · /done <id>\n"
    "• /convert <số> <đơn_vị_nguồn> <đơn_vị_đích> · /disk\n"
    "• /mon http|ssl|dns <target> · /scan <văn_bản> · /plugins [reload|<id> <arg>]\n"
    "• /audit – nhật ký hash-chain   • /id – xem ID của bạn"
)


def human_duration(sec: float) -> str:
    """Format elapsed seconds into a compact human-readable string."""
    total = max(0, int(sec))
    d, r = divmod(total, 86400)
    h, r = divmod(r, 3600)
    m, s = divmod(r, 60)
    if d:
        return f"{d}d {h}h"
    if h:
        return f"{h}h {m}m"
    return f"{m}m {s}s"


def run_command(cmd: str, timeout: int = 30) -> str:
    """Execute a pre-declared allowlisted command without spawning a shell."""
    argv = shlex.split(cmd)
    if not argv:
        return "⚠️ Lệnh rỗng."
    try:
        proc = subprocess.run(argv, capture_output=True, text=True, timeout=timeout)
    except FileNotFoundError:
        return f"❌ Không tìm thấy lệnh '{argv[0]}'. Bot cần chạy trong Termux và đã cài script vuz."
    except subprocess.TimeoutExpired:
        return f"⏱️ Lệnh chạy quá {timeout}s nên đã bị dừng."
    combined = (proc.stdout + ("\n" + proc.stderr if proc.stderr.strip() else "")).strip()
    out = redact(combined)[:1500] if combined else "(không có đầu ra)"
    prefix = "✅" if proc.returncode == 0 else f"⚠️ exit {proc.returncode}"
    return f"{prefix}\n{out}"


class State:
    """Thread-safe runtime state persisted to ``state.json``."""

    def __init__(self, state_path: Optional[str] = None) -> None:
        self.lock = threading.Lock()
        self.state_path = state_path or os.path.join(get_home(), "state.json")
        self.data: Dict[str, Any] = {
            "version": VERSION,
            "schema_version": SCHEMA_VERSION,
            "pid": os.getpid(),
            "started": int(time.time()),
            "adapters": {},
            "stats": {},
        }

    def adapter(self, name: str, **kw: Any) -> None:
        with self.lock:
            self.data["adapters"].setdefault(name, {}).update(kw)

    def flush(self, stats: Optional[Dict[str, Any]] = None) -> None:
        with self.lock:
            self.data["updated"] = int(time.time())
            if stats is not None:
                self.data["stats"] = dict(stats)
            try:
                write_private_json(self.state_path, self.data)
            except OSError:
                pass


class Core:
    """Shared brain handling messages across all registered channels."""

    def __init__(
        self,
        cfg: Dict[str, Any],
        state: Optional[State] = None,
        runner: Optional[CommandRunner] = None,
        ai_router: Optional[AIRouter] = None,
        history: Optional[HistoryStore] = None,
        audit_log: Optional[AuditLog] = None,
        vault_getter: Optional[SecretVaultGetter] = None,
    ) -> None:
        self.cfg = cfg
        self.state = state or State()
        self.vault_getter = vault_getter
        home = get_home()

        self.audit_log = audit_log or AuditLog(os.path.join(home, "audit.jsonl"))
        ai_cfg = cfg["ai"]
        self.history = history or HistoryStore(
            db_path=os.path.join(home, "history.db"),
            max_history=int(ai_cfg.get("max_history", 8)),
            summarize_threshold=int(ai_cfg.get("summarize_threshold", 16)),
        )
        if ai_router is not None:
            self.ai = ai_router
        else:
            cache = AICache(
                db_path=os.path.join(home, "ai_cache.db"),
                ttl_sec=int(ai_cfg.get("cache_ttl_sec", 3600)),
            ) if ai_cfg.get("cache_enabled", True) else None
            cost = CostTracker(
                db_path=os.path.join(home, "ai_cost.db"),
                daily_token_limit=int(ai_cfg.get("daily_token_limit", 200000)),
                daily_cost_limit=float(ai_cfg.get("daily_cost_limit", 1.0)),
                alert_fn=lambda msg: log(f"AI BUDGET ALERT: {msg}"),
            )
            self.ai = AIRouter(ai_cfg, cache=cache, cost_tracker=cost, vault_getter=vault_getter)

        rl_cfg = cfg.get("rate_limit") or {}
        self.rl = RateLimiter(
            per_minute=int(rl_cfg.get("per_minute", 20)),
            per_day=int(rl_cfg.get("per_day", 0)),
        )
        self.pending: Dict[Tuple[str, str], Tuple[str, str, float]] = {}
        self.runner: CommandRunner = runner or run_command
        self.stats: Dict[str, int] = {"handled": 0, "denied": 0, "errors": 0}
        self.started = time.time()
        self.channels: Dict[str, ChannelSender] = {}
        self.rag = OfflineRagStore(os.path.join(home, "rag.db"))
        self.toolkit = PersonalToolkit(os.path.join(home, "toolkit.db"))
        self.tasks = TaskQueue(os.path.join(home, "tasks.db"))
        self.scheduler = CronScheduler()
        self.workflows = WorkflowEngine({"notify": lambda p: self.broadcast(p.get("text", ""))})
        self.watchdog = SelfWatchdog(max_rss_mb=float((cfg.get("watchdog") or {}).get("max_rss_mb", 120.0)))
        self.plugins = PluginManager(plugins_dir=os.path.join(home, "plugins"))
        self.plugins.discover_and_load()

    def register_channel(self, platform: str, send_fn: ChannelSender) -> None:
        """Register an outbound adapter callback ``send_fn(user_id, text)``."""
        self.channels[str(platform)] = send_fn

    def broadcast(self, text: str, platforms: Optional[List[str]] = None) -> Dict[str, Dict[str, int]]:
        """Send an alert to configured owners on each registered channel."""
        result: Dict[str, Dict[str, int]] = {}
        for plat, fn in self.channels.items():
            if platforms and plat not in platforms:
                continue
            ok = fail = 0
            for uid in dict.fromkeys(str(i) for i in self.cfg["owner_ids"].get(plat, [])):
                try:
                    fn(uid, text)
                    ok += 1
                except Exception as exc:
                    fail += 1
                    log(f"broadcast {plat} lỗi: {exc}")
            result[plat] = {"sent": ok, "failed": fail}
        all_ok = bool(result) and all(v["failed"] == 0 for v in result.values())
        self.audit_log.append("system", "-", "broadcast", all_ok)
        return result

    def is_owner(self, platform: str, user: str) -> bool:
        """Check whether ``(platform, user)`` is allowed to issue commands."""
        if platform == "console":
            return True
        owners = self.cfg.get("owner_ids") or {}
        ids = list(owners.get(platform, [])) + list(owners.get("*", []))
        return str(user) in {str(i) for i in ids}

    def handle(self, platform: str, user: Any, text: str) -> str:
        """Route one incoming message from any channel and return the reply text."""
        uid = str(user)
        body = (text or "").strip()
        if not body:
            return ""
        if not self.rl.allow(f"{platform}:{uid}"):
            self.audit_log.append(platform, uid, "rate_limited", False)
            return "⏳ Bạn gửi nhanh quá, chờ một chút nhé."

        cmd, arg = "", body
        if body.startswith("/"):
            head, _, arg = body.partition(" ")
            cmd, arg = head.lower().split("@")[0], arg.strip()

        if cmd == "/id" or (cmd == "/start" and not self.is_owner(platform, uid)):
            return (
                f"🆔 Nền tảng: {platform}\nID của bạn: {uid}\n"
                "Đưa ID này cho chủ bot để được cấp quyền (owner_ids)."
            )
        if not self.is_owner(platform, uid):
            self.stats["denied"] += 1
            self.audit_log.append(platform, uid, "denied", False)
            return "🔒 Bạn chưa được cấp quyền dùng bot này. Gửi /id rồi đưa ID cho chủ bot."

        self.stats["handled"] += 1
        try:
            if cmd:
                return self._command(platform, uid, cmd, arg)
            return self._ask(platform, uid, arg)
        except Exception as exc:
            self.stats["errors"] += 1
            self.audit_log.append(platform, uid, "error", False, str(exc))
            return "⚠️ Có lỗi khi xử lý: " + redact(str(exc))[:200]

    def _command(self, platform: str, user: str, cmd: str, arg: str) -> str:
        if cmd in ("/start", "/help"):
            return HELP_TEXT
        if cmd == "/ping":
            return "pong 🏓"
        if cmd == "/ask":
            return self._ask(platform, user, arg) if arg else "Dùng: /ask <câu hỏi>"
        if cmd in ("/reset", "/clear"):
            self.history.clear(platform, user)
            self.audit_log.append(platform, user, "history_clear", True)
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
                f"📊 VuzBot v{VERSION} (schema v{SCHEMA_VERSION}) · Uptime {human_duration(time.time() - self.started)}\n"
                f"• Handled: {self.stats['handled']} | Denied: {self.stats['denied']} | Errors: {self.stats['errors']}\n"
                f"• Channels: {channels}"
            )
        if cmd == "/usage":
            u = self.ai.cost.get_daily_usage()
            return (
                f"💳 Thống kê AI ngày {u['day']}:\n"
                f"• Requests: {u['requests']}\n"
                f"• Tokens: {u['tokens_total']}/{u['daily_token_limit']} "
                f"(in {u['tokens_in']}, out {u['tokens_out']})\n"
                f"• Chi phí ước tính: ${u['cost_usd']:.4f}/${u['daily_cost_limit']:.4f}"
            )
        if cmd == "/alert":
            if not arg:
                return "Dùng: /alert <nội dung phát sóng tới mọi kênh>"
            res = self.broadcast(arg[:3500])
            self.audit_log.append(platform, user, "alert_broadcast", bool(res))
            if not res:
                return "⚠️ Chưa có kênh hoặc owner_ids nào hoạt động để phát sóng."
            summary = ", ".join(f"{k}:{v['sent']}/{v['failed']}" for k, v in res.items())
            return f"📣 Đã phát sóng ({summary})."
        if cmd == "/model":
            if arg:
                self.ai.set_model(arg)
                self.audit_log.append(platform, user, "model_set", True, arg)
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
        if cmd == "/channels":
            names = sorted(self.channels.keys())
            return "📡 Kênh đã đăng ký: " + (", ".join(names) if names else "(chưa có)")
        if cmd == "/watchdog":
            wd = self.watchdog.check(self.state.data)
            return (
                f"{'✅' if wd['ok'] else '⚠️'} Watchdog · RAM {wd['rss_mb']:.1f}/{wd['max_rss_mb']:.0f} MB · "
                f"Uptime {human_duration(wd['uptime_sec'])}"
                + ("\n• " + "\n• ".join(wd["issues"]) if wd["issues"] else "")
            )
        if cmd == "/disk":
            d = disk_summary()
            return f"💾 Bộ nhớ: đã dùng {d['used_gb']}/{d['total_gb']} GB ({d['used_pct']}%), trống {d['free_gb']} GB"
        if cmd == "/convert":
            parts = arg.split()
            if len(parts) != 3:
                return "Dùng: /convert <giá_trị> <từ> <đến> (vd: /convert 37 c f)"
            try:
                val = convert_unit(float(parts[0]), parts[1], parts[2])
            except ValueError:
                return "⚠️ Giá trị phải là số."
            if val is None:
                return "⚠️ Chưa hỗ trợ cặp đơn vị này (hỗ trợ km/m/cm/mi, kg/g/lb, kb/mb/gb, c/f/k)."
            return f"🔁 {parts[0]} {parts[1]} = {val} {parts[2]}"
        if cmd == "/note":
            if not arg:
                return "Dùng: /note <nội dung ghi chú>"
            nid = self.toolkit.add_note(f"{platform}:{user}", arg)
            return f"📝 Đã lưu ghi chú #{nid}."
        if cmd == "/notes":
            rows = self.toolkit.list_notes(f"{platform}:{user}")
            if not rows:
                return "Chưa có ghi chú nào."
            return "📝 Ghi chú gần đây:\n" + "\n".join(f"• #{r['id']}: {r['text']}" for r in rows)
        if cmd == "/todo":
            if not arg:
                return "Dùng: /todo <việc cần làm>"
            tid = self.toolkit.add_todo(f"{platform}:{user}", arg)
            return f"✅ Đã thêm việc #{tid}: {arg}"
        if cmd == "/todos":
            rows = self.toolkit.list_todos(f"{platform}:{user}")
            if not rows:
                return "🎉 Không còn việc tồn đọng."
            return "📋 Việc cần làm:\n" + "\n".join(f"• #{r['id']}: {r['title']}" for r in rows)
        if cmd == "/done":
            try:
                ok = self.toolkit.done_todo(f"{platform}:{user}", int(arg))
            except ValueError:
                return "Dùng: /done <id>"
            return "✅ Đã đánh dấu hoàn thành." if ok else "❓ Không tìm thấy việc đó."
        if cmd == "/rag":
            return self._handle_rag(arg)
        if cmd == "/mon":
            return self._handle_mon(arg)
        if cmd == "/scan":
            if not arg:
                return "Dùng: /scan <nội dung cần kiểm tra prompt-injection>"
            s = scan_untrusted_text(arg)
            sigs = ", ".join(s.signals) if s.signals else "không có"
            return f"🛡️ Quét Injection: {s.level} (score={s.score}/100)\nTín hiệu: {sigs}"
        if cmd == "/plugins":
            return self._handle_plugins(platform, user, arg)
        if cmd == "/webtask":
            parts = arg.split(None, 1)
            if not parts:
                return "Dùng: /webtask <url> [mô tả công việc, vd: điền sbd 01023456 lấy điểm]"
            url_t = parts[0]
            desc_t = parts[1] if len(parts) > 1 else ""
            res = run_webtask_lookup(url_t, desc_t)
            self.audit_log.append(platform, user, "webtask", not res.startswith(("⛔", "⚠️")), url_t[:80])
            return res
        return "❓ Lệnh không có. Gõ /help để xem danh sách."

    def _handle_rag(self, arg: str) -> str:
        sub, _, rest = arg.partition(" ")
        sub, rest = sub.lower(), rest.strip()
        if sub == "add":
            parts = rest.split(None, 1)
            if len(parts) < 2 or "|" not in parts[1]:
                return "Dùng: /rag add <doc_id> <tiêu đề>|<nội dung>"
            title, content = parts[1].split("|", 1)
            self.rag.upsert(parts[0], title.strip(), content.strip())
            return f"📚 Đã lưu tài liệu RAG '{parts[0]}' (tổng {self.rag.count()} tài liệu)."
        if sub == "search":
            hits = self.rag.search(rest, limit=5)
            if not hits:
                return "Không tìm thấy tài liệu khớp."
            return "📚 Kết quả RAG offline:\n" + "\n".join(
                f"• [{h['doc_id']}] {h['title']}: {h['content'][:140]}" for h in hits
            )
        if sub == "del" and rest:
            return "🗑️ Đã xóa tài liệu." if self.rag.delete(rest) else "❓ Không tìm thấy doc_id."
        return f"📚 RAG offline: {self.rag.count()} tài liệu (FTS5={'ON' if self.rag.fts_enabled else 'LIKE'}). Dùng: /rag add|search|del"

    def _handle_mon(self, arg: str) -> str:
        parts = arg.split()
        if len(parts) != 2:
            return "Dùng: /mon http|ssl|dns <url_hoặc_host>"
        kind, target = parts[0].lower(), parts[1]
        if kind == "http":
            r = check_http_uptime(target)
            return f"{'✅' if r['ok'] else '❌'} HTTP {target}: {r.get('status')} ({r.get('latency_ms')}ms) {r.get('error', '')}".strip()
        if kind == "ssl":
            r = check_ssl_expiry(target)
            return f"{'✅' if r['ok'] else '❌'} SSL {target}: còn {r.get('days_left')} ngày {r.get('error', '')}".strip()
        if kind == "dns":
            r = check_dns(target)
            return f"{'✅' if r['ok'] else '❌'} DNS {target}: {', '.join(r.get('ips', [])) or r.get('error', '')}"
        return "Chỉ hỗ trợ: /mon http|ssl|dns <target>"

    def _handle_plugins(self, platform: str, user: str, arg: str) -> str:
        parts = arg.split(None, 1)
        if not parts:
            items = self.plugins.list_plugins()
            if not items:
                return "🧩 Chưa có plugin nào được nạp trong ~/.vuztool/bot/plugins/"
            return "🧩 Plugins đang chạy:\n" + "\n".join(
                f"• {p['id']} v{p['version']}{' ✓Ed25519' if p['signed'] else ''} [{','.join(p['permissions'])}]"
                for p in items
            )
        if parts[0].lower() == "reload":
            rep = self.plugins.discover_and_load()
            ok_cnt = sum(1 for r in rep if r.get("ok"))
            return f"🔄 Đã nạp lại plugins ({ok_cnt}/{len(rep)} hợp lệ)."
        pid = parts[0]
        parg = parts[1] if len(parts) > 1 else ""
        self.audit_log.append(platform, user, "plugin_run", True, pid)
        return self.plugins.invoke(pid, parg, {"platform": platform, "user": user})

    def _ask(self, platform: str, user: str, text: str) -> str:
        msgs: List[Dict[str, str]] = [
            {"role": "system", "content": str(self.cfg["ai"]["system_prompt"])}
        ]
        rag_ctx = self.rag.build_context(text, limit=3)
        if rag_ctx:
            msgs.append({"role": "system", "content": f"Tài liệu tham khảo offline (RAG):\n{rag_ctx}"})
        summary = self.history.get_summary(platform, user)
        if summary:
            msgs.append({"role": "system", "content": f"Tóm tắt hội thoại trước đó: {summary}"})
        msgs.extend(self.history.get_recent(platform, user))
        msgs.append({"role": "user", "content": text})

        try:
            reply = self.ai.chat(msgs)
        except BudgetExceededError as exc:
            self.stats["errors"] += 1
            self.audit_log.append(platform, user, "ai_budget_exceeded", False)
            return f"⛔ {exc}"
        except AIRouterError as exc:
            self.stats["errors"] += 1
            self.audit_log.append(platform, user, "ai_error", False, str(exc))
            return f"⚠️ {redact(str(exc))[:240]}"
        except TimeoutError:
            self.stats["errors"] += 1
            return "⏱️ AI trả lời quá chậm. Thử lại hoặc đổi model."

        self.history.append(platform, user, "user", text)
        self.history.append(platform, user, "assistant", reply)
        self.history.maybe_summarize(platform, user)
        return reply

    def _status(self) -> str:
        ad = self.state.data.get("adapters", {})
        ok_chain, count, _ = self.audit_log.verify_chain()
        lines = [
            f"VuzBot v{VERSION} (schema v{SCHEMA_VERSION}) · chạy {human_duration(time.time() - self.started)}",
            f"Đã xử lý {self.stats['handled']} · từ chối {self.stats['denied']} · lỗi {self.stats['errors']}",
        ]
        for name, info in ad.items():
            mark = "✅" if info.get("ok") else "⚠️"
            err = f" ({info['last_error']})" if info.get("last_error") else ""
            lines.append(f"{mark} {name}{err}")
        providers = ", ".join(p.name for p in self.ai.providers())
        lines.append(f"AI: {self.cfg['ai']['model']} ({providers})")
        lines.append("Audit: " + (f"OK ({count} bản ghi)" if ok_chain else "CẢNH BÁO chuỗi băm lỗi"))
        lines.append("Tool: " + ("BẬT" if self.cfg["tools"]["enabled"] else "TẮT"))
        return "\n".join(lines)

    def _tools_list(self) -> str:
        t = self.cfg["tools"]
        head = "🛠️ Tool đang " + (
            "BẬT" if t["enabled"] else "TẮT (đặt tools.enabled=true trong config để dùng)"
        )
        rows = [
            f"• {n}{' 🔐' if c.get('confirm') else ''} – {c.get('desc', '')}"
            for n, c in t["commands"].items()
            if isinstance(c, dict)
        ]
        return head + "\n" + "\n".join(rows) + "\n\nDùng: /run <tên>   (🔐 = cần /confirm)"

    def _run_tool(self, platform: str, user: str, name: str) -> str:
        t = self.cfg["tools"]
        if not t["enabled"]:
            return "🔒 Tool đang tắt. Bật bằng tools.enabled=true trong config rồi khởi động lại bot."
        spec = t["commands"].get(name)
        if not isinstance(spec, dict):
            return "❓ Không có tool đó. Gõ /tools để xem danh sách."
        if spec.get("confirm"):
            code = str(secrets.randbelow(9000) + 1000)
            self.pending[(platform, user)] = (name, code, time.time() + 60)
            self.audit_log.append(platform, user, "tool_request", True, name)
            return f"🔐 Sắp chạy '{name}'. Gõ /confirm {code} trong 60 giây để xác nhận."
        return self._exec(platform, user, name, spec)

    def _confirm(self, platform: str, user: str, code: str) -> str:
        pending = self.pending.pop((platform, user), None)
        if not pending or time.time() > pending[2]:
            return "⌛ Không có yêu cầu nào đang chờ (hoặc đã hết hạn)."
        if not hmac.compare_digest(pending[1], code.strip()):
            self.audit_log.append(platform, user, "tool_confirm_bad_code", False, pending[0])
            return "❌ Sai mã xác nhận. Yêu cầu đã bị hủy."
        return self._exec(platform, user, pending[0], self.cfg["tools"]["commands"][pending[0]])

    def _exec(self, platform: str, user: str, name: str, spec: Dict[str, Any]) -> str:
        out = self.runner(spec["cmd"], int(self.cfg["tools"].get("timeout", 30)))
        self.audit_log.append(platform, user, "tool_run", out.startswith("✅"), name)
        return f"🛠️ {name}\n{out}"

    def _audit_tail(self) -> str:
        rows = self.audit_log.tail(10)
        if not rows:
            return "Chưa có nhật ký."
        ok_chain, total, err = self.audit_log.verify_chain()
        out = [
            f"{time.strftime('%d/%m %H:%M', time.localtime(r['ts']))} {r['platform']} {r['action']} {'✓' if r['ok'] else '✗'}"
            for r in rows
            if "ts" in r and "platform" in r and "action" in r
        ]
        head = f"📜 10 hành động gần nhất (hash-chain: {'OK' if ok_chain else 'LỖI - ' + str(err)}, tổng {total}):\n"
        return head + ("\n".join(out) or "(trống)")
