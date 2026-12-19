"""SMS channel adapter backed by Termux:API (`termux-sms-list` / `termux-sms-send`)."""
from __future__ import annotations

import json
import shutil
import subprocess
import threading
from typing import Any, Callable, Dict, List, Optional, Set

from ..utils.redact import log, redact
from .base import ChannelAdapter


class SmsAdapter(ChannelAdapter):
    """Safe Termux:API SMS bridge (no shell, owner-only, binary existence checked)."""

    name = "sms"

    def __init__(
        self,
        core: Any,
        cfg: Dict[str, Any],
        state: Any,
        stop_evt: threading.Event,
        runner: Optional[Callable[..., subprocess.CompletedProcess]] = None,
    ) -> None:
        super().__init__(core, cfg.get("sms") or {}, state, stop_evt)
        self.poll_interval = max(10, int(self.cfg.get("poll_interval", 15)))
        self._runner = runner or subprocess.run
        self._seen_ids: Set[str] = set()
        core.register_channel("sms", self.send)

    def available(self) -> bool:
        return bool(shutil.which("termux-sms-send") and shutil.which("termux-sms-list"))

    def send(self, phone: str, text: str) -> None:
        clean_phone = "".join(ch for ch in str(phone) if ch.isdigit() or ch == "+")
        if not clean_phone:
            raise ValueError("Số điện thoại không hợp lệ")
        proc = self._runner(
            ["termux-sms-send", "-n", clean_phone, str(text)[:1000]],
            capture_output=True,
            text=True,
            timeout=15,
        )
        if proc.returncode != 0:
            raise RuntimeError(redact(proc.stderr or proc.stdout or "termux-sms-send lỗi"))

    def poll_once(self) -> List[str]:
        proc = self._runner(
            ["termux-sms-list", "-l", "10", "-t", "inbox"],
            capture_output=True,
            text=True,
            timeout=15,
        )
        if proc.returncode != 0:
            raise RuntimeError(redact(proc.stderr or "termux-sms-list lỗi"))
        items = json.loads(proc.stdout or "[]")
        handled: List[str] = []
        for item in items:
            mid = str(item.get("_id") or f"{item.get('number')}:{item.get('received')}")
            if mid in self._seen_ids:
                continue
            self._seen_ids.add(mid)
            sender = str(item.get("number") or "").strip()
            body = str(item.get("body") or "").strip()
            if sender and body:
                reply = self.core.handle("sms", sender, body)
                if reply and self.core.is_owner("sms", sender):
                    self.send(sender, reply)
                    handled.append(sender)
        return handled

    def run(self) -> None:
        if not self.available():
            self.state.adapter(self.name, ok=False, last_error="chưa cài termux-api")
            return
        while not self.stop_evt.is_set():
            try:
                self.poll_once()
                self.state.adapter(self.name, ok=True, last_error="")
            except Exception as exc:
                self.state.adapter(self.name, ok=False, last_error=redact(str(exc))[:120])
                log(f"sms poll lỗi: {redact(str(exc))}")
            self.stop_evt.wait(self.poll_interval)
