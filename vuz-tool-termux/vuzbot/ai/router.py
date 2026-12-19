"""Multi-provider AI router with priority fallback, retry/backoff, cache, and budget."""
from __future__ import annotations

import time
import urllib.error
from dataclasses import dataclass
from typing import Any, Callable, Dict, List, Optional, Sequence, Tuple

from ..utils.config import SecretVaultGetter, resolve_secret
from ..utils.http import http_json
from ..utils.redact import log, redact
from .cache import AICache
from .cost import BudgetExceededError, CostTracker, estimate_messages_tokens, estimate_tokens


class AIRouterError(Exception):
    """Raised when all configured AI providers fail."""


@dataclass
class ProviderConfig:
    """Normalized configuration for one AI provider endpoint."""

    name: str
    type: str = "openai_compatible"
    base_url: str = "http://127.0.0.1:20128/v1"
    model: str = "auto"
    api_key: str = ""
    priority: int = 10
    max_tokens: int = 1024
    cost_per_1k: float = 0.0
    timeout: float = 60.0
    enabled: bool = True

    @classmethod
    def from_dict(cls, raw: Dict[str, Any]) -> "ProviderConfig":
        return cls(
            name=str(raw.get("name") or raw.get("type") or "provider"),
            type=str(raw.get("type") or "openai_compatible").lower(),
            base_url=str(raw.get("base_url") or "http://127.0.0.1:20128/v1").rstrip("/"),
            model=str(raw.get("model") or "auto"),
            api_key=str(raw.get("api_key") or ""),
            priority=int(raw.get("priority", 10)),
            max_tokens=int(raw.get("max_tokens", 1024)),
            cost_per_1k=float(raw.get("cost_per_1k", 0.0)),
            timeout=float(raw.get("timeout", 60.0)),
            enabled=bool(raw.get("enabled", True)),
        )


def _split_system(messages: Sequence[Dict[str, Any]]) -> Tuple[str, List[Dict[str, str]]]:
    system_parts: List[str] = []
    convo: List[Dict[str, str]] = []
    for msg in messages:
        role = str(msg.get("role") or "user")
        content = str(msg.get("content") or "")
        if role == "system":
            if content:
                system_parts.append(content)
        else:
            convo.append({"role": role, "content": content})
    return "\n\n".join(system_parts), convo


def build_provider_request(
    provider: ProviderConfig,
    messages: Sequence[Dict[str, Any]],
    api_key: str,
) -> Tuple[str, Dict[str, Any], Dict[str, str]]:
    """Build ``(url, payload, headers)`` for the given provider dialect."""
    ptype = provider.type
    base = provider.base_url.rstrip("/")
    headers: Dict[str, str] = {}

    if ptype == "anthropic":
        system_prompt, convo = _split_system(messages)
        if api_key:
            headers["x-api-key"] = api_key
        headers["anthropic-version"] = "2023-06-01"
        payload: Dict[str, Any] = {
            "model": provider.model,
            "max_tokens": provider.max_tokens,
            "messages": [
                {"role": "assistant" if m["role"] == "assistant" else "user", "content": m["content"]}
                for m in convo
            ],
        }
        if system_prompt:
            payload["system"] = system_prompt
        url = base if base.endswith("/messages") else f"{base}/messages"
        return url, payload, headers

    if ptype == "gemini":
        system_prompt, convo = _split_system(messages)
        if api_key:
            headers["x-goog-api-key"] = api_key
        contents = [
            {
                "role": "model" if m["role"] == "assistant" else "user",
                "parts": [{"text": m["content"]}],
            }
            for m in convo
        ]
        payload = {
            "contents": contents,
            "generationConfig": {"maxOutputTokens": provider.max_tokens},
        }
        if system_prompt:
            payload["systemInstruction"] = {"parts": [{"text": system_prompt}]}
        url = (
            base
            if ":generateContent" in base
            else f"{base}/models/{provider.model}:generateContent"
        )
        return url, payload, headers

    if ptype == "ollama" and not base.endswith("/v1"):
        url = base if base.endswith("/api/chat") else f"{base}/api/chat"
        payload = {
            "model": provider.model,
            "messages": list(messages),
            "stream": False,
            "options": {"num_predict": provider.max_tokens},
        }
        return url, payload, headers

    # Default: OpenAI and any OpenAI-compatible router (9Router, Ollama /v1, proxy).
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    url = base if base.endswith("/chat/completions") else f"{base}/chat/completions"
    payload = {
        "model": provider.model,
        "messages": list(messages),
        "max_tokens": provider.max_tokens,
        "stream": False,
    }
    return url, payload, headers


def parse_provider_response(
    provider: ProviderConfig,
    data: Any,
    fallback_in_tokens: int,
) -> Tuple[str, int, int]:
    """Extract ``(reply_text, tokens_in, tokens_out)`` from provider JSON."""
    ptype = provider.type
    if not isinstance(data, dict):
        raise AIRouterError(f"Provider '{provider.name}' trả về dữ liệu không phải JSON object.")

    if ptype == "anthropic":
        blocks = data.get("content") or []
        text = "".join(
            str(b.get("text") or "") for b in blocks if isinstance(b, dict) and b.get("type") == "text"
        ).strip()
        usage = data.get("usage") or {}
        tin = int(usage.get("input_tokens") or fallback_in_tokens)
        tout = int(usage.get("output_tokens") or estimate_tokens(text))
        if not text:
            raise AIRouterError(f"Provider '{provider.name}' trả về rỗng.")
        return text, tin, tout

    if ptype == "gemini":
        candidates = data.get("candidates") or []
        text = ""
        if candidates and isinstance(candidates[0], dict):
            parts = ((candidates[0].get("content") or {}).get("parts")) or []
            text = "".join(str(p.get("text") or "") for p in parts if isinstance(p, dict)).strip()
        meta = data.get("usageMetadata") or {}
        tin = int(meta.get("promptTokenCount") or fallback_in_tokens)
        tout = int(meta.get("candidatesTokenCount") or estimate_tokens(text))
        if not text:
            raise AIRouterError(f"Provider '{provider.name}' trả về rỗng.")
        return text, tin, tout

    if ptype == "ollama" and "message" in data and "choices" not in data:
        text = str((data.get("message") or {}).get("content") or "").strip()
        tin = int(data.get("prompt_eval_count") or fallback_in_tokens)
        tout = int(data.get("eval_count") or estimate_tokens(text))
        if not text:
            raise AIRouterError(f"Provider '{provider.name}' trả về rỗng.")
        return text, tin, tout

    # OpenAI / OpenAI-compatible
    try:
        text = str(data["choices"][0]["message"]["content"] or "").strip()
    except (KeyError, IndexError, TypeError) as exc:
        raise AIRouterError(
            f"Provider '{provider.name}' trả về sai định dạng OpenAI."
        ) from exc
    usage = data.get("usage") or {}
    tin = int(usage.get("prompt_tokens") or fallback_in_tokens)
    tout = int(usage.get("completion_tokens") or estimate_tokens(text))
    return text or "(AI trả về rỗng)", tin, tout


HttpCaller = Callable[[str, Dict[str, Any], Dict[str, str], float], Any]


class AIRouter:
    """Routes chat completions across prioritized AI providers with fallback."""

    def __init__(
        self,
        ai_cfg: Dict[str, Any],
        cache: Optional[AICache] = None,
        cost_tracker: Optional[CostTracker] = None,
        vault_getter: Optional[SecretVaultGetter] = None,
        http_caller: Optional[HttpCaller] = None,
        sleep_fn: Optional[Callable[[float], None]] = None,
    ) -> None:
        self.cfg = ai_cfg
        self.vault_getter = vault_getter
        self.http_caller: HttpCaller = http_caller or (
            lambda url, payload, headers, timeout: http_json(url, payload, headers, timeout=timeout)
        )
        self.sleep_fn: Callable[[float], None] = sleep_fn or time.sleep
        self.retry_attempts = max(1, int(ai_cfg.get("retry_attempts", 3)))
        self.cache_enabled = bool(ai_cfg.get("cache_enabled", True))
        self.cache = cache if cache is not None else (
            AICache(ttl_sec=int(ai_cfg.get("cache_ttl_sec", 3600))) if self.cache_enabled else None
        )
        self.cost = cost_tracker if cost_tracker is not None else CostTracker(
            daily_token_limit=int(ai_cfg.get("daily_token_limit", 200000)),
            daily_cost_limit=float(ai_cfg.get("daily_cost_limit", 1.0)),
        )
        self.last_provider: Optional[str] = None
        self.last_cache_hit: bool = False

    def providers(self) -> List[ProviderConfig]:
        """Return enabled providers ordered by ascending priority."""
        raw_list = self.cfg.get("providers")
        legacy_url = str(self.cfg.get("base_url") or "").rstrip("/")
        legacy_model = str(self.cfg.get("model") or "")
        legacy_key = str(self.cfg.get("api_key") or "")
        items: List[ProviderConfig] = []
        if isinstance(raw_list, list) and raw_list:
            for entry in raw_list:
                if isinstance(entry, dict):
                    p = ProviderConfig.from_dict(entry)
                    if p.name == "local_router":
                        if legacy_url and p.base_url == "http://127.0.0.1:20128/v1":
                            p.base_url = legacy_url
                        if legacy_model and p.model == "auto":
                            p.model = legacy_model
                        if legacy_key and not p.api_key:
                            p.api_key = legacy_key
                    if p.enabled:
                        items.append(p)
        else:
            items.append(
                ProviderConfig(
                    name="default",
                    type="openai_compatible",
                    base_url=legacy_url or "http://127.0.0.1:20128/v1",
                    model=legacy_model or "auto",
                    api_key=legacy_key,
                    priority=10,
                    timeout=float(self.cfg.get("timeout", 60.0)),
                )
            )
        items.sort(key=lambda p: (p.priority, p.name))
        return items

    def set_model(self, model: str) -> None:
        """Temporarily override the active model on the config and primary provider."""
        self.cfg["model"] = model
        raw_list = self.cfg.get("providers")
        if isinstance(raw_list, list) and raw_list and isinstance(raw_list[0], dict):
            raw_list[0]["model"] = model

    def chat(self, messages: Sequence[Dict[str, Any]], use_cache: Optional[bool] = None) -> str:
        """Execute a chat completion with caching, budget checks, retries, and fallback."""
        enabled = self.providers()
        if not enabled:
            raise AIRouterError("Không có AI provider nào đang bật trong config.")

        primary_model = str(self.cfg.get("model") or enabled[0].model)
        should_cache = self.cache_enabled if use_cache is None else bool(use_cache)
        if should_cache and self.cache is not None:
            cached = self.cache.get(primary_model, messages)
            if cached is not None:
                self.last_provider = "cache"
                self.last_cache_hit = True
                return cached

        est_in = estimate_messages_tokens(messages)
        # Budget check fails fast before contacting any external API.
        min_cost = min(p.cost_per_1k for p in enabled)
        self.cost.check_budget(
            estimated_tokens=est_in,
            estimated_cost=(est_in / 1000.0) * min_cost,
        )

        self.last_cache_hit = False
        errors: List[str] = []

        for provider in enabled:
            api_key = resolve_secret(provider.api_key or self.cfg.get("api_key", ""), self.vault_getter)
            url, payload, headers = build_provider_request(provider, messages, str(api_key or ""))
            for attempt in range(self.retry_attempts):
                try:
                    raw = self.http_caller(url, payload, headers, provider.timeout)
                    text, tin, tout = parse_provider_response(provider, raw, est_in)
                    self.cost.record(
                        provider=provider.name,
                        model=provider.model,
                        tokens_in=tin,
                        tokens_out=tout,
                        cost_per_1k=provider.cost_per_1k,
                    )
                    if should_cache and self.cache is not None:
                        self.cache.set(primary_model, messages, text)
                    self.last_provider = provider.name
                    return text
                except BudgetExceededError:
                    raise
                except urllib.error.HTTPError as exc:
                    err_msg = redact(f"{provider.name} HTTP {exc.code}")
                    errors.append(err_msg)
                    # Do not retry client auth/bad-request errors (4xx except 429).
                    if 400 <= exc.code < 500 and exc.code != 429:
                        log(f"AI provider fail (no retry): {err_msg}")
                        break
                    log(f"AI provider retry {attempt + 1}/{self.retry_attempts}: {err_msg}")
                except Exception as exc:
                    err_msg = redact(f"{provider.name}: {exc}")
                    errors.append(err_msg)
                    log(f"AI provider retry {attempt + 1}/{self.retry_attempts}: {err_msg}")

                if attempt + 1 < self.retry_attempts:
                    self.sleep_fn(float(2 ** attempt))

        raise AIRouterError("Tất cả AI provider đều lỗi: " + " | ".join(errors[-4:]))
