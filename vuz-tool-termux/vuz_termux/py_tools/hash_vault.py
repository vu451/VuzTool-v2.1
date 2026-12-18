#!/usr/bin/env python3
"""Vuz HashVault v1.0.0 — Pure Python stdlib SHA-256 checksum & duplicate file auditor."""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from collections import defaultdict
from pathlib import Path
from typing import Any, Dict, List

VERSION = "1.0.0"


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def audit_path(target: Path, max_files: int = 500) -> Dict[str, Any]:
    if not target.exists():
        return {"ok": False, "tool": "hash_vault", "version": VERSION, "error": f"Path not found: {target}"}
    if target.is_file():
        digest = _sha256_file(target)
        return {
            "ok": True,
            "tool": "hash_vault",
            "version": VERSION,
            "target": str(target),
            "files_scanned": 1,
            "duplicates": [],
            "entries": [{"path": str(target), "size": target.stat().st_size, "sha256": digest}],
        }

    entries: List[Dict[str, Any]] = []
    by_hash: Dict[str, List[str]] = defaultdict(list)
    for fp in sorted(target.rglob("*")):
        if not fp.is_file() or "__pycache__" in fp.parts:
            continue
        if len(entries) >= max_files:
            break
        try:
            digest = _sha256_file(fp)
            entries.append({"path": str(fp.relative_to(target)), "size": fp.stat().st_size, "sha256": digest})
            by_hash[digest].append(str(fp.relative_to(target)))
        except OSError:
            continue

    dupes = [{"sha256": h, "files": paths} for h, paths in by_hash.items() if len(paths) > 1]
    return {
        "ok": True,
        "tool": "hash_vault",
        "version": VERSION,
        "target": str(target),
        "files_scanned": len(entries),
        "duplicate_groups": len(dupes),
        "duplicates": dupes,
        "entries": entries[:50],
    }


def main(argv: List[str] | None = None) -> int:
    p = argparse.ArgumentParser(prog="hash_vault.py", description="SHA-256 integrity & duplicate file auditor")
    p.add_argument("--path", default=".", help="File or directory to audit")
    p.add_argument("--max-files", type=int, default=500, help="Max files to scan")
    p.add_argument("--json", action="store_true", help="Output JSON")
    p.add_argument("--version", action="store_true", help="Show version")
    args = p.parse_args(argv)
    if args.version:
        if args.json:
            print(json.dumps({"ok": True, "tool": "hash_vault", "version": VERSION}))
        else:
            print(f"hash_vault {VERSION}")
        return 0
    res = audit_path(Path(args.path).expanduser(), max_files=max(1, min(args.max_files, 5000)))
    if args.json:
        print(json.dumps(res, indent=2, ensure_ascii=False))
    else:
        if not res.get("ok"):
            print(res.get("error", "Error"), file=sys.stderr)
            return 1
        print(f"HashVault v{VERSION} -> {res['target']} ({res['files_scanned']} files, {res['duplicate_groups']} duplicate groups)")
        for e in res["entries"][:15]:
            print(f"  {e['sha256'][:12]}...  {e['path']} ({e['size']}B)")
    return 0 if res.get("ok") else 1


if __name__ == "__main__":
    sys.exit(main())
