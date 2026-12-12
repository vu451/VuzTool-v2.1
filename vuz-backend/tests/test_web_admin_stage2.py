"""Stage 2 Web Admin & Community Store security, CSP, Cookie, Pagination, Hash-chain & Moderation tests."""

from __future__ import annotations

import json
import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend.app import VuzBackendApp


class WebAdminStage2Tests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.tmp.name)
        self.app = VuzBackendApp(self.data_dir, require_local_token=False)
        self.app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")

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
        try:
            payload = json.loads(resp_bytes.decode("utf-8"))
        except Exception:
            payload = {"raw": resp_bytes.decode("utf-8", errors="replace")}
        return st, resp_hdrs, payload

    def test_csp_headers_and_zero_unsafe_dom_patterns(self) -> None:
        web_dir = Path(__file__).resolve().parent.parent / "web"
        for html_name in ("index.html", "portal.html", "admin.html"):
            content = (web_dir / html_name).read_text(encoding="utf-8")
            # No inline script code, no inline style attribute, no onclick attribute
            self.assertIsNone(re.search(r"<script(?![^>]*\bsrc=)[^>]*>", content, re.I), f"Inline script found in {html_name}")
            self.assertNotIn("style=", content, f"Inline style attribute found in {html_name}")
            self.assertIsNone(re.search(r"\bonclick\s*=", content, re.I), f"Inline onclick handler in {html_name}")

        for js_file in web_dir.rglob("*.js"):
            js_text = js_file.read_text(encoding="utf-8")
            self.assertNotIn("innerHTML", js_text, f"innerHTML found in {js_file.name}")
            self.assertNotIn("outerHTML", js_text, f"outerHTML found in {js_file.name}")

        for route in (
            "/",
            "/portal",
            "/admin",
            "/static/styles.css",
            "/static/api.js",
            "/static/components/dom.js",
            "/static/components/modal.js",
            "/static/components/toast.js",
            "/static/admin/i18n.js",
            "/static/admin/router.js",
            "/static/admin/app.js",
            "/static/portal.js",
            "/static/index.js",
        ):
            st, hdrs, _ = self.app.handle("GET", route, {}, b"")
            self.assertEqual(st, 200, f"Expected 200 for {route}")
            csp = hdrs.get("Content-Security-Policy", "")
            self.assertIn("script-src 'self'", csp)
            self.assertIn("style-src 'self'", csp)
            self.assertNotIn("'unsafe-inline'", csp)
            self.assertIn("frame-ancestors 'none'", csp)
            self.assertEqual(hdrs.get("Referrer-Policy"), "no-referrer")
            self.assertEqual(hdrs.get("X-Frame-Options"), "DENY")

        # Path traversal must stay blocked
        st_trav, _, _ = self.app.handle("GET", "/static/../vuz_backend/app.py", {}, b"")
        self.assertEqual(st_trav, 403)

    def test_httponly_cookie_auth_and_local_unlock_flow(self) -> None:
        local_app = VuzBackendApp(Path(self.tmp.name) / "locked", require_local_token=True)
        local_app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")

        # Browser without local token is rejected with 401 LOCAL_TOKEN_REQUIRED
        st0, _, b0 = local_app.handle("GET", "/api/health", {}, b"", client_ip="127.0.0.1")
        self.assertEqual(st0, 401)
        self.assertEqual(json.loads(b0)["code"], "LOCAL_TOKEN_REQUIRED")

        # Unlock sets HttpOnly SameSite=Strict cookie
        st_u, hdr_u, _ = local_app.handle(
            "POST",
            "/api/local/unlock",
            {"Content-Type": "application/json"},
            json.dumps({"token": local_app.local_session_token}).encode("utf-8"),
            client_ip="127.0.0.1",
        )
        self.assertEqual(st_u, 200)
        cookie_hdr = hdr_u.get("Set-Cookie", "")
        self.assertIn("vuz_local_token=", cookie_hdr)
        self.assertIn("HttpOnly", cookie_hdr)
        self.assertIn("SameSite=Strict", cookie_hdr)
        local_cookie = cookie_hdr.split(";", 1)[0]

        # Login with local cookie issues HttpOnly vuz_session cookie
        st_l, hdr_l, _ = local_app.handle(
            "POST",
            "/api/auth/login",
            {"Content-Type": "application/json", "Cookie": local_cookie},
            json.dumps({"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "WEB"}).encode("utf-8"),
            client_ip="127.0.0.1",
        )
        self.assertEqual(st_l, 200)
        sess_cookie_hdr = hdr_l.get("Set-Cookie", "")
        self.assertIn("vuz_session=", sess_cookie_hdr)
        self.assertIn("HttpOnly", sess_cookie_hdr)
        self.assertIn("SameSite=Strict", sess_cookie_hdr)
        sess_cookie = sess_cookie_hdr.split(";", 1)[0]

        # Authenticated call works via Cookie without Authorization header
        st_me, _, me_b = local_app.handle(
            "GET",
            "/api/me",
            {"Cookie": f"{local_cookie}; {sess_cookie}"},
            b"",
            client_ip="127.0.0.1",
        )
        self.assertEqual(st_me, 200)
        self.assertEqual(json.loads(me_b)["user"]["username"], "vuz_root")

        # Logout clears vuz_session
        st_out, hdr_out, _ = local_app.handle(
            "POST",
            "/api/auth/logout",
            {"Content-Type": "application/json", "Cookie": f"{local_cookie}; {sess_cookie}"},
            b"{}",
            client_ip="127.0.0.1",
        )
        self.assertEqual(st_out, 200)
        self.assertIn("Max-Age=0", hdr_out.get("Set-Cookie", ""))

    def test_pagination_search_idempotency_payload_cap_and_audit_hash_chain(self) -> None:
        _, _, sa = self._call("POST", "/api/auth/login", {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "ADM"})
        tok = sa["access_token"]
        auth = {"Authorization": f"Bearer {tok}"}

        for i in range(5):
            st, _, _ = self._call("POST", "/api/auth/register", {"username": f"member_{i}", "password": f"MemberPass#{i}9", "device_id": f"D-{i}"})
            self.assertEqual(st, 201)

        # Pagination + search
        st_p1, _, u1 = self._call("GET", "/api/admin/users?page=1&page_size=2&q=member_", headers=auth)
        self.assertEqual(st_p1, 200)
        self.assertEqual(len(u1["users"]), 2)
        self.assertEqual(u1["pagination"]["total"], 5)
        self.assertEqual(u1["pagination"]["total_pages"], 3)

        # Idempotency check on grant-plan
        uid = u1["users"][0]["id"]
        idem_hdr = {**auth, "X-Idempotency-Key": "idem-grant-001"}
        st_g1, _, r_g1 = self._call("POST", f"/api/admin/users/{uid}/grant-plan", {"plan_code": "MONTHLY"}, headers=idem_hdr)
        st_g2, _, r_g2 = self._call("POST", f"/api/admin/users/{uid}/grant-plan", {"plan_code": "YEARLY"}, headers=idem_hdr)
        self.assertEqual(st_g1, 200)
        self.assertEqual(st_g2, 200)
        self.assertEqual(r_g1["plan_code"], "MONTHLY")
        self.assertEqual(r_g2["plan_code"], "MONTHLY")  # cached idempotent replay

        # Payload > 1 MiB rejected with 413
        oversized = b"{" + b" " * 1_050_000 + b"}"
        st_big, _, big_b = self.app.handle("POST", "/api/auth/login", {"Content-Type": "application/json"}, oversized)
        self.assertEqual(st_big, 413)
        self.assertEqual(json.loads(big_b)["code"], "PAYLOAD_TOO_LARGE")

        # Audit hash chain verifies cleanly then detects tampering
        st_v1, _, v1 = self._call("GET", "/api/admin/audit/verify", headers=auth)
        self.assertEqual(st_v1, 200)
        self.assertTrue(v1["valid"])
        self.assertGreaterEqual(v1["checked"], 6)

        with self.app.db.connect() as conn:
            conn.execute("UPDATE audit_logs SET details='tampered_by_attacker' WHERE id=1")
        st_v2, _, v2 = self._call("GET", "/api/admin/audit/verify", headers=auth)
        self.assertEqual(st_v2, 200)
        self.assertFalse(v2["valid"])
        self.assertEqual(v2["broken_at_id"], 1)

    def test_community_plugin_queue_xss_storage_rating_report_and_ban(self) -> None:
        _, _, sa = self._call("POST", "/api/auth/login", {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "ADM"})
        sa_hdr = {"Authorization": f"Bearer {sa['access_token']}"}
        _, _, dev = self._call("POST", "/api/auth/register", {"username": "pkg_author", "password": "AuthorPass#2026", "device_id": "DEV1"})
        dev_hdr = {"Authorization": f"Bearer {dev['access_token']}"}
        _, _, usr = self._call("POST", "/api/auth/register", {"username": "pkg_user", "password": "UserPass#2026", "device_id": "DEV2"})
        usr_hdr = {"Authorization": f"Bearer {usr['access_token']}"}

        # Submit plugin with XSS attempt in name/description
        manifest = json.dumps({"action": "vuzpkg_bundle", "permissions": ["network"], "license": "MIT"})
        st_sub, _, sub_res = self._call(
            "POST",
            "/api/plugins/register",
            {
                "id": "xss-test-pkg",
                "name": "<img src=x onerror=alert(1)>SafeTool",
                "description": "<script>alert(2)</script>desc",
                "plugin_type": "VUZPKG",
                "manifest_json": manifest,
                "license_type": "MIT",
            },
            headers=dev_hdr,
        )
        self.assertEqual(st_sub, 201)
        self.assertEqual(sub_res["status"], "PENDING")

        # Queue shows pending plugin
        st_q, _, q_res = self._call("GET", "/api/admin/plugins/queue?status=PENDING", headers=sa_hdr)
        self.assertEqual(st_q, 200)
        self.assertEqual(len(q_res["plugins"]), 1)

        # Admin approves -> appears in signed catalog
        st_app, _, app_res = self._call("POST", "/api/admin/plugins/xss-test-pkg/review", {"approve": True, "trust_level": "VERIFIED_AUTHOR"}, headers=sa_hdr)
        self.assertEqual(st_app, 200)
        self.assertEqual(app_res["status"], "APPROVED")

        _, _, cat = self._call("GET", "/api/plugins/catalog")
        self.assertEqual(cat["catalog"]["catalog_version"], 2)
        self.assertTrue(any(p["id"] == "xss-test-pkg" for p in cat["catalog"]["plugins"]))

        # User rates & reports abuse
        st_rate, _, rate_res = self._call("POST", "/api/plugins/xss-test-pkg/rate", {"rating": 4, "comment": "Works"}, headers=usr_hdr)
        self.assertEqual(st_rate, 200)
        self.assertEqual(rate_res["rating_avg"], 4.0)

        st_rep, _, rep_res = self._call("POST", "/api/plugins/xss-test-pkg/report", {"reason": "Malicious payload", "details": "Test abuse"}, headers=usr_hdr)
        self.assertEqual(st_rep, 201)
        rid = rep_res["report_id"]

        # Admin resolves with takedown_ban_author -> plugin revoked & author blocked from submitting again
        st_resv, _, resv = self._call("POST", f"/api/admin/reports/{rid}/resolve", {"action": "takedown_ban_author"}, headers=sa_hdr)
        self.assertEqual(st_resv, 200)
        self.assertEqual(resv["status"], "TAKEDOWN")

        _, _, cat_after = self._call("GET", "/api/plugins/catalog")
        self.assertIn("xss-test-pkg", cat_after["catalog"]["revoked_ids"])

        st_banned, _, banned_res = self._call(
            "POST",
            "/api/plugins/register",
            {"id": "new-pkg-2", "name": "Blocked", "manifest_json": manifest},
            headers=dev_hdr,
        )
        self.assertEqual(st_banned, 403)
        self.assertEqual(banned_res["code"], "AUTHOR_BANNED")


if __name__ == "__main__":
    unittest.main()
