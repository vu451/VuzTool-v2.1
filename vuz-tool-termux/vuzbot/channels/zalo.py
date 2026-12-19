"""Zalo OA channel client and HMAC/SHA-256 webhook verifier."""
from __future__ import annotations

import hashlib
import hmac
import json
import os
import threading
from typing import Any, Dict, Mapping, Optional

from ..utils.config import get_home, resolve_secret, write_private_json
from ..utils.http import http_form, http_json
from ..utils.redact import log
from .base import BotError, split_text


class ZaloClient:
    """Zalo OA client with automatic OAuth refresh-token rotation."""

    def __init__(self, zcfg: Dict[str, Any], vault_getter=None, token_path: Optional[str] = None) -> None:
        self.z = zcfg
        self.vault_getter = vault_getter
        self.token_path = token_path or os.path.join(get_home(), "zalo_token.json")
        self.lock = threading.Lock()
        self.access = str(resolve_secret(zcfg.get("oa_access_token", ""), vault_getter) or "")
        self.refresh = str(resolve_secret(zcfg.get("oa_refresh_token", ""), vault_getter) or "")
        try:
            with open(self.token_path, encoding="utf-8") as fh:
                saved = json.load(fh)
            self.access = saved.get("access_token") or self.access
            self.refresh = saved.get("refresh_token") or self.refresh
        except (OSError, ValueError):
            pass

    def _refresh(self) -> bool:
        if not self.refresh:
            return False
        with self.lock:
            try:
                res = http_form(
                    self.z["oauth_base"].rstrip("/") + "/v4/oa/access_token",
                    {
                        "refresh_token": self.refresh,
                        "app_id": self.z["app_id"],
                        "grant_type": "refresh_token",
                    },
                    {"secret_key": str(resolve_secret(self.z.get("oa_secret_key", ""), self.vault_getter) or "")},
                )
            except Exception as exc:
                log(f"zalo refresh lỗi: {exc}")
                return False
            if not res.get("access_token"):
                return False
            self.access = res["access_token"]
            self.refresh = res.get("refresh_token", self.refresh)
            write_private_json(
                self.token_path,
                {"access_token": self.access, "refresh_token": self.refresh},
            )
            return True

    def send_text(self, user_id: str, text: str) -> None:
        for chunk in split_text(text, 1900):
            self._send(user_id, chunk, True)

    def _send(self, uid: str, chunk: str, retry: bool) -> None:
        res = http_json(
            self.z["api_base"].rstrip("/") + "/v3.0/oa/message/cs",
            {"recipient": {"user_id": uid}, "message": {"text": chunk}},
            {"access_token": self.access},
        )
        if res.get("error", 0) != 0:
            if retry and self._refresh():
                self._send(uid, chunk, False)
                return
            raise BotError(f"Zalo trả lỗi {res.get('error')}: {res.get('message')}")


def verify_zalo_signature(
    body: bytes,
    headers: Mapping[str, str],
    zcfg: Dict[str, Any],
    vault_getter=None,
) -> bool:
    """Verify ``mac = sha256(app_id + body + timestamp + oa_secret_key)``."""
    if not zcfg.get("verify_signature", True):
        return True
    secret = str(resolve_secret(zcfg.get("oa_secret_key", ""), vault_getter) or "")
    app_id = str(zcfg.get("app_id") or "")
    sig = str(headers.get("X-ZEvent-Signature") or "").strip()
    if sig.lower().startswith("mac="):
        sig = sig[4:]
    if not (secret and app_id and sig):
        return False
    try:
        ts = str(json.loads(body)["timestamp"])
    except (ValueError, KeyError, TypeError):
        return False
    expected = hashlib.sha256((app_id + body.decode("utf-8") + ts + secret).encode("utf-8")).hexdigest()
    return hmac.compare_digest(expected, sig.lower())
