"""Security, Cryptography, JWT, Anti-Replay HMAC, Password Hashing & Rate Limiter."""

from __future__ import annotations

import base64
import collections
import hashlib
import hmac
import json
import os
import re
import secrets
import struct
import threading
import time
import urllib.parse
from pathlib import Path
from typing import Any, Dict, Optional, Tuple

from . import ed25519_pure

try:
    from argon2 import PasswordHasher as _Argon2Hasher  # type: ignore

    _ARGON2 = _Argon2Hasher(time_cost=3, memory_cost=65536, parallelism=2)
except Exception:
    _ARGON2 = None

ADMIN_PERMISSIONS = (
    "payments.confirm",
    "plugins.manage",
    "campaigns.manage",
    "monitoring.view",
    "users.manage",
    "licenses.manage",
    "codes.manage",
    "ota.manage",
    "audit.view",
    "config.manage",
    "flags.manage",
    "ai.manage",
)

ADMIN_ROLE_PRESETS: Dict[str, tuple[str, ...]] = {
    "super_admin": ADMIN_PERMISSIONS,
    "admin": ADMIN_PERMISSIONS,
    "operator": (
        "payments.confirm",
        "plugins.manage",
        "monitoring.view",
        "users.manage",
        "licenses.manage",
        "codes.manage",
        "audit.view",
    ),
    "viewer": (
        "monitoring.view",
        "audit.view",
    ),
}

USERNAME_RE = re.compile(r"^[A-Za-z0-9_.]{3,32}$")
RESERVED_USERNAMES = {"root", "system", "administrator", "null", "undefined"}


def generate_totp_secret(length_bytes: int = 20) -> str:
    raw = secrets.token_bytes(max(10, length_bytes))
    return base64.b32encode(raw).decode("ascii").rstrip("=")


def _decode_base32_secret(secret_b32: str) -> bytes:
    clean = re.sub(r"[\s\-]+", "", secret_b32.strip().upper())
    if not clean:
        raise ValueError("Empty TOTP secret")
    pad = "=" * ((8 - len(clean) % 8) % 8)
    return base64.b32decode(clean + pad, casefold=True)


def totp_code(
    secret_b32: str,
    for_time: Optional[int] = None,
    step_seconds: int = 30,
    digits: int = 6,
) -> str:
    key = _decode_base32_secret(secret_b32)
    ts = int(time.time()) if for_time is None else int(for_time)
    counter = ts // step_seconds
    msg = struct.pack(">Q", counter)
    digest = hmac.new(key, msg, hashlib.sha1).digest()
    offset = digest[-1] & 0x0F
    binary = (
        ((digest[offset] & 0x7F) << 24)
        | ((digest[offset + 1] & 0xFF) << 16)
        | ((digest[offset + 2] & 0xFF) << 8)
        | (digest[offset + 3] & 0xFF)
    )
    return str(binary % (10 ** digits)).zfill(digits)


def verify_totp(
    secret_b32: str,
    code: str,
    window: int = 1,
    for_time: Optional[int] = None,
    step_seconds: int = 30,
) -> bool:
    clean_code = re.sub(r"[\s\-]+", "", str(code or "").strip())
    if not clean_code.isdigit() or len(clean_code) != 6 or not secret_b32.strip():
        return False
    ts = int(time.time()) if for_time is None else int(for_time)
    try:
        for delta in range(-window, window + 1):
            expected = totp_code(secret_b32, for_time=ts + delta * step_seconds, step_seconds=step_seconds)
            if hmac.compare_digest(expected, clean_code):
                return True
        return False
    except Exception:
        return False


def totp_provisioning_uri(secret_b32: str, username: str, issuer: str = "VzToolAdmin") -> str:
    clean_sec = re.sub(r"[\s\-]+", "", secret_b32.strip().upper())
    label = urllib.parse.quote(f"{issuer}:{username}")
    q_issuer = urllib.parse.quote(issuer)
    return f"otpauth://totp/{label}?secret={clean_sec}&issuer={q_issuer}&digits=6&period=30"


def b64u_encode(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def b64u_decode(text: str) -> bytes:
    pad = "=" * ((4 - len(text) % 4) % 4)
    return base64.urlsafe_b64decode(text + pad)


def sha256_hex(data: str | bytes) -> str:
    raw = data.encode("utf-8") if isinstance(data, str) else data
    return hashlib.sha256(raw).hexdigest()


def password_problem(password: str, username: str) -> Optional[str]:
    if len(password) < 8:
        return "Password must be at least 8 characters."
    if password.lower() == username.lower():
        return "Password cannot match username."
    has_letter = any(c.isalpha() for c in password)
    has_other = any(not c.isalpha() for c in password)
    if not has_letter or not has_other:
        return "Password must mix letters with digits or symbols."
    return None


def hash_password(password: str) -> str:
    if _ARGON2 is not None:
        return _ARGON2.hash(password)
    salt = os.urandom(16)
    dk = hashlib.scrypt(password.encode("utf-8"), salt=salt, n=16384, r=8, p=1, dklen=32)
    return f"scrypt$16384$8$1${b64u_encode(salt)}${b64u_encode(dk)}"


def verify_password(password: str, stored: str) -> bool:
    if stored.startswith("$argon2"):
        if _ARGON2 is None:
            return False
        try:
            return _ARGON2.verify(stored, password)
        except Exception:
            return False
    if stored.startswith("scrypt$"):
        parts = stored.split("$")
        if len(parts) != 6:
            return False
        _, n_s, r_s, p_s, salt_b64, dk_b64 = parts
        try:
            salt = b64u_decode(salt_b64)
            expected = b64u_decode(dk_b64)
            actual = hashlib.scrypt(
                password.encode("utf-8"),
                salt=salt,
                n=int(n_s),
                r=int(r_s),
                p=int(p_s),
                dklen=len(expected),
            )
            return hmac.compare_digest(actual, expected)
        except Exception:
            return False
    if stored.startswith("pbkdf2_sha256$"):
        parts = stored.split("$")
        if len(parts) != 4:
            return False
        try:
            iters = int(parts[1])
            salt = base64.b64decode(parts[2])
            expected = base64.b64decode(parts[3])
            actual = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, iters, len(expected))
            return hmac.compare_digest(actual, expected)
        except Exception:
            return False
    return False


def generate_activation_code() -> str:
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    groups = ["".join(secrets.choice(alphabet) for _ in range(4)) for _ in range(4)]
    return "VUZ-" + "-".join(groups)


def generate_recovery_codes(count: int = 4) -> list[str]:
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    out = []
    for _ in range(count):
        a = "".join(secrets.choice(alphabet) for _ in range(4))
        b = "".join(secrets.choice(alphabet) for _ in range(4))
        out.append(f"RCV-{a}-{b}")
    return out


class KeyRing:
    """Manages persistent JWT HMAC secret, Ed25519 signing seed & public key."""

    def __init__(self, key_file: Path):
        self.key_file = key_file
        self.jwt_secret: bytes
        self.ed25519_seed: bytes
        self.ed25519_public: bytes
        self.webhook_secret: str
        self._load_or_init()

    def _load_or_init(self) -> None:
        env_jwt = os.environ.get("VUZ_JWT_SECRET", "").strip()
        env_seed = os.environ.get("VUZ_ED25519_SEED_HEX", "").strip()
        env_wh = os.environ.get("VUZ_BANK_WEBHOOK_SECRET", "").strip()

        data: Dict[str, Any] = {}
        if self.key_file.exists():
            data = json.loads(self.key_file.read_text(encoding="utf-8"))

        jwt_hex = env_jwt or data.get("jwt_secret_hex") or secrets.token_hex(32)
        seed_hex = env_seed or data.get("ed25519_seed_hex") or secrets.token_hex(32)
        wh_secret = env_wh or data.get("webhook_secret") or secrets.token_hex(24)

        self.jwt_secret = bytes.fromhex(jwt_hex) if len(jwt_hex) == 64 else sha256_hex(jwt_hex).encode("utf-8")
        self.ed25519_seed = bytes.fromhex(seed_hex)
        _, self.ed25519_public = ed25519_pure.generate_keypair(self.ed25519_seed)
        self.webhook_secret = wh_secret

        if not self.key_file.exists():
            self.key_file.parent.mkdir(parents=True, exist_ok=True)
            self.key_file.write_text(
                json.dumps(
                    {
                        "jwt_secret_hex": jwt_hex if len(jwt_hex) == 64 else self.jwt_secret.hex(),
                        "ed25519_seed_hex": seed_hex,
                        "ed25519_public_hex": self.ed25519_public.hex(),
                        "webhook_secret": wh_secret,
                    },
                    indent=2,
                ),
                encoding="utf-8",
            )
            try:
                os.chmod(self.key_file, 0o600)
            except OSError:
                pass

    @property
    def ed25519_public_hex(self) -> str:
        return self.ed25519_public.hex()

    def issue_jwt(self, claims: Dict[str, Any], ttl_seconds: int = 900) -> str:
        now = int(time.time())
        header = {"alg": "HS256", "typ": "JWT"}
        payload = {
            **claims,
            "iat": now,
            "exp": now + ttl_seconds,
            "jti": secrets.token_hex(12),
        }
        h_enc = b64u_encode(json.dumps(header, separators=(",", ":")).encode("utf-8"))
        p_enc = b64u_encode(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
        signing_input = f"{h_enc}.{p_enc}".encode("ascii")
        sig = hmac.new(self.jwt_secret, signing_input, hashlib.sha256).digest()
        return f"{h_enc}.{p_enc}.{b64u_encode(sig)}"

    def verify_jwt(self, token: str) -> Optional[Dict[str, Any]]:
        parts = token.strip().split(".")
        if len(parts) != 3:
            return None
        try:
            header = json.loads(b64u_decode(parts[0]).decode("utf-8"))
            if header.get("alg") != "HS256":
                return None
            signing_input = f"{parts[0]}.{parts[1]}".encode("ascii")
            expected_sig = hmac.new(self.jwt_secret, signing_input, hashlib.sha256).digest()
            actual_sig = b64u_decode(parts[2])
            if not hmac.compare_digest(expected_sig, actual_sig):
                return None
            payload = json.loads(b64u_decode(parts[1]).decode("utf-8"))
            if int(payload.get("exp", 0)) < int(time.time()):
                return None
            return payload
        except Exception:
            return None

    def sign_license_envelope(self, payload_obj: Dict[str, Any]) -> Dict[str, Any]:
        canonical = json.dumps(payload_obj, sort_keys=True, separators=(",", ":")).encode("utf-8")
        sig = ed25519_pure.sign(self.ed25519_seed, canonical)
        return {
            "payload": payload_obj,
            "payload_b64": b64u_encode(canonical),
            "signature_ed25519_b64": b64u_encode(sig),
            "public_key_hex": self.ed25519_public_hex,
        }

    def verify_license_envelope(self, envelope: Dict[str, Any]) -> Tuple[bool, Optional[Dict[str, Any]]]:
        try:
            payload_b64 = envelope.get("payload_b64", "")
            sig_b64 = envelope.get("signature_ed25519_b64", "")
            raw = b64u_decode(payload_b64)
            sig = b64u_decode(sig_b64)
            if not ed25519_pure.verify(self.ed25519_public, raw, sig):
                return False, None
            return True, json.loads(raw.decode("utf-8"))
        except Exception:
            return False, None


def compute_request_hmac(
    device_secret: str,
    method: str,
    path: str,
    timestamp: str,
    nonce: str,
    body_bytes: bytes,
) -> str:
    body_hash = sha256_hex(body_bytes)
    canonical = f"{method.upper()}\n{path}\n{timestamp}\n{nonce}\n{body_hash}".encode("utf-8")
    return hmac.new(device_secret.encode("utf-8"), canonical, hashlib.sha256).hexdigest()


class SlidingRateLimiter:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._buckets: Dict[str, collections.deque[float]] = collections.defaultdict(collections.deque)

    def allow(self, key: str, max_requests: int = 30, window_seconds: int = 60) -> bool:
        now = time.monotonic()
        cutoff = now - window_seconds
        with self._lock:
            dq = self._buckets[key]
            while dq and dq[0] < cutoff:
                dq.popleft()
            if len(dq) >= max_requests:
                return False
            dq.append(now)
            return True
