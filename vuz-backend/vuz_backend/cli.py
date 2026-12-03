"""CLI utilities for Vuz Unified Backend (Super Admin init & maintenance)."""

from __future__ import annotations

import argparse
import getpass
import json
import os
import sys
from pathlib import Path

from .db import Database
from .security import USERNAME_RE, password_problem


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="vuz-backend-cli", description="Vuz Tool Server CLI")
    parser.add_argument("--db", default=os.environ.get("VUZ_DB_PATH", "data/vuz_backend.db"))
    sub = parser.add_subparsers(dest="cmd", required=True)

    sa = sub.add_parser("init-super-admin", help="Initialize the single Super Admin account securely")
    sa.add_argument("--username", default=os.environ.get("VUZ_SUPERADMIN_USER", ""))
    sa.add_argument("--password", default=os.environ.get("VUZ_SUPERADMIN_PASS", ""))

    sub.add_parser("stats", help="Print database summary counts")

    args = parser.parse_args(argv)
    db = Database(Path(args.db))

    if args.cmd == "init-super-admin":
        user = args.username.strip() or input("Super Admin username: ").strip()
        if not USERNAME_RE.match(user):
            print("ERROR: Username must be 3-32 alphanumeric/underscore/dot chars.", file=sys.stderr)
            return 2
        pw = args.password or getpass.getpass("Super Admin password: ")
        prob = password_problem(pw, user)
        if prob:
            print(f"ERROR: {prob}", file=sys.stderr)
            return 2
        try:
            res = db.bootstrap_super_admin(user, pw)
            print(json.dumps({"ok": True, **res}, indent=2))
            return 0
        except Exception as exc:
            print(f"ERROR: {exc}", file=sys.stderr)
            return 1

    if args.cmd == "stats":
        with db.connect() as conn:
            out = {
                table: conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]
                for table in ("users", "user_licenses", "payment_requests", "plugins", "audit_logs")
            }
        print(json.dumps(out, indent=2))
        return 0
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
