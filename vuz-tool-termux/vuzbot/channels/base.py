"""Base channel adapter contract and shared message splitting helper."""
from __future__ import annotations

import threading
from typing import Any, Dict, List


class BotError(Exception):
    """Raised when a messaging channel API returns an error."""


def split_text(text: str, limit: int) -> List[str]:
    """Split long replies cleanly on newline boundaries when possible."""
    body = (text or "").strip() or "…"
    out: List[str] = []
    while len(body) > limit:
        cut = body.rfind("\n", 0, limit)
        if cut < limit // 2:
            cut = limit
        out.append(body[:cut].rstrip())
        body = body[cut:].lstrip("\n")
    out.append(body)
    return out


class ChannelAdapter(threading.Thread):
    """Base thread class for bidirectional VuzBot channel adapters."""

    name: str = "base"

    def __init__(self, core: Any, cfg: Dict[str, Any], state: Any, stop_evt: threading.Event) -> None:
        super().__init__(daemon=True, name=f"vuzbot-{self.name}")
        self.core = core
        self.cfg = cfg
        self.state = state
        self.stop_evt = stop_evt

    def send(self, target_id: str, text: str) -> None:  # pragma: no cover - overridden
        raise NotImplementedError
