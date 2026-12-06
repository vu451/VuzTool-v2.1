"""Stage 4 tests: Admin 2FA TOTP, Ed25519 Remote Config, Flags, Rollback, Promote, OTA Revoke & Audit CSV."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend.app import VuzBackendApp
from vuz_backend.security import generate_totp_secret, totp_code, verify_totp


class Stage4AdminRemoteConfigTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.app = VuzBackendApp(Path(self.tmp.name))
        self.app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def _call(
        self,
        method: str,
        path: str,
        body: dict | None = None,
        token: str | None = None,
    ) -> tuple[int, dict, bytes]:
        headers: dict[str, str] = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        raw_body = b"" if body is None else json.dumps(body).encode("utf-8")
        status, _, resp_bytes = self.app.handle(method, path, headers, raw_body, client_ip="127.0.0.1")
        try:
            payload = json.loads(resp_bytes.decode("utf-8"))
        except Exception:
            payload = {"raw": resp_bytes.decode("utf-8", errors="replace")}
        return status, payload, resp_bytes

    def _login_root(self, totp: str = "") -> tuple[int, dict]:
        body = {"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "ADMIN-WEB"}
        if totp:
            body["totp_code"] = totp
        st, res, _ = self._call("POST", "/api/auth/login", body)
        return st, res

    def test_admin_2fa_totp_lifecycle(self) -> None:
        secret = generate_totp_secret()
        code = totp_code(secret, for_time=1700000000)
        self.assertTrue(verify_totp(secret, code, for_time=1700000000))
        self.assertFalse(verify_totp(secret, "000000", for_time=1700000000))

        st, login = self._login_root()
        self.assertEqual(st, 200)
        token = login["access_token"]

        st, setup, _ = self._call("POST", "/api/admin/2fa/setup", {}, token=token)
        self.assertEqual(st, 200)
        srv_secret = setup["secret"]
        self.assertIn("otpauth://totp/", setup["otpauth_uri"])

        valid_now = totp_code(srv_secret)
        st, en, _ = self._call("POST", "/api/admin/2fa/enable", {"totp_code": valid_now}, token=token)
        self.assertEqual(st, 200)
        self.assertTrue(en["totp_enabled"])

        # Login without code -> TOTP_REQUIRED
        st, req_otp = self._login_root()
        self.assertEqual(st, 401)
        self.assertEqual(req_otp["code"], "TOTP_REQUIRED")

        # Login with wrong code -> INVALID_TOTP
        st, bad_otp = self._login_root("123456" if valid_now != "123456" else "654321")
        self.assertEqual(st, 401)
        self.assertEqual(bad_otp["code"], "INVALID_TOTP")

        # Login with valid code -> 200
        st, ok_otp = self._login_root(totp_code(srv_secret))
        self.assertEqual(st, 200)

        # Disable 2FA
        st, dis, _ = self._call("POST", "/api/admin/2fa/disable", {"totp_code": totp_code(srv_secret)}, token=ok_otp["access_token"])
        self.assertEqual(st, 200)
        self.assertFalse(dis["totp_enabled"])

    def test_signed_remote_config_promote_rollback_flags_and_user_override(self) -> None:
        _, login = self._login_root()
        token = login["access_token"]

        # Fetch public signed remote config
        st, rc1, _ = self._call("GET", "/api/config/remote?env=production")
        self.assertEqual(st, 200)
        valid, verified_payload = self.app.keyring.verify_license_envelope(
            {"payload_b64": rc1["payload_b64"], "signature_ed25519_b64": rc1["signature_b64"]}
        )
        self.assertTrue(valid)
        self.assertEqual(verified_payload["config_version"], 1)
        self.assertTrue(verified_payload["developer_mode_allowed"])

        # Update production config -> v2
        st, upd, _ = self._call(
            "POST",
            "/api/admin/config",
            {
                "env": "production",
                "developer_mode_allowed": False,
                "ai_enabled": True,
                "free_ai_daily_quota": 15,
                "blocked_keywords": ["keygen", "crack"],
                "maintenance_message": "Planned maintenance",
                "note": "Lock dev mode",
            },
            token=token,
        )
        self.assertEqual(st, 200)
        self.assertEqual(upd["config_version"], 2)

        st, admin_cfg, _ = self._call("GET", "/api/admin/config?env=production", token=token)
        self.assertEqual(st, 200)
        self.assertFalse(admin_cfg["config"]["developer_mode_allowed"])
        self.assertGreaterEqual(len(admin_cfg["history"]), 2)
        v1_hist_id = admin_cfg["history"][-1]["id"]

        # 1-click Rollback back to v1 snapshot -> monotonic version becomes 3!
        st, rb, _ = self._call("POST", "/api/admin/config/rollback", {"env": "production", "history_id": v1_hist_id}, token=token)
        self.assertEqual(st, 200)
        self.assertEqual(rb["config_version"], 3)
        self.assertTrue(rb["config"]["developer_mode_allowed"])

        # Staging -> Production promote
        st, _, _ = self._call(
            "POST",
            "/api/admin/config",
            {"env": "staging", "free_ai_daily_quota": 35, "blocked_keywords": ["malware"]},
            token=token,
        )
        self.assertEqual(st, 200)
        st, _, _ = self._call(
            "POST",
            "/api/admin/flags",
            {"env": "staging", "flag_key": "ai_assistant", "enabled": True, "kill_switch": True, "rollout_pct": 50},
            token=token,
        )
        self.assertEqual(st, 200)
        st, prom, _ = self._call("POST", "/api/admin/config/promote", {}, token=token)
        self.assertEqual(st, 200)
        self.assertEqual(prom["config"]["free_ai_daily_quota"], 35)
        self.assertTrue(prom["config"]["feature_flags"]["ai_assistant"]["kill_switch"])

        # Per-user Developer Mode override
        st, _, _ = self._call("POST", "/api/admin/dev-mode/user", {"username": "kimvu_tester", "dev_allowed": False}, token=token)
        self.assertEqual(st, 200)
        _, rc_user, _ = self._call("GET", "/api/config/remote?env=production&username=kimvu_tester")
        self.assertFalse(rc_user["config"]["developer_mode_allowed"])
        _, rc_other, _ = self._call("GET", "/api/config/remote?env=production&username=someone_else")
        self.assertTrue(rc_other["config"]["developer_mode_allowed"])

    def test_ota_staged_rollout_revoke_and_csv_audit_export(self) -> None:
        _, login = self._login_root()
        token = login["access_token"]

        st, pub, _ = self._call(
            "POST",
            "/api/admin/ota/publish",
            {
                "channel": "Stable",
                "version": "1.2.5",
                "version_code": 18,
                "min_version_code": 12,
                "rollout_pct": 25,
                "is_mandatory": True,
                "release_notes": "Stage 4 rollout",
            },
            token=token,
        )
        self.assertEqual(st, 200)

        st, upd_json, _ = self._call("GET", "/api/ota/update.json?channel=Stable")
        self.assertEqual(st, 200)
        self.assertEqual(upd_json["latestVersionCode"], 18)
        self.assertEqual(upd_json["rolloutPct"], 25)
        self.assertTrue(upd_json["mandatory"])
        self.assertFalse(upd_json["paused"])

        # Instant revoke OTA
        st, rev, _ = self._call("POST", "/api/admin/ota/revoke", {"channel": "Stable", "paused": True}, token=token)
        self.assertEqual(st, 200)
        self.assertTrue(rev["is_paused"])
        _, upd_json2, _ = self._call("GET", "/api/ota/update.json?channel=Stable")
        self.assertTrue(upd_json2["paused"])

        # Formula injection neutralization in CSV export
        self.app.db.audit("vuz_root", "test.csv", "=CMD|'/C calc'!A0", "+1234-danger", "WARN")
        st, _, csv_bytes = self._call("GET", "/api/admin/audit/export", token=token)
        self.assertEqual(st, 200)
        csv_text = csv_bytes.decode("utf-8")
        self.assertIn("'=CMD|", csv_text)
        self.assertIn("'+1234-danger", csv_text)


if __name__ == "__main__":
    unittest.main()
