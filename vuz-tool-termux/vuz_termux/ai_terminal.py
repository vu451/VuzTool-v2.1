"""Termux AI Assistant with Ollama / BYOK (Gemini / OpenAI) and 5-Level Command Risk Guard."""

from __future__ import annotations

import json
import os
import re
from enum import Enum
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.request import Request, urlopen


class RiskLevel(str, Enum):
    SAFE = "SAFE"
    LOW = "LOW"
    MEDIUM = "MEDIUM"
    HIGH = "HIGH"
    CRITICAL = "CRITICAL"


CRITICAL_PATTERNS = [
    r"\brm\s+-rf\s+/(\s|$|\*)",
    r"\bmkfs(\.[a-z0-9]+)?\b",
    r"\bdd\s+.*\bof=/dev/(block|sd|nvme|mmcblk)",
    r":\(\)\s*\{\s*:\s*\|\s*:\s*&\s*\}\s*;\s*:",
    r"\bchmod\s+-R\s+777\s+/(\s|$)",
    r"\bformat\s+/data\b",
    r">\s*/dev/sd[a-z]",
]

HIGH_PATTERNS = [
    r"\brm\s+-rf?\b",
    r"\bkill\s+-9\b",
    r"\bpm\s+(uninstall|disable-user|clear)\b",
    r"\biptables\s+-F\b",
    r"\bsu\s+-c\b",
    r"\bshizuku\b",
    r"\bcurl\b.*\|\s*(ba)?sh\b",
]

MEDIUM_PATTERNS = [
    r"\bpkg\s+(install|upgrade|uninstall)\b",
    r"\bpip\s+install\b",
    r"\bam\s+force-stop\b",
    r"\bsettings\s+put\b",
    r"\bchmod\b",
    r"\bchown\b",
]

LOW_PATTERNS = [
    r"\bping\b",
    r"\bcurl\b",
    r"\btraceroute\b",
    r"\bnmap\b",
    r"\btop\b",
    r"\bps\b",
]


def assess_command_risk(command_or_prompt: str) -> Tuple[RiskLevel, str]:
    text = command_or_prompt.strip()
    for pat in CRITICAL_PATTERNS:
        if re.search(pat, text, re.IGNORECASE):
            return RiskLevel.CRITICAL, f"Blocked destructive system pattern ({pat})"
    for pat in HIGH_PATTERNS:
        if re.search(pat, text, re.IGNORECASE):
            return RiskLevel.HIGH, "Potentially destructive or privileged mutation (requires 2-step confirmation)"
    for pat in MEDIUM_PATTERNS:
        if re.search(pat, text, re.IGNORECASE):
            return RiskLevel.MEDIUM, "Modifies packages, settings, or permissions (requires confirmation)"
    for pat in LOW_PATTERNS:
        if re.search(pat, text, re.IGNORECASE):
            return RiskLevel.LOW, "Read-only network/process diagnostic probe"
    return RiskLevel.SAFE, "Informational / local safe query"


def estimate_tokens_and_cost(prompt: str, response: str = "") -> Dict[str, Any]:
    in_tok = max(1, len(prompt) // 4)
    out_tok = len(response) // 4
    est_usd = round((in_tok * 0.0000001) + (out_tok * 0.0000004), 7)
    return {"input_tokens_est": in_tok, "output_tokens_est": out_tok, "estimated_usd": est_usd}


def load_ai_config(state_dir: Optional[Path] = None) -> Dict[str, Any]:
    cfg_path = (state_dir or Path.home() / ".vuztool") / "ai.json"
    cfg: Dict[str, Any] = {
        "provider": os.environ.get("VUZ_AI_PROVIDER", "ollama"),
        "ollama_url": os.environ.get("VUZ_OLLAMA_URL", "http://127.0.0.1:11434"),
        "ollama_model": os.environ.get("VUZ_OLLAMA_MODEL", "llama3.2:3b"),
        "gemini_api_key": os.environ.get("GEMINI_API_KEY", ""),
        "openai_api_key": os.environ.get("OPENAI_API_KEY", ""),
        "openai_base_url": os.environ.get("OPENAI_BASE_URL", "https://api.openai.com/v1"),
        "openai_model": os.environ.get("OPENAI_MODEL", "gpt-4o-mini"),
    }
    if cfg_path.exists():
        try:
            cfg.update(json.loads(cfg_path.read_text(encoding="utf-8")))
        except Exception:
            pass
    return cfg


def ask_ai(prompt: str, confirm_risk: bool = False, state_dir: Optional[Path] = None) -> Dict[str, Any]:
    risk, reason = assess_command_risk(prompt)
    if risk == RiskLevel.CRITICAL:
        return {"ok": False, "risk": risk.value, "blocked": True, "reason": reason}
    if risk in (RiskLevel.MEDIUM, RiskLevel.HIGH) and not confirm_risk:
        return {
            "ok": False,
            "risk": risk.value,
            "requires_confirmation": True,
            "reason": reason,
            "cost_preview": estimate_tokens_and_cost(prompt),
        }

    cfg = load_ai_config(state_dir)
    provider = cfg.get("provider", "ollama")
    sys_msg = "You are Vuz Tool Termux Engineer. Reply concisely with safe Android/Termux/Linux technical steps."

    try:
        if provider == "gemini" and cfg.get("gemini_api_key"):
            gemini_model = cfg.get("gemini_model") or os.environ.get("VUZ_GEMINI_MODEL", "gemini-3.5-flash-lite")
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{gemini_model}:generateContent?key={cfg['gemini_api_key']}"
            body = json.dumps({"contents": [{"parts": [{"text": f"{sys_msg}\n\n{prompt}"}]}]}).encode("utf-8")
            req = Request(url, data=body, method="POST", headers={"Content-Type": "application/json"})
            with urlopen(req, timeout=20) as resp:
                data = json.loads(resp.read().decode("utf-8"))
                answer = data["candidates"][0]["content"]["parts"][0]["text"]
                return {"ok": True, "provider": "gemini", "model": gemini_model, "risk": risk.value, "answer": answer, "usage": estimate_tokens_and_cost(prompt, answer)}

        if provider in ("openai", "9router"):
            base_url = cfg.get("openai_base_url", "https://api.openai.com/v1")
            api_key = cfg.get("openai_api_key", "")
            model_name = cfg.get("openai_model", "gpt-4o-mini")
            if provider == "9router":
                base_url = os.environ.get("OPENAI_BASE_URL", "http://127.0.0.1:20128/v1")
                api_key = os.environ.get("ROUTER_KEY", "") or api_key
                model_name = os.environ.get("DEFAULT_MODEL", "auto-code")
            if api_key or provider == "9router":
                url = f"{base_url.rstrip('/')}/chat/completions"
                req_headers = {"Content-Type": "application/json"}
                if api_key:
                    req_headers["Authorization"] = f"Bearer {api_key}"
                body = json.dumps({
                    "model": model_name,
                    "messages": [{"role": "system", "content": sys_msg}, {"role": "user", "content": prompt}],
                }).encode("utf-8")
                req = Request(url, data=body, method="POST", headers=req_headers)
                with urlopen(req, timeout=20) as resp:
                    data = json.loads(resp.read().decode("utf-8"))
                    answer = data["choices"][0]["message"]["content"]
                    return {"ok": True, "provider": provider, "model": model_name, "risk": risk.value, "answer": answer, "usage": estimate_tokens_and_cost(prompt, answer)}

        # Default: Local Ollama endpoint
        url = f"{cfg.get('ollama_url', 'http://127.0.0.1:11434').rstrip('/')}/api/chat"
        body = json.dumps({
            "model": cfg.get("ollama_model", "llama3.2:3b"),
            "stream": False,
            "messages": [{"role": "system", "content": sys_msg}, {"role": "user", "content": prompt}],
        }).encode("utf-8")
        req = Request(url, data=body, method="POST", headers={"Content-Type": "application/json"})
        with urlopen(req, timeout=12) as resp:
            data = json.loads(resp.read().decode("utf-8"))
            answer = data.get("message", {}).get("content", "")
            return {"ok": True, "provider": "ollama", "risk": risk.value, "answer": answer, "usage": estimate_tokens_and_cost(prompt, answer)}
    except Exception as exc:
        return {
            "ok": False,
            "provider": provider,
            "risk": risk.value,
            "error": f"AI provider unreachable ({exc}). Configure Ollama locally or set GEMINI_API_KEY / OPENAI_API_KEY.",
            "usage": estimate_tokens_and_cost(prompt),
        }
