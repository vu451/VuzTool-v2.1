"""Allow/deny access list helper and cryptographic token rotation utility."""
from __future__ import annotations

import secrets
from typing import Any, Dict, Iterable, Optional, Set


class AccessPolicy:
    """Evaluates allow/deny rules for user IDs and domain names."""

    def __init__(
        self,
        allow_users: Optional[Iterable[str]] = None,
        deny_users: Optional[Iterable[str]] = None,
        allow_domains: Optional[Iterable[str]] = None,
        deny_domains: Optional[Iterable[str]] = None,
    ) -> None:
        self.allow_users: Set[str] = {str(x).strip() for x in (allow_users or []) if str(x).strip()}
        self.deny_users: Set[str] = {str(x).strip() for x in (deny_users or []) if str(x).strip()}
        self.allow_domains: Set[str] = {str(x).strip().lower() for x in (allow_domains or []) if str(x).strip()}
        self.deny_domains: Set[str] = {str(x).strip().lower() for x in (deny_domains or []) if str(x).strip()}

    def user_allowed(self, user_id: str) -> bool:
        uid = str(user_id).strip()
        if uid in self.deny_users:
            return False
        if not self.allow_users:
            return False
        return uid in self.allow_users or "*" in self.allow_users

    def domain_allowed(self, domain: str) -> bool:
        host = str(domain).strip().lower().rstrip(".")
        if not host:
            return False
        if any(host == d or host.endswith("." + d) for d in self.deny_domains):
            return False
        if not self.allow_domains:
            return True
        return any(host == d or host.endswith("." + d) for d in self.allow_domains)


def generate_token(nbytes: int = 32) -> str:
    """Generate a URL-safe cryptographically strong random secret token."""
    return secrets.token_urlsafe(max(16, int(nbytes)))


def rotate_secret_in_vault(vault: Any, key_name: str, nbytes: int = 32) -> Dict[str, Any]:
    """Rotate a stored vault secret atomically and return metadata (never the secret)."""
    new_val = generate_token(nbytes)
    meta = vault.set(key_name, new_val)
    return {"name": meta["name"], "alg": meta["alg"], "ts": meta["ts"], "rotated": True}
