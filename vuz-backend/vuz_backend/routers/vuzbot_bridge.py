"""Versioned /v1/bot/* router exposing VuzBot v2 capabilities and schema metadata."""
from __future__ import annotations

from typing import Any, Dict, Optional, Tuple

BOT_API_VERSION = "v1"
BOT_CORE_VERSION = "2.0.0"
BOT_SCHEMA_VERSION = 2

SUPPORTED_CHANNELS = [
    "telegram",
    "zalo",
    "discord",
    "matrix",
    "email",
    "sms",
    "webchat",
    "webhook",
]

SUPPORTED_PROVIDERS = [
    "openai_compatible",
    "openai",
    "anthropic",
    "gemini",
    "ollama",
]


def handle_vuzbot_get(path: str, app_version: str) -> Optional[Tuple[int, Dict[str, Any]]]:
    """Handle ``GET /v1/bot/*`` and ``GET /api/bot/v2/manifest`` routes.

    Returns ``(status_code, json_body)`` when matched, else ``None``.
    """
    if path == "/v1/bot/health":
        return 200, {
            "ok": True,
            "api_version": BOT_API_VERSION,
            "bot_core_version": BOT_CORE_VERSION,
            "schema_version": BOT_SCHEMA_VERSION,
            "backend_version": app_version,
        }

    if path in ("/v1/bot/capabilities", "/api/bot/v2/manifest"):
        return 200, {
            "ok": True,
            "api_version": BOT_API_VERSION,
            "bot_core_version": BOT_CORE_VERSION,
            "schema_version": BOT_SCHEMA_VERSION,
            "channels": SUPPORTED_CHANNELS,
            "ai_providers": SUPPORTED_PROVIDERS,
            "features": [
                "vault_scrypt_encrypted",
                "audit_sha256_hash_chain",
                "ai_router_fallback_cache_cost",
                "sqlite_history_summarization",
                "cron_scheduler",
                "durable_task_queue",
                "workflow_if_this_then_that",
                "uptime_ssl_dns_port_monitor",
                "prompt_injection_shield",
                "offline_rag_fts5",
                "signed_sandboxed_plugins",
                "webchat_local_loopback",
                "tui_cyber_dashboard",
            ],
            "frozen_contract": {
                "notify": "POST /notify (X-Signature HMAC-SHA256, max_skew=300s)",
                "hook": "POST /hook ({user, text, ts} -> {reply})",
                "cli": "vuzbot init|doctor|start|stop|status --json|run|notify|console|vault|audit|tui",
            },
        }

    if path == "/v1/bot/schema":
        return 200, {
            "ok": True,
            "schema_version": BOT_SCHEMA_VERSION,
            "secret_refs": ["@env:NAME", "@file:/path", "@vault:NAME"],
            "default_gateway": "127.0.0.1:8790",
            "required_top_keys": [
                "schema_version",
                "owner_ids",
                "ai",
                "gateway",
                "webhook",
                "tools",
                "rate_limit",
            ],
        }

    return None
