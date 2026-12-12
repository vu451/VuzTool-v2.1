"""Gear + V Cyberpunk ANSI branding and color helpers (no slogan)."""

from __future__ import annotations

import os
import sys

from . import __version__

USE_COLOR = sys.stdout.isatty() and os.environ.get("NO_COLOR", "") == ""

CYAN = "\033[96m" if USE_COLOR else ""
VIOLET = "\033[95m" if USE_COLOR else ""
GREEN = "\033[92m" if USE_COLOR else ""
AMBER = "\033[93m" if USE_COLOR else ""
RED = "\033[91m" if USE_COLOR else ""
DIM = "\033[2m" if USE_COLOR else ""
BOLD = "\033[1m" if USE_COLOR else ""
RESET = "\033[0m" if USE_COLOR else ""

GEAR_V_ASCII = r"""
       .-''''''-.          __     __           _____           _
    .-'  .----.  '-.       \ \   / /   _ ____ |_   _|__   ___ | |
   /   .' \  / '.   \       \ \ / / | | |_  /   | |/ _ \ / _ \| |
  |   /    \/    \   |       \ V /| |_| |/ /    | | (_) | (_) | |
  |  |  \      /  |  |        \_/  \__,_/___|   |_|\___/ \___/|_|
   \  '. \    / .'  /
    '-.  '----'  .-'        [ TERMUX EDITION • v""" + __version__ + r""" • ECOSYSTEM ]
       '-.____.-'
""".strip("\n")


def print_banner() -> None:
    print(f"{CYAN}{GEAR_V_ASCII}{RESET}\n")


def status_line(label: str, value: str, color: str = CYAN) -> str:
    return f"  {BOLD}{color}{label:<22}{RESET} {value}"
