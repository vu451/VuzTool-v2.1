"""Append-only JSONL audit log protected by a SHA-256 hash chain."""
from __future__ import annotations

import hashlib
import json
import os
import threading
import time
from typing import Any, Dict, List, Optional, Tuple

from ..utils.config import ensure_home, get_home
from ..utils.redact import redact

GENESIS_HASH = "0" * 64


def _compute_hash(prev_hash: str, payload: Dict[str, Any]) -> str:
    canonical = json.dumps(payload, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256((prev_hash + canonical).encode("utf-8")).hexdigest()


class AuditLog:
    """Thread-safe hash-chained JSONL audit logger (never records chat bodies)."""

    def __init__(self, path: Optional[str] = None) -> None:
        self.path = path or os.path.join(get_home(), "audit.jsonl")
        self._lock = threading.Lock()

    def _read_last_hash(self) -> str:
        if not os.path.exists(self.path):
            return GENESIS_HASH
        try:
            with open(self.path, encoding="utf-8") as fh:
                lines = [ln.strip() for ln in fh if ln.strip()]
            if not lines:
                return GENESIS_HASH
            last = json.loads(lines[-1])
            return str(last.get("hash") or GENESIS_HASH)
        except (OSError, ValueError):
            return GENESIS_HASH

    def append(
        self,
        platform: str,
        user: str,
        action: str,
        ok: bool = True,
        detail: str = "",
        ts: Optional[int] = None,
    ) -> Dict[str, Any]:
        """Append one redacted record linked to the previous record's SHA-256 hash."""
        with self._lock:
            parent = os.path.dirname(os.path.abspath(self.path))
            if parent:
                os.makedirs(parent, exist_ok=True)
                try:
                    os.chmod(parent, 0o700)
                except OSError:
                    pass
            else:
                ensure_home()

            prev_hash = self._read_last_hash()
            payload: Dict[str, Any] = {
                "ts": int(time.time() if ts is None else ts),
                "platform": str(platform),
                "user": str(user),
                "action": str(action),
                "ok": bool(ok),
                "detail": redact(detail)[:200],
            }
            record = dict(payload)
            record["prev_hash"] = prev_hash
            record["hash"] = _compute_hash(prev_hash, payload)
            with open(self.path, "a", encoding="utf-8") as fh:
                fh.write(json.dumps(record, ensure_ascii=False, sort_keys=True) + "\n")
            try:
                os.chmod(self.path, 0o600)
            except OSError:
                pass
            return record

    def tail(self, limit: int = 10) -> List[Dict[str, Any]]:
        """Return the last ``limit`` parsed audit entries."""
        if not os.path.exists(self.path):
            return []
        try:
            with open(self.path, encoding="utf-8") as fh:
                lines = [ln.strip() for ln in fh if ln.strip()][-max(1, limit) :]
        except OSError:
            return []
        items: List[Dict[str, Any]] = []
        for line in lines:
            try:
                obj = json.loads(line)
                if isinstance(obj, dict):
                    items.append(obj)
            except ValueError:
                continue
        return items

    def verify_chain(self) -> Tuple[bool, int, Optional[str]]:
        """Verify integrity of the entire hash chain.

        Returns ``(ok, record_count, error_message)``.
        """
        if not os.path.exists(self.path):
            return True, 0, None
        prev_hash = GENESIS_HASH
        count = 0
        try:
            with open(self.path, encoding="utf-8") as fh:
                for line_no, raw in enumerate(fh, start=1):
                    text = raw.strip()
                    if not text:
                        continue
                    try:
                        rec = json.loads(text)
                    except ValueError:
                        return False, count, f"JSON lỗi ở dòng {line_no}"
                    if not isinstance(rec, dict):
                        return False, count, f"Bản ghi không phải object ở dòng {line_no}"
                    rec_prev = rec.get("prev_hash")
                    rec_hash = rec.get("hash")
                    if rec_prev != prev_hash:
                        return False, count, f"Đứt chuỗi prev_hash ở dòng {line_no}"
                    payload = {k: v for k, v in rec.items() if k not in ("prev_hash", "hash")}
                    expected = _compute_hash(prev_hash, payload)
                    if not rec_hash or rec_hash != expected:
                        return False, count, f"Sai mã băm hash ở dòng {line_no}"
                    prev_hash = rec_hash
                    count += 1
        except OSError as exc:
            return False, count, f"Không đọc được file audit: {exc}"
        return True, count, None
