"""Vuz Tool Unified Backend Package."""

from __future__ import annotations

import re
from pathlib import Path


def _resolve_version() -> str:
    for parent in Path(__file__).resolve().parents:
        props = parent / "gradle.properties"
        if props.is_file():
            text = props.read_text(encoding="utf-8", errors="ignore")
            m = re.search(r"^\s*VUZ_VERSION_NAME\s*=\s*([^\s#]+)", text, re.MULTILINE)
            if m:
                return m.group(1).strip()
    return "3.0.0"


__version__ = _resolve_version()
