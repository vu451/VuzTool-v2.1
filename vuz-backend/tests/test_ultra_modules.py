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
        if self.path == "/inspect-page":
            html = b'<html><head><meta name="generator" content="VuzWeb 1.1"></head><body><img src="http://cdn.example.org/a.png"></body></html>'
            self.send_response(200)
            self.send_header("Content-Type", "text/html")
            self.send_header("Strict-Transport-Security", "max-age=31536000")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Server", "VuzTestHTTP/1.1")
            self.send_header("Set-Cookie", "sid=abc; HttpOnly; SameSite=Strict")
            self.end_headers()
            self.wfile.write(html)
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
        self.assertEqual(health["version"], "1.1.1")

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

    def test_web_inspect_staging_echo_exports_and_runtimes(self) -> None:
        st_echo, _, echo = self._call("GET", "/api/staging/echo")
        self.assertEqual(st_echo, 200)
        self.assertEqual(echo["echo"], "vuz-staging")

        st_hm, _, hm = self._call("GET", "/api/system/host-metrics", headers=self.auth_hdrs)
        self.assertEqual(st_hm, 200)
        self.assertIn("runtimes", hm)
        self.assertIn("python3", hm["runtimes"])

        # Web inspector returns score, findings, and tech hints
        st_ins, _, ins = self._call(
            "POST",
            "/api/tools/web-inspect",
            {"url": f"http://127.0.0.1:{self.port}/inspect-page"},
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_ins, 200, ins)
        self.assertIn("score", ins)
        self.assertTrue(any("VuzTestHTTP" in h for h in ins["tech_hints"]))

        # CSV export formula-injection escape check
        st_lnk, _, _ = self._call(
            "POST",
            "/api/links",
            {"slug": "promo1", "target_url": f"http://127.0.0.1:{self.port}/inspect-page", "campaign": "=cmd|calc"},
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_lnk, 201)
        st_csv, hdr_csv, raw_csv = self.app.handle("GET", "/api/links/export?format=csv", self.auth_hdrs, b"")
        self.assertEqual(st_csv, 200)
        self.assertIn("text/csv", hdr_csv["Content-Type"])
        csv_text = raw_csv.decode("utf-8")
        self.assertIn("'=cmd|calc", csv_text)

        # Watchtower meta tags/notes + Markdown export
        st_w, _, w_res = self._call(
            "POST",
            "/api/watchtower/sources",
            {"platform": "rss", "handle_or_label": "DocsFeed", "feed_url": f"http://127.0.0.1:{self.port}/rss.xml"},
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_w, 201)
        sid = w_res["id"]
        st_m, _, meta = self._call(
            "POST",
            f"/api/watchtower/sources/{sid}/meta",
            {"notes": "Security release tracker", "tags": ["release", "tls"]},
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_m, 200)
        self.assertEqual(meta["tags"], ["release", "tls"])

        st_md, _, raw_md = self.app.handle("GET", "/api/watchtower/export?format=md", self.auth_hdrs, b"")
        self.assertEqual(st_md, 200)
        md_text = raw_md.decode("utf-8")
        self.assertIn("Security release tracker", md_text)
        self.assertIn("release, tls", md_text)

    def test_proxy_origin_csrf_cookie_refresh_role_presets_lock_and_restore(self) -> None:
        # 1. Proxy-aware HTTPS origin allowed; third-party origin and mismatched referer blocked
        st_ok, _, _ = self._call(
            "GET",
            "/api/health",
            headers={
                "Host": "127.0.0.1:8787",
                "X-Forwarded-Host": "vuz.example.com",
                "X-Forwarded-Proto": "https",
                "Origin": "https://vuz.example.com",
            },
        )
        self.assertEqual(st_ok, 200)

        st_evil, _, _ = self._call(
            "POST",
            "/api/links",
            {"slug": "xss1", "target_url": "https://example.org"},
            headers={
                **self.auth_hdrs,
                "Host": "vuz.example.com",
                "Origin": "https://evil.example.net",
            },
        )
        self.assertEqual(st_evil, 403)

        st_ref_blk, _, _ = self._call(
            "POST",
            "/api/links",
            {"slug": "xss2", "target_url": "https://example.org"},
            headers={
                **self.auth_hdrs,
                "Host": "vuz.example.com",
                "Referer": "https://evil.example.net/attack.html",
            },
        )
        self.assertEqual(st_ref_blk, 403)

        # 2. Refresh token rotation via vuz_refresh cookie
        st_l, hdr_l, login_res = self._call(
            "POST",
            "/api/auth/login",
            {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "ADM-WEB"},
        )
        self.assertEqual(st_l, 200)
        refresh_cookie = hdr_l.get("X-Extra-Set-Cookie", "").split(";", 1)[0]
        self.assertTrue(refresh_cookie.startswith("vuz_refresh="))
        st_rf, hdr_rf, rf_res = self._call(
            "POST",
            "/api/auth/refresh",
            {"device_id": "ADM-WEB"},
            headers={"Cookie": refresh_cookie},
        )
        self.assertEqual(st_rf, 200, rf_res)
        self.assertNotEqual(rf_res["refresh_token"], login_res["refresh_token"])
        self.assertIn("vuz_session=", hdr_rf.get("Set-Cookie", ""))

        sa_hdr = {"Authorization": f"Bearer {rf_res['access_token']}"}

        # 3. Role preset (viewer)
        st_pr, _, presets = self._call("GET", "/api/admin/role-presets", headers=sa_hdr)
        self.assertEqual(st_pr, 200)
        self.assertIn("viewer", presets["presets"])
        st_adm, _, adm_res = self._call(
            "POST",
            "/api/admin/admins",
            {"username": "vuz_viewer1", "password": "ViewerPass#2026", "preset": "viewer"},
            headers=sa_hdr,
        )
        self.assertEqual(st_adm, 201)
        self.assertEqual(sorted(adm_res["permissions"]), ["audit.view", "monitoring.view"])

        # 4. Emergency Lock blocks user mutations & login while allowing Super Admin unlock
        st_lock, _, lock_res = self._call(
            "POST",
            "/api/admin/emergency-lock",
            {"locked": True, "reason": "Scheduled maintenance"},
            headers=sa_hdr,
        )
        self.assertEqual(st_lock, 200)
        self.assertTrue(lock_res["locked"])

        st_blocked_mut, _, mut_err = self._call(
            "POST",
            "/api/links",
            {"slug": "locked_out", "target_url": "https://example.org"},
            headers=self.auth_hdrs,
        )
        self.assertEqual(st_blocked_mut, 503)
        self.assertEqual(mut_err["code"], "MAINTENANCE_LOCKED")

        st_unlock, _, unlock_res = self._call(
            "POST",
            "/api/admin/emergency-lock",
            {"locked": False},
            headers=sa_hdr,
        )
        self.assertEqual(st_unlock, 200)
        self.assertFalse(unlock_res["locked"])

        # 5. Backup export -> modify config -> restore backup atomically
        st_bak, _, bak = self._call("GET", "/api/admin/backup", headers=sa_hdr)
        self.assertEqual(st_bak, 200)
        self._call(
            "POST",
            "/api/admin/config",
            {"env": "production", "free_ai_daily_quota": 999, "note": "pre-restore change"},
            headers=sa_hdr,
        )
        st_rest, _, rest = self._call(
            "POST",
            "/api/admin/backup/restore",
            {"backup": bak["backup"]},
            headers=sa_hdr,
        )
        self.assertEqual(st_rest, 200, rest)
        self.assertGreaterEqual(rest["restored"]["remote_config_state"], 1)
        _, _, cfg_after = self._call("GET", "/api/admin/config?env=production", headers=sa_hdr)
        self.assertEqual(cfg_after["config"]["free_ai_daily_quota"], 20)

    def test_ultra200_catalog_dns_ssrf_and_admin_server_diagnostics(self) -> None:
        # 1. Full 200+ catalog + category & keyword filtering
        st_cat, _, cat = self._call("GET", "/api/catalog/ultra200")
        self.assertEqual(st_cat, 200)
        self.assertEqual(cat["total"], 200)
        self.assertEqual(len(cat["categories"]), 10)
        self.assertEqual(len(cat["items"]), 200)

        st_e, _, cat_e = self._call("GET", "/api/catalog/ultra200?category=E")
        self.assertEqual(st_e, 200)
        self.assertEqual(cat_e["total"], 20)
        self.assertTrue(all(it["category"] == "E" for it in cat_e["items"]))

        st_q, _, cat_q = self._call("GET", "/api/catalog/ultra200?q=DNS")
        self.assertEqual(st_q, 200)
        self.assertGreaterEqual(cat_q["total"], 1)

        # 2. SSRF protection on DNS Lookup blocks private/loopback/internal hostnames
        for blocked_host in ("127.0.0.1", "localhost", "metadata.internal", "printer.local", "192.168.1.1"):
            st_dns, _, dns_err = self._call(
                "POST",
                "/api/tools/dns-lookup",
                {"host": blocked_host},
                headers=self.auth_hdrs,
            )
            self.assertEqual(st_dns, 400, f"Expected 400 for {blocked_host}: {dns_err}")

        # 3. Admin Server Diagnostics requires Admin role + monitoring.view
        st_usr, _, _ = self._call("GET", "/api/admin/server-diagnostics", headers=self.auth_hdrs)
        self.assertEqual(st_usr, 403)

        _, _, sa_login = self._call(
            "POST",
            "/api/auth/login",
            {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "ADM-DIAG"},
        )
        sa_hdr = {"Authorization": f"Bearer {sa_login['access_token']}"}
        st_adm, _, diag = self._call("GET", "/api/admin/server-diagnostics", headers=sa_hdr)
        self.assertEqual(st_adm, 200, diag)
        self.assertTrue(diag["ok"])
        self.assertIn("ports", diag)
        self.assertTrue(any(p["port"] == 8787 for p in diag["ports"]))
        self.assertIn("table_counts", diag)
        self.assertIn("users", diag["table_counts"])
        self.assertIn("recent_errors", diag)

    def test_public_web_hygiene_routes_headers_and_content_length_bounds(self) -> None:
        from urllib.error import HTTPError
        from urllib.request import Request, urlopen
        from vuz_server import build_http_server

        for route, expected_ct in (
            ("/favicon.svg", "image/svg+xml"),
            ("/robots.txt", "text/plain"),
            ("/.well-known/security.txt", "text/plain"),
        ):
            st, hdrs, body = self.app.handle("GET", route, {}, b"")
            self.assertEqual(st, 200, f"Expected 200 for {route}")
            self.assertIn(expected_ct, hdrs.get("Content-Type", ""))
            self.assertIn("camera=()", hdrs.get("Permissions-Policy", ""))
            self.assertEqual(hdrs.get("Cross-Origin-Opener-Policy"), "same-origin")
            self.assertTrue(len(body) > 10)

        # Verify live vuz_server rejects invalid or oversized Content-Length safely and hides Server banner
        server = build_http_server("127.0.0.1", 0, self.data_dir, app_instance=self.app)
        port = server.server_address[1]
        th = threading.Thread(target=server.serve_forever, daemon=True)
        th.start()
        try:
            with urlopen(f"http://127.0.0.1:{port}/api/health", timeout=3) as resp:
                self.assertEqual(resp.status, 200)
                self.assertEqual(resp.headers.get("Server"), "VuzServer")
            req_big = Request(
                f"http://127.0.0.1:{port}/api/auth/login",
                method="POST",
                data=b"{}",
                headers={"Content-Type": "application/json", "Content-Length": "2000000"},
            )
            with self.assertRaises(HTTPError) as ctx:
                urlopen(req_big, timeout=3)
            self.assertEqual(ctx.exception.code, 413)
        finally:
            server.shutdown()
            server.server_close()

    def test_web_inspect_defensive_recon_sri_tabnabbing_cors_and_rss_xss_block(self) -> None:
        from vuz_backend.ultra_modules import fetch_public_rss_feed, inspect_web_target

        class _ReconAuditHandler(BaseHTTPRequestHandler):
            def log_message(self, format: str, *args) -> None:
                return

            def do_OPTIONS(self) -> None:
                self.send_response(204)
                self.send_header("Allow", "GET, HEAD, OPTIONS, TRACE")
                self.end_headers()

            def do_GET(self) -> None:
                if self.path == "/robots.txt":
                    self.send_response(200)
                    self.send_header("Content-Type", "text/plain")
                    self.end_headers()
                    self.wfile.write(b"User-agent: *\nDisallow: /admin\nDisallow: /.env\n")
                    return
                if self.path == "/.well-known/security.txt":
                    self.send_response(200)
                    self.send_header("Content-Type", "text/plain")
                    self.end_headers()
                    self.wfile.write(b"Contact: mailto:security@vuztool.test\nExpires: 2027-12-31T00:00:00Z\n")
                    return
                if self.path == "/xss-rss.xml":
                    xml = b"""<?xml version="1.0"?>
<rss version="2.0"><channel><title>XSS Test</title>
<item><title>Bad Link</title><link>javascript:alert(1)</link></item>
<item><title>Good Link</title><link>https://example.org/safe</link></item>
</channel></rss>"""
                    self.send_response(200)
                    self.send_header("Content-Type", "application/rss+xml")
                    self.end_headers()
                    self.wfile.write(xml)
                    return
                if self.path == "/recon-page":
                    origin = self.headers.get("Origin", "")
                    html = (
                        b'<html><head><script src="https://cdn.example.com/lib.js"></script></head>'
                        b'<body><a href="https://ext.example.com" target="_blank">Out</a></body></html>'
                    )
                    self.send_response(200)
                    self.send_header("Content-Type", "text/html")
                    self.send_header("Server", "nginx/1.24.0")
                    if origin == "https://untrusted-probe.example":
                        self.send_header("Access-Control-Allow-Origin", origin)
                        self.send_header("Access-Control-Allow-Credentials", "true")
                    self.end_headers()
                    self.wfile.write(html)
                    return
                self.send_response(404)
                self.end_headers()

        srv = ThreadingHTTPServer(("127.0.0.1", 0), _ReconAuditHandler)
        port = srv.server_address[1]
        th = threading.Thread(target=srv.serve_forever, daemon=True)
        th.start()
        try:
            rep = inspect_web_target(f"http://127.0.0.1:{port}/recon-page", allow_loopback_for_test=True)
            self.assertTrue(rep["ok"], rep)
            by_hdr = {f["header"]: f for f in rep["findings"]}
            self.assertEqual(by_hdr["CORS Origin Reflection"]["status"], "FAIL")
            self.assertEqual(by_hdr["HTTP Methods (OPTIONS)"]["status"], "WARN")
            self.assertEqual(by_hdr["Version Disclosure"]["status"], "WARN")
            self.assertEqual(by_hdr["Subresource Integrity (SRI)"]["status"], "WARN")
            self.assertEqual(by_hdr["Reverse Tabnabbing"]["status"], "WARN")
            self.assertEqual(by_hdr["Robots.txt Exposure"]["status"], "WARN")
            self.assertEqual(by_hdr["security.txt (RFC 9116)"]["status"], "PASS")
            self.assertIn("server_tokens off;", rep["hardening_snippet"])
            self.assertTrue(len(rep["remediation_hints"]) >= 4)

            ok_rss, rss_items, err_rss = fetch_public_rss_feed(
                f"http://127.0.0.1:{port}/xss-rss.xml",
                [],
                allow_loopback_for_test=True,
            )
            self.assertTrue(ok_rss, err_rss)
            self.assertEqual(len(rss_items), 2)
            self.assertEqual(rss_items[0]["url"], "")
            self.assertEqual(rss_items[1]["url"], "https://example.org/safe")
        finally:
            srv.shutdown()
            srv.server_close()

    def test_server_user_mode_hides_admin_and_custom_admin_path(self) -> None:
        user_app = VuzBackendApp(self.data_dir / "user_only", require_local_token=False, mode="user")
        for allowed in ("/", "/portal", "/api/health"):
            st, _, _ = user_app.handle("GET", allowed, {}, b"", client_ip="127.0.0.1")
            self.assertEqual(st, 200, f"expected 200 for {allowed}")
        for blocked in ("/admin", "/admin/", "/static/admin/app.js", "/api/admin/overview"):
            st, _, raw = user_app.handle("GET", blocked, {}, b"", client_ip="127.0.0.1")
            self.assertEqual(st, 404, f"expected 404 for {blocked}")
            self.assertNotIn(b"admin-root", raw)

        custom_app = VuzBackendApp(
            self.data_dir / "custom_admin",
            require_local_token=False,
            mode="all",
            admin_path="/ops-secret-99",
        )
        st_custom, _, _ = custom_app.handle("GET", "/ops-secret-99", {}, b"", client_ip="127.0.0.1")
        self.assertEqual(st_custom, 200)
        st_default, _, _ = custom_app.handle("GET", "/admin", {}, b"", client_ip="127.0.0.1")
        self.assertEqual(st_default, 404)


if __name__ == "__main__":
    unittest.main()
