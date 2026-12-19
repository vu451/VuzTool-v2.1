"""ASCII sparkline and safe HTML monitoring report generators."""
from __future__ import annotations

import html
import time
from typing import Any, Dict, List, Optional, Sequence

_SPARK_CHARS = "▁▂▃▄▅▆▇█"


def ascii_sparkline(values: Sequence[float]) -> str:
    """Render a compact Unicode sparkline for latency or uptime series."""
    nums = [float(v) for v in values]
    if not nums:
        return ""
    lo, hi = min(nums), max(nums)
    span = hi - lo
    if span <= 0:
        return _SPARK_CHARS[0] * len(nums)
    out = []
    for v in nums:
        idx = int(round(((v - lo) / span) * (len(_SPARK_CHARS) - 1)))
        idx = max(0, min(len(_SPARK_CHARS) - 1, idx))
        out.append(_SPARK_CHARS[idx])
    return "".join(out)


def render_text_report(checks: List[Dict[str, Any]], latencies: Optional[Sequence[float]] = None) -> str:
    """Build a compact plain-text report suitable for Telegram/Zalo alerts."""
    ok_cnt = sum(1 for c in checks if c.get("ok"))
    lines = [f"📡 Báo cáo giám sát ({ok_cnt}/{len(checks)} OK) · {time.strftime('%Y-%m-%d %H:%M')}"]
    for c in checks:
        mark = "✅" if c.get("ok") else "❌"
        target = c.get("url") or c.get("host") or "-"
        detail = f"{c.get('status', '')} {c.get('latency_ms', 0)}ms".strip()
        if c.get("error"):
            detail = str(c["error"])
        lines.append(f"{mark} {target} — {detail}")
    if latencies:
        lines.append("Độ trễ: " + ascii_sparkline(latencies))
    return "\n".join(lines)


def render_html_report(checks: List[Dict[str, Any]], title: str = "VuzBot Status Report") -> str:
    """Render an escaped static HTML monitoring report (zero untrusted HTML injection)."""
    rows = []
    for c in checks:
        status_txt = "OK" if c.get("ok") else "FAIL"
        cls = "ok" if c.get("ok") else "fail"
        target = html.escape(str(c.get("url") or c.get("host") or "-"))
        detail = html.escape(str(c.get("error") or f"HTTP {c.get('status', '-')} · {c.get('latency_ms', 0)} ms"))
        rows.append(f"<tr><td>{target}</td><td class='{cls}'>{status_txt}</td><td>{detail}</td></tr>")
    esc_title = html.escape(title)
    return (
        f"<!DOCTYPE html><html lang='vi'><head><meta charset='utf-8'><title>{esc_title}</title>"
        "<style>body{background:#070B16;color:#E6EEF8;font-family:system-ui,sans-serif;padding:20px}"
        "table{width:100%;border-collapse:collapse}th,td{padding:10px;border-bottom:1px solid #1E293B;text-align:left}"
        ".ok{color:#34D399;font-weight:700}.fail{color:#FB7185;font-weight:700}</style></head>"
        f"<body><h1>{esc_title}</h1><table><thead><tr><th>Target</th><th>Status</th><th>Detail</th></tr></thead>"
        f"<tbody>{''.join(rows)}</tbody></table></body></html>"
    )
