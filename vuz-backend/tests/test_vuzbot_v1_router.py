"""Unit tests for versioned /v1/bot/* and /api/bot/v2/manifest router via real handle()."""
from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

BACKEND_ROOT = Path(__file__).resolve().parent.parent
if str(BACKEND_ROOT) not in sys.path:
    sys.path.insert(0, str(BACKEND_ROOT))

from vuz_backend.app import VuzBackendApp  # noqa: E402


class VuzBotRouterTests(unittest.TestCase):
    def test_v1_bot_routes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            app = VuzBackendApp(data_dir=Path(tmp))
            code_h, _hdr, body_h = app.handle("GET", "/v1/bot/health", {}, b"", "127.0.0.1")
            self.assertEqual(code_h, 200)
            jh = json.loads(body_h.decode("utf-8"))
            self.assertTrue(jh["ok"])
            self.assertEqual(jh["schema_version"], 2)

            code_c, _hdr, body_c = app.handle("GET", "/v1/bot/capabilities", {}, b"", "127.0.0.1")
            self.assertEqual(code_c, 200)
            jc = json.loads(body_c.decode("utf-8"))
            for ch in ("telegram", "zalo", "discord", "matrix", "email", "sms", "webchat"):
                self.assertIn(ch, jc["channels"])
            self.assertIn("prompt_injection_shield", jc["features"])

            code_m, _hdr, body_m = app.handle("GET", "/api/bot/v2/manifest", {}, b"", "127.0.0.1")
            self.assertEqual(code_m, 200)
            self.assertEqual(json.loads(body_m.decode("utf-8"))["bot_core_version"], "2.0.0")

            code_s, _hdr, body_s = app.handle("GET", "/v1/bot/schema", {}, b"", "127.0.0.1")
            self.assertEqual(code_s, 200)
            self.assertIn("@vault:NAME", json.loads(body_s.decode("utf-8"))["secret_refs"])


if __name__ == "__main__":
    unittest.main()
