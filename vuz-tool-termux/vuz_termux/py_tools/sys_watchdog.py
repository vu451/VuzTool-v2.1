#!/usr/bin/env python3
"""Vuz SysWatchdog v1.0.0 — Pure Python stdlib Termux/Android CPU, RAM, disk & process health monitor."""

from __future__ import annotations

import argparse
import json
import os
import platform
import shutil
import sys
import time
from pathlib import Path
from typing import Any, Dict, List

VERSION = "1.0.0"


def collect_snapshot(warn_ram_pct: float = 85.0, warn_disk_pct: float = 90.0) -> Dict[str, Any]:
    mem_total_kb = 0
    mem_avail_kb = 0
    try:
        for line in Path("/proc/meminfo").read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.startswith("MemTotal:"):
                mem_total_kb = int(line.split()[1])
            elif line.startswith("MemAvailable:"):
                mem_avail_kb = int(line.split()[1])
    except OSError:
        pass

    load_avg = [0.0, 0.0, 0.0]
    try:
        load_avg = [round(x, 2) for x in os.getloadavg()]
    except OSError:
        pass

    disk = shutil.disk_usage(str(Path.home()))
    disk_used_pct = round(((disk.total - disk.free) / disk.total) * 100.0, 1) if disk.total else 0.0
    ram_used_pct = round(((mem_total_kb - mem_avail_kb) / mem_total_kb) * 100.0, 1) if mem_total_kb else 0.0
    cores = os.cpu_count() or 1
    cpu_est = min(100.0, round((load_avg[0] / cores) * 100.0, 1))

    alerts: List[str] = []
    if ram_used_pct >= warn_ram_pct:
        alerts.append(f"HIGH_RAM: {ram_used_pct}% >= {warn_ram_pct}%")
    if disk_used_pct >= warn_disk_pct:
        alerts.append(f"HIGH_DISK: {disk_used_pct}% >= {warn_disk_pct}%")
    if cpu_est >= 90.0:
        alerts.append(f"HIGH_CPU_LOAD: ~{cpu_est}%")

    return {
        "ok": True,
        "tool": "sys_watchdog",
        "version": VERSION,
        "timestamp": int(time.time()),
        "platform": platform.platform(),
        "arch": platform.machine(),
        "python": platform.python_version(),
        "cpu_cores": cores,
        "load_avg": load_avg,
        "cpu_est_pct": cpu_est,
        "ram_total_mb": round(mem_total_kb / 1024.0, 1),
        "ram_avail_mb": round(mem_avail_kb / 1024.0, 1),
        "ram_used_pct": ram_used_pct,
        "disk_free_gb": round(disk.free / (1024**3), 2),
        "disk_used_pct": disk_used_pct,
        "healthy": len(alerts) == 0,
        "alerts": alerts,
    }


def main(argv: List[str] | None = None) -> int:
    p = argparse.ArgumentParser(prog="sys_watchdog.py", description="Lightweight RAM/CPU/Disk health monitor")
    p.add_argument("--warn-ram", type=float, default=85.0, help="RAM alert threshold %%")
    p.add_argument("--warn-disk", type=float, default=90.0, help="Disk alert threshold %%")
    p.add_argument("--json", action="store_true", help="Output JSON")
    p.add_argument("--version", action="store_true", help="Show version")
    args = p.parse_args(argv)
    if args.version:
        if args.json:
            print(json.dumps({"ok": True, "tool": "sys_watchdog", "version": VERSION}))
        else:
            print(f"sys_watchdog {VERSION}")
        return 0
    snap = collect_snapshot(warn_ram_pct=args.warn_ram, warn_disk_pct=args.warn_disk)
    if args.json:
        print(json.dumps(snap, indent=2, ensure_ascii=False))
    else:
        status = "HEALTHY" if snap["healthy"] else "ALERT"
        print(f"SysWatchdog v{VERSION} [{status}]")
        print(f"  CPU: {snap['cpu_cores']} cores | Load {snap['load_avg']} (~{snap['cpu_est_pct']}%)")
        print(f"  RAM: {snap['ram_used_pct']}% used ({snap['ram_avail_mb']} MB avail / {snap['ram_total_mb']} MB)")
        print(f"  Disk: {snap['disk_used_pct']}% used ({snap['disk_free_gb']} GB free)")
        if snap["alerts"]:
            print(f"  Alerts: {', '.join(snap['alerts'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
