#!/usr/bin/env python3
"""Release manifest generator, verifier, backend pusher, and tamper self-test for Vz Tool."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import pathlib
import tempfile
import urllib.request
from datetime import datetime, timezone
from typing import Any


def sha256_file(path: pathlib.Path) -> tuple[str, int]:
    h = hashlib.sha256()
    total = 0
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(65536)
            if not chunk:
                break
            h.update(chunk)
            total += len(chunk)
    return h.hexdigest().lower(), total


def detect_abi(filename: str) -> str:
    lname = filename.lower()
    for abi in ("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal"):
        if abi in lname:
            return abi
    return "universal"


def generate_manifest(
    apks_dir: pathlib.Path,
    *,
    version_name: str,
    version_code: int,
    channel: str,
    repo_slug: str,
    tag_name: str,
    signer_cert_sha256: str = "",
    min_sdk: int = 26,
    min_version_code: int = 1,
    mandatory: bool = False,
    git_sha: str = "",
    notes_vi: str = "",
    notes_en: str = "",
) -> dict[str, Any]:
    apks = sorted(
        p
        for p in apks_dir.glob("*.apk")
        if p.is_file() and "debug" not in p.name.lower() and "unsigned" not in p.name.lower()
    )
    if not apks:
        raise RuntimeError(f"No signed release APKs found in {apks_dir}")

    norm_signer = signer_cert_sha256.strip().replace(":", "").lower()
    assets_map: dict[str, dict[str, Any]] = {}
    sums_lines: list[str] = []
    default_asset: dict[str, Any] | None = None

    for apk in apks:
        digest, size_bytes = sha256_file(apk)
        abi = detect_abi(apk.name)
        url = f"https://github.com/{repo_slug}/releases/download/{tag_name}/{apk.name}"
        entry = {
            "name": apk.name,
            "abi": abi,
            "url": url,
            "sha256": digest,
            "sizeBytes": size_bytes,
            "signerCertSha256": norm_signer,
        }
        assets_map[abi] = entry
        sums_lines.append(f"{digest}  {apk.name}")
        if default_asset is None and abi in ("universal", "arm64-v8a"):
            default_asset = entry

    if default_asset is None:
        default_asset = next(iter(assets_map.values()))

    built_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    manifest: dict[str, Any] = {
        "schemaVersion": 1,
        "app": "Vz Tool",
        "version": version_name,
        "versionName": version_name,
        "versionCode": int(version_code),
        "channel": channel,
        "file": default_asset["name"],
        "apkUrl": default_asset["url"],
        "sizeBytes": default_asset["sizeBytes"],
        "sha256": default_asset["sha256"],
        "signerCertSha256": norm_signer,
        "minSdk": int(min_sdk),
        "minVersionCode": int(min_version_code),
        "mandatory": bool(mandatory),
        "abis": list(assets_map.keys()),
        "builtAt": built_at,
        "gitSha": git_sha,
        "releaseNotesVi": notes_vi,
        "releaseNotesEn": notes_en or notes_vi,
        "assets": assets_map,
    }
    return {
        "manifest": manifest,
        "sha256sums": "\n".join(sums_lines) + "\n",
    }


def verify_file_against_manifest(manifest: dict[str, Any], apk_path: pathlib.Path) -> tuple[bool, str]:
    if not apk_path.is_file():
        return False, f"File does not exist: {apk_path}"
    actual_sha, actual_size = sha256_file(apk_path)

    matched_entry: dict[str, Any] | None = None
    for entry in (manifest.get("assets") or {}).values():
        if entry.get("name") == apk_path.name:
            matched_entry = entry
            break
    if matched_entry is None and manifest.get("file") == apk_path.name:
        matched_entry = manifest
    if matched_entry is None:
        return False, f"No manifest entry for {apk_path.name}"

    expected_sha = str(matched_entry.get("sha256", "")).strip().lower()
    expected_size = int(matched_entry.get("sizeBytes", 0) or 0)
    if expected_size > 0 and actual_size != expected_size:
        return False, f"Size mismatch for {apk_path.name}: expected {expected_size}, got {actual_size}"
    if not expected_sha or actual_sha != expected_sha:
        return False, f"SHA-256 mismatch for {apk_path.name}: expected {expected_sha}, got {actual_sha}"
    return True, f"Verified {apk_path.name} ({actual_size} bytes, sha256={actual_sha[:12]}...)"


def verify_public_urls(manifest: dict[str, Any], timeout: int = 30) -> tuple[bool, list[str]]:
    errors: list[str] = []
    assets = list((manifest.get("assets") or {}).values())
    if not assets and manifest.get("apkUrl"):
        assets = [
            {
                "name": manifest.get("file", "release.apk"),
                "url": manifest["apkUrl"],
                "sha256": manifest.get("sha256", ""),
                "sizeBytes": manifest.get("sizeBytes", 0),
            }
        ]
    for entry in assets:
        url = str(entry.get("url", ""))
        if not url.startswith("https://"):
            errors.append(f"Non-HTTPS URL: {url}")
            continue
        req = urllib.request.Request(url, headers={"User-Agent": "VzTool-Release-Verifier/1.0"})
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            if resp.status != 200:
                errors.append(f"HTTP {resp.status} for {url}")
                continue
            h = hashlib.sha256()
            size = 0
            while True:
                chunk = resp.read(65536)
                if not chunk:
                    break
                h.update(chunk)
                size += len(chunk)
            got_sha = h.hexdigest().lower()
            exp_sha = str(entry.get("sha256", "")).strip().lower()
            exp_size = int(entry.get("sizeBytes", 0) or 0)
            if exp_size > 0 and size != exp_size:
                errors.append(f"Size mismatch for {url}: expected {exp_size}, got {size}")
            if exp_sha and got_sha != exp_sha:
                errors.append(f"SHA-256 mismatch for {url}: expected {exp_sha}, got {got_sha}")
    return len(errors) == 0, errors


def push_manifest_to_backend(manifest: dict[str, Any], backend_url: str, ci_token: str) -> dict[str, Any]:
    endpoint = backend_url.rstrip("/") + "/api/admin/ota/import-manifest"
    payload = json.dumps(manifest).encode("utf-8")
    req = urllib.request.Request(
        endpoint,
        data=payload,
        method="POST",
        headers={
            "Content-Type": "application/json",
            "X-Vuz-Ci-Token": ci_token,
            "User-Agent": "VzTool-CI-Publisher/1.0",
        },
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def run_self_test() -> int:
    with tempfile.TemporaryDirectory(prefix="vuz_manifest_test_") as td:
        tmp = pathlib.Path(td)
        apk = tmp / "app-universal-release.apk"
        apk.write_bytes(b"PK\x03\x04VzToolReleasePayload" + os.urandom(2048))

        generated = generate_manifest(
            tmp,
            version_name="3.0.0",
            version_code=5,
            channel="Stable",
            repo_slug="vu451/VuzTool-v2.1",
            tag_name="v3.0.0",
            signer_cert_sha256="a" * 64,
            git_sha="testsha",
            notes_vi="Release notes test",
        )
        manifest = generated["manifest"]
        ok, msg = verify_file_against_manifest(manifest, apk)
        assert ok, f"Expected valid APK to pass: {msg}"

        # Flip 1 byte and verify tamper detection catches it immediately
        raw = bytearray(apk.read_bytes())
        raw[-1] ^= 0xFF
        apk.write_bytes(bytes(raw))
        tamper_ok, tamper_msg = verify_file_against_manifest(manifest, apk)
        assert not tamper_ok, "1-byte tampered APK MUST fail verification"
        print(f"SELF_TEST_OK: valid passed ({msg}); 1-byte tamper rejected ({tamper_msg})")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Vz Tool release manifest helper")
    parser.add_argument("--self-test", action="store_true", help="Run offline generation and 1-byte tamper test")
    parser.add_argument("--generate-dir", type=pathlib.Path, help="Directory with signed release APKs")
    parser.add_argument("--out-manifest", type=pathlib.Path, help="Output release-manifest.json path")
    parser.add_argument("--out-update-json", type=pathlib.Path, help="Output update.json path")
    parser.add_argument("--out-sums", type=pathlib.Path, help="Output SHA256SUMS.txt path")
    parser.add_argument("--version-name", default="3.0.0")
    parser.add_argument("--version-code", type=int, default=5)
    parser.add_argument("--channel", default="Stable")
    parser.add_argument("--repo", default="vu451/VuzTool-v2.1")
    parser.add_argument("--tag", default="v3.0.0")
    parser.add_argument("--signer-sha256", default="")
    parser.add_argument("--git-sha", default="")
    parser.add_argument("--notes-file", type=pathlib.Path)
    parser.add_argument("--verify-urls", type=pathlib.Path, help="Verify public HTTPS assets in manifest file")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if args.verify_urls:
        manifest = json.loads(args.verify_urls.read_text(encoding="utf-8"))
        ok, errors = verify_public_urls(manifest)
        if not ok:
            print("PUBLIC_URL_VERIFY_FAILED:", "; ".join(errors))
            return 1
        print("PUBLIC_URL_VERIFY_OK")
        return 0

    if args.generate_dir:
        notes = args.notes_file.read_text(encoding="utf-8").strip() if args.notes_file and args.notes_file.is_file() else ""
        res = generate_manifest(
            args.generate_dir,
            version_name=args.version_name,
            version_code=args.version_code,
            channel=args.channel,
            repo_slug=args.repo,
            tag_name=args.tag,
            signer_cert_sha256=args.signer_sha256,
            git_sha=args.git_sha,
            notes_vi=notes,
            notes_en=notes,
        )
        manifest_text = json.dumps(res["manifest"], ensure_ascii=False, indent=2) + "\n"
        if args.out_manifest:
            args.out_manifest.write_text(manifest_text, encoding="utf-8")
        if args.out_update_json:
            args.out_update_json.write_text(manifest_text, encoding="utf-8")
        if args.out_sums:
            args.out_sums.write_text(res["sha256sums"], encoding="utf-8")
        for apk in args.generate_dir.glob("*.apk"):
            if "debug" in apk.name.lower() or "unsigned" in apk.name.lower():
                continue
            ok, msg = verify_file_against_manifest(res["manifest"], apk)
            if not ok:
                print(f"::error::{msg}")
                return 1
            print(msg)
        return 0

    parser.print_help()
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
