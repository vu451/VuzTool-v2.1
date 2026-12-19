"""Pure-stdlib 5-field cron parser and background scheduler."""
from __future__ import annotations

import datetime
import threading
import time
from dataclasses import dataclass, field
from typing import Callable, Dict, List, Optional, Set, Tuple

from ..utils.redact import log, redact


def _parse_field(expr: str, lo: int, hi: int) -> Set[int]:
    values: Set[int] = set()
    for part in expr.split(","):
        token = part.strip()
        if not token:
            raise ValueError(f"Biểu thức cron không hợp lệ: '{expr}'")
        step = 1
        if "/" in token:
            token, step_raw = token.split("/", 1)
            step = int(step_raw)
            if step <= 0:
                raise ValueError(f"Bước cron phải > 0: '{expr}'")
        if token == "*":
            start, end = lo, hi
        elif "-" in token:
            a_raw, b_raw = token.split("-", 1)
            start, end = int(a_raw), int(b_raw)
        else:
            val = int(token)
            if not (lo <= val <= hi):
                raise ValueError(f"Giá trị cron ngoài khoảng [{lo}..{hi}]: {val}")
            values.add(val)
            continue
        if not (lo <= start <= hi and lo <= end <= hi and start <= end):
            raise ValueError(f"Khoảng cron không hợp lệ: '{expr}'")
        values.update(range(start, end + 1, step))
    return values


class CronExpression:
    """5-field cron expression: ``minute hour day month weekday (0=Sun..6=Sat)``."""

    def __init__(self, expr: str) -> None:
        self.expr = (expr or "").strip()
        parts = self.expr.split()
        if len(parts) != 5:
            raise ValueError(f"Cron cần đúng 5 trường: '{self.expr}'")
        self.minutes = _parse_field(parts[0], 0, 59)
        self.hours = _parse_field(parts[1], 0, 23)
        self.days = _parse_field(parts[2], 1, 31)
        self.months = _parse_field(parts[3], 1, 12)
        self.weekdays = _parse_field(parts[4], 0, 6)

    def matches(self, dt: datetime.datetime) -> bool:
        # Python weekday(): Mon=0..Sun=6 -> convert to cron Sun=0..Sat=6.
        cron_dow = (dt.weekday() + 1) % 7
        return (
            dt.minute in self.minutes
            and dt.hour in self.hours
            and dt.day in self.days
            and dt.month in self.months
            and cron_dow in self.weekdays
        )

    def next_run(self, after: Optional[datetime.datetime] = None, max_minutes: int = 525600) -> Optional[datetime.datetime]:
        cur = (after or datetime.datetime.now()).replace(second=0, microsecond=0) + datetime.timedelta(minutes=1)
        for _ in range(max_minutes):
            if self.matches(cur):
                return cur
            cur += datetime.timedelta(minutes=1)
        return None


@dataclass
class CronJob:
    """Scheduled recurring job definition."""

    name: str
    schedule: str
    callback: Callable[[], None]
    enabled: bool = True
    expr: CronExpression = field(init=False)
    last_run_key: str = ""

    def __post_init__(self) -> None:
        self.expr = CronExpression(self.schedule)


class CronScheduler:
    """Lightweight minute-resolution scheduler thread."""

    def __init__(self, stop_evt: Optional[threading.Event] = None) -> None:
        self._jobs: Dict[str, CronJob] = {}
        self._lock = threading.Lock()
        self._stop = stop_evt or threading.Event()
        self._thread: Optional[threading.Thread] = None

    def add(self, name: str, schedule: str, callback: Callable[[], None], enabled: bool = True) -> CronJob:
        job = CronJob(name=name, schedule=schedule, callback=callback, enabled=enabled)
        with self._lock:
            self._jobs[name] = job
        return job

    def remove(self, name: str) -> bool:
        with self._lock:
            return self._jobs.pop(name, None) is not None

    def list_jobs(self) -> List[Dict[str, str]]:
        now = datetime.datetime.now()
        with self._lock:
            rows: List[Dict[str, str]] = []
            for job in self._jobs.values():
                nxt = job.expr.next_run(now)
                rows.append(
                    {
                        "name": job.name,
                        "schedule": job.schedule,
                        "enabled": str(job.enabled),
                        "next_run": nxt.isoformat(timespec="minutes") if nxt else "",
                    }
                )
            return rows

    def tick(self, now: Optional[datetime.datetime] = None) -> List[str]:
        """Run all jobs matching ``now`` once per minute bucket."""
        dt = now or datetime.datetime.now()
        run_key = dt.strftime("%Y-%m-%d %H:%M")
        executed: List[str] = []
        with self._lock:
            due: List[CronJob] = []
            for job in self._jobs.values():
                if job.enabled and job.last_run_key != run_key and job.expr.matches(dt):
                    job.last_run_key = run_key
                    due.append(job)
        for job in due:
            try:
                job.callback()
                executed.append(job.name)
            except Exception as exc:
                log(f"cron '{job.name}' lỗi: {redact(str(exc))}")
        return executed

    def start(self, poll_sec: float = 15.0) -> None:
        if self._thread and self._thread.is_alive():
            return

        def _loop() -> None:
            while not self._stop.is_set():
                self.tick()
                self._stop.wait(poll_sec)

        self._thread = threading.Thread(target=_loop, daemon=True, name="vuzbot-cron")
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
