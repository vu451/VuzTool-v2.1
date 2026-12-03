"""Entrypoint for `python3 -m vuz_termux`."""

from .cli import main

if __name__ == "__main__":
    raise SystemExit(main())
