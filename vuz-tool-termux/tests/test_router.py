"""Unit tests for AIRouter (priority fallback, retry/backoff, cache, budget, dialects)."""
from __future__ import annotations

import os
import sys
import tempfile
import unittest
import urllib.error
from pathlib import Path
from typing import Any, Dict, List

TERMUX_ROOT = Path(__file__).resolve().parent.parent
if str(TERMUX_ROOT) not in sys.path:
    sys.path.insert(0, str(TERMUX_ROOT))

from vuzbot.ai import (  # noqa: E402
    AICache,
    AIRouter,
    AIRouterError,
    BudgetExceededError,
    CostTracker,
    ProviderConfig,
)
from vuzbot.ai.router import build_provider_request, parse_provider_response  # noqa: E402


class AIRouterTests(unittest.TestCase):
    def test_priority_fallback_and_exponential_backoff(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            sleeps: List[float] = []
            calls: List[str] = []

            def fake_http(url: str, payload: Dict[str, Any], headers: Dict[str, str], timeout: float) -> Any:
                calls.append(url)
                if "primary" in url:
                    raise urllib.error.URLError("connection refused")
                return {
                    "choices": [{"message": {"content": "from-backup"}}],
                    "usage": {"prompt_tokens": 10, "completion_tokens": 5},
                }

            ai_cfg = {
                "model": "auto",
                "retry_attempts": 3,
                "cache_enabled": True,
                "providers": [
                    {"name": "backup", "base_url": "http://backup.local/v1", "model": "b1", "priority": 20},
                    {"name": "primary", "base_url": "http://primary.local/v1", "model": "p1", "priority": 1},
                ],
            }
            router = AIRouter(
                ai_cfg,
                cache=AICache(os.path.join(tmp, "cache.db"), ttl_sec=60),
                cost_tracker=CostTracker(os.path.join(tmp, "cost.db")),
                http_caller=fake_http,
                sleep_fn=sleeps.append,
            )
            reply = router.chat([{"role": "user", "content": "xin chào"}])
            self.assertEqual(reply, "from-backup")
            self.assertEqual(router.last_provider, "backup")
            # Primary tried 3 times with backoff [1.0, 2.0] before falling back.
            self.assertEqual(sum("primary" in c for c in calls), 3)
            self.assertEqual(sum("backup" in c for c in calls), 1)
            self.assertEqual(sleeps, [1.0, 2.0])

    def test_sqlite_cache_hit_and_ttl_expiry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cache = AICache(os.path.join(tmp, "cache.db"), ttl_sec=10)
            msgs = [{"role": "user", "content": "2+2=?"}]
            cache.set("m1", msgs, "4", ttl_sec=10, now=100.0)
            self.assertEqual(cache.get("m1", msgs, now=105.0), "4")
            self.assertIsNone(cache.get("m1", msgs, now=115.0))
            self.assertEqual(cache.stats()["entries"], 0)

            hit_calls = 0

            def fake_http(url: str, payload: Dict[str, Any], headers: Dict[str, str], timeout: float) -> Any:
                nonlocal hit_calls
                hit_calls += 1
                return {"choices": [{"message": {"content": "cached-answer"}}]}

            router = AIRouter(
                {"model": "m1", "cache_enabled": True, "providers": [{"name": "p1", "base_url": "http://x/v1", "model": "m1"}]},
                cache=cache,
                cost_tracker=CostTracker(os.path.join(tmp, "cost.db")),
                http_caller=fake_http,
            )
            self.assertEqual(router.chat(msgs), "cached-answer")
            self.assertFalse(router.last_cache_hit)
            self.assertEqual(router.chat(msgs), "cached-answer")
            self.assertTrue(router.last_cache_hit)
            self.assertEqual(hit_calls, 1)

    def test_daily_token_and_cost_budget_enforcement(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            alerts: List[str] = []
            cost = CostTracker(
                os.path.join(tmp, "cost.db"),
                daily_token_limit=50,
                daily_cost_limit=0.01,
                alert_fn=alerts.append,
            )
            cost.record("p1", "m1", tokens_in=30, tokens_out=15, cost_per_1k=0.0)
            with self.assertRaises(BudgetExceededError):
                cost.check_budget(estimated_tokens=10, estimated_cost=0.0)
            self.assertTrue(alerts)

            cost2 = CostTracker(
                os.path.join(tmp, "cost2.db"),
                daily_token_limit=100000,
                daily_cost_limit=0.01,
            )
            cost2.record("p1", "m1", tokens_in=1000, tokens_out=0, cost_per_1k=0.01)
            with self.assertRaises(BudgetExceededError):
                cost2.check_budget(estimated_tokens=100, estimated_cost=0.005)

    def test_provider_dialects_openai_anthropic_gemini_ollama(self) -> None:
        msgs = [
            {"role": "system", "content": "Bạn là VuzBot"},
            {"role": "user", "content": "Xin chào"},
        ]

        # Anthropic
        p_ant = ProviderConfig(name="claude", type="anthropic", base_url="https://api.anthropic.com/v1", model="claude-3-5-sonnet")
        url, payload, headers = build_provider_request(p_ant, msgs, "sk-ant-test")
        self.assertTrue(url.endswith("/v1/messages"))
        self.assertEqual(headers["x-api-key"], "sk-ant-test")
        self.assertEqual(payload["system"], "Bạn là VuzBot")
        text, tin, tout = parse_provider_response(
            p_ant,
            {"content": [{"type": "text", "text": "Xin chào!"}], "usage": {"input_tokens": 12, "output_tokens": 4}},
            fallback_in_tokens=1,
        )
        self.assertEqual((text, tin, tout), ("Xin chào!", 12, 4))

        # Gemini (must pass API key via header, NEVER query param)
        p_gem = ProviderConfig(name="gemini", type="gemini", base_url="https://generativelanguage.googleapis.com/v1beta", model="gemini-2.0-flash")
        url_g, payload_g, headers_g = build_provider_request(p_gem, msgs, "AIzaTestKey")
        self.assertIn("models/gemini-2.0-flash:generateContent", url_g)
        self.assertNotIn("key=", url_g)
        self.assertEqual(headers_g["x-goog-api-key"], "AIzaTestKey")
        self.assertIn("systemInstruction", payload_g)
        text_g, tin_g, tout_g = parse_provider_response(
            p_gem,
            {
                "candidates": [{"content": {"parts": [{"text": "Chào từ Gemini"}]}}],
                "usageMetadata": {"promptTokenCount": 9, "candidatesTokenCount": 6},
            },
            fallback_in_tokens=1,
        )
        self.assertEqual((text_g, tin_g, tout_g), ("Chào từ Gemini", 9, 6))

        # Ollama native
        p_oll = ProviderConfig(name="ollama", type="ollama", base_url="http://127.0.0.1:11434", model="llama3.2")
        url_o, payload_o, _ = build_provider_request(p_oll, msgs, "")
        self.assertTrue(url_o.endswith("/api/chat"))
        self.assertFalse(payload_o["stream"])
        text_o, tin_o, tout_o = parse_provider_response(
            p_oll,
            {"message": {"content": "Chào từ Ollama"}, "prompt_eval_count": 7, "eval_count": 5},
            fallback_in_tokens=1,
        )
        self.assertEqual((text_o, tin_o, tout_o), ("Chào từ Ollama", 7, 5))

    def test_all_providers_fail_raises_redacted_error(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            def fail_http(url: str, payload: Dict[str, Any], headers: Dict[str, str], timeout: float) -> Any:
                raise RuntimeError("boom api_key=sk-supersecretvalue1234567890")

            router = AIRouter(
                {
                    "model": "m",
                    "retry_attempts": 1,
                    "cache_enabled": False,
                    "providers": [{"name": "p1", "base_url": "http://bad/v1", "model": "m"}],
                },
                cost_tracker=CostTracker(os.path.join(tmp, "cost.db")),
                http_caller=fail_http,
            )
            with self.assertRaises(AIRouterError) as ctx:
                router.chat([{"role": "user", "content": "hi"}])
            self.assertNotIn("sk-supersecretvalue1234567890", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
