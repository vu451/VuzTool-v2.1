"""Contract tests ensuring frozen App <-> VuzBot interfaces remain compatible."""
from __future__ import annotations

import hashlib
import hmac
import json
import os
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

TERMUX_ROOT = Path(__file__).resolve().parent.parent
if str(TERMUX_ROOT) not in sys.path:
    sys.path.insert(0, str(TERMUX_ROOT))

from vuzbot import SCHEMA_VERSION, VERSION  # noqa: E402
from vuzbot.core import Core, State  # noqa: E402
from vuzbot.gateway import Gateway  # noqa: E402
from vuzbot.history import HistoryStore  # noqa: E402
from vuzbot.security import AuditLog  # noqa: E402
from vuzbot.utils.config import DEFAULT_CONFIG, deep_merge  # noqa: E402


def _sign(secret: str, raw: bytes) -> str:
    return hmac.new(secret.encode("utf-8"), raw, hashlib.sha256).hexdigest()


class ContractTests(unittest.TestCase):
    def _make_gateway(self, tmp: str, secret: str = "contract-secret"):
        cfg = deep_merge(
            DEFAULT_CONFIG,
            {
                "owner_ids": {"telegram": ["111"], "webhook": ["owner_hook"]},
                "webhook": {"enabled": True, "secret": secret, "max_skew": 300},
                "gateway": {"host": "127.0.0.1", "port": 0},
            },
        )
        core = Core(
            cfg,
            state=State(os.path.join(tmp, "state.json")),
            history=HistoryStore(os.path.join(tmp, "history.db")),
            audit_log=AuditLog(os.path.join(tmp, "audit.jsonl")),
        )
        sent = []
        core.register_channel("telegram", lambda uid, text: sent.append((uid, text)))
        gw = Gateway(core, cfg, core.state)
        return gw, sent, secret

    def test_notify_contract_hmac_and_replay_guard(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            gw, sent, secret = self._make_gateway(tmp)
            try:
                now = int(time.time())
                body = json.dumps({"text": "ping from app", "ts": now, "platforms": ["telegram"]}).encode("utf-8")

                # Bad signature -> 403
                code_bad, _ = gw.on_notify(body, {"X-Signature": "deadbeef"})
                self.assertEqual(code_bad, 403)

                # Stale timestamp (> max_skew 300s) -> 403
                stale = json.dumps({"text": "old", "ts": now - 600}).encode("utf-8")
                code_stale, _ = gw.on_notify(stale, {"X-Signature": _sign(secret, stale)})
                self.assertEqual(code_stale, 403)

                # Valid signature & fresh ts -> 200
                code_ok, resp = gw.on_notify(body, {"X-Signature": _sign(secret, body)})
                self.assertEqual(code_ok, 200)
                self.assertTrue(resp["ok"])
                self.assertEqual(resp["result"]["telegram"], {"sent": 1, "failed": 0})
                self.assertEqual(sent, [("111", "ping from app")])
            finally:
                gw.httpd.server_close()

    def test_hook_contract_owner_ids_enforcement(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            gw, _sent, secret = self._make_gateway(tmp)
            try:
                now = int(time.time())
                # Non-owner blocked from /status
                stranger = json.dumps({"user": "stranger", "text": "/status", "ts": now}).encode("utf-8")
                c1, r1 = gw.on_hook(stranger, {"X-Signature": _sign(secret, stranger)})
                self.assertEqual(c1, 200)
                self.assertIn("chưa được cấp quyền", r1["reply"])

                # Owner allowed to execute /ping
                owner = json.dumps({"user": "owner_hook", "text": "/ping", "ts": now}).encode("utf-8")
                c2, r2 = gw.on_hook(owner, {"X-Signature": _sign(secret, owner)})
                self.assertEqual(c2, 200)
                self.assertIn("pong", r2["reply"])
            finally:
                gw.httpd.server_close()

    def test_cli_status_doctor_and_audit_verify_json_schema(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            env = {**os.environ, "VUZBOT_HOME": tmp}
            launcher = str(TERMUX_ROOT / "vuzbot.py")

            subprocess.run([sys.executable, launcher, "init"], env=env, capture_output=True, text=True, check=True)

            st = subprocess.run(
                [sys.executable, launcher, "status", "--json"],
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            st_j = json.loads(st.stdout)
            for key in ("running", "pid", "version", "schema_version", "adapters", "stats", "started"):
                self.assertIn(key, st_j)
            self.assertFalse(st_j["running"])
            self.assertEqual(st_j["version"], VERSION)
            self.assertEqual(st_j["schema_version"], SCHEMA_VERSION)

            av = subprocess.run(
                [sys.executable, launcher, "audit", "verify", "--json"],
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            self.assertTrue(json.loads(av.stdout)["ok"])

            ver = subprocess.run(
                [sys.executable, "-m", "vuzbot", "version"],
                cwd=str(TERMUX_ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            self.assertEqual(ver.stdout.strip(), VERSION)


if __name__ == "__main__":
    unittest.main()
