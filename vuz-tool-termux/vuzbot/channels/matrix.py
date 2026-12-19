"""Matrix Client-Server API adapter using pure-stdlib HTTP long-polling (/sync)."""
from __future__ import annotations

import threading
import time
import urllib.parse
from typing import Any, Callable, Dict, Optional

from ..utils.config import resolve_secret
from ..utils.http import http_json
from ..utils.redact import log, redact
from .base import ChannelAdapter, split_text


class MatrixAdapter(ChannelAdapter):
    """Minimal pure-stdlib Matrix Client-Server adapter."""

    name = "matrix"

    def __init__(
        self,
        core: Any,
        cfg: Dict[str, Any],
        state: Any,
        stop_evt: threading.Event,
        http_caller: Optional[Callable[..., Any]] = None,
    ) -> None:
        super().__init__(core, cfg.get("matrix") or {}, state, stop_evt)
        self.homeserver = str(self.cfg.get("homeserver") or "").rstrip("/")
        self.access_token = str(resolve_secret(self.cfg.get("access_token", ""), core.vault_getter) or "")
        self.user_id = str(self.cfg.get("user_id") or "")
        self._http = http_caller or http_json
        self._txn = 0
        core.register_channel("matrix", self.send)

    def _headers(self) -> Dict[str, str]:
        return {"Authorization": f"Bearer {self.access_token}"}

    def send(self, room_id: str, text: str) -> None:
        if not (self.homeserver and self.access_token):
            raise RuntimeError("Thiếu cấu hình Matrix homeserver/access_token")
        enc_room = urllib.parse.quote(str(room_id), safe="")
        for chunk in split_text(text, 4000):
            self._txn += 1
            txn_id = f"vuz_{int(time.time() * 1000)}_{self._txn}"
            url = f"{self.homeserver}/_matrix/client/v3/rooms/{enc_room}/send/m.room.message/{txn_id}"
            self._http(url, {"msgtype": "m.text", "body": chunk}, self._headers(), timeout=20.0, method="PUT")

    def process_sync(self, sync_json: Dict[str, Any]) -> int:
        """Process one Matrix ``/sync`` payload and return handled message count."""
        handled = 0
        rooms = ((sync_json.get("rooms") or {}).get("join")) or {}
        for room_id, room_data in rooms.items():
            events = ((room_data.get("timeline") or {}).get("events")) or []
            for ev in events:
                if ev.get("type") != "m.room.message":
                    continue
                sender = str(ev.get("sender") or "")
                if self.user_id and sender == self.user_id:
                    continue
                content = ev.get("content") or {}
                if content.get("msgtype") != "m.text":
                    continue
                body = str(content.get("body") or "").strip()
                if not body:
                    continue
                reply = self.core.handle("matrix", sender, body)
                if reply:
                    self.send(str(room_id), reply)
                    handled += 1
        return handled

    def run(self) -> None:
        if not (self.homeserver and self.access_token):
            self.state.adapter(self.name, ok=False, last_error="thiếu homeserver/token")
            return
        since: Optional[str] = None
        backoff = 2.0
        while not self.stop_evt.is_set():
            try:
                qs = "timeout=25000"
                if since:
                    qs += f"&since={urllib.parse.quote(since, safe='')}"
                data = self._http(f"{self.homeserver}/_matrix/client/v3/sync?{qs}", None, self._headers(), timeout=35.0)
                since = data.get("next_batch") or since
                self.state.adapter(self.name, ok=True, last_error="")
                self.process_sync(data)
                backoff = 2.0
            except Exception as exc:
                self.state.adapter(self.name, ok=False, last_error=redact(str(exc))[:120])
                log(f"matrix sync lỗi: {redact(str(exc))}")
                self.stop_evt.wait(backoff)
                backoff = min(backoff * 2.0, 60.0)
