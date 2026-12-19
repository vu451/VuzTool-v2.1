"""Unit tests for Core, config migration/deep_merge, AuditLog hash-chain, history, and redaction."""
from __future__ import annotations

import json
import os
import re
import sys
import tempfile
import unittest
from pathlib import Path

TERMUX_ROOT = Path(__file__).resolve().parent.parent
if str(TERMUX_ROOT) not in sys.path:
    sys.path.insert(0, str(TERMUX_ROOT))

from vuzbot.ai import AICache, AIRouter, CostTracker  # noqa: E402
from vuzbot.core import Core  # noqa: E402
from vuzbot.history import HistoryStore  # noqa: E402
from vuzbot.security import AuditLog, RateLimiter  # noqa: E402
from vuzbot.utils.config import DEFAULT_CONFIG, SCHEMA_VERSION, deep_merge, load_config  # noqa: E402
from vuzbot.utils.redact import redact, redact_dict  # noqa: E402


class CoreAndConfigTests(unittest.TestCase):
    def test_deep_merge_preserves_builtin_commands(self) -> None:
        merged = deep_merge(
            DEFAULT_CONFIG,
            {"tools": {"enabled": True, "commands": {"my_cmd": {"cmd": "echo hi", "confirm": False, "desc": "Custom"}}}},
        )
        cmds = merged["tools"]["commands"]
        self.assertIn("my_cmd", cmds)
        self.assertIn("bridge_ping", cmds)
        self.assertIn("x11_status", cmds)
        self.assertTrue(merged["tools"]["enabled"])

    def test_config_auto_migrate_creates_backup_and_strips_null_cmd(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg_path = os.path.join(tmp, "config.json")
            legacy = {
                "owner_ids": {"telegram": ["42"]},
                "ai": {"base_url": "http://127.0.0.1:9999/v1", "model": "legacy-model"},
                "tools": {"commands": {"kit_stop": None, "custom": {"cmd": "echo ok", "confirm": False, "desc": "ok"}}},
            }
            Path(cfg_path).write_text(json.dumps(legacy), encoding="utf-8")

            migrated = load_config(path=cfg_path, auto_migrate=True)
            self.assertEqual(migrated["schema_version"], SCHEMA_VERSION)
            self.assertEqual(migrated["ai"]["providers"][0]["base_url"], "http://127.0.0.1:9999/v1")
            self.assertIn("custom", migrated["tools"]["commands"])
            self.assertIn("bridge_ping", migrated["tools"]["commands"])
            self.assertNotIn("kit_stop", migrated["tools"]["commands"])

            backups = list(Path(tmp).glob("config.json.v1.*.bak"))
            self.assertEqual(len(backups), 1)
            self.assertNotIn("schema_version", json.loads(backups[0].read_text(encoding="utf-8")))

    def test_audit_hash_chain_and_tamper_detection(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            apath = os.path.join(tmp, "audit.jsonl")
            audit = AuditLog(apath)
            audit.append("telegram", "111", "start", True)
            audit.append("telegram", "111", "tool_run", True, "token=123456:SECRET_SHOULD_HIDE")
            audit.append("webhook", "u1", "denied", False)

            ok, count, err = audit.verify_chain()
            self.assertTrue(ok)
            self.assertEqual(count, 3)
            self.assertIsNone(err)
            raw = Path(apath).read_text(encoding="utf-8")
            self.assertNotIn("SECRET_SHOULD_HIDE", raw)

            # Tampering a field inside line 2 must break hash chain verification.
            lines = raw.splitlines()
            rec = json.loads(lines[1])
            rec["action"] = "tampered_action"
            lines[1] = json.dumps(rec, ensure_ascii=False, sort_keys=True)
            Path(apath).write_text("\n".join(lines) + "\n", encoding="utf-8")

            ok2, _count2, err2 = audit.verify_chain()
            self.assertFalse(ok2)
            self.assertIsNotNone(err2)

    def test_sqlite_history_persistence_and_summarization(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            hpath = os.path.join(tmp, "history.db")
            h1 = HistoryStore(db_path=hpath, max_history=2, summarize_threshold=4)
            for i in range(6):
                role = "user" if i % 2 == 0 else "assistant"
                h1.append("telegram", "77", role, f"Tin nhắn số {i}")
            did_sum, summary = h1.maybe_summarize("telegram", "77")
            self.assertTrue(did_sum)
            self.assertIn("Tin nhắn số", summary)

            # Re-open SQLite DB to confirm persistence across restarts.
            h2 = HistoryStore(db_path=hpath, max_history=2, summarize_threshold=4)
            self.assertTrue(h2.get_summary("telegram", "77"))
            recent = h2.get_recent("telegram", "77")
            self.assertEqual(len(recent), 2)
            self.assertEqual(recent[-1]["content"], "Tin nhắn số 5")

    def test_redact_masks_secrets_and_dicts(self) -> None:
        sample = (
            "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.abc.def "
            "openai=sk-1234567890abcdefghijklmn "
            "ant=sk-ant-1234567890abcdef "
            "tg=12345678:ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890 "
            "google=AIzaSyA1234567890abcdefghijklmnopqrstuv"
        )
        masked = redact(sample)
        self.assertNotIn("eyJhbGciOiJIUzI1NiJ9", masked)
        self.assertNotIn("sk-1234567890abcdefghijklmn", masked)
        self.assertNotIn("sk-ant-1234567890abcdef", masked)
        self.assertNotIn("ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890", masked)
        self.assertNotIn("AIzaSyA1234567890abcdefghijklmnopqrstuv", masked)

        d = redact_dict({"api_key": "plain-secret", "token": "@vault:tg_token", "nested": {"note": "ok"}})
        self.assertEqual(d["api_key"], "***")
        self.assertEqual(d["token"], "@vault:tg_token")
        self.assertEqual(d["nested"]["note"], "ok")

    def test_core_commands_confirm_flow_and_rate_limit(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            os.environ["VUZBOT_HOME"] = tmp
            try:
                cfg = deep_merge(
                    DEFAULT_CONFIG,
                    {
                        "owner_ids": {"telegram": ["100"]},
                        "tools": {
                            "enabled": True,
                            "commands": {
                                "danger": {"cmd": "echo done", "confirm": True, "desc": "Risky cmd"},
                            },
                        },
                        "rate_limit": {"per_minute": 5, "per_day": 100},
                    },
                )
                ran = []
                core = Core(
                    cfg,
                    runner=lambda cmd, _t: (ran.append(cmd) or "✅ ok"),
                    ai_router=AIRouter(
                        {"model": "m", "cache_enabled": False, "providers": [{"name": "p", "base_url": "http://x/v1", "model": "m"}]},
                        cache=AICache(os.path.join(tmp, "c.db")),
                        cost_tracker=CostTracker(os.path.join(tmp, "cost.db")),
                        http_caller=lambda *_a: {"choices": [{"message": {"content": "hello-ai"}}]},
                    ),
                    history=HistoryStore(os.path.join(tmp, "h.db")),
                    audit_log=AuditLog(os.path.join(tmp, "a.jsonl")),
                )
                self.assertIn("100", core.handle("telegram", "999", "/id").replace("999", "100"))
                self.assertIn("chưa được cấp quyền", core.handle("telegram", "999", "/status"))
                self.assertIn("Audit: OK", core.handle("telegram", "100", "/status"))
                self.assertIn("danger", core.handle("telegram", "100", "/tools"))
                req = core.handle("telegram", "100", "/run danger")
                m = re.search(r"/confirm (\d{4})", req)
                self.assertIsNotNone(m)
                assert m is not None
                out = core.handle("telegram", "100", f"/confirm {m.group(1)}")
                self.assertIn("ok", out)
                self.assertEqual(ran, ["echo done"])

                # Rate limiter blocks burst beyond per_minute.
                rl = RateLimiter(per_minute=2, per_day=3)
                self.assertTrue(rl.allow("tg:1", now=10.0))
                self.assertTrue(rl.allow("tg:1", now=20.0))
                self.assertFalse(rl.allow("tg:1", now=30.0))
                self.assertTrue(rl.allow("tg:1", now=71.0))
                self.assertFalse(rl.allow("tg:1", now=131.0))  # per_day=3 reached
            finally:
                os.environ.pop("VUZBOT_HOME", None)


if __name__ == "__main__":
    unittest.main()
