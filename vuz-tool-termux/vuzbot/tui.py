"""Cyber ANSI/curses TUI status console for VuzBot v2 (Termux-friendly)."""
from __future__ import annotations

import os
import time
from typing import Any, Dict, List

from . import SCHEMA_VERSION, VERSION
from .automation.watchdog import get_rss_mb

try:
    import curses as _curses  # type: ignore
except Exception:
    _curses = None


def render_dashboard_text(core: Any, state_data: Dict[str, Any]) -> str:
    """Render a compact Cyan/Tech ANSI status dashboard (works without curses)."""
    rss = get_rss_mb()
    ok_chain, audit_cnt, _ = core.audit_log.verify_chain()
    channels = sorted(core.channels.keys()) or ["(none)"]
    usage = core.ai.cost.get_daily_usage()
    providers = ", ".join(p.name for p in core.ai.providers())
    adapters = state_data.get("adapters") or {}

    lines: List[str] = [
        "╔══════════════════════════════════════════════════════╗",
        f"║  VUZBOT v{VERSION} (schema v{SCHEMA_VERSION}) · CYBER DASHBOARD        ║",
        "╠══════════════════════════════════════════════════════╣",
        f"║  RAM RSS   : {rss:.1f} MB   |  Audit chain: {'OK' if ok_chain else 'ERR'} ({audit_cnt} rows)",
        f"║  AI Router : {providers}",
        f"║  AI Today  : {usage['requests']} req · {usage['tokens_total']} tok · ${usage['cost_usd']:.4f}",
        f"║  Channels  : {', '.join(channels)}",
        f"║  RAG Docs  : {core.rag.count()} (FTS5={'ON' if core.rag.fts_enabled else 'LIKE'})",
        f"║  Plugins   : {len(core.plugins.plugins)} loaded",
        f"║  Stats     : ok={core.stats['handled']} denied={core.stats['denied']} err={core.stats['errors']}",
    ]
    if adapters:
        lines.append("╠──────────────────────────────────────────────────────╣")
        for name, info in sorted(adapters.items()):
            mark = "OK" if info.get("ok") else "ERR"
            lines.append(f"║  [{mark:3s}] {name} {info.get('last_error', '')}".rstrip())
    lines.append("╚══════════════════════════════════════════════════════╝")
    return "\n".join(lines)


def run_tui(core: Any, state_data: Dict[str, Any]) -> int:
    """Launch an interactive curses dashboard if available; otherwise print ANSI snapshot."""
    if _curses is None or not os.isatty(0):
        print(render_dashboard_text(core, state_data))
        return 0

    def _draw(stdscr: Any) -> None:
        _curses.curs_set(0)
        stdscr.nodelay(True)
        while True:
            stdscr.erase()
            text = render_dashboard_text(core, state_data) + "\nNhấn 'q' để thoát · Cập nhật mỗi 2s"
            for row, ln in enumerate(text.splitlines()):
                try:
                    stdscr.addstr(row, 0, ln)
                except _curses.error:
                    break
            stdscr.refresh()
            for _ in range(20):
                ch = stdscr.getch()
                if ch in (ord("q"), ord("Q"), 27):
                    return
                time.sleep(0.1)

    _curses.wrapper(_draw)
    return 0
