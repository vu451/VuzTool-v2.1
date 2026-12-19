"""Discord channel adapter (REST API v10 send + optional interaction webhook)."""
from __future__ import annotations

import json
import threading
from typing import Any, Callable, Dict, Mapping, Optional, Tuple

from ..utils.config import resolve_secret
from ..utils.http import http_json
from ..utils.redact import log, redact
from .base import split_text


def verify_discord_signature(
    body: bytes,
    headers: Mapping[str, str],
    public_key_hex: str,
) -> bool:
    """Verify Discord Ed25519 webhook signature using pure-Python verifier if available."""
    sig_hex = str(headers.get("X-Signature-Ed25519") or "").strip()
    ts = str(headers.get("X-Signature-Timestamp") or "").strip()
    if not (sig_hex and ts and public_key_hex):
        return False
    try:
        from vuz_termux.ed25519_verify import verify_signature  # type: ignore

        msg = ts.encode("utf-8") + body
        return bool(verify_signature(public_key_hex, msg, sig_hex))
    except Exception:
        return False


class DiscordAdapter:
    """Lightweight stdlib Discord REST v10 adapter registered via ``core.register_channel``."""

    name = "discord"

    def __init__(
        self,
        core: Any,
        cfg: Dict[str, Any],
        state: Any,
        http_caller: Optional[Callable[..., Any]] = None,
    ) -> None:
        self.core = core
        self.cfg = cfg.get("discord") or {}
        self.state = state
        self.token = str(resolve_secret(self.cfg.get("token", ""), core.vault_getter) or "")
        self.api_base = str(self.cfg.get("api_base") or "https://discord.com/api/v10").rstrip("/")
        self.public_key = str(self.cfg.get("public_key") or "")
        self.allowed_channels = {str(c) for c in (self.cfg.get("allowed_channels") or [])}
        self._http = http_caller or http_json
        core.register_channel("discord", self.send)
        self.state.adapter(self.name, ok=bool(self.token), last_error="" if self.token else "thiếu token")

    def send(self, channel_id: str, text: str) -> None:
        if not self.token:
            raise RuntimeError("Thiếu Discord bot token")
        for chunk in split_text(text, 1950):
            self._http(
                f"{self.api_base}/channels/{channel_id}/messages",
                {"content": chunk},
                {"Authorization": f"Bot {self.token}"},
                timeout=15.0,
            )

    def handle_interaction(self, body: bytes, headers: Mapping[str, str]) -> Tuple[int, Dict[str, Any]]:
        """Handle Discord HTTP Interaction webhook (PING=1, APPLICATION_COMMAND=2)."""
        if self.public_key and not verify_discord_signature(body, headers, self.public_key):
            return 401, {"error": "invalid_request_signature"}
        try:
            payload = json.loads(body)
        except ValueError:
            return 400, {"error": "invalid_json"}

        itype = payload.get("type")
        if itype == 1:
            return 200, {"type": 1}

        channel_id = str(payload.get("channel_id") or "")
        if self.allowed_channels and channel_id and channel_id not in self.allowed_channels:
            return 403, {"type": 4, "data": {"content": "🔒 Kênh Discord này chưa được cấp phép."}}

        member = payload.get("member") or {}
        user = (member.get("user") or payload.get("user") or {})
        uid = str(user.get("id") or "")
        data = payload.get("data") or {}
        options = data.get("options") or []
        text = str(options[0].get("value") if options else data.get("name") or "").strip()
        if not text:
            return 200, {"type": 4, "data": {"content": "Dùng lệnh kèm nội dung."}}

        try:
            reply = self.core.handle("discord", uid, text)
            return 200, {"type": 4, "data": {"content": reply[:1950]}}
        except Exception as exc:
            log(f"discord lỗi: {redact(str(exc))}")
            return 200, {"type": 4, "data": {"content": "⚠️ Lỗi xử lý Discord."}}
