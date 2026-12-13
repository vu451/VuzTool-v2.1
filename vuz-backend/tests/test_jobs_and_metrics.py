"""Tests for standardized Local Job API (/api/jobs, SSE events) and Admin AI Health metrics."""

from __future__ import annotations

import json
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from urllib.request import Request, urlopen

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend.app import VuzBackendApp
from vuz_backend.security import compute_request_hmac
from vuz_server import build_http_server


class JobsAndAiHealthMetricsTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.tmp.name)
        self.app = VuzBackendApp(self.data_dir, require_local_token=True, local_token_ttl_sec=600)
        self.app.db.bootstrap_super_admin("vuz_root", "SuperAdmin#2026")
        self.token = self.app.local_session_token
        self.device_id = "DEV-JOB-TEST"

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def _signed_local_headers(self, method: str, path: str, body: bytes, nonce: str) -> dict[str, str]:
        ts_s = str(int(time.time()))
        sig = compute_request_hmac(self.token, method, path, ts_s, nonce, body)
        return {
            "Content-Type": "application/json",
            "X-Vuz-Session-Token": self.token,
            "X-Vuz-Device-Id": self.device_id,
            "X-Vuz-Timestamp": ts_s,
            "X-Vuz-Nonce": nonce,
            "X-Vuz-Signature": sig,
        }

    def test_jobs_rest_lifecycle_and_sse_streaming(self) -> None:
        # 1. Policy blocked job must return 403
        bad_body = json.dumps({"command": "rm -rf /", "kind": "command"}).encode("utf-8")
        st_bad, _, _ = self.app.handle(
            "POST", "/api/jobs", self._signed_local_headers("POST", "/api/jobs", bad_body, "nonce-job-bad-1"), bad_body, "127.0.0.1"
        )
        self.assertEqual(st_bad, 403)

        # 2. Valid job creation -> 201
        ok_body = json.dumps({"command": "echo hello_vuz_job", "kind": "kit"}).encode("utf-8")
        st_ok, _, raw_ok = self.app.handle(
            "POST", "/api/jobs", self._signed_local_headers("POST", "/api/jobs", ok_body, "nonce-job-ok-1"), ok_body, "127.0.0.1"
        )
        self.assertEqual(st_ok, 201)
        created = json.loads(raw_ok.decode("utf-8"))
        job_id = created["job_id"]
        self.assertEqual(created["job"]["kind"], "kit")

        # Wait briefly for short echo command to finish
        time.sleep(0.25)

        # 3. GET /api/jobs & GET /api/jobs/{id}
        st_list, _, raw_list = self.app.handle(
            "GET", "/api/jobs", self._signed_local_headers("GET", "/api/jobs", b"", "nonce-job-list-1"), b"", "127.0.0.1"
        )
        self.assertEqual(st_list, 200)
        jobs = json.loads(raw_list.decode("utf-8"))["jobs"]
        self.assertTrue(any(j["job_id"] == job_id for j in jobs))

        get_path = f"/api/jobs/{job_id}"
        st_get, _, raw_get = self.app.handle(
            "GET", get_path, self._signed_local_headers("GET", get_path, b"", "nonce-job-get-1"), b"", "127.0.0.1"
        )
        self.assertEqual(st_get, 200)
        self.assertEqual(json.loads(raw_get.decode("utf-8"))["job"]["status"], "completed")

        # 4. SSE stream over live HTTP server (/api/jobs/{id}/events)
        server = build_http_server("127.0.0.1", 0, self.data_dir, app_instance=self.app)
        port = server.server_address[1]
        th = threading.Thread(target=server.serve_forever, daemon=True)
        th.start()
        try:
            ev_path = f"/api/jobs/{job_id}/events"
            hdrs = self._signed_local_headers("GET", ev_path, b"", "nonce-job-sse-1")
            req = Request(f"http://127.0.0.1:{port}{ev_path}", headers=hdrs, method="GET")
            with urlopen(req, timeout=3) as resp:
                self.assertEqual(resp.status, 200)
                sse_text = resp.read().decode("utf-8")
                self.assertIn("hello_vuz_job", sse_text)
                self.assertIn("event: done", sse_text)
        finally:
            server.shutdown()
            server.server_close()

        # 5. DELETE /api/jobs/{id}
        st_del, _, raw_del = self.app.handle(
            "DELETE", get_path, self._signed_local_headers("DELETE", get_path, b"", "nonce-job-del-1"), b"", "127.0.0.1"
        )
        self.assertEqual(st_del, 200)
        self.assertTrue(json.loads(raw_del.decode("utf-8"))["stopped"])

    def test_admin_ai_health_metrics_returns_aggregate_without_pii(self) -> None:
        login_body = json.dumps({"username": "vuz_root", "password": "SuperAdmin#2026", "device_id": "ADMIN-1"}).encode("utf-8")
        st_l, _, raw_l = self.app.handle(
            "POST",
            "/api/auth/login",
            {"Content-Type": "application/json", "X-Vuz-Session-Token": self.token},
            login_body,
            "127.0.0.1",
        )
        self.assertEqual(st_l, 200)
        jwt_tok = json.loads(raw_l.decode("utf-8"))["access_token"]

        st_m, _, raw_m = self.app.handle(
            "GET",
            "/api/admin/metrics/ai-health",
            {"Authorization": f"Bearer {jwt_tok}", "X-Vuz-Session-Token": self.token},
            b"",
            "127.0.0.1",
        )
        self.assertEqual(st_m, 200)
        metrics = json.loads(raw_m.decode("utf-8"))
        self.assertTrue(metrics["ok"])
        self.assertTrue(metrics["aggregate_only"])
        self.assertIn("ai_policy", metrics)
        self.assertIn("termux_jobs", metrics)
        self.assertIn("last_24h", metrics)
        serialized = json.dumps(metrics)
        self.assertNotIn("SuperAdmin#2026", serialized)
        self.assertNotIn("pw_hash", serialized)


if __name__ == "__main__":
    unittest.main()
