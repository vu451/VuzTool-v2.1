#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""VuzBot v2 CLI launcher delegating to the modular ``vuzbot`` package."""
from __future__ import annotations

import os
import sys

_HERE = os.path.dirname(os.path.abspath(__file__))
if _HERE not in sys.path:
    sys.path.insert(0, _HERE)

from vuzbot import SCHEMA_VERSION, VERSION  # noqa: E402
from vuzbot.cli import Runtime, main  # noqa: E402
from vuzbot.core import Core, State  # noqa: E402
from vuzbot.gateway import Gateway  # noqa: E402
from vuzbot.utils.config import (  # noqa: E402
    DEFAULT_CONFIG,
    HOME,
    deep_merge,
    load_config,
    resolve_secret,
    write_private_json,
)

__all__ = [
    "Core",
    "DEFAULT_CONFIG",
    "Gateway",
    "HOME",
    "Runtime",
    "SCHEMA_VERSION",
    "State",
    "VERSION",
    "deep_merge",
    "load_config",
    "main",
    "resolve_secret",
    "write_private_json",
]

if __name__ == "__main__":
    sys.exit(main())
