"""Daily token and cost budget tracking backed by SQLite."""
from __future__ import annotations

import os
import sqlite3
import threading
import time
from typing import Any, Callable, Dict, Optional, Sequence

from ..utils.config import get_home


class BudgetExceededError(Exception):
    """Raised when daily AI token or cost limits would be exceeded."""


def estimate_tokens(text: str) -> int:
    """Estimate token count conservatively (~4 characters per token)."""
    cleaned = text or ""
    if not cleaned:
        return 0
    return max(1, (len(cleaned) + 3) // 4)


def estimate_messages_tokens(messages: Sequence[Dict[str, Any]]) -> int:
    """Estimate total input tokens across a list of chat messages."""
    total = 0
    for msg in messages:
        total += 4  # framing overhead per message
        content = msg.get("content", "")
        if isinstance(content, str):
            total += estimate_tokens(content)
        else:
            total += estimate_tokens(str(content))
    return total


def _day_key(now: Optional[float] = None) -> str:
    return time.strftime("%Y-%m-%d", time.gmtime(time.time() if now is None else now))


class CostTracker:
    """Tracks daily token usage and estimated USD cost per provider/model."""

    def __init__(
        self,
        db_path: Optional[str] = None,
        daily_token_limit: int = 200000,
        daily_cost_limit: float = 1.0,
        alert_fn: Optional[Callable[[str], None]] = None,
    ) -> None:
        self.db_path = db_path or os.path.join(get_home(), "ai_cost.db")
        self.daily_token_limit = max(0, int(daily_token_limit))
        self.daily_cost_limit = max(0.0, float(daily_cost_limit))
        self.alert_fn = alert_fn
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
                    CREATE TABLE IF NOT EXISTS ai_usage (
                        day TEXT NOT NULL,
                        provider TEXT NOT NULL,
                        model TEXT NOT NULL,
                        tokens_in INTEGER NOT NULL,
                        tokens_out INTEGER NOT NULL,
                        cost_usd REAL NOT NULL,
                        requests INTEGER NOT NULL,
                        PRIMARY KEY (day, provider, model)
                    )
                    """
                )
                conn.commit()
            finally:
                conn.close()

    def get_daily_usage(self, day: Optional[str] = None) -> Dict[str, Any]:
        """Return aggregated token, request, and USD cost totals for ``day``."""
        target = day or _day_key()
        with self._lock:
            conn = self._connect()
            try:
                row = conn.execute(
                    """
                    SELECT COALESCE(SUM(tokens_in), 0),
                           COALESCE(SUM(tokens_out), 0),
                           COALESCE(SUM(cost_usd), 0.0),
                           COALESCE(SUM(requests), 0)
                    FROM ai_usage WHERE day = ?
                    """,
                    (target,),
                ).fetchone()
                tin, tout, cost, reqs = (
                    int(row[0]),
                    int(row[1]),
                    float(row[2]),
                    int(row[3]),
                )
                return {
                    "day": target,
                    "tokens_in": tin,
                    "tokens_out": tout,
                    "tokens_total": tin + tout,
                    "cost_usd": round(cost, 6),
                    "requests": reqs,
                    "daily_token_limit": self.daily_token_limit,
                    "daily_cost_limit": self.daily_cost_limit,
                }
            finally:
                conn.close()

    def check_budget(self, estimated_tokens: int = 0, estimated_cost: float = 0.0) -> None:
        """Raise ``BudgetExceededError`` when daily token or cost caps are reached."""
        usage = self.get_daily_usage()
        projected_tokens = usage["tokens_total"] + max(0, int(estimated_tokens))
        projected_cost = usage["cost_usd"] + max(0.0, float(estimated_cost))

        if self.daily_token_limit > 0 and projected_tokens > self.daily_token_limit:
            msg = (
                f"Đã chạm giới hạn token ngày "
                f"({usage['tokens_total']}/{self.daily_token_limit} tokens)."
            )
            if self.alert_fn is not None:
                try:
                    self.alert_fn(msg)
                except Exception:
                    pass
            raise BudgetExceededError(msg)

        if self.daily_cost_limit > 0.0 and projected_cost > self.daily_cost_limit:
            msg = (
                f"Đã chạm giới hạn chi phí AI ngày "
                f"(${usage['cost_usd']:.4f}/${self.daily_cost_limit:.4f})."
            )
            if self.alert_fn is not None:
                try:
                    self.alert_fn(msg)
                except Exception:
                    pass
            raise BudgetExceededError(msg)

    def record(
        self,
        provider: str,
        model: str,
        tokens_in: int,
        tokens_out: int,
        cost_per_1k: float = 0.0,
        day: Optional[str] = None,
    ) -> Dict[str, Any]:
        """Record one completed AI call and return the updated day total."""
        target = day or _day_key()
        tin = max(0, int(tokens_in))
        tout = max(0, int(tokens_out))
        cost = ((tin + tout) / 1000.0) * max(0.0, float(cost_per_1k))
        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    """
                    INSERT INTO ai_usage (day, provider, model, tokens_in, tokens_out, cost_usd, requests)
                    VALUES (?, ?, ?, ?, ?, ?, 1)
                    ON CONFLICT(day, provider, model) DO UPDATE SET
                        tokens_in = tokens_in + excluded.tokens_in,
                        tokens_out = tokens_out + excluded.tokens_out,
                        cost_usd = cost_usd + excluded.cost_usd,
                        requests = requests + 1
                    """,
                    (target, str(provider), str(model), tin, tout, cost),
                )
                conn.commit()
            finally:
                conn.close()
        return self.get_daily_usage(target)
