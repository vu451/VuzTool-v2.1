"""Comprehensive security, RBAC, cryptography, anti-replay, and API tests for Vuz Unified Backend."""

from __future__ import annotations

import base64
import json
import os
import tempfile
import threading
import time
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import sys

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend import ed25519_pure
from vuz_backend.app import VuzBackendApp
from vuz_backend.security import compute_request_hmac
from vuz_server import build_http_server


class Ed25519RFC8032Tests(unittest.TestCase):
    def test_rfc8032_test_vector_1_empty_message(self) -> None:
        # Official RFC 8032 Section 7.1 TEST 1
        seed = bytes.fromhex(
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"
        )
        expected_pk = bytes.fromhex(
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        )
        expected_sig = bytes.fromhex(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
        )
        sk, pk = ed25519_pure.generate_keypair(seed)
        self.assertEqual(sk, seed)
        self.assertEqual(pk, expected_pk)
        sig = ed25519_pure.sign(seed, b"")
        self.assertEqual(sig, expected_sig)
        self.assertTrue(ed25519_pure.verify(pk, b"", sig))
        self.assertFalse(ed25519_pure.verify(pk, b"tampered", sig))
        bad_sig = bytearray(sig)
        bad_sig[0] ^= 0x01
        self.assertFalse(ed25519_pure.verify(pk, b"", bytes(bad_sig)))


class VuzUnifiedBackendSecurityTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.tmp.name)
        self.app = VuzBackendApp(self.data_dir)
        self.sa_res = self.app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def _call(
        self,
        method: str,
        path: str,
        body: dict | None = None,
        token: str | None = None,
        extra_headers: dict[str, str] | None = None,
    ) -> tuple[int, dict]:
        headers: dict[str, str] = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if extra_headers:
            headers.update(extra_headers)
        raw_body = b"" if body is None else json.dumps(body).encode("utf-8")
        status, _, resp_bytes = self.app.handle(method, path, headers, raw_body, client_ip="10.0.0.1")
        try:
            payload = json.loads(resp_bytes.decode("utf-8"))
        except Exception:
            payload = {"raw": resp_bytes.decode("utf-8", errors="replace")}
        return status, payload

    def test_single_super_admin_constraint(self) -> None:
        # Second bootstrap attempt must fail at DB/CLI boundary
        with self.assertRaises(RuntimeError):
            self.app.db.bootstrap_super_admin("second_root", "AnotherPass#123")

        # HTTP signup attempt claiming super_admin or admin must be blocked (403)
        st, res = self._call(
            "POST",
            "/api/auth/register",
            {"username": "hacker01", "password": "Password#1", "role": "super_admin"},
        )
        self.assertEqual(st, 403)
        self.assertEqual(res["code"], "PRIVILEGE_ESCALATION_BLOCKED")

        # HTTP signup attempt claiming PRO plan must be blocked (403)
        st2, res2 = self._call(
            "POST",
            "/api/auth/register",
            {"username": "hacker02", "password": "Password#1", "plan_code": "LIFETIME"},
        )
        self.assertEqual(st2, 403)

    def test_rbac_and_admin_isolation(self) -> None:
        # Login as Super Admin
        st, sa_login = self._call(
            "POST",
            "/api/auth/login",
            {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "SA-CLI"},
        )
        self.assertEqual(st, 200)
        sa_token = sa_login["access_token"]

        # Create delegated admin with payments.confirm + monitoring.view ONLY
        st, adm_create = self._call(
            "POST",
            "/api/admin/admins",
            {
                "username": "pay_mod",
                "password": "ModUser#2026",
                "permissions": ["payments.confirm", "monitoring.view"],
            },
            token=sa_token,
        )
        self.assertEqual(st, 201)

        # Login as delegated admin
        st, adm_login = self._call(
            "POST",
            "/api/auth/login",
            {"username": "pay_mod", "password": "ModUser#2026", "device_id": "ADM-WEB"},
        )
        self.assertEqual(st, 200)
        adm_token = adm_login["access_token"]

        # Delegated admin CAN view overview
        st, ov = self._call("GET", "/api/admin/overview", token=adm_token)
        self.assertEqual(st, 200)
        self.assertTrue(ov["ok"])

        # Delegated admin CANNOT create another admin or export backup (Super Admin only)
        st, denied_adm = self._call(
            "POST",
            "/api/admin/admins",
            {"username": "rogue_adm", "password": "Rogue#2026", "permissions": ["payments.confirm"]},
            token=adm_token,
        )
        self.assertEqual(st, 403)
        self.assertEqual(denied_adm["code"], "SUPER_ADMIN_ONLY")

        st, denied_bkp = self._call("GET", "/api/admin/backup", token=adm_token)
        self.assertEqual(st, 403)

        # Delegated admin CANNOT manage OTA without ota.manage permission
        st, denied_ota = self._call(
            "POST",
            "/api/admin/ota/publish",
            {"channel": "Stable", "version": "9.9.9"},
            token=adm_token,
        )
        self.assertEqual(st, 403)
        self.assertEqual(denied_ota["code"], "FORBIDDEN")

        # Super Admin locks check: delegating admin cannot lock Super Admin
        st, lock_sa = self._call(
            "POST",
            "/api/admin/users/1/lock",
            {"locked": True},
            token=adm_token,
        )
        self.assertEqual(st, 403)

    def test_refresh_token_rotation_and_reuse_revocation(self) -> None:
        st, reg = self._call(
            "POST",
            "/api/auth/register",
            {"username": "alice_dev", "password": "AlicePass#2026", "device_id": "PIXEL-8"},
        )
        self.assertEqual(st, 201)
        rt1 = reg["refresh_token"]

        # First refresh succeeds and rotates rt1 -> rt2
        st, ref1 = self._call("POST", "/api/auth/refresh", {"refresh_token": rt1, "device_id": "PIXEL-8"})
        self.assertEqual(st, 200)
        rt2 = ref1["refresh_token"]
        self.assertNotEqual(rt1, rt2)

        # Replaying old rt1 triggers reuse detection and revokes entire family (so rt2 also stops working!)
        st, reuse = self._call("POST", "/api/auth/refresh", {"refresh_token": rt1, "device_id": "PIXEL-8"})
        self.assertEqual(st, 401)
        self.assertEqual(reuse["code"], "TOKEN_REUSE_REVOKED")

        st, after_revoke = self._call("POST", "/api/auth/refresh", {"refresh_token": rt2, "device_id": "PIXEL-8"})
        self.assertEqual(st, 401)

    def test_hmac_anti_replay_and_ed25519_license_and_clock_rollback(self) -> None:
        st, reg = self._call(
            "POST",
            "/api/auth/register",
            {"username": "bob_sys", "password": "BobPass#2026", "device_id": "HELIO-G85"},
        )
        self.assertEqual(st, 201)
        token = reg["access_token"]
        secret = reg["device_hmac_secret"]
        envelope = reg["license_envelope"]

        # Verify Ed25519 signed license envelope
        valid, payload = self.app.keyring.verify_license_envelope(envelope)
        self.assertTrue(valid)
        self.assertEqual(payload["plan_code"], "FREE")
        self.assertEqual(payload["device_id"], "HELIO-G85")

        # Tampered payload must fail Ed25519 verification
        tampered_payload = dict(payload)
        tampered_payload["plan_code"] = "LIFETIME"
        tampered_env = dict(envelope)
        tampered_env["payload_b64"] = base64.urlsafe_b64encode(
            json.dumps(tampered_payload, sort_keys=True, separators=(",", ":")).encode("utf-8")
        ).rstrip(b"=").decode("ascii")
        valid_tampered, _ = self.app.keyring.verify_license_envelope(tampered_env)
        self.assertFalse(valid_tampered)

        # Signed request succeeds once, then duplicate nonce is rejected (409 REPLAY_DETECTED)
        ts_str = str(int(time.time()))
        nonce = "nonce-unique-12345"
        body_obj = {"platform": "android", "device_id": "HELIO-G85", "cpu_pct": 42.5, "ram_pct": 61.2, "battery_temp": 34.0}
        body_bytes = json.dumps(body_obj).encode("utf-8")
        sig = compute_request_hmac(secret, "POST", "/api/telemetry/heartbeat", ts_str, nonce, body_bytes)
        hdrs = {
            "X-Vuz-Timestamp": ts_str,
            "X-Vuz-Nonce": nonce,
            "X-Vuz-Device-Id": "HELIO-G85",
            "X-Vuz-Signature": sig,
        }
        st, hb1 = self._call("POST", "/api/telemetry/heartbeat", body_obj, token=token, extra_headers=hdrs)
        self.assertEqual(st, 200)
        self.assertTrue(hb1["ok"])

        # Replay with exact same nonce -> 409
        st, hb_replay = self._call("POST", "/api/telemetry/heartbeat", body_obj, token=token, extra_headers=hdrs)
        self.assertEqual(st, 409)
        self.assertEqual(hb_replay["code"], "REPLAY_DETECTED")

        # Clock rollback detection (>24h jump backward) -> 409 CLOCK_ROLLBACK
        now_ms = int(time.time() * 1000)
        st, ok_v = self._call("POST", "/api/license/verify", {"device_id": "HELIO-G85", "client_clock_ms": now_ms}, token=token)
        self.assertEqual(st, 200)
        st, rb_v = self._call(
            "POST",
            "/api/license/verify",
            {"device_id": "HELIO-G85", "client_clock_ms": now_ms - 48 * 3600 * 1000},
            token=token,
        )
        self.assertEqual(st, 409)
        self.assertEqual(rb_v["code"], "CLOCK_ROLLBACK")

    def test_codes_payments_webhook_campaigns_and_plugins(self) -> None:
        _, sa = self._call("POST", "/api/auth/login", {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "SA"})
        sa_token = sa["access_token"]
        _, user = self._call("POST", "/api/auth/register", {"username": "charlie", "password": "Charlie#2026", "device_id": "TERMUX-1"})
        u_token = user["access_token"]

        # Super Admin generates single-use activation code
        st, gen = self._call("POST", "/api/admin/codes/generate", {"plan_code": "MONTHLY", "duration_days": 90, "count": 1}, token=sa_token)
        self.assertEqual(st, 201)
        code = gen["codes"][0]

        # User redeems code -> upgraded to MONTHLY, second redeem rejected (409)
        st, red = self._call("POST", "/api/license/redeem", {"code": code, "device_id": "TERMUX-1"}, token=u_token)
        self.assertEqual(st, 200)
        self.assertEqual(red["plan_code"], "MONTHLY")
        st, red2 = self._call("POST", "/api/license/redeem", {"code": code, "device_id": "TERMUX-1"}, token=u_token)
        self.assertEqual(st, 409)

        # Bank transfer + webhook auto-approval
        st, bt = self._call("POST", "/api/payments/bank-transfer", {"plan_code": "LIFETIME"}, token=u_token)
        self.assertEqual(st, 201)
        ref = bt["transfer_ref"]
        import hashlib, hmac
        wh_body = json.dumps({"transfer_ref": ref, "amount_vnd": bt["amount_vnd"]}).encode("utf-8")
        wh_sig = hmac.new(self.app.keyring.webhook_secret.encode("utf-8"), wh_body, hashlib.sha256).hexdigest()
        st, _, wh_resp = self.app.handle("POST", "/api/payments/webhook", {"Content-Type": "application/json", "X-Bank-Signature": wh_sig}, wh_body)
        self.assertEqual(st, 200)

        # Link campaign cooldown anti-spam
        st, c1 = self._call("POST", "/api/campaigns/claim", {"campaign_id": 1, "proof_code": "PROOF1"}, token=u_token)
        self.assertEqual(st, 201)
        st, c2 = self._call("POST", "/api/campaigns/claim", {"campaign_id": 1, "proof_code": "PROOF2"}, token=u_token)
        self.assertEqual(st, 429)

        # Plugin submission + tamper check before trust
        manifest = json.dumps({"action": "text_hash_sha256", "name": "Demo Hash"})
        st, preg = self._call("POST", "/api/plugins/register", {"id": "demo-hash", "name": "Demo Hash", "manifest_json": manifest}, token=u_token)
        self.assertEqual(st, 201)
        st, ptrust = self._call("POST", "/api/admin/plugins/demo-hash/trust", {"trust": True}, token=sa_token)
        self.assertEqual(st, 200)

    def test_live_http_server_and_web_portals(self) -> None:
        server = build_http_server("127.0.0.1", 0, self.data_dir)
        port = server.server_address[1]
        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        try:
            for route in ("/", "/portal", "/admin", "/static/styles.css", "/static/vuz-ui.js", "/api/health"):
                with urlopen(f"http://127.0.0.1:{port}{route}", timeout=3) as resp:
                    self.assertEqual(resp.status, 200)
                    raw = resp.read().decode("utf-8")
                    self.assertGreater(len(raw), 50)
        finally:
            server.shutdown()
            server.server_close()

    def test_gate2_and_gate3_momo_pricing_2device_and_signed_catalog(self) -> None:
        _, sa = self._call("POST", "/api/auth/login", {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "SA"})
        sa_token = sa["access_token"]
        _, u1 = self._call("POST", "/api/auth/register", {"username": "kimvu_user", "password": "UserPass#2026", "device_id": "DEV-A"})
        u_token = u1["access_token"]

        # Web Admin updates MONTHLY price
        st, upd = self._call("POST", "/api/admin/plans", {"code": "MONTHLY", "price_vnd": 89000, "duration_days": 30}, token=sa_token)
        self.assertEqual(st, 200)
        _, plans_res = self._call("GET", "/api/plans")
        monthly = [p for p in plans_res["plans"] if p["code"] == "MONTHLY"][0]
        self.assertEqual(monthly["price_vnd"], 89000)

        # User records Momo payment -> PENDING -> Super Admin approves
        st, momo = self._call("POST", "/api/payments/request", {"plan_code": "MONTHLY", "method": "MOMO"}, token=u_token)
        self.assertEqual(st, 201)
        self.assertTrue(momo["transfer_ref"].startswith("MOMO-"))
        self.assertEqual(momo["amount_vnd"], 89000)

        # 2-device cap enforcement: DEV-A (1), DEV-B (2) ok, DEV-C (3) rejected -> reset -> DEV-C ok
        st, tr2 = self._call("POST", "/api/license/transfer", {"device_id": "DEV-B"}, token=u_token)
        self.assertEqual(st, 200)
        st, tr3 = self._call("POST", "/api/license/transfer", {"device_id": "DEV-C"}, token=u_token)
        self.assertEqual(st, 403)
        st, rst = self._call("POST", f"/api/admin/users/{u1['user']['id']}/reset-devices", {}, token=sa_token)
        self.assertEqual(st, 200)
        st, tr3_ok = self._call("POST", "/api/license/transfer", {"device_id": "DEV-C"}, token=u_token)
        self.assertEqual(st, 200)

        # Signed plugin publish + Ed25519 catalog + kill switch revoke
        st, pub = self._call(
            "POST",
            "/api/admin/plugins/publish",
            {"id": "webapp_demo", "name": "Demo WebApp", "plugin_type": "WEBAPP", "download_url": "https://example.com"},
            token=sa_token,
        )
        self.assertEqual(st, 201)
        st, cat = self._call("GET", "/api/plugins/catalog")
        self.assertEqual(st, 200)
        ok_sig, payload = self.app.keyring.verify_license_envelope({"payload_b64": cat["payload_b64"], "signature_ed25519_b64": cat["signature_b64"]})
        self.assertTrue(ok_sig)
        self.assertTrue(any(p["id"] == "webapp_demo" for p in payload["plugins"]))

        st, rev = self._call("POST", "/api/admin/plugins/webapp_demo/revoke", {"revoked": True}, token=sa_token)
        self.assertEqual(st, 200)
        _, cat2 = self._call("GET", "/api/plugins/catalog")
        self.assertIn("webapp_demo", cat2["catalog"]["revoked_ids"])

        # OTA min_version_code
        st, ota = self._call(
            "POST",
            "/api/admin/ota/publish",
            {"channel": "Stable", "version": "1.2.0", "min_version_code": 10},
            token=sa_token,
        )
        self.assertEqual(st, 200)
        _, ota_get = self._call("GET", "/api/ota/latest?channel=Stable")
        self.assertEqual(ota_get["release"]["min_version_code"], 10)

    def test_admin_approve_payment_and_direct_grant_plan_sync(self) -> None:
        _, sa = self._call("POST", "/api/auth/login", {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "SA"})
        sa_token = sa["access_token"]
        _, reg = self._call("POST", "/api/auth/register", {"username": "pro_sync_user", "password": "SyncUser#2026", "device_id": "ANDROID-01"})
        u_token = reg["access_token"]
        uid = reg["user"]["id"]

        # Initially FREE in /api/admin/users
        st, users_res = self._call("GET", "/api/admin/users", token=sa_token)
        self.assertEqual(st, 200)
        target = [u for u in users_res["users"] if u["id"] == uid][0]
        self.assertEqual(target["plan_code"], "FREE")

        # User creates VietQR payment -> returns id & PENDING -> Admin approves -> /api/me reflects MONTHLY & APPROVED
        st, pay = self._call("POST", "/api/payments/request", {"plan_code": "MONTHLY", "method": "BANK_TRANSFER"}, token=u_token)
        self.assertEqual(st, 201)
        self.assertEqual(pay["status"], "PENDING")
        pay_id = pay["id"]

        st, res_pay = self._call("POST", f"/api/admin/payments/{pay_id}/resolve", {"approve": True}, token=sa_token)
        self.assertEqual(st, 200)

        st, me = self._call("GET", "/api/me", token=u_token)
        self.assertEqual(st, 200)
        ok_env, env_payload = self.app.keyring.verify_license_envelope(me["license_envelope"])
        self.assertTrue(ok_env)
        self.assertEqual(env_payload["plan_code"], "MONTHLY")
        matched_pay = [p for p in me["payments"] if p["transfer_ref"] == pay["transfer_ref"]][0]
        self.assertEqual(matched_pay["status"], "APPROVED")

        # Direct grant-plan upgrade to YEARLY & downgrade back to FREE reflected in both /api/admin/users & /api/me
        st, g_yearly = self._call("POST", f"/api/admin/users/{uid}/grant-plan", {"plan_code": "YEARLY"}, token=sa_token)
        self.assertEqual(st, 200)
        self.assertEqual(g_yearly["plan_code"], "YEARLY")
        _, users_res2 = self._call("GET", "/api/admin/users", token=sa_token)
        target2 = [u for u in users_res2["users"] if u["id"] == uid][0]
        self.assertEqual(target2["plan_code"], "YEARLY")

        st, g_free = self._call("POST", f"/api/admin/users/{uid}/grant-plan", {"plan_code": "FREE"}, token=sa_token)
        self.assertEqual(st, 200)
        _, me_after = self._call("GET", "/api/me", token=u_token)
        ok_env2, env_payload2 = self.app.keyring.verify_license_envelope(me_after["license_envelope"])
        self.assertTrue(ok_env2)
        self.assertEqual(env_payload2["plan_code"], "FREE")


if __name__ == "__main__":
    unittest.main()
