"""Sliding-window rate limiter supporting per-minute and per-day caps."""
from __future__ import annotations

import threading
import time
from collections import defaultdict, deque
from typing import Deque, Dict, Optional


class RateLimiter:
    """Thread-safe sliding-window rate limiter keyed by ``(platform:user)``."""

    def __init__(self, per_minute: int = 20, per_day: int = 0) -> None:
        self.per_minute = max(1, int(per_minute))
        self.per_day = max(0, int(per_day))
        self._min_buckets: Dict[str, Deque[float]] = defaultdict(deque)
        self._day_buckets: Dict[str, Deque[float]] = defaultdict(deque)
        self._lock = threading.Lock()

    def allow(self, key: str, now: Optional[float] = None) -> bool:
        """Return True and record the event when within minute/day limits."""
        ts = time.time() if now is None else float(now)
        with self._lock:
            mq = self._min_buckets[key]
            while mq and ts - mq[0] >= 60.0:
                mq.popleft()
            if len(mq) >= self.per_minute:
                return False

            if self.per_day > 0:
                dq = self._day_buckets[key]
                while dq and ts - dq[0] >= 86400.0:
                    dq.popleft()
                if len(dq) >= self.per_day:
                    return False
                dq.append(ts)

            mq.append(ts)
            return True

    def remaining(self, key: str, now: Optional[float] = None) -> Dict[str, int]:
        """Inspect remaining quota for ``key`` without consuming a slot."""
        ts = time.time() if now is None else float(now)
        with self._lock:
            mq = self._min_buckets[key]
            while mq and ts - mq[0] >= 60.0:
                mq.popleft()
            rem_min = max(0, self.per_minute - len(mq))
            rem_day = -1
            if self.per_day > 0:
                dq = self._day_buckets[key]
                while dq and ts - dq[0] >= 86400.0:
                    dq.popleft()
                rem_day = max(0, self.per_day - len(dq))
            return {"minute": rem_min, "day": rem_day}
