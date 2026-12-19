"""VuzBot modular Python core package (Phase 1).

Pure Python 3.8+ standard library by default; optional third-party libraries
such as ``cryptography`` are detected dynamically with safe stdlib fallbacks.
"""
from __future__ import annotations

VERSION = "2.0.0"
SCHEMA_VERSION = 2

__all__ = ["VERSION", "SCHEMA_VERSION"]
