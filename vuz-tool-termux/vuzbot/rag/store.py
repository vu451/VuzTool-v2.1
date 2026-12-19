"""Offline RAG knowledge base powered by SQLite FTS5 (with LIKE fallback)."""
from __future__ import annotations

import os
import sqlite3
import threading
import time
from typing import Any, Dict, List, Optional

from ..utils.config import get_home


class OfflineRagStore:
    """Lightweight offline document store for Termux/Android with zero pip dependencies."""

    def __init__(self, db_path: Optional[str] = None) -> None:
        self.db_path = db_path or os.path.join(get_home(), "rag.db")
        self._lock = threading.Lock()
        self.fts_enabled = False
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
                    CREATE TABLE IF NOT EXISTS docs (
                        doc_id TEXT PRIMARY KEY,
                        title TEXT NOT NULL,
                        content TEXT NOT NULL,
                        tags TEXT NOT NULL DEFAULT '',
                        updated_at INTEGER NOT NULL
                    )
                    """
                )
                try:
                    conn.execute(
                        "CREATE VIRTUAL TABLE IF NOT EXISTS docs_fts USING fts5(doc_id UNINDEXED, title, content, tags)"
                    )
                    self.fts_enabled = True
                except sqlite3.OperationalError:
                    self.fts_enabled = False
                conn.commit()
            finally:
                conn.close()

    def upsert(self, doc_id: str, title: str, content: str, tags: str = "") -> None:
        now = int(time.time())
        did = str(doc_id).strip()
        if not did:
            raise ValueError("doc_id không được để trống")
        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    """
                    INSERT OR REPLACE INTO docs (doc_id, title, content, tags, updated_at)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    (did, str(title), str(content), str(tags), now),
                )
                if self.fts_enabled:
                    conn.execute("DELETE FROM docs_fts WHERE doc_id = ?", (did,))
                    conn.execute(
                        "INSERT INTO docs_fts (doc_id, title, content, tags) VALUES (?, ?, ?, ?)",
                        (did, str(title), str(content), str(tags)),
                    )
                conn.commit()
            finally:
                conn.close()

    def delete(self, doc_id: str) -> bool:
        did = str(doc_id).strip()
        with self._lock:
            conn = self._connect()
            try:
                cur = conn.execute("DELETE FROM docs WHERE doc_id = ?", (did,))
                if self.fts_enabled:
                    conn.execute("DELETE FROM docs_fts WHERE doc_id = ?", (did,))
                conn.commit()
                return int(cur.rowcount or 0) > 0
            finally:
                conn.close()

    def search(self, query: str, limit: int = 5) -> List[Dict[str, Any]]:
        q = (query or "").strip()
        if not q:
            return []
        cap = max(1, min(20, int(limit)))
        with self._lock:
            conn = self._connect()
            try:
                if self.fts_enabled:
                    # Quote each token to prevent FTS5 syntax errors on punctuation.
                    terms = [t.replace('"', "") for t in q.split() if t.replace('"', "")]
                    if terms:
                        fts_query = " OR ".join(f'"{t}"*' for t in terms[:8])
                        try:
                            rows = conn.execute(
                                """
                                SELECT doc_id, title, content, tags
                                FROM docs_fts WHERE docs_fts MATCH ?
                                ORDER BY bm25(docs_fts) LIMIT ?
                                """,
                                (fts_query, cap),
                            ).fetchall()
                            if rows:
                                return [
                                    {"doc_id": r[0], "title": r[1], "content": r[2], "tags": r[3]}
                                    for r in rows
                                ]
                        except sqlite3.OperationalError:
                            pass
                pattern = f"%{q}%"
                rows = conn.execute(
                    """
                    SELECT doc_id, title, content, tags FROM docs
                    WHERE title LIKE ? OR content LIKE ? OR tags LIKE ?
                    ORDER BY updated_at DESC LIMIT ?
                    """,
                    (pattern, pattern, pattern, cap),
                ).fetchall()
                return [{"doc_id": r[0], "title": r[1], "content": r[2], "tags": r[3]} for r in rows]
            finally:
                conn.close()

    def build_context(self, query: str, limit: int = 3, max_chars: int = 1800) -> str:
        hits = self.search(query, limit=limit)
        if not hits:
            return ""
        parts = []
        used = 0
        for h in hits:
            chunk = f"[{h['title']}]: {h['content'][:500]}"
            if used + len(chunk) > max_chars:
                break
            parts.append(chunk)
            used += len(chunk)
        return "\n\n".join(parts)

    def count(self) -> int:
        with self._lock:
            conn = self._connect()
            try:
                row = conn.execute("SELECT COUNT(*) FROM docs").fetchone()
                return int(row[0] if row else 0)
            finally:
                conn.close()
