"""Telegram adapter supporting both long-polling and webhook auto-switch mode."""
from __future__ import annotations

import hmac
import threading
from typing import Any, Dict, Mapping, Optional, Tuple

from ..utils.config import resolve_secret
from ..utils.http import http_json
from ..utils.redact import log, redact
from .base import BotError, ChannelAdapter, split_text


class TelegramAdapter(ChannelAdapter):
    """Telegram Bot API adapter with long-poll default and optional webhook mode."""

    name = "telegram"

    def __init__(self, core: Any, cfg: Dict[str, Any], state: Any, stop_evt: threading.Event) -> None:
        super().__init__(core, cfg["telegram"], state, stop_evt)
        self.token = str(resolve_secret(self.cfg.get("token", ""), core.vault_getter) or "")
        self.base = str(self.cfg.get("api_base") or "https://api.telegram.org").rstrip("/")
        self.poll = int(self.cfg.get("poll_timeout", 30))
        self.mode = str(self.cfg.get("mode") or "poll").lower()  # "poll" | "webhook" | "auto"
        self.webhook_url = str(self.cfg.get("webhook_url") or "")
        self.webhook_secret = str(resolve_secret(self.cfg.get("webhook_secret", ""), core.vault_getter) or "")
        core.register_channel("telegram", self.send)

    def api(self, method: str, payload: Dict[str, Any], timeout: float = 40.0) -> Any:
        res = http_json(f"{self.base}/bot{self.token}/{method}", payload, timeout=timeout)
        if not res.get("ok"):
            raise BotError(str(res.get("description") or "Telegram báo lỗi"))
        return res["result"]

    def send(self, chat_id: Any, text: str) -> None:
        for chunk in split_text(text, 4000):
            self.api("sendMessage", {"chat_id": chat_id, "text": chunk, "disable_web_page_preview": True})

    def handle_update(self, update: Dict[str, Any]) -> Optional[str]:
        """Process one Telegram Update dict (used by both poll and webhook paths)."""
        msg = update.get("message") or update.get("edited_message") or {}
        frm = msg.get("from") or {}
        text = msg.get("text")
        if not text or frm.get("is_bot"):
            return None
        reply = self.core.handle("telegram", frm.get("id"), str(text))
        if reply:
            chat_id = (msg.get("chat") or {}).get("id")
            if chat_id is not None:
                self.send(chat_id, reply)
        return reply

    def verify_webhook_secret(self, headers: Mapping[str, str]) -> bool:
        if not self.webhook_secret:
            return True
        got = str(headers.get("X-Telegram-Bot-Api-Secret-Token") or "")
        return hmac.compare_digest(self.webhook_secret, got)

    def _try_enable_webhook(self) -> bool:
        if not self.webhook_url.startswith("https://"):
            return False
        payload: Dict[str, Any] = {"url": self.webhook_url, "allowed_updates": ["message"]}
        if self.webhook_secret:
            payload["secret_token"] = self.webhook_secret
        try:
            self.api("setWebhook", payload, timeout=15)
            self.state.adapter(self.name, ok=True, mode="webhook", last_error="")
            return True
        except Exception as exc:
            log(f"telegram webhook fallback sang poll: {exc}")
            return False

    def _handle_async(self, update: Dict[str, Any]) -> None:
        try:
            self.handle_update(update)
        except Exception as exc:
            log(f"telegram gửi lỗi: {exc}")

    def run(self) -> None:
        if not self.token:
            self.state.adapter(self.name, ok=False, last_error="thiếu token")
            return
        use_webhook = self.mode == "webhook" or (self.mode == "auto" and self.webhook_url.startswith("https://"))
        if use_webhook and self._try_enable_webhook():
            self.stop_evt.wait()
            return
        try:
            self.api("deleteWebhook", {"drop_pending_updates": False}, timeout=15)
            self.api(
                "setMyCommands",
                {
                    "commands": [
                        {"command": "help", "description": "Danh sách lệnh"},
                        {"command": "status", "description": "Tình trạng bot"},
                        {"command": "tools", "description": "Danh sách tool"},
                        {"command": "channels", "description": "Kênh đang kết nối"},
                        {"command": "usage", "description": "Thống kê token/chi phí"},
                        {"command": "reset", "description": "Xóa ngữ cảnh"},
                        {"command": "id", "description": "Xem ID của bạn"},
                    ]
                },
                timeout=15,
            )
        except Exception as exc:
            log(f"telegram khởi tạo: {exc}")

        offset: Optional[int] = None
        backoff = 1.0
        while not self.stop_evt.is_set():
            try:
                params: Dict[str, Any] = {"timeout": self.poll, "allowed_updates": ["message"]}
                if offset is not None:
                    params["offset"] = offset
                updates = self.api("getUpdates", params, timeout=self.poll + 10)
                backoff = 1.0
                self.state.adapter(self.name, ok=True, mode="poll", last_error="")
                for upd in updates:
                    offset = int(upd["update_id"]) + 1
                    threading.Thread(target=self._handle_async, args=(upd,), daemon=True).start()
            except Exception as exc:
                self.state.adapter(self.name, ok=False, last_error=redact(str(exc))[:120])
                self.stop_evt.wait(backoff)
                backoff = min(backoff * 2.0, 60.0)
