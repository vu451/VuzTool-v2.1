"""Offline daily utilities: notes, todos, unit conversion, and disk diagnostics."""
from __future__ import annotations

import os
import shutil
import sqlite3
import threading
import time
from typing import Any, Dict, List, Optional, Tuple

from ..utils.config import get_home

_UNIT_FACTORS: Dict[Tuple[str, str], float] = {
    ("km", "m"): 1000.0,
    ("m", "km"): 0.001,
    ("m", "cm"): 100.0,
    ("cm", "m"): 0.01,
    ("km", "mi"): 0.621371,
    ("mi", "km"): 1.60934,
    ("kg", "g"): 1000.0,
    ("g", "kg"): 0.001,
    ("kg", "lb"): 2.20462,
    ("lb", "kg"): 0.453592,
    ("mb", "gb"): 1.0 / 1024.0,
    ("gb", "mb"): 1024.0,
    ("kb", "mb"): 1.0 / 1024.0,
    ("mb", "kb"): 1024.0,
}


def convert_unit(value: float, src: str, dst: str) -> Optional[float]:
    """Convert common length, mass, data-size, and temperature units."""
    s = src.strip().lower()
    d = dst.strip().lower()
    if s == d:
        return float(value)
    if (s, d) == ("c", "f"):
        return round(value * 9.0 / 5.0 + 32.0, 4)
    if (s, d) == ("f", "c"):
        return round((value - 32.0) * 5.0 / 9.0, 4)
    if (s, d) == ("c", "k"):
        return round(value + 273.15, 4)
    if (s, d) == ("k", "c"):
        return round(value - 273.15, 4)
    factor = _UNIT_FACTORS.get((s, d))
    if factor is None:
        return None
    return round(value * factor, 4)


def disk_summary(path: Optional[str] = None) -> Dict[str, Any]:
    """Return free/used disk statistics in GiB for Termux storage checks."""
    target = path or os.path.expanduser("~")
    usage = shutil.disk_usage(target)
    gib = float(1024 ** 3)
    return {
        "path": target,
        "total_gb": round(usage.total / gib, 2),
        "used_gb": round(usage.used / gib, 2),
        "free_gb": round(usage.free / gib, 2),
        "used_pct": round((usage.used / usage.total) * 100.0, 1) if usage.total else 0.0,
    }


class PersonalToolkit:
    """SQLite-backed notes and todo manager for VuzBot users."""

    def __init__(self, db_path: Optional[str] = None) -> None:
        self.db_path = db_path or os.path.join(get_home(), "toolkit.db")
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
                    "CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT, owner TEXT NOT NULL, text TEXT NOT NULL, ts INTEGER NOT NULL)"
                )
                conn.execute(
                    "CREATE TABLE IF NOT EXISTS todos (id INTEGER PRIMARY KEY AUTOINCREMENT, owner TEXT NOT NULL, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, ts INTEGER NOT NULL)"
                )
                conn.commit()
            finally:
                conn.close()

    def add_note(self, owner: str, text: str) -> int:
        with self._lock:
            conn = self._connect()
            try:
                cur = conn.execute(
                    "INSERT INTO notes (owner, text, ts) VALUES (?, ?, ?)",
                    (str(owner), str(text)[:2000], int(time.time())),
                )
                conn.commit()
                return int(cur.lastrowid or 0)
            finally:
                conn.close()

    def list_notes(self, owner: str, limit: int = 10) -> List[Dict[str, Any]]:
        with self._lock:
            conn = self._connect()
            try:
                rows = conn.execute(
                    "SELECT id, text, ts FROM notes WHERE owner = ? ORDER BY id DESC LIMIT ?",
                    (str(owner), max(1, int(limit))),
                ).fetchall()
                return [{"id": int(r[0]), "text": str(r[1]), "ts": int(r[2])} for r in rows]
            finally:
                conn.close()

    def add_todo(self, owner: str, title: str) -> int:
        with self._lock:
            conn = self._connect()
            try:
                cur = conn.execute(
                    "INSERT INTO todos (owner, title, done, ts) VALUES (?, ?, 0, ?)",
                    (str(owner), str(title)[:500], int(time.time())),
                )
                conn.commit()
                return int(cur.lastrowid or 0)
            finally:
                conn.close()

    def done_todo(self, owner: str, todo_id: int) -> bool:
        with self._lock:
            conn = self._connect()
            try:
                cur = conn.execute(
                    "UPDATE todos SET done = 1 WHERE owner = ? AND id = ?",
                    (str(owner), int(todo_id)),
                )
                conn.commit()
                return int(cur.rowcount or 0) > 0
            finally:
                conn.close()

    def list_todos(self, owner: str, include_done: bool = False) -> List[Dict[str, Any]]:
        with self._lock:
            conn = self._connect()
            try:
                if include_done:
                    rows = conn.execute(
                        "SELECT id, title, done FROM todos WHERE owner = ? ORDER BY id DESC LIMIT 20",
                        (str(owner),),
                    ).fetchall()
                else:
                    rows = conn.execute(
                        "SELECT id, title, done FROM todos WHERE owner = ? AND done = 0 ORDER BY id DESC LIMIT 20",
                        (str(owner),),
                    ).fetchall()
                return [{"id": int(r[0]), "title": str(r[1]), "done": bool(r[2])} for r in rows]
            finally:
                conn.close()
