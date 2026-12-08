"""Security verification tests for local vuz_server.py / VuzBackendApp bridge (127.0.0.1:8787)."""

from __future__ import annotations

import json
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend.app import VuzBackendApp
from vuz_backend.security import compute_request_hmac
from vuz_server import build_http_server


class LocalServerSecurityTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.tmp.name)
        self.app = VuzBackendApp(self.data_dir, require_local_token=True, local_token_ttl_sec=600)
        self.token = self.app.local_session_token
        self.device_id = "DEV-LOCAL-01"

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def _signed_headers(
        self,
        method: str,
        path: str,
        body: bytes,
        *,
        token: str | None = None,
        device_id: str | None = None,
        nonce: str = "nonce-local-test-0001",
        timestamp: int | None = None,
        signature: str | None = None,
    ) -> dict[str, str]:
        tok = self.token if token is None else token
        dev = self.device_id if device_id is None else device_id
        ts_val = int(time.time()) if timestamp is None else timestamp
        ts_s = str(ts_val)
        sig = signature or compute_request_hmac(tok, method, path, ts_s, nonce, body)
        hdrs = {
            "Content-Type": "application/json",
            "X-Vuz-Timestamp": ts_s,
            "X-Vuz-Nonce": nonce,
            "X-Vuz-Signature": sig,
        }
        if tok != "":
            hdrs["X-Vuz-Session-Token"] = tok
        if dev != "":
            hdrs["X-Vuz-Device-Id"] = dev
        return hdrs

    def test_valid_signed_termux_doctor_succeeds(self) -> None:
        hdrs = self._signed_headers("GET", "/api/termux/doctor", b"", nonce="nonce-doctor-valid-1")
        st, resp_hdrs, resp_bytes = self.app.handle("GET", "/api/termux/doctor", hdrs, b"", client_ip="127.0.0.1")
        self.assertEqual(st, 200)
        self.assertTrue(json.loads(resp_bytes.decode("utf-8"))["ok"])
        for h in resp_hdrs:
            self.assertFalse(h.lower().startswith("access-control-allow-"))

    def test_missing_and_wrong_session_token_rejected(self) -> None:
        hdrs_missing = self._signed_headers("GET", "/api/termux/doctor", b"", token="", nonce="nonce-tok-miss-1")
        st, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_missing, b"", client_ip="127.0.0.1")
        self.assertEqual(st, 401)

        hdrs_wrong = self._signed_headers("GET", "/api/termux/doctor", b"", token="wrong-token-value", nonce="nonce-tok-bad-1")
        st2, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_wrong, b"", client_ip="127.0.0.1")
        self.assertEqual(st2, 401)

    def test_expired_local_session_token_rejected(self) -> None:
        expired_app = VuzBackendApp(self.data_dir / "exp", require_local_token=True, local_token_ttl_sec=1)
        expired_app.local_token_expires_at = time.time() - 5
        ts_s = str(int(time.time()))
        nonce = "nonce-exp-tok-0001"
        sig = compute_request_hmac(expired_app.local_session_token, "GET", "/api/termux/doctor", ts_s, nonce, b"")
        hdrs = {
            "X-Vuz-Session-Token": expired_app.local_session_token,
            "X-Vuz-Device-Id": self.device_id,
            "X-Vuz-Timestamp": ts_s,
            "X-Vuz-Nonce": nonce,
            "X-Vuz-Signature": sig,
        }
        st, _, body = expired_app.handle("GET", "/api/termux/doctor", hdrs, b"", client_ip="127.0.0.1")
        self.assertEqual(st, 401)
        self.assertEqual(json.loads(body.decode("utf-8"))["code"], "LOCAL_TOKEN_EXPIRED")

    def test_replay_nonce_and_timestamp_window_and_bad_hmac(self) -> None:
        body = json.dumps({"command": "pwd"}).encode("utf-8")

        # Duplicate nonce -> first 200, replay 409
        hdrs = self._signed_headers("POST", "/api/termux/exec", body, nonce="nonce-replay-check-1")
        st1, _, _ = self.app.handle("POST", "/api/termux/exec", hdrs, body, client_ip="127.0.0.1")
        self.assertEqual(st1, 200)
        st_rep, _, body_rep = self.app.handle("POST", "/api/termux/exec", hdrs, body, client_ip="127.0.0.1")
        self.assertEqual(st_rep, 409)
        self.assertEqual(json.loads(body_rep.decode("utf-8"))["code"], "REPLAY_DETECTED")

        # Stale timestamp (>60s) -> 401
        stale_ts = int(time.time()) - 120
        hdrs_stale = self._signed_headers("GET", "/api/termux/doctor", b"", nonce="nonce-stale-ts-1", timestamp=stale_ts)
        st_stale, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_stale, b"", client_ip="127.0.0.1")
        self.assertEqual(st_stale, 401)

        # Future timestamp (>60s) -> 401
        future_ts = int(time.time()) + 120
        hdrs_future = self._signed_headers("GET", "/api/termux/doctor", b"", nonce="nonce-future-ts-1", timestamp=future_ts)
        st_fut, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_future, b"", client_ip="127.0.0.1")
        self.assertEqual(st_fut, 401)

        # Tampered HMAC signature -> 401
        hdrs_bad_sig = self._signed_headers(
            "GET", "/api/termux/doctor", b"", nonce="nonce-bad-sig-001", signature="0" * 64
        )
        st_sig, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_bad_sig, b"", client_ip="127.0.0.1")
        self.assertEqual(st_sig, 401)

        # Missing or invalid Device-Id -> 401
        hdrs_no_dev = self._signed_headers("GET", "/api/termux/doctor", b"", device_id="", nonce="nonce-nodev-001")
        st_dev, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_no_dev, b"", client_ip="127.0.0.1")
        self.assertEqual(st_dev, 401)

    def test_cors_disabled_non_loopback_rejected_and_rate_limit(self) -> None:
        # Preflight OPTIONS disabled
        st_opt, opt_hdrs, _ = self.app.handle("OPTIONS", "/api/termux/exec", {}, b"", client_ip="127.0.0.1")
        self.assertEqual(st_opt, 403)
        self.assertFalse(any(k.lower().startswith("access-control-") for k in opt_hdrs))

        # Browser Origin on /api/termux/* rejected even from localhost
        hdrs_origin = self._signed_headers("GET", "/api/termux/doctor", b"", nonce="nonce-origin-1")
        hdrs_origin["Origin"] = "http://localhost:3000"
        st_orig, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_origin, b"", client_ip="127.0.0.1")
        self.assertEqual(st_orig, 403)

        # External Origin on any /api/* rejected
        st_ext, _, _ = self.app.handle("GET", "/api/health", {"Origin": "https://evil.example"}, b"", client_ip="127.0.0.1")
        self.assertEqual(st_ext, 403)

        # Non-loopback client IP rejected
        hdrs_ip = self._signed_headers("GET", "/api/termux/doctor", b"", nonce="nonce-remoteip-1")
        st_ip, _, _ = self.app.handle("GET", "/api/termux/doctor", hdrs_ip, b"", client_ip="192.168.1.99")
        self.assertEqual(st_ip, 403)

        # Rate limit after 60 requests in window -> 429
        hit_429 = False
        for idx in range(65):
            hdr = self._signed_headers("GET", "/api/termux/doctor", b"", nonce=f"nonce-rl-loop-{idx:04d}")
            st_rl, _, _ = self.app.handle("GET", "/api/termux/doctor", hdr, b"", client_ip="127.0.0.1")
            if st_rl == 429:
                hit_429 = True
                break
        self.assertTrue(hit_429, "Expected sliding window rate limiter to trigger HTTP 429")

    def test_loopback_bind_enforced_and_live_auth_check(self) -> None:
        with self.assertRaises(ValueError):
            build_http_server("0.0.0.0", 0, self.data_dir)
        with self.assertRaises(ValueError):
            build_http_server("192.168.1.10", 0, self.data_dir)

        server = build_http_server("127.0.0.1", 0, self.data_dir, app_instance=self.app)
        port = server.server_address[1]
        th = threading.Thread(target=server.serve_forever, daemon=True)
        th.start()
        try:
            # Unauthorized call without headers simulating another unprivileged app on device -> 401
            req = Request(f"http://127.0.0.1:{port}/api/termux/doctor", method="GET")
            with self.assertRaises(HTTPError) as ctx:
                urlopen(req, timeout=3)
            self.assertEqual(ctx.exception.code, 401)
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    unittest.main()
