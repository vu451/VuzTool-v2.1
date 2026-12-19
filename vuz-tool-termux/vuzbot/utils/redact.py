"""Secret and token redaction utilities for safe logging and auditing."""
from __future__ import annotations

import re
import sys
import time
from typing import Any, Dict

_REDACT_KV = re.compile(
    r"(?i)(token|secret|password|passphrase|api[_-]?key|access[_-]?token|"
    r"refresh[_-]?token|authorization|x-signature|cookie)"
    r"(\"?\s*[:=]\s*\"?)([^\s\"',}]+)"
)
_REDACT_BEARER = re.compile(r"(?i)\b(Bearer|Basic)\s+[A-Za-z0-9\-._~+/]+=*")
_REDACT_TG = re.compile(r"\b\d{6,}:[A-Za-z0-9_-]{30,}\b")
_REDACT_OPENAI = re.compile(r"\bsk-[A-Za-z0-9_-]{16,}\b")
_REDACT_GOOGLE = re.compile(r"\bAIza[0-9A-Za-z\-_]{25,}\b")
_REDACT_GH = re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b")
_REDACT_ANTHROPIC = re.compile(r"\bsk-ant-[A-Za-z0-9_-]{16,}\b")

_SENSITIVE_KEY_TOKENS = (
    "token",
    "secret",
    "password",
    "passphrase",
    "api_key",
    "apikey",
    "authorization",
    "cookie",
    "signature",
)


def redact(text: str) -> str:
    """Mask API keys, bot tokens, Bearer headers, and secret key-value pairs."""
    if not isinstance(text, str):
        text = str(text)
    out = _REDACT_TG.sub("***", text)
    out = _REDACT_ANTHROPIC.sub("***", out)
    out = _REDACT_OPENAI.sub("***", out)
    out = _REDACT_GOOGLE.sub("***", out)
    out = _REDACT_GH.sub("***", out)
    out = _REDACT_BEARER.sub(r"\1 ***", out)
    out = _REDACT_KV.sub(r"\1\2***", out)
    return out


def redact_dict(data: Any) -> Any:
    """Recursively return a copy of ``data`` with sensitive keys and strings masked."""
    if isinstance(data, dict):
        cleaned: Dict[str, Any] = {}
        for k, v in data.items():
            key_lower = str(k).lower()
            if any(tok in key_lower for tok in _SENSITIVE_KEY_TOKENS):
                if isinstance(v, str) and v.startswith(("@env:", "@file:", "@vault:")):
                    cleaned[k] = v
                elif v:
                    cleaned[k] = "***"
                else:
                    cleaned[k] = ""
            else:
                cleaned[k] = redact_dict(v)
        return cleaned
    if isinstance(data, list):
        return [redact_dict(item) for item in data]
    if isinstance(data, tuple):
        return tuple(redact_dict(item) for item in data)
    if isinstance(data, str):
        return redact(data)
    return data


def log(msg: str) -> None:
    """Write a timestamped, secret-redacted log line to stderr."""
    sys.stderr.write(f"{time.strftime('%H:%M:%S')} {redact(str(msg))}\n")
    sys.stderr.flush()
