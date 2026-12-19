"""Durable SQLite task queue with exponential backoff retries and dead-letter state."""
from __future__ import annotations

import json
import os
import sqlite3
import threading
import time
from typing import Any, Callable, Dict, List, Optional

from ..utils.config import get_home


class TaskQueue:
    """Persistent FIFO/scheduled job queue backed by SQLite."""

    def __init__(self, db_path: Optional[str] = None, max_attempts: int = 3) -> None:
        self.db_path = db_path or os.path.join(get_home(), "tasks.db")
        self.max_attempts = max(1, int(max_attempts))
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
                    CREATE TABLE IF NOT EXISTS task_queue (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        kind TEXT NOT NULL,
                        payload_json TEXT NOT NULL,
                        status TEXT NOT NULL,
                        attempts INTEGER NOT NULL DEFAULT 0,
                        max_attempts INTEGER NOT NULL DEFAULT 3,
                        next_run REAL NOT NULL,
                        last_error TEXT NOT NULL DEFAULT '',
                        created_at REAL NOT NULL,
                        updated_at REAL NOT NULL
                    )
                    """
                )
                conn.execute("CREATE INDEX IF NOT EXISTS idx_tasks_due ON task_queue(status, next_run)")
                conn.commit()
            finally:
                conn.close()

    def enqueue(
        self,
        kind: str,
        payload: Dict[str, Any],
        delay_sec: float = 0.0,
        max_attempts: Optional[int] = None,
        now: Optional[float] = None,
    ) -> int:
        ts = time.time() if now is None else float(now)
        attempts_cap = self.max_attempts if max_attempts is None else max(1, int(max_attempts))
        with self._lock:
            conn = self._connect()
            try:
                cur = conn.execute(
                    """
                    INSERT INTO task_queue (kind, payload_json, status, attempts, max_attempts, next_run, created_at, updated_at)
                    VALUES (?, ?, 'pending', 0, ?, ?, ?, ?)
                    """,
                    (str(kind), json.dumps(payload, ensure_ascii=False), attempts_cap, ts + max(0.0, delay_sec), ts, ts),
                )
                conn.commit()
                return int(cur.lastrowid or 0)
            finally:
                conn.close()

    def process_due(
        self,
        handlers: Dict[str, Callable[[Dict[str, Any]], Any]],
        now: Optional[float] = None,
        limit: int = 20,
    ) -> Dict[str, int]:
        """Claim and execute up to ``limit`` due tasks using ``handlers`` map."""
        ts = time.time() if now is None else float(now)
        counts = {"done": 0, "retried": 0, "dead": 0}
        with self._lock:
            conn = self._connect()
            try:
                rows = conn.execute(
                    """
                    SELECT id, kind, payload_json, attempts, max_attempts
                    FROM task_queue
                    WHERE status = 'pending' AND next_run <= ?
                    ORDER BY next_run ASC, id ASC LIMIT ?
                    """,
                    (ts, max(1, int(limit))),
                ).fetchall()
            finally:
                conn.close()

        for task_id, kind, payload_json, attempts, max_att in rows:
            handler = handlers.get(str(kind))
            next_attempt = int(attempts) + 1
            try:
                if handler is None:
                    raise ValueError(f"Không có handler cho task '{kind}'")
                handler(json.loads(payload_json))
                with self._lock:
                    conn = self._connect()
                    try:
                        conn.execute(
                            "UPDATE task_queue SET status='done', attempts=?, last_error='', updated_at=? WHERE id=?",
                            (next_attempt, time.time(), task_id),
                        )
                        conn.commit()
                    finally:
                        conn.close()
                counts["done"] += 1
            except Exception as exc:
                if next_attempt >= int(max_att):
                    new_status = "dead"
                    counts["dead"] += 1
                    next_run = ts
                else:
                    new_status = "pending"
                    counts["retried"] += 1
                    next_run = ts + float(2 ** next_attempt)
                with self._lock:
                    conn = self._connect()
                    try:
                        conn.execute(
                            "UPDATE task_queue SET status=?, attempts=?, next_run=?, last_error=?, updated_at=? WHERE id=?",
                            (new_status, next_attempt, next_run, str(exc)[:200], time.time(), task_id),
                        )
                        conn.commit()
                    finally:
                        conn.close()
        return counts

    def stats(self) -> Dict[str, int]:
        with self._lock:
            conn = self._connect()
            try:
                rows = conn.execute("SELECT status, COUNT(*) FROM task_queue GROUP BY status").fetchall()
                out = {"pending": 0, "done": 0, "dead": 0}
                for status, cnt in rows:
                    out[str(status)] = int(cnt)
                return out
            finally:
                conn.close()
