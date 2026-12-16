"""Tests for VZ TOOL ULTRA v1.0.0 backend diagnostics, host metrics, links, API keys & RSS watchtower."""

from __future__ import annotations

import json
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend.app import VuzBackendApp


class _DemoFeedHandler(BaseHTTPRequestHandler):
    def log_message(self, format: str, *args) -> None:
        return

    def do_GET(self) -> None:
        if self.path == "/redirect-target":
            self.send_response(302)
            self.send_header("Location", "https://example.org/landing")
            self.end_headers()
            return
        if self.path == "/rss.xml":
            xml = b"""<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0">
  <channel>
    <title>Vuz Demo Feed</title>
    <item>
      <title>VZ Tool Ultra 1.0.0 Security Patch</title>
      <link>https://example.org/posts/1</link>
      <pubDate>Tue, 15 Dec 2026 10:00:00 GMT</pubDate>
      <description>Security headers and TLS rollout</description>
    </item>
    <item>
      <title>Random Daily Note</title>
      <link>https://example.org/posts/2</link>
      <pubDate>Tue, 15 Dec 2026 09:00:00 GMT</pubDate>
      <description>Unrelated post</description>
    </item>
  </channel>
</rss>"""
            self.send_response(200)
            self.send_header("Content-Type", "application/rss+xml")
            self.end_headers()
            self.wfile.write(xml)
            return
        if self.path == "/xxe.xml":
            xxe = b"""<?xml version="1.0"?>
<!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
<rss><channel><item><title>&xxe;</title></item></channel></rss>"""
            self.send_response(200)
            self.send_header("Content-Type", "application/xml")
            self.end_headers()
            self.wfile.write(xxe)
            return
        self.send_response(404)
        self.end_headers()


class UltraModulesBackendTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.httpd = ThreadingHTTPServer(("127.0.0.1", 0), _DemoFeedHandler)
        cls.port = cls.httpd.server_address[1]
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.httpd.shutdown()
        cls.httpd.server_close()

    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.tmp.name)
        self.app = VuzBackendApp(self.data_dir, require_local_token=False)
        self.app.allow_loopback_probes_for_test = True
        self.app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")
        st, _, reg = self._call(
            "POST",
            "/api/auth/register",
            {"username": "ultra_tester", "password": "StrongPass#2026", "device_id": "DEV-ULTRA-1"},
        )
        self.assertIn(st, (200, 201), reg)
        self.access_token = reg["access_token"]
        self.auth_hdrs = {"Authorization": f"Bearer {self.access_token}"}

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def _call(
        self,
        method: str,
        path: str,
        body: dict | None = None,
        headers: dict[str, str] | None = None,
    ) -> tuple[int, dict[str, str], dict]:
        req_hdrs = {"Content-Type": "application/json"}
        if headers:
            req_hdrs.update(headers)
        raw = b"" if body is None else json.dumps(body).encode("utf-8")
        st, resp_hdrs, resp_bytes = self.app.handle(method, path, req_hdrs, raw, client_ip="127.0.0.1")
        payload = json.loads(resp_bytes.decode("utf-8"))
        return st, resp_hdrs, payload

    def test_auth_diagnostics_and_version_v1(self) -> None:
        st_h, _, health = self._call("GET", "/api/health")
        self.assertEqual(st_h, 200)
        self.assertEqual(health["version"], "1.0.0")

        st_d0, _, diag0 = self._call("GET", "/api/diagnostics/auth")
        self.assertEqual(st_d0, 200)
        self.assertEqual(diag0["diagnosis_code"], "MISSING_CREDENTIALS")
        self.assertFalse(diag0["token_present"])

        st_d1, _, diag1 = self._call("GET", "/api/diagnostics/auth", headers=self.auth_hdrs)
        self.assertEqual(st_d1, 200)
        self.assertEqual(diag1["diagnosis_code"], "OK")
        self.assertTrue(diag1["token_valid"])

    def test_host_metrics_requires_local_or_admin(self) -> None:
        # Non-loopback regular user blocked with 403
        st_blk, hdrs_blk, body_blk = self.app.handle(
            "GET",
            "/api/system/host-metrics",
            {"Authorization": f"Bearer {self.access_token}"},
            b"",
            client_ip="203.0.113.10",
        )
        self.assertEqual(st_blk, 403, body_blk)

        st_ok, _, metrics = self._call("GET", "/api/system/host-metrics", headers=self.auth_hdrs)
        self.assertEqual(st_ok, 200)
        self.assertGreaterEqual(metrics["cpu_count"], 1)
        self.assertIn("disk", metrics)

    def test_links_ssrf_and_check_lifecycle(self) -> None:
        # Strict default app blocks private/loopback URLs
        strict_app = VuzBackendApp(self.data_dir / "strict", require_local_token=False)
        strict_app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")
        _, _, s_reg = strict_app.handle(
            "POST",
            "/api/auth/register",
            {"Content-Type": "application/json"},
            json.dumps({"username": "strict_user_2", "password": "StrongPass#2026", "device_id": "D2"}).encode("utf-8"),
            client_ip="127.0.0.1",
        )
        tok2 = json.loads(s_reg)["access_token"]
        st_ssrf, _, _ = strict_app.handle(
            "POST",
            "/api/links",
            {"Content-Type": "application/json", "Authorization": f"Bearer {tok2}"},
            json.dumps({"slug": "bad", "target_url": "http://127.0.0.1:8787/admin"}).encode("utf-8"),
            client_ip="127.0.0.1",
        )
        self.assertEqual(st_ssrf, 400)

        target = f"http://127.0.0.1:{self.port}/redirect-target"
        st_c, _, created = self._call(
            "POST",
            "/api/links",
            {"slug": "launch1", "target_url": target, "campaign": "q4"},
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_c, 201)
        lid = created["link"]["id"]

        st_chk, _, checked = self._call("POST", f"/api/links/{lid}/check", {}, headers=self.auth_hdrs)
        self.assertEqual(st_chk, 200)
        self.assertEqual(checked["check"]["http_code"], 302)
        self.assertEqual(checked["link"]["redirect_target"], "https://example.org/landing")

        st_del, _, _ = self._call("DELETE", f"/api/links/{lid}", headers=self.auth_hdrs)
        self.assertEqual(st_del, 200)

    def test_api_keys_hashed_once_and_revoke(self) -> None:
        st_c, _, res = self._call(
            "POST",
            "/api/keys",
            {"label": "CI Webhook", "scope": "webhook", "expires_days": 14},
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_c, 201)
        raw_key = res["key_once"]
        self.assertTrue(raw_key.startswith("vzk_"))
        kid = res["key"]["id"]

        # Listing never exposes full key
        st_l, _, lst = self._call("GET", "/api/keys", headers=self.auth_hdrs)
        self.assertEqual(st_l, 200)
        self.assertNotIn(raw_key, json.dumps(lst))

        st_r, _, _ = self._call("POST", f"/api/keys/{kid}/revoke", {}, headers=self.auth_hdrs)
        self.assertEqual(st_r, 200)
        _, _, lst2 = self._call("GET", "/api/keys", headers=self.auth_hdrs)
        self.assertTrue(lst2["keys"][0]["is_revoked"])

    def test_watchtower_rss_xxe_block_and_purge_all(self) -> None:
        # XXE XML is rejected
        st_x, _, x_created = self._call(
            "POST",
            "/api/watchtower/sources",
            {
                "platform": "rss",
                "handle_or_label": "Bad XXE",
                "feed_url": f"http://127.0.0.1:{self.port}/xxe.xml",
                "keywords": ["root"],
            },
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_x, 201)
        st_xr, _, xr_err = self._call(
            "POST", f"/api/watchtower/sources/{x_created['id']}/refresh", {}, headers=self.auth_hdrs
        )
        self.assertEqual(st_xr, 502)
        self.assertIn("DOCTYPE", xr_err["error"])

        # Valid RSS parsed & keyword matched
        st_a, _, created = self._call(
            "POST",
            "/api/watchtower/sources",
            {
                "platform": "rss",
                "handle_or_label": "Vuz Feed",
                "feed_url": f"http://127.0.0.1:{self.port}/rss.xml",
                "keywords": ["Security", "TLS"],
            },
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_a, 201)
        sid = created["id"]

        st_ref, _, ref = self._call("POST", f"/api/watchtower/sources/{sid}/refresh", {}, headers=self.auth_hdrs)
        self.assertEqual(st_ref, 200)
        self.assertEqual(ref["items_count"], 1)
        self.assertEqual(ref["items"][0]["matched_keywords"], "security, tls")

        # Purge all deletes everything cleanly
        st_p, _, _ = self._call("DELETE", "/api/watchtower/all", headers=self.auth_hdrs)
        self.assertEqual(st_p, 200)
        _, _, after = self._call("GET", "/api/watchtower/sources", headers=self.auth_hdrs)
        self.assertEqual(after["sources"], [])


if __name__ == "__main__":
    unittest.main()
