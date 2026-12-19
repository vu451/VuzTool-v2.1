"""SQLite persistent conversation history with automatic summarization."""
from __future__ import annotations

import os
import sqlite3
import threading
import time
from typing import Callable, Dict, List, Optional, Tuple

from .utils.config import get_home

SummarizerFn = Callable[[List[Dict[str, str]]], str]


class HistoryStore:
    """Thread-safe SQLite conversation history keyed by ``(platform, user_id)``."""

    def __init__(
        self,
        db_path: Optional[str] = None,
        max_history: int = 8,
        summarize_threshold: int = 16,
    ) -> None:
        self.db_path = db_path or os.path.join(get_home(), "history.db")
        self.max_history = max(2, int(max_history))
        self.summarize_threshold = max(self.max_history * 2, int(summarize_threshold))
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
                    CREATE TABLE IF NOT EXISTS messages (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        platform TEXT NOT NULL,
                        user_id TEXT NOT NULL,
                        role TEXT NOT NULL,
                        content TEXT NOT NULL,
                        ts INTEGER NOT NULL
                    )
                    """
                )
                conn.execute(
                    "CREATE INDEX IF NOT EXISTS idx_messages_owner ON messages(platform, user_id, id)"
                )
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS summaries (
                        platform TEXT NOT NULL,
                        user_id TEXT NOT NULL,
                        summary TEXT NOT NULL,
                        updated_at INTEGER NOT NULL,
                        PRIMARY KEY (platform, user_id)
                    )
                    """
                )
                conn.commit()
            finally:
                conn.close()

    def append(self, platform: str, user_id: str, role: str, content: str) -> None:
        """Append a single message row for ``(platform, user_id)``."""
        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    "INSERT INTO messages (platform, user_id, role, content, ts) VALUES (?, ?, ?, ?, ?)",
                    (str(platform), str(user_id), str(role), str(content), int(time.time())),
                )
                conn.commit()
            finally:
                conn.close()

    def get_summary(self, platform: str, user_id: str) -> str:
        """Return the rolling conversation summary if present."""
        with self._lock:
            conn = self._connect()
            try:
                row = conn.execute(
                    "SELECT summary FROM summaries WHERE platform = ? AND user_id = ?",
                    (str(platform), str(user_id)),
                ).fetchone()
                return str(row[0]) if row else ""
            finally:
                conn.close()

    def get_recent(self, platform: str, user_id: str, limit: Optional[int] = None) -> List[Dict[str, str]]:
        """Return the most recent ``limit`` messages ordered oldest -> newest."""
        cap = max(2, self.max_history * 2 if limit is None else int(limit))
        with self._lock:
            conn = self._connect()
            try:
                rows = conn.execute(
                    """
                    SELECT role, content FROM messages
                    WHERE platform = ? AND user_id = ?
                    ORDER BY id DESC LIMIT ?
                    """,
                    (str(platform), str(user_id), cap),
                ).fetchall()
            finally:
                conn.close()
        rows.reverse()
        return [{"role": str(r[0]), "content": str(r[1])} for r in rows]

    def count(self, platform: str, user_id: str) -> int:
        """Return the total stored message count for ``(platform, user_id)``."""
        with self._lock:
            conn = self._connect()
            try:
                row = conn.execute(
                    "SELECT COUNT(*) FROM messages WHERE platform = ? AND user_id = ?",
                    (str(platform), str(user_id)),
                ).fetchone()
                return int(row[0] if row else 0)
            finally:
                conn.close()

    def clear(self, platform: str, user_id: str) -> None:
        """Delete stored history and summary for ``(platform, user_id)``."""
        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    "DELETE FROM messages WHERE platform = ? AND user_id = ?",
                    (str(platform), str(user_id)),
                )
                conn.execute(
                    "DELETE FROM summaries WHERE platform = ? AND user_id = ?",
                    (str(platform), str(user_id)),
                )
                conn.commit()
            finally:
                conn.close()

    def maybe_summarize(
        self,
        platform: str,
        user_id: str,
        summarizer: Optional[SummarizerFn] = None,
    ) -> Tuple[bool, str]:
        """Compact older messages into a rolling summary when count exceeds threshold.

        Uses ``summarizer`` when supplied; otherwise produces a deterministic local
        extractive summary (zero extra API cost). Returns ``(did_summarize, summary)``.
        """
        plat, uid = str(platform), str(user_id)
        with self._lock:
            conn = self._connect()
            try:
                rows = conn.execute(
                    "SELECT id, role, content FROM messages WHERE platform = ? AND user_id = ? ORDER BY id ASC",
                    (plat, uid),
                ).fetchall()
                if len(rows) <= self.summarize_threshold:
                    return False, ""
                keep = max(2, self.max_history)
                older = rows[:-keep]
                if not older:
                    return False, ""
                prev_row = conn.execute(
                    "SELECT summary FROM summaries WHERE platform = ? AND user_id = ?",
                    (plat, uid),
                ).fetchone()
                prev_summary = str(prev_row[0]) if prev_row else ""
                older_msgs = [{"role": str(r[1]), "content": str(r[2])} for r in older]
                max_old_id = int(older[-1][0])
            finally:
                conn.close()

        new_summary = ""
        if summarizer is not None:
            try:
                new_summary = (summarizer(older_msgs) or "").strip()
            except Exception:
                new_summary = ""
        if not new_summary:
            snippets = [
                f"{m['role']}: {m['content'].replace(chr(10), ' ')[:80]}"
                for m in older_msgs[-8:]
            ]
            joined = " | ".join(snippets)
            new_summary = ((prev_summary + " | " if prev_summary else "") + joined)[-800:]

        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    """
                    INSERT OR REPLACE INTO summaries (platform, user_id, summary, updated_at)
                    VALUES (?, ?, ?, ?)
                    """,
                    (plat, uid, new_summary, int(time.time())),
                )
                conn.execute(
                    "DELETE FROM messages WHERE platform = ? AND user_id = ? AND id <= ?",
                    (plat, uid, max_old_id),
                )
                conn.commit()
            finally:
                conn.close()
        return True, new_summary
