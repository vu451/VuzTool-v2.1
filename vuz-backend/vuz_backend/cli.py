"""CLI utilities for Vuz Unified Backend (Super Admin init, stats, DB backup & restore)."""

from __future__ import annotations

import argparse
import getpass
import hashlib
import hmac
import json
import os
import shutil
import sqlite3
import sys
import time
from pathlib import Path

from .db import Database
from .security import USERNAME_RE, password_problem


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def backup_sqlite_db(db_path: Path, out_path: Path) -> dict[str, object]:
    """Creates an online consistent SQLite snapshot + `.sha256` sidecar."""
    if not db_path.exists():
        raise FileNotFoundError(f"Source database does not exist: {db_path}")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_out = out_path.with_name(f".{out_path.name}.tmp")
    if tmp_out.exists():
        tmp_out.unlink()

    src_conn = sqlite3.connect(str(db_path))
    try:
        dst_conn = sqlite3.connect(str(tmp_out))
        try:
            src_conn.backup(dst_conn)
            integrity = dst_conn.execute("PRAGMA integrity_check").fetchone()
            if not integrity or integrity[0].lower() != "ok":
                raise RuntimeError(f"Snapshot integrity check failed: {integrity}")
        finally:
            dst_conn.close()
    finally:
        src_conn.close()

    os.replace(tmp_out, out_path)
    digest = _sha256_file(out_path)
    sidecar = Path(f"{out_path}.sha256")
    sidecar.write_text(f"{digest}  {out_path.name}\n", encoding="utf-8")
    return {
        "ok": True,
        "backup": str(out_path),
        "sha256_file": str(sidecar),
        "sha256": digest,
        "size_bytes": out_path.stat().st_size,
    }


def restore_sqlite_db(
    db_path: Path,
    in_path: Path,
    expected_sha256: str = "",
    skip_sha256: bool = False,
) -> dict[str, object]:
    """Verifies checksum & integrity, snapshots existing DB, and restores safely."""
    if not in_path.exists() or in_path.stat().st_size == 0:
        raise FileNotFoundError(f"Backup file missing or empty: {in_path}")

    actual_sha = _sha256_file(in_path)
    sidecar = Path(f"{in_path}.sha256")
    wanted_sha = expected_sha256.strip().lower()
    if not wanted_sha and not skip_sha256 and sidecar.exists():
        first_token = sidecar.read_text(encoding="utf-8").strip().split()[0].lower()
        wanted_sha = first_token

    if wanted_sha and not hmac.compare_digest(actual_sha, wanted_sha):
        raise ValueError(f"SHA-256 mismatch for backup {in_path.name}: expected {wanted_sha}, got {actual_sha}")

    # Verify backup file is valid SQLite with expected schema before replacing live DB
    chk = sqlite3.connect(f"file:{in_path}?mode=ro", uri=True)
    try:
        res = chk.execute("PRAGMA integrity_check").fetchone()
        if not res or res[0].lower() != "ok":
            raise RuntimeError(f"Backup SQLite integrity_check failed: {res}")
        tbl = chk.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='users'").fetchone()
        if tbl is None:
            raise RuntimeError("Backup database does not contain required 'users' table")
    finally:
        chk.close()

    db_path.parent.mkdir(parents=True, exist_ok=True)
    pre_restore_bak = ""
    if db_path.exists():
        ts = int(time.time())
        bak_path = db_path.with_name(f"{db_path.name}.pre-restore-{ts}.bak")
        backup_sqlite_db(db_path, bak_path)
        pre_restore_bak = str(bak_path)

    tmp_live = db_path.with_name(f".{db_path.name}.restore.tmp")
    if tmp_live.exists():
        tmp_live.unlink()
    shutil.copy2(in_path, tmp_live)
    os.replace(tmp_live, db_path)
    for suffix in ("-wal", "-shm"):
        side = Path(f"{db_path}{suffix}")
        if side.exists():
            side.unlink()

    return {
        "ok": True,
        "restored_to": str(db_path),
        "restored_from": str(in_path),
        "sha256": actual_sha,
        "pre_restore_backup": pre_restore_bak,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="vuz-backend-cli", description="Vuz Tool Server CLI")
    parser.add_argument("--db", default=os.environ.get("VUZ_DB_PATH", "data/vuz_backend.db"))
    sub = parser.add_subparsers(dest="cmd", required=True)

    sa = sub.add_parser("init-super-admin", help="Initialize the single Super Admin account securely")
    sa.add_argument("--username", default=os.environ.get("VUZ_SUPERADMIN_USER", ""))
    sa.add_argument("--password", default=os.environ.get("VUZ_SUPERADMIN_PASS", ""))

    sub.add_parser("stats", help="Print database summary counts")

    bk = sub.add_parser("backup-db", help="Create a consistent SQLite snapshot with SHA-256 sidecar")
    bk.add_argument("--out", required=True, help="Output backup file path")

    rs = sub.add_parser("restore-db", help="Verify SHA-256 & integrity_check and restore SQLite DB")
    rs.add_argument("--input", required=True, help="Input backup file path")
    rs.add_argument("--sha256", default="", help="Optional expected SHA-256 hex")
    rs.add_argument("--skip-sha256", action="store_true", help="Skip reading .sha256 sidecar")

    args = parser.parse_args(argv)
    db_path = Path(args.db)

    if args.cmd == "backup-db":
        try:
            res = backup_sqlite_db(db_path, Path(args.out))
            print(json.dumps(res, indent=2))
            return 0
        except Exception as exc:
            print(f"ERROR: {exc}", file=sys.stderr)
            return 1

    if args.cmd == "restore-db":
        try:
            res = restore_sqlite_db(
                db_path=db_path,
                in_path=Path(args.input),
                expected_sha256=args.sha256,
                skip_sha256=args.skip_sha256,
            )
            print(json.dumps(res, indent=2))
            return 0
        except Exception as exc:
            print(f"ERROR: {exc}", file=sys.stderr)
            return 2

    db = Database(db_path)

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
