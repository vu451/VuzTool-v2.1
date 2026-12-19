"""SQLite-backed AI response cache with SHA-256 keys and TTL expiry."""
from __future__ import annotations

import hashlib
import json
import os
import sqlite3
import threading
import time
from typing import Any, Dict, List, Optional, Sequence

from ..utils.config import get_home


def cache_key(model: str, messages: Sequence[Dict[str, Any]]) -> str:
    """Compute a deterministic SHA-256 cache key for ``(model, messages)``."""
    canonical = json.dumps(
        {"model": str(model), "messages": list(messages)},
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
    )
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


class AICache:
    """Thread-safe SQLite response cache with automatic TTL pruning."""

    def __init__(self, db_path: Optional[str] = None, ttl_sec: int = 3600) -> None:
        self.db_path = db_path or os.path.join(get_home(), "ai_cache.db")
        self.ttl_sec = max(1, int(ttl_sec))
        self._lock = threading.Lock()
        self._init_db()

    def _connect(self) -> sqlite3.Connection:
        parent = os.path.dirname(os.path.abspath(self.db_path))
        if parent:
            os.makedirs(parent, exist_ok=True)
            try:
                os.chmod(parent, 0o700)
            except OSError:
                pass
        conn = sqlite3.connect(self.db_path, timeout=10.0)
        try:
            os.chmod(self.db_path, 0o600)
        except OSError:
            pass
        return conn

    def _init_db(self) -> None:
        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS ai_cache (
                        key TEXT PRIMARY KEY,
                        model TEXT NOT NULL,
                        response TEXT NOT NULL,
                        created_at REAL NOT NULL,
                        expires_at REAL NOT NULL
                    )
                    """
                )
                conn.execute(
                    "CREATE INDEX IF NOT EXISTS idx_ai_cache_expires ON ai_cache(expires_at)"
                )
                conn.commit()
            finally:
                conn.close()

    def get(
        self,
        model: str,
        messages: Sequence[Dict[str, Any]],
        now: Optional[float] = None,
    ) -> Optional[str]:
        """Return a fresh cached response or ``None`` on miss/expiration."""
        ts = time.time() if now is None else float(now)
        key = cache_key(model, messages)
        with self._lock:
            conn = self._connect()
            try:
                row = conn.execute(
                    "SELECT response, expires_at FROM ai_cache WHERE key = ?",
                    (key,),
                ).fetchone()
                if row is None:
                    return None
                response, expires_at = str(row[0]), float(row[1])
                if expires_at <= ts:
                    conn.execute("DELETE FROM ai_cache WHERE key = ?", (key,))
                    conn.commit()
                    return None
                return response
            finally:
                conn.close()

    def set(
        self,
        model: str,
        messages: Sequence[Dict[str, Any]],
        response: str,
        ttl_sec: Optional[int] = None,
        now: Optional[float] = None,
    ) -> str:
        """Store ``response`` under the computed key and prune expired rows."""
        ts = time.time() if now is None else float(now)
        ttl = self.ttl_sec if ttl_sec is None else max(1, int(ttl_sec))
        key = cache_key(model, messages)
        expires = ts + ttl
        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    """
                    INSERT OR REPLACE INTO ai_cache (key, model, response, created_at, expires_at)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    (key, str(model), str(response), ts, expires),
                )
                conn.execute("DELETE FROM ai_cache WHERE expires_at <= ?", (ts,))
                conn.commit()
            finally:
                conn.close()
        return key

    def prune(self, now: Optional[float] = None) -> int:
        """Delete expired rows and return the count removed."""
        ts = time.time() if now is None else float(now)
        with self._lock:
            conn = self._connect()
            try:
                cur = conn.execute("DELETE FROM ai_cache WHERE expires_at <= ?", (ts,))
                conn.commit()
                return int(cur.rowcount or 0)
            finally:
                conn.close()

    def stats(self) -> Dict[str, Any]:
        """Return entry count for diagnostics."""
        with self._lock:
            conn = self._connect()
            try:
                row = conn.execute("SELECT COUNT(*) FROM ai_cache").fetchone()
                return {"entries": int(row[0] if row else 0), "ttl_sec": self.ttl_sec}
            finally:
                conn.close()
