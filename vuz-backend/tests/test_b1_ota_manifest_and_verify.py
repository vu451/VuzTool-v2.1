"""B1 OTA release manifest import, CI token verification, and APK URL SHA-256 verifier tests."""

from __future__ import annotations

import hashlib
import http.server
import json
import os
import sys
import tempfile
import threading
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend.app import VuzBackendApp


class B1OtaManifestAndVerifyTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.app = VuzBackendApp(Path(self.tmp.name))
        self.app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")
        self.prev_ci_tok = os.environ.get("VUZ_CI_OTA_TOKEN")
        os.environ["VUZ_CI_OTA_TOKEN"] = "ci_test_ota_token_9988"

    def tearDown(self) -> None:
        if self.prev_ci_tok is None:
            os.environ.pop("VUZ_CI_OTA_TOKEN", None)
        else:
            os.environ["VUZ_CI_OTA_TOKEN"] = self.prev_ci_tok
        self.tmp.cleanup()

    def _call(self, method: str, path: str, body: dict | None = None, token: str | None = None, extra_headers: dict[str, str] | None = None) -> tuple[int, dict]:
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if extra_headers:
            headers.update(extra_headers)
        raw = b"" if body is None else json.dumps(body).encode("utf-8")
        st, _, resp = self.app.handle(method, path, headers, raw, client_ip="127.0.0.1")
        return st, json.loads(resp.decode("utf-8"))

    def _login_super_admin(self) -> str:
        st, res = self._call(
            "POST",
            "/api/auth/login",
            {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "ADMIN-TEST"},
        )
        self.assertEqual(st, 200)
        return res["access_token"]

    def test_import_manifest_via_ci_token_and_rejects_bad_inputs(self) -> None:
        good_sha = hashlib.sha256(b"dummy-release-apk-bytes").hexdigest()
        signer_sha = "a" * 64
        manifest = {
            "channel": "Stable",
            "versionName": "3.0.0",
            "versionCode": 5,
            "minVersionCode": 3,
            "apkUrl": "https://github.com/vu451/VuzTool-v2.1/releases/download/v3.0.0/app-universal-release.apk",
            "sha256": good_sha,
            "signerCertSha256": signer_sha,
            "sizeBytes": 21,
            "minSdk": 26,
            "mandatory": False,
            "releaseNotesVi": "Phat hanh 3.0.0",
        }

        # Wrong CI token -> 401
        st_bad_tok, _ = self._call(
            "POST",
            "/api/admin/ota/import-manifest",
            manifest,
            extra_headers={"X-Vuz-Ci-Token": "wrong_token"},
        )
        self.assertEqual(st_bad_tok, 401)

        # Debug APK URL -> 400
        bad_dbg = dict(manifest)
        bad_dbg["apkUrl"] = "https://example.com/app-arm64-v8a-debug.apk"
        st_dbg, res_dbg = self._call(
            "POST",
            "/api/admin/ota/import-manifest",
            bad_dbg,
            extra_headers={"X-Vuz-Ci-Token": "ci_test_ota_token_9988"},
        )
        self.assertEqual(st_dbg, 400)
        self.assertEqual(res_dbg["code"], "DEBUG_APK_FORBIDDEN")

        # Invalid sha256 -> 400
        bad_sha = dict(manifest)
        bad_sha["sha256"] = "not_64_hex"
        st_sha, res_sha = self._call(
            "POST",
            "/api/admin/ota/import-manifest",
            bad_sha,
            extra_headers={"X-Vuz-Ci-Token": "ci_test_ota_token_9988"},
        )
        self.assertEqual(st_sha, 400)
        self.assertEqual(res_sha["code"], "INVALID_SHA256")

        # Valid CI manifest import -> 200 & reflected in /api/ota/update.json
        st_ok, res_ok = self._call(
            "POST",
            "/api/admin/ota/import-manifest",
            manifest,
            extra_headers={"X-Vuz-Ci-Token": "ci_test_ota_token_9988"},
        )
        self.assertEqual(st_ok, 200)
        self.assertTrue(res_ok["ok"])
        self.assertEqual(res_ok["version_code"], 5)

        st_upd, upd = self._call("GET", "/api/ota/update.json?channel=Stable")
        self.assertEqual(st_upd, 200)
        self.assertEqual(upd["latestVersion"], "3.0.0")
        self.assertEqual(upd["latestVersionCode"], 5)
        self.assertEqual(upd["sha256"], good_sha)
        self.assertEqual(upd["signerCertSha256"], signer_sha)
        self.assertEqual(upd["sizeBytes"], 21)

    def test_verify_ota_release_url_detects_match_and_mismatch_and_updates_overview_setup(self) -> None:
        apk_bytes = b"PK\x03\x04VUZ_RELEASE_MOCK_APK_CONTENT"
        good_sha = hashlib.sha256(apk_bytes).hexdigest()

        class ApkMockHandler(http.server.BaseHTTPRequestHandler):
            payload = apk_bytes

            def do_GET(self):  # noqa: N802
                self.send_response(200)
                self.send_header("Content-Type", "application/vnd.android.package-archive")
                self.send_header("Content-Length", str(len(self.payload)))
                self.end_headers()
                self.wfile.write(self.payload)

            def log_message(self, format, *args):  # noqa: A002
                return

        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), ApkMockHandler)
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        try:
            admin_tok = self._login_super_admin()
            port = srv.server_address[1]
            manifest = {
                "channel": "Stable",
                "versionName": "3.0.0",
                "versionCode": 5,
                "apkUrl": f"http://127.0.0.1:{port}/app-universal-release.apk",
                "sha256": good_sha,
                "sizeBytes": len(apk_bytes),
                "minSdk": 26,
            }
            st_imp, _ = self._call("POST", "/api/admin/ota/import-manifest", manifest, token=admin_tok)
            self.assertEqual(st_imp, 200)

            st_ver, res_ver = self._call("POST", "/api/admin/ota/verify-url", {"channel": "Stable"}, token=admin_tok)
            self.assertEqual(st_ver, 200)
            self.assertTrue(res_ver["ok"])
            self.assertEqual(res_ver["actual_sha256"], good_sha)

            st_ov, res_ov = self._call("GET", "/api/admin/overview", token=admin_tok)
            self.assertEqual(st_ov, 200)
            setup = res_ov["setup"]
            self.assertTrue(setup["has_super_admin"])
            self.assertTrue(setup["ota_sha256_valid"])
            self.assertTrue(setup["ota_verify_ok"])

            # Mutate served APK bytes -> verifier must report ok=False
            ApkMockHandler.payload = b"CORRUPTED_APK_BYTES"
            st_bad, res_bad = self._call("POST", "/api/admin/ota/verify-url", {"channel": "Stable"}, token=admin_tok)
            self.assertEqual(st_bad, 200)
            self.assertFalse(res_bad["ok"])
        finally:
            srv.shutdown()
            srv.server_close()


if __name__ == "__main__":
    unittest.main()
