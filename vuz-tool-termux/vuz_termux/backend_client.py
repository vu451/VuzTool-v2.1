"""Unified Backend HTTP client for Termux CLI (Ed25519 License Verify + HMAC Anti-Replay + Refresh Rotation)."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import platform
import secrets
import time
from pathlib import Path
from typing import Any, Dict, Optional, Tuple
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from .ed25519_verify import verify_ed25519


def _b64u_decode(text: str) -> bytes:
    pad = "=" * ((4 - len(text) % 4) % 4)
    return base64.urlsafe_b64decode(text + pad)


class TermuxBackendClient:
    def __init__(self, state_dir: Optional[Path] = None, base_url: Optional[str] = None):
        self.state_dir = state_dir or (Path.home() / ".vuztool")
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.session_file = self.state_dir / "session.json"
        self.state: Dict[str, Any] = self._load_state()
        if base_url:
            self.state["base_url"] = base_url.rstrip("/")
        elif "base_url" not in self.state:
            self.state["base_url"] = os.environ.get("VUZ_BACKEND_URL", "http://127.0.0.1:8787").rstrip("/")
        if "device_id" not in self.state:
            node = platform.node() or "termux"
            self.state["device_id"] = f"TERMUX-{hashlib.sha256(node.encode()).hexdigest()[:10].upper()}"
            self._save_state()

    def _load_state(self) -> Dict[str, Any]:
        if self.session_file.exists():
            try:
                return json.loads(self.session_file.read_text(encoding="utf-8"))
            except Exception:
                return {}
        return {}

    def _save_state(self) -> None:
        self.session_file.write_text(json.dumps(self.state, indent=2), encoding="utf-8")
        try:
            os.chmod(self.session_file, 0o600)
        except OSError:
            pass

    @property
    def base_url(self) -> str:
        return str(self.state.get("base_url", "http://127.0.0.1:8787")).rstrip("/")

    def set_base_url(self, url: str) -> None:
        self.state["base_url"] = url.rstrip("/")
        self._save_state()

    def _sign_headers(self, method: str, path: str, body: bytes) -> Dict[str, str]:
        headers: Dict[str, str] = {"Content-Type": "application/json"}
        token = self.state.get("access_token")
        if token:
            headers["Authorization"] = f"Bearer {token}"
        secret = self.state.get("device_hmac_secret")
        if secret:
            ts = str(int(time.time()))
            nonce = secrets.token_hex(12)
            body_hash = hashlib.sha256(body).hexdigest()
            canonical = f"{method.upper()}\n{path}\n{ts}\n{nonce}\n{body_hash}".encode("utf-8")
            sig = hmac.new(secret.encode("utf-8"), canonical, hashlib.sha256).hexdigest()
            headers["X-Vuz-Timestamp"] = ts
            headers["X-Vuz-Nonce"] = nonce
            headers["X-Vuz-Device-Id"] = str(self.state.get("device_id", "TERMUX"))
            headers["X-Vuz-Signature"] = sig
        return headers

    def request(self, method: str, path: str, body_obj: Optional[Dict[str, Any]] = None) -> Tuple[int, Dict[str, Any]]:
        url = f"{self.base_url}{path}"
        body = b"" if body_obj is None else json.dumps(body_obj).encode("utf-8")
        req = Request(url, data=body if method != "GET" else None, method=method, headers=self._sign_headers(method, path.split("?")[0], body))
        try:
            with urlopen(req, timeout=10) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8"))
        except HTTPError as err:
            raw = err.read().decode("utf-8", errors="replace")
            try:
                return err.code, json.loads(raw)
            except Exception:
                return err.code, {"ok": False, "error": raw}
        except Exception as exc:
            return 0, {"ok": False, "error": str(exc)}

    def health(self) -> Tuple[int, Dict[str, Any]]:
        st, res = self.request("GET", "/api/health")
        if st == 200 and res.get("ed25519_public_key_hex"):
            self.state["ed25519_public_key_hex"] = res["ed25519_public_key_hex"]
            self._save_state()
        return st, res

    def register(self, username: str, password: str) -> Tuple[int, Dict[str, Any]]:
        st, res = self.request("POST", "/api/auth/register", {"username": username, "password": password, "device_id": self.state["device_id"]})
        if st in (200, 201) and res.get("ok"):
            self._persist_auth_bundle(res)
        return st, res

    def login(self, username: str, password: str) -> Tuple[int, Dict[str, Any]]:
        st, res = self.request("POST", "/api/auth/login", {"username": username, "password": password, "device_id": self.state["device_id"]})
        if st == 200 and res.get("ok"):
            self._persist_auth_bundle(res)
        return st, res

    def _persist_auth_bundle(self, res: Dict[str, Any]) -> None:
        self.state["access_token"] = res["access_token"]
        self.state["refresh_token"] = res["refresh_token"]
        self.state["device_hmac_secret"] = res["device_hmac_secret"]
        self.state["user"] = res["user"]
        if res.get("license_envelope"):
            self.state["license_envelope"] = res["license_envelope"]
        self.state["max_seen_clock_ms"] = max(int(self.state.get("max_seen_clock_ms", 0)), int(time.time() * 1000))
        self._save_state()

    def refresh(self) -> Tuple[int, Dict[str, Any]]:
        rt = self.state.get("refresh_token")
        if not rt:
            return 401, {"ok": False, "error": "Not logged in"}
        st, res = self.request("POST", "/api/auth/refresh", {"refresh_token": rt, "device_id": self.state["device_id"]})
        if st == 200 and res.get("ok"):
            self.state["access_token"] = res["access_token"]
            self.state["refresh_token"] = res["refresh_token"]
            self._save_state()
        return st, res

    def verify_license_online(self) -> Tuple[int, Dict[str, Any]]:
        now_ms = int(time.time() * 1000)
        st, res = self.request("POST", "/api/license/verify", {"device_id": self.state["device_id"], "client_clock_ms": now_ms})
        if st == 401:
            rst, _ = self.refresh()
            if rst == 200:
                st, res = self.request("POST", "/api/license/verify", {"device_id": self.state["device_id"], "client_clock_ms": now_ms})
        if st == 200 and res.get("license_envelope"):
            self.state["license_envelope"] = res["license_envelope"]
            self.state["max_seen_clock_ms"] = max(int(self.state.get("max_seen_clock_ms", 0)), now_ms)
            self._save_state()
        return st, res

    def verify_cached_license_offline(self) -> Tuple[bool, str, Optional[Dict[str, Any]]]:
        env = self.state.get("license_envelope")
        if not env:
            return False, "No cached license envelope", None
        pub_hex = self.state.get("ed25519_public_key_hex") or env.get("public_key_hex", "")
        if len(pub_hex) != 64:
            return False, "Missing Ed25519 public key", None
        try:
            pub = bytes.fromhex(pub_hex)
            raw = _b64u_decode(env["payload_b64"])
            sig = _b64u_decode(env["signature_ed25519_b64"])
        except Exception:
            return False, "Corrupted license encoding", None
        if not verify_ed25519(pub, raw, sig):
            return False, "Ed25519 signature invalid (possible tamper)", None
        payload = json.loads(raw.decode("utf-8"))
        now_ms = int(time.time() * 1000)
        max_seen = int(self.state.get("max_seen_clock_ms", 0))
        if max_seen > now_ms + 86_400_000:
            return False, "Clock rollback anomaly detected", payload
        grace_until = int(payload.get("offline_grace_until") or 0)
        if grace_until and now_ms > grace_until:
            return False, "Offline grace period expired; sync online", payload
        exp = payload.get("expires_at")
        if exp and now_ms > int(exp):
            return False, "License plan expired", payload
        return True, f"Verified offline ({payload.get('plan_code', 'FREE')})", payload

    def redeem_code(self, code: str) -> Tuple[int, Dict[str, Any]]:
        st, res = self.request("POST", "/api/license/redeem", {"code": code, "device_id": self.state["device_id"]})
        if st == 200 and res.get("license_envelope"):
            self.state["license_envelope"] = res["license_envelope"]
            self._save_state()
        return st, res

    def ota_latest(self, channel: str = "Stable") -> Tuple[int, Dict[str, Any]]:
        return self.request("GET", f"/api/ota/latest?channel={channel}")

    def auth_diagnostics(self) -> Tuple[int, Dict[str, Any]]:
        return self.request("GET", "/api/diagnostics/auth")

    def send_heartbeat(self, cpu_pct: float, ram_pct: float, battery_temp: float = 0.0) -> Tuple[int, Dict[str, Any]]:
        return self.request(
            "POST",
            "/api/telemetry/heartbeat",
            {
                "platform": "termux",
                "device_id": self.state["device_id"],
                "cpu_pct": cpu_pct,
                "ram_pct": ram_pct,
                "battery_temp": battery_temp,
            },
        )
