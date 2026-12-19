"""Self health-check watchdog and optional Termux wake-lock helpers."""
from __future__ import annotations

import os
import shutil
import subprocess
import time
from typing import Any, Callable, Dict, List, Optional


def acquire_wake_lock() -> bool:
    """Acquire Termux CPU wake lock when ``termux-wake-lock`` is available."""
    if not shutil.which("termux-wake-lock"):
        return False
    try:
        return subprocess.run(["termux-wake-lock"], capture_output=True, timeout=5).returncode == 0
    except OSError:
        return False


def release_wake_lock() -> bool:
    """Release Termux CPU wake lock when available."""
    if not shutil.which("termux-wake-unlock"):
        return False
    try:
        return subprocess.run(["termux-wake-unlock"], capture_output=True, timeout=5).returncode == 0
    except OSError:
        return False


def get_rss_mb() -> float:
    """Read current process RSS memory in MiB from Linux ``/proc/self/status``."""
    try:
        with open("/proc/self/status", encoding="utf-8") as fh:
            for line in fh:
                if line.startswith("VmRSS:"):
                    kb = int(line.split()[1])
                    return round(kb / 1024.0, 2)
    except (OSError, ValueError, IndexError):
        pass
    return 0.0


class SelfWatchdog:
    """Evaluates bot RSS memory, adapter health, and triggers alerts on degradation."""

    def __init__(self, max_rss_mb: float = 120.0, alert_fn: Optional[Callable[[str], None]] = None) -> None:
        self.max_rss_mb = max(20.0, float(max_rss_mb))
        self.alert_fn = alert_fn
        self.started_at = time.time()

    def check(self, state_data: Dict[str, Any]) -> Dict[str, Any]:
        rss = get_rss_mb()
        issues: List[str] = []
        if rss > 0 and rss > self.max_rss_mb:
            issues.append(f"RAM cao: {rss:.1f} MB > {self.max_rss_mb:.1f} MB")
        adapters = state_data.get("adapters") or {}
        for name, info in adapters.items():
            if isinstance(info, dict) and not info.get("ok", True):
                err = str(info.get("last_error") or "không rõ")
                issues.append(f"Adapter '{name}' lỗi: {err}")

        ok = len(issues) == 0
        if not ok and self.alert_fn is not None:
            try:
                self.alert_fn("⚠️ Watchdog VuzBot:\n• " + "\n• ".join(issues))
            except Exception:
                pass
        return {
            "ok": ok,
            "pid": os.getpid(),
            "uptime_sec": int(time.time() - self.started_at),
            "rss_mb": rss,
            "max_rss_mb": self.max_rss_mb,
            "issues": issues,
        }
