#!/usr/bin/env python3
"""Release manifest generator, verifier, backend pusher, and tamper self-test for Vz Tool."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import pathlib
import tempfile
import time
import urllib.error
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


def _download_and_hash(url: str, headers: dict[str, str], timeout: int) -> tuple[int, int, str, str]:
    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            h = hashlib.sha256()
            size = 0
            while True:
                chunk = resp.read(65536)
                if not chunk:
                    break
                h.update(chunk)
                size += len(chunk)
            return int(resp.status), size, h.hexdigest().lower(), ""
    except urllib.error.HTTPError as he:
        return int(he.code), 0, "", f"HTTP {he.code} for {url}"
    except Exception as exc:
        return 0, 0, "", f"Request failed for {url}: {exc}"


def _verify_via_github_release_api(
    repo_slug: str,
    tag_name: str,
    github_token: str,
    assets: list[dict[str, Any]],
    timeout: int,
) -> tuple[bool, bool, list[str]]:
    """Fallback when public download returns 404: inspect repo visibility & verify uploaded assets via GitHub API."""
    api_headers = {
        "User-Agent": "VzTool-Release-Verifier/1.0",
        "Authorization": f"Bearer {github_token}",
        "Accept": "application/vnd.github+json",
    }
    try:
        req_repo = urllib.request.Request(f"https://api.github.com/repos/{repo_slug}", headers=api_headers)
        with urllib.request.urlopen(req_repo, timeout=timeout) as r:
            repo_meta = json.loads(r.read().decode("utf-8"))
        is_private = bool(repo_meta.get("private", False))

        req_rel = urllib.request.Request(
            f"https://api.github.com/repos/{repo_slug}/releases/tags/{tag_name}",
            headers=api_headers,
        )
        with urllib.request.urlopen(req_rel, timeout=timeout) as r:
            rel_meta = json.loads(r.read().decode("utf-8"))
    except Exception as exc:
        return False, False, [f"GitHub API release lookup failed: {exc}"]

    if not is_private:
        return False, False, ["Repository is public but unauthenticated release asset download returned HTTP 404"]

    by_name = {str(a.get("name", "")): a for a in (rel_meta.get("assets") or [])}
    errors: list[str] = []
    for entry in assets:
        name = str(entry.get("name", ""))
        gh_asset = by_name.get(name)
        if not gh_asset or not gh_asset.get("url"):
            errors.append(f"Asset '{name}' missing from GitHub release {tag_name}")
            continue
        dl_headers = {
            "User-Agent": "VzTool-Release-Verifier/1.0",
            "Authorization": f"Bearer {github_token}",
            "Accept": "application/octet-stream",
        }
        status, size, got_sha, err = _download_and_hash(str(gh_asset["url"]), dl_headers, timeout)
        if status != 200:
            errors.append(err or f"API asset download HTTP {status} for {name}")
            continue
        exp_sha = str(entry.get("sha256", "")).strip().lower()
        exp_size = int(entry.get("sizeBytes", 0) or 0)
        if exp_size > 0 and size != exp_size:
            errors.append(f"Size mismatch for {name}: expected {exp_size}, got {size}")
        if exp_sha and got_sha != exp_sha:
            errors.append(f"SHA-256 mismatch for {name}: expected {exp_sha}, got {got_sha}")
    return True, len(errors) == 0, errors


def verify_public_urls(
    manifest: dict[str, Any],
    timeout: int = 30,
    retries: int = 4,
    retry_delay: float = 4.0,
    github_token: str = "",
    repo_slug: str = "",
    tag_name: str = "",
    allow_loopback: bool = False,
) -> tuple[bool, list[str]]:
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
    saw_404 = False
    for entry in assets:
        url = str(entry.get("url", ""))
        is_loopback = url.startswith("http://127.0.0.1") or url.startswith("http://localhost")
        if not (url.startswith("https://") or (allow_loopback and is_loopback)):
            errors.append(f"Non-HTTPS URL: {url}")
            continue
        status = 0
        size = 0
        got_sha = ""
        err = ""
        for attempt in range(max(1, retries)):
            status, size, got_sha, err = _download_and_hash(
                url, {"User-Agent": "VzTool-Release-Verifier/1.0"}, timeout
            )
            if status == 200:
                break
            if status in (0, 404, 429, 500, 502, 503, 504) and attempt + 1 < retries:
                time.sleep(retry_delay)
                continue
            break

        if status != 200:
            if status == 404:
                saw_404 = True
            errors.append(err or f"HTTP {status} for {url}")
            continue
        exp_sha = str(entry.get("sha256", "")).strip().lower()
        exp_size = int(entry.get("sizeBytes", 0) or 0)
        if exp_size > 0 and size != exp_size:
            errors.append(f"Size mismatch for {url}: expected {exp_size}, got {size}")
        if exp_sha and got_sha != exp_sha:
            errors.append(f"SHA-256 mismatch for {url}: expected {exp_sha}, got {got_sha}")

    if errors and saw_404 and github_token and repo_slug and tag_name:
        is_priv, api_ok, api_errors = _verify_via_github_release_api(
            repo_slug=repo_slug,
            tag_name=tag_name,
            github_token=github_token,
            assets=assets,
            timeout=timeout,
        )
        if is_priv and api_ok:
            print(
                f"PRIVATE_REPO_NOTICE: '{repo_slug}' is private so public release URLs return 404; "
                f"all {len(assets)} asset(s) verified byte-for-byte via authenticated GitHub Release API."
            )
            return True, []
        if api_errors:
            errors.extend(api_errors)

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
    import http.server
    import threading

    with tempfile.TemporaryDirectory(prefix="vuz_manifest_test_") as td:
        tmp = pathlib.Path(td)
        apk = tmp / "app-universal-release.apk"
        payload = b"PK\x03\x04VzToolReleasePayload" + os.urandom(2048)
        apk.write_bytes(payload)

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

        # Test verify_public_urls retry logic (1 transient 404 -> 200 OK) & permanent 404 handling
        state = {"hits": 0, "mode": "flaky"}

        class _MockHandler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):  # noqa: N802
                state["hits"] += 1
                if state["mode"] == "flaky" and state["hits"] == 1:
                    self.send_response(404)
                    self.end_headers()
                    return
                if state["mode"] == "missing":
                    self.send_response(404)
                    self.end_headers()
                    return
                self.send_response(200)
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            def log_message(self, format, *args):  # noqa: A002
                return

        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _MockHandler)
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        try:
            port = srv.server_address[1]
            local_manifest = json.loads(json.dumps(manifest))
            local_manifest["assets"]["universal"]["url"] = f"http://127.0.0.1:{port}/app-universal-release.apk"
            local_manifest["apkUrl"] = local_manifest["assets"]["universal"]["url"]
            retry_ok, retry_errs = verify_public_urls(
                local_manifest, retries=3, retry_delay=0.05, allow_loopback=True
            )
            assert retry_ok, f"Expected flaky 404->200 retry to pass: {retry_errs}"

            state["mode"] = "missing"
            miss_ok, miss_errs = verify_public_urls(
                local_manifest, retries=2, retry_delay=0.02, allow_loopback=True
            )
            assert not miss_ok and miss_errs, "Expected permanent 404 to fail cleanly without traceback"
        finally:
            srv.shutdown()
            srv.server_close()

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
        gh_tok = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN") or ""
        ok, errors = verify_public_urls(
            manifest,
            github_token=gh_tok.strip(),
            repo_slug=args.repo,
            tag_name=args.tag,
        )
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
