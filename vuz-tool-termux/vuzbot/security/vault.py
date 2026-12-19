"""Encrypted secret vault with scrypt KDF and AES-GCM / stdlib Encrypt-then-MAC.

Uses ``cryptography`` AES-256-GCM when installed; otherwise falls back to a
pure-stdlib authenticated stream cipher (SHA-256 CTR + HMAC-SHA256 tag binding
entry name, algorithm, nonce, and ciphertext).
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import secrets
import struct
import threading
import time
from typing import Any, Dict, List, Optional, Tuple

from ..utils.config import get_home

try:  # Optional dependency; pure-stdlib fallback is always available.
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM as _AESGCM  # type: ignore

    _HAS_AESGCM = True
except Exception:
    _AESGCM = None
    _HAS_AESGCM = False

VAULT_FORMAT_VERSION = 1
_SCRYPT_N = 2 ** 14
_SCRYPT_R = 8
_SCRYPT_P = 1
_SCRYPT_DKLEN = 32
_SCRYPT_MAXMEM = 64 * 1024 * 1024  # OpenSSL needs > 128*N*r (~16 MiB)


class VaultError(Exception):
    """Base error raised by SecretVault operations."""


class VaultAuthError(VaultError):
    """Raised when passphrase is wrong or ciphertext integrity verification fails."""


def _derive_key(passphrase: str, salt: bytes, n: int = _SCRYPT_N, r: int = _SCRYPT_R, p: int = _SCRYPT_P) -> bytes:
    if not isinstance(passphrase, str) or not passphrase:
        raise VaultAuthError("Cần mật khẩu chính (passphrase) cho két bí mật.")
    return hashlib.scrypt(
        passphrase.encode("utf-8"),
        salt=salt,
        n=n,
        r=r,
        p=p,
        dklen=_SCRYPT_DKLEN,
        maxmem=_SCRYPT_MAXMEM,
    )


def _subkeys(master_key: bytes) -> Tuple[bytes, bytes]:
    enc_key = hmac.new(master_key, b"vuzbot-vault-enc-v1", hashlib.sha256).digest()
    mac_key = hmac.new(master_key, b"vuzbot-vault-mac-v1", hashlib.sha256).digest()
    return enc_key, mac_key


def _ctr_xor(enc_key: bytes, nonce: bytes, data: bytes) -> bytes:
    """Generate a SHA-256 CTR keystream and XOR it with ``data``."""
    out = bytearray(len(data))
    counter = 0
    pos = 0
    total = len(data)
    while pos < total:
        block = hashlib.sha256(enc_key + nonce + struct.pack(">I", counter)).digest()
        chunk = data[pos : pos + len(block)]
        for i, b in enumerate(chunk):
            out[pos + i] = b ^ block[i]
        pos += len(block)
        counter += 1
    return bytes(out)


def _aad_bytes(name: str, alg: str) -> bytes:
    return f"v1|{alg}|{name}".encode("utf-8")


def _encrypt_entry(master_key: bytes, name: str, plaintext: str, prefer_aesgcm: bool = True) -> Dict[str, Any]:
    raw = plaintext.encode("utf-8")
    if prefer_aesgcm and _HAS_AESGCM and _AESGCM is not None:
        alg = "aes-256-gcm"
        nonce = secrets.token_bytes(12)
        aesgcm = _AESGCM(master_key)
        combined = aesgcm.encrypt(nonce, raw, _aad_bytes(name, alg))
        ciphertext, tag = combined[:-16], combined[-16:]
    else:
        alg = "hmac-sha256-ctr"
        nonce = secrets.token_bytes(16)
        enc_key, mac_key = _subkeys(master_key)
        ciphertext = _ctr_xor(enc_key, nonce, raw)
        tag = hmac.new(
            mac_key,
            _aad_bytes(name, alg) + b"\x00" + nonce + ciphertext,
            hashlib.sha256,
        ).digest()
    return {
        "name": name,
        "ciphertext": base64.b64encode(ciphertext).decode("ascii"),
        "nonce": base64.b64encode(nonce).decode("ascii"),
        "tag": base64.b64encode(tag).decode("ascii"),
        "alg": alg,
        "ts": int(time.time()),
    }


def _decrypt_entry(master_key: bytes, entry: Dict[str, Any]) -> str:
    try:
        name = str(entry["name"])
        alg = str(entry["alg"])
        nonce = base64.b64decode(entry["nonce"], validate=True)
        ciphertext = base64.b64decode(entry["ciphertext"], validate=True)
        tag = base64.b64decode(entry["tag"], validate=True)
    except Exception as exc:
        raise VaultAuthError("Bản ghi két bí mật bị hỏng hoặc thiếu trường.") from exc

    if alg == "aes-256-gcm":
        if not (_HAS_AESGCM and _AESGCM is not None):
            raise VaultError("Bản ghi dùng aes-256-gcm nhưng chưa cài thư viện cryptography.")
        try:
            plain = _AESGCM(master_key).decrypt(nonce, ciphertext + tag, _aad_bytes(name, alg))
        except Exception as exc:
            raise VaultAuthError("Sai mật khẩu chính hoặc dữ liệu két đã bị chỉnh sửa.") from exc
        return plain.decode("utf-8")

    if alg == "hmac-sha256-ctr":
        enc_key, mac_key = _subkeys(master_key)
        expected = hmac.new(
            mac_key,
            _aad_bytes(name, alg) + b"\x00" + nonce + ciphertext,
            hashlib.sha256,
        ).digest()
        if not hmac.compare_digest(expected, tag):
            raise VaultAuthError("Sai mật khẩu chính hoặc dữ liệu két đã bị chỉnh sửa.")
        plain = _ctr_xor(enc_key, nonce, ciphertext)
        try:
            return plain.decode("utf-8")
        except UnicodeDecodeError as exc:
            raise VaultAuthError("Không giải mã được dữ liệu két.") from exc

    raise VaultError(f"Thuật toán mã hóa không được hỗ trợ: {alg}")


class SecretVault:
    """Thread-safe encrypted secret store backed by ``vault.enc`` (chmod 600)."""

    def __init__(
        self,
        path: Optional[str] = None,
        passphrase: Optional[str] = None,
        prefer_aesgcm: bool = True,
    ) -> None:
        self.path = path or os.path.join(get_home(), "vault.enc")
        self._passphrase = passphrase if passphrase is not None else os.environ.get("VUZBOT_VAULT_PASSPHRASE", "")
        self.prefer_aesgcm = prefer_aesgcm
        self._lock = threading.Lock()
        self._cached_salt: Optional[bytes] = None
        self._cached_key: Optional[bytes] = None

    def _default_passphrase(self, passphrase: Optional[str]) -> str:
        val = passphrase if passphrase is not None else self._passphrase
        if not val:
            raise VaultAuthError("Thiếu mật khẩu chính (đặt VUZBOT_VAULT_PASSPHRASE hoặc truyền passphrase).")
        return val

    def _read_store(self) -> Dict[str, Any]:
        if not os.path.exists(self.path):
            return {
                "format_version": VAULT_FORMAT_VERSION,
                "kdf": {
                    "name": "scrypt",
                    "n": _SCRYPT_N,
                    "r": _SCRYPT_R,
                    "p": _SCRYPT_P,
                    "salt": base64.b64encode(secrets.token_bytes(16)).decode("ascii"),
                },
                "entries": {},
                "verify": None,
            }
        try:
            with open(self.path, encoding="utf-8") as fh:
                data = json.load(fh)
        except (OSError, ValueError) as exc:
            raise VaultError(f"Không đọc được file két: {exc}") from exc
        if not isinstance(data, dict) or "kdf" not in data or "entries" not in data:
            raise VaultError("Cấu trúc file két không hợp lệ.")
        return data

    def _write_store(self, store: Dict[str, Any]) -> None:
        parent = os.path.dirname(os.path.abspath(self.path))
        if parent:
            os.makedirs(parent, exist_ok=True)
            try:
                os.chmod(parent, 0o700)
            except OSError:
                pass
        tmp = f"{self.path}.tmp.{os.getpid()}"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(store, fh, ensure_ascii=False, indent=2)
        try:
            os.chmod(tmp, 0o600)
        except OSError:
            pass
        os.replace(tmp, self.path)

    def _key_for_store(self, store: Dict[str, Any], passphrase: str) -> bytes:
        kdf = store["kdf"]
        salt = base64.b64decode(kdf["salt"], validate=True)
        if passphrase == self._passphrase and self._cached_salt == salt and self._cached_key is not None:
            return self._cached_key
        key = _derive_key(
            passphrase,
            salt,
            n=int(kdf.get("n", _SCRYPT_N)),
            r=int(kdf.get("r", _SCRYPT_R)),
            p=int(kdf.get("p", _SCRYPT_P)),
        )
        if passphrase == self._passphrase:
            self._cached_salt = salt
            self._cached_key = key
        return key

    def _check_verifier(self, store: Dict[str, Any], master_key: bytes) -> None:
        verifier = store.get("verify")
        if verifier is None:
            return
        expected = hmac.new(master_key, b"vuzbot-vault-verifier-v1", hashlib.sha256).hexdigest()
        if not hmac.compare_digest(expected, str(verifier)):
            raise VaultAuthError("Sai mật khẩu chính của két bí mật.")

    def _make_verifier(self, master_key: bytes) -> str:
        return hmac.new(master_key, b"vuzbot-vault-verifier-v1", hashlib.sha256).hexdigest()

    def set(self, name: str, value: str, passphrase: Optional[str] = None) -> Dict[str, Any]:
        """Encrypt and persist secret ``name`` inside the vault."""
        clean_name = (name or "").strip()
        if not clean_name:
            raise VaultError("Tên khóa bí mật không được để trống.")
        pw = self._default_passphrase(passphrase)
        with self._lock:
            store = self._read_store()
            key = self._key_for_store(store, pw)
            self._check_verifier(store, key)
            if store.get("verify") is None:
                store["verify"] = self._make_verifier(key)
            entry = _encrypt_entry(key, clean_name, str(value), prefer_aesgcm=self.prefer_aesgcm)
            store["entries"][clean_name] = entry
            self._write_store(store)
            return {"name": clean_name, "alg": entry["alg"], "ts": entry["ts"]}

    def get(self, name: str, passphrase: Optional[str] = None) -> Optional[str]:
        """Decrypt and return secret ``name``, or ``None`` if absent."""
        clean_name = (name or "").strip()
        if not clean_name or not os.path.exists(self.path):
            return None
        pw = self._default_passphrase(passphrase)
        with self._lock:
            store = self._read_store()
            key = self._key_for_store(store, pw)
            self._check_verifier(store, key)
            entry = store["entries"].get(clean_name)
            if not entry:
                return None
            return _decrypt_entry(key, entry)

    def delete(self, name: str, passphrase: Optional[str] = None) -> bool:
        """Delete secret ``name`` from the vault after verifying the passphrase."""
        clean_name = (name or "").strip()
        if not clean_name or not os.path.exists(self.path):
            return False
        pw = self._default_passphrase(passphrase)
        with self._lock:
            store = self._read_store()
            key = self._key_for_store(store, pw)
            self._check_verifier(store, key)
            if clean_name not in store["entries"]:
                return False
            del store["entries"][clean_name]
            self._write_store(store)
            return True

    def list(self) -> List[Dict[str, Any]]:
        """List stored secret metadata (names, algorithms, timestamps) without decrypting."""
        if not os.path.exists(self.path):
            return []
        with self._lock:
            store = self._read_store()
            rows: List[Dict[str, Any]] = []
            for name in sorted(store.get("entries", {}).keys()):
                entry = store["entries"][name]
                rows.append({"name": name, "alg": entry.get("alg", ""), "ts": entry.get("ts", 0)})
            return rows
