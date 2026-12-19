"""Core Unified Backend Router, Auth/RBAC, Licensing, Payments, Plugins, OTA & Web Serving."""

from __future__ import annotations

import csv
import hashlib
import hmac
import io
import json
import mimetypes
import os
import re
import secrets
import time
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from . import __version__
from .db import Database, now_ms
from .security import (
    ADMIN_PERMISSIONS,
    ADMIN_ROLE_PRESETS,
    RESERVED_USERNAMES,
    USERNAME_RE,
    KeyRing,
    SlidingRateLimiter,
    b64u_encode,
    compute_request_hmac,
    generate_activation_code,
    generate_recovery_codes,
    generate_totp_secret,
    hash_password,
    password_problem,
    sha256_hex,
    totp_provisioning_uri,
    verify_password,
    verify_totp,
)
from .termux_bridge import TermuxJobManager, inspect_termux_doctor
from .catalog_200 import CATEGORIES as ULTRA_CATEGORIES, filter_ultra_200_catalog
from .ultra_modules import (
    check_public_link,
    collect_admin_server_diagnostics,
    collect_host_metrics,
    diagnose_auth_request,
    dns_lookup_public,
    fetch_public_rss_feed,
    inspect_web_target,
    validate_public_http_url,
)


class HttpError(Exception):
    def __init__(self, status: int, message: str, code: str = "ERROR"):
        super().__init__(message)
        self.status = status
        self.message = message
        self.code = code


class VuzBackendApp:
    def __init__(
        self,
        data_dir: Path,
        web_dir: Optional[Path] = None,
        require_local_token: bool = False,
        local_token_ttl_sec: int = 86400,
        mode: Optional[str] = None,
        admin_path: Optional[str] = None,
    ):
        self.data_dir = data_dir
        self.data_dir.mkdir(parents=True, exist_ok=True)
        raw_mode = (mode or os.environ.get("VUZ_SERVER_MODE", "all")).strip().lower()
        self.server_mode = raw_mode if raw_mode in ("user", "admin", "all") else "all"
        raw_admin = (admin_path or os.environ.get("VUZ_ADMIN_PATH", "/admin")).strip() or "/admin"
        if not raw_admin.startswith("/"):
            raw_admin = "/" + raw_admin
        raw_admin = raw_admin.rstrip("/") or "/admin"
        if raw_admin in ("/", "/portal", "/static") or raw_admin.startswith("/api"):
            raw_admin = "/admin"
        self.admin_path = raw_admin
        self.db = Database(self.data_dir / "vuz_backend.db")
        self.keyring = KeyRing(self.data_dir / "server_keys.json")
        self.limiter = SlidingRateLimiter()
        self.termux_jobs = TermuxJobManager()
        self.started_at = time.time()
        self.web_dir = web_dir or (Path(__file__).resolve().parent.parent / "web")
        self.allow_loopback_probes_for_test = False
        self.require_local_token = require_local_token or os.environ.get("VUZ_REQUIRE_LOCAL_TOKEN", "") == "1"
        self.local_session_token = os.environ.get("VUZ_LOCAL_TOKEN", "").strip() or secrets.token_urlsafe(32)
        self.local_token_ttl_sec = max(1, int(local_token_ttl_sec))
        self.local_token_issued_at = time.time()
        self.local_token_expires_at = self.local_token_issued_at + self.local_token_ttl_sec
        if self.require_local_token:
            token_path = self.data_dir / "session.token"
            token_path.write_text(self.local_session_token, encoding="utf-8")
            try:
                os.chmod(token_path, 0o600)
            except OSError:
                pass

        # Optional env auto-bootstrap for the single Super Admin
        sa_user = os.environ.get("VUZ_SUPERADMIN_USER", "").strip()
        sa_pass = os.environ.get("VUZ_SUPERADMIN_PASS", "").strip()
        if sa_user and sa_pass:
            with self.db.connect() as conn:
                exists = conn.execute("SELECT 1 FROM users WHERE role='super_admin'").fetchone()
            if exists is None and USERNAME_RE.match(sa_user) and password_problem(sa_pass, sa_user) is None:
                self.db.bootstrap_super_admin(sa_user, sa_pass)

    # ==================== HELPERS ====================
    def _json_resp(self, status: int, payload: Any, extra_headers: Optional[Dict[str, str]] = None) -> Tuple[int, Dict[str, str], bytes]:
        headers = {
            "Content-Type": "application/json; charset=utf-8",
            "X-Content-Type-Options": "nosniff",
            "X-Frame-Options": "DENY",
            "Referrer-Policy": "no-referrer",
            "Cache-Control": "no-store",
        }
        if extra_headers:
            headers.update(extra_headers)
        return status, headers, json.dumps(payload, ensure_ascii=False).encode("utf-8")

    def _parse_cookies(self, headers: Dict[str, str]) -> Dict[str, str]:
        raw = headers.get("cookie") or headers.get("Cookie") or ""
        out: Dict[str, str] = {}
        for part in raw.split(";"):
            if "=" in part:
                k, v = part.split("=", 1)
                out[k.strip()] = urllib.parse.unquote(v.strip())
        return out

    def _session_cookie_header(self, token: str, headers: Dict[str, str], clear: bool = False) -> str:
        proto = (headers.get("x-forwarded-proto") or "").split(",")[0].strip().lower()
        secure_attr = "; Secure" if proto == "https" else ""
        if clear:
            return f"vuz_session=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0{secure_attr}"
        return f"vuz_session={urllib.parse.quote(token, safe='')}; HttpOnly; SameSite=Strict; Path=/; Max-Age=900{secure_attr}"

    def _refresh_cookie_header(self, token: str, headers: Dict[str, str], clear: bool = False) -> str:
        proto = (headers.get("x-forwarded-proto") or "").split(",")[0].strip().lower()
        secure_attr = "; Secure" if proto == "https" else ""
        if clear:
            return f"vuz_refresh=; HttpOnly; SameSite=Strict; Path=/api/auth; Max-Age=0{secure_attr}"
        return f"vuz_refresh={urllib.parse.quote(token, safe='')}; HttpOnly; SameSite=Strict; Path=/api/auth; Max-Age=2592000{secure_attr}"

    def _auth_cookie_headers(self, access_token: str, refresh_token: str, headers: Dict[str, str], clear: bool = False) -> Dict[str, str]:
        return {
            "Set-Cookie": self._session_cookie_header(access_token, headers, clear=clear),
            "X-Extra-Set-Cookie": self._refresh_cookie_header(refresh_token, headers, clear=clear),
        }

    def _parse_json(self, body: bytes) -> Dict[str, Any]:
        if not body:
            return {}
        try:
            obj = json.loads(body.decode("utf-8"))
            if not isinstance(obj, dict):
                raise HttpError(400, "JSON body must be an object", "INVALID_JSON")
            return obj
        except HttpError:
            raise
        except Exception:
            raise HttpError(400, "Malformed JSON payload", "INVALID_JSON")

    def _require_auth(self, headers: Dict[str, str]) -> Dict[str, Any]:
        auth = headers.get("authorization", "") or headers.get("Authorization", "")
        token = ""
        if auth.lower().startswith("bearer "):
            token = auth[7:].strip()
        else:
            token = self._parse_cookies(headers).get("vuz_session", "").strip()
        if not token:
            raise HttpError(401, "Missing Bearer access token", "UNAUTHORIZED")
        claims = self.keyring.verify_jwt(token)
        if not claims:
            raise HttpError(401, "Invalid or expired access token", "TOKEN_EXPIRED")
        uid = int(claims["sub"])
        with self.db.connect() as conn:
            user = conn.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
        if user is None or user["is_locked"]:
            raise HttpError(403, "Account disabled or not found", "ACCOUNT_LOCKED")
        return {
            "user_id": int(user["id"]),
            "username": user["username"],
            "role": user["role"],
            "permissions": set(json.loads(user["permissions_json"] or "[]")),
            "device_id": claims.get("device_id", ""),
        }

    def _require_perm(self, actor: Dict[str, Any], perm: str) -> None:
        if actor["role"] == "super_admin":
            return
        if actor["role"] == "admin" and perm in actor["permissions"]:
            return
        self.db.audit(actor["username"], "rbac.denied", perm, f"role={actor['role']}", "ALERT")
        raise HttpError(403, f"Missing required permission: {perm}", "FORBIDDEN")

    def _verify_anti_replay_if_signed(
        self,
        actor: Dict[str, Any],
        headers: Dict[str, str],
        method: str,
        path: str,
        body: bytes,
        require_signature: bool = False,
    ) -> None:
        ts_s = headers.get("x-vuz-timestamp") or headers.get("X-Vuz-Timestamp")
        nonce = headers.get("x-vuz-nonce") or headers.get("X-Vuz-Nonce")
        dev_id = headers.get("x-vuz-device-id") or headers.get("X-Vuz-Device-Id") or actor.get("device_id", "")
        sig = headers.get("x-vuz-signature") or headers.get("X-Vuz-Signature")
        if not (ts_s and nonce and sig):
            if require_signature:
                raise HttpError(401, "Missing X-Vuz-Timestamp / X-Vuz-Nonce / X-Vuz-Signature", "SIGNATURE_REQUIRED")
            return
        try:
            ts_val = int(ts_s)
        except ValueError:
            raise HttpError(400, "Invalid X-Vuz-Timestamp", "INVALID_TIMESTAMP")
        now_sec = int(time.time())
        if abs(now_sec - ts_val) > 300:
            raise HttpError(401, "Request timestamp outside allowed ±300s window", "TIMESTAMP_SKEW")
        if not self.db.check_and_store_nonce(nonce, dev_id):
            self.db.audit(actor["username"], "security.replay_blocked", path, f"nonce={nonce[:12]}", "ALERT")
            raise HttpError(409, "Replay attack detected: duplicate nonce", "REPLAY_DETECTED")
        with self.db.connect() as conn:
            row = conn.execute(
                """SELECT device_secret FROM refresh_tokens
                   WHERE user_id=? AND device_id=? AND is_revoked=0
                   ORDER BY id DESC LIMIT 1""",
                (actor["user_id"], dev_id),
            ).fetchone()
        if row is None:
            raise HttpError(401, "No active bound device secret found for HMAC verification", "DEVICE_UNBOUND")
        expected = compute_request_hmac(row["device_secret"], method, path, ts_s, nonce, body)
        if not hmac.compare_digest(expected, sig.lower()):
            self.db.audit(actor["username"], "security.hmac_mismatch", path, f"device={dev_id}", "ALERT")
            raise HttpError(401, "Invalid HMAC request signature", "INVALID_SIGNATURE")

    def _build_signed_license_envelope(self, user_id: int, device_id: str) -> Dict[str, Any]:
        with self.db.connect() as conn:
            lic = conn.execute(
                "SELECT * FROM user_licenses WHERE user_id=? AND is_revoked=0 ORDER BY id DESC LIMIT 1",
                (user_id,),
            ).fetchone()
            if lic is None:
                plan = conn.execute("SELECT * FROM license_plans WHERE code='FREE'").fetchone()
                payload = {
                    "user_id": user_id,
                    "plan_code": "FREE",
                    "device_id": device_id,
                    "device_hashes": [sha256_hex(device_id)] if device_id else [],
                    "expires_at": None,
                    "offline_grace_until": now_ms() + 168 * 3600_000,
                    "issued_at": now_ms(),
                    "transfer_count": 0,
                    "max_transfers": 1,
                    "allowed_categories": json.loads(plan["allowed_categories_json"]) if plan else ["network", "system", "developer", "file", "diagnostic"],
                }
            else:
                plan = conn.execute("SELECT * FROM license_plans WHERE code=?", (lic["plan_code"],)).fetchone()
                try:
                    hashes = json.loads(lic["bound_device_hashes_json"] or "[]")
                except Exception:
                    hashes = []
                if not hashes and lic["device_id"] and lic["device_id"] != "UNBOUND":
                    hashes = [sha256_hex(lic["device_id"])]
                payload = {
                    "user_id": user_id,
                    "plan_code": lic["plan_code"],
                    "device_id": lic["device_id"],
                    "device_hashes": hashes[:2],
                    "expires_at": lic["expires_at"],
                    "offline_grace_until": lic["offline_grace_until"],
                    "issued_at": now_ms(),
                    "transfer_count": lic["transfer_count"],
                    "max_transfers": min(2, int(plan["max_device_transfers"])) if plan else 2,
                    "allowed_categories": json.loads(plan["allowed_categories_json"]) if plan else [],
                }
        return self.keyring.sign_license_envelope(payload)

    def _grant_license(self, user_id: int, plan_code: str, device_id: str, actor: str, override_days: Optional[int] = None) -> None:
        ts = now_ms()
        with self.db.connect() as conn:
            plan = conn.execute("SELECT * FROM license_plans WHERE code=?", (plan_code,)).fetchone()
            if plan is None:
                raise HttpError(404, f"Unknown plan: {plan_code}", "PLAN_NOT_FOUND")
            current = conn.execute(
                "SELECT * FROM user_licenses WHERE user_id=? AND is_revoked=0 ORDER BY id DESC LIMIT 1",
                (user_id,),
            ).fetchone()
            days = int(override_days if override_days is not None else plan["duration_days"])
            base_start = current["expires_at"] if (current and current["expires_at"] and current["expires_at"] > ts and current["plan_code"] == plan_code) else ts
            expires_at = None if days <= 0 else base_start + days * 86400_000
            grace_h = min(168, max(1, int(plan["offline_grace_hours"])))
            grace_until = ts + grace_h * 3600_000
            target_dev = device_id or (current["device_id"] if current else "UNBOUND")
            existing_hashes: List[str] = []
            if current is not None:
                try:
                    existing_hashes = json.loads(current["bound_device_hashes_json"] or "[]")
                except Exception:
                    existing_hashes = []
            if target_dev and target_dev != "UNBOUND":
                h = sha256_hex(target_dev)
                if h not in existing_hashes:
                    existing_hashes = (existing_hashes + [h])[:2]
            t_count = len(existing_hashes)
            conn.execute("UPDATE user_licenses SET is_revoked=1 WHERE user_id=? AND is_revoked=0", (user_id,))
            conn.execute(
                """INSERT INTO user_licenses(
                    user_id, plan_code, device_id, bound_device_hashes_json, transfer_count, activated_at,
                    expires_at, last_verified_at, offline_grace_until, last_seen_client_clock
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                (user_id, plan_code, target_dev, json.dumps(existing_hashes), t_count, ts, expires_at, ts, grace_until, ts),
            )
        self.db.audit(actor, "license.grant", f"user:{user_id}", f"plan={plan_code},days={days}", "INFO")

    def _issue_session_tokens(self, user_row: Any, device_id: str) -> Dict[str, Any]:
        ts = now_ms()
        refresh_raw = f"vuzrt_{secrets.token_urlsafe(32)}"
        device_secret = secrets.token_hex(32)
        family_id = secrets.token_hex(12)
        with self.db.connect() as conn:
            conn.execute(
                """INSERT INTO refresh_tokens(
                    user_id, family_id, token_hash, device_id, device_secret, expires_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?)""",
                (user_row["id"], family_id, sha256_hex(refresh_raw), device_id, device_secret, ts + 30 * 86400_000, ts),
            )
        access_token = self.keyring.issue_jwt(
            {
                "sub": str(user_row["id"]),
                "username": user_row["username"],
                "role": user_row["role"],
                "perms": json.loads(user_row["permissions_json"] or "[]"),
                "device_id": device_id,
            },
            ttl_seconds=900,
        )
        return {
            "access_token": access_token,
            "refresh_token": refresh_raw,
            "token_type": "Bearer",
            "expires_in": 900,
            "device_hmac_secret": device_secret,
            "user": {
                "id": int(user_row["id"]),
                "username": user_row["username"],
                "role": user_row["role"],
                "permissions": json.loads(user_row["permissions_json"] or "[]"),
            },
            "license_envelope": self._build_signed_license_envelope(int(user_row["id"]), device_id),
        }

    @staticmethod
    def _allowed_browser_hosts(headers: Dict[str, str]) -> set[str]:
        hosts = {"127.0.0.1", "localhost", "::1"}
        for hdr_name in ("host", "x-forwarded-host"):
            raw = (headers.get(hdr_name) or "").split(",")[0].strip().lower()
            if raw:
                hosts.add(raw)
                hosts.add(raw.split(":", 1)[0].strip("[]"))
        return {h for h in hosts if h}

    def _is_allowed_origin(self, origin: str, headers: Dict[str, str]) -> bool:
        if not origin:
            return True
        parsed = urllib.parse.urlparse(origin)
        scheme = (parsed.scheme or "").lower()
        if scheme not in ("http", "https"):
            return False
        host = (parsed.hostname or "").lower().strip("[]")
        netloc = (parsed.netloc or "").lower()
        if not host:
            return False
        if host in ("127.0.0.1", "localhost", "::1"):
            return True
        allowed = self._allowed_browser_hosts(headers)
        if host in allowed or netloc in allowed:
            fwd_proto = (headers.get("x-forwarded-proto") or "").split(",")[0].strip().lower()
            if fwd_proto in ("http", "https"):
                return scheme == fwd_proto
            return True
        return False

    def _check_csrf_for_mutation(self, method: str, path: str, headers: Dict[str, str]) -> None:
        if method not in ("POST", "PUT", "PATCH", "DELETE"):
            return
        if path.startswith("/api/termux/") or path == "/api/payments/webhook" or path == "/api/admin/ota/import-manifest":
            return
        referer = (headers.get("referer") or "").strip()
        if referer and not (headers.get("origin") or "").strip():
            parsed = urllib.parse.urlparse(referer)
            r_host = (parsed.hostname or "").lower().strip("[]")
            r_netloc = (parsed.netloc or "").lower()
            allowed = self._allowed_browser_hosts(headers)
            if not r_host or (r_host not in allowed and r_netloc not in allowed):
                raise HttpError(403, "Cross-origin Referer blocked", "ORIGIN_BLOCKED")

    def _require_local_session_token(self, headers: Dict[str, str]) -> None:
        if not self.require_local_token:
            return
        if time.time() > self.local_token_expires_at:
            raise HttpError(401, "Local session token expired", "LOCAL_TOKEN_EXPIRED")
        provided = (headers.get("x-vuz-session-token") or "").strip()
        if not provided:
            provided = self._parse_cookies(headers).get("vuz_local_token", "").strip()
        if not provided or not hmac.compare_digest(provided, self.local_session_token):
            raise HttpError(401, "Missing or invalid X-Vuz-Session-Token", "LOCAL_TOKEN_REQUIRED")

    def _check_idempotency(self, headers: Dict[str, str], data: Dict[str, Any], actor_name: str, route: str) -> Tuple[str, Optional[Tuple[int, Dict[str, str], bytes]]]:
        idem = (headers.get("x-idempotency-key") or str(data.get("idempotency_key") or "")).strip()[:80]
        if not idem:
            return "", None
        scoped = f"{actor_name}:{route}:{idem}"
        cutoff = now_ms() - 600_000
        with self.db.connect() as conn:
            conn.execute("DELETE FROM idempotency_keys WHERE created_at < ?", (cutoff,))
            row = conn.execute("SELECT status_code, response_json FROM idempotency_keys WHERE idem_key=?", (scoped,)).fetchone()
        if row is not None:
            return scoped, self._json_resp(int(row["status_code"]), json.loads(row["response_json"]))
        return scoped, None

    def _store_idempotency(self, scoped_key: str, actor_name: str, route: str, status: int, payload: Dict[str, Any]) -> None:
        if not scoped_key:
            return
        with self.db.connect() as conn:
            conn.execute(
                "INSERT OR REPLACE INTO idempotency_keys(idem_key, actor, route, status_code, response_json, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                (scoped_key, actor_name, route, status, json.dumps(payload, ensure_ascii=False), now_ms()),
            )

    def _require_local_bridge_security(
        self,
        headers: Dict[str, str],
        method: str,
        path: str,
        body: bytes,
        client_ip: str,
    ) -> None:
        if client_ip not in ("127.0.0.1", "::1", "localhost"):
            raise HttpError(403, "Localhost only", "LOCALHOST_ONLY")
        if headers.get("origin", "").strip():
            raise HttpError(403, "Browser Origin forbidden on local Termux bridge", "ORIGIN_BLOCKED")
        if not self.limiter.allow(f"termux_local:{client_ip}", max_requests=60, window_seconds=60):
            raise HttpError(429, "Rate limit exceeded for local Termux bridge", "RATE_LIMITED")
        if time.time() > self.local_token_expires_at:
            raise HttpError(401, "Local session token expired", "LOCAL_TOKEN_EXPIRED")
        provided_tok = (headers.get("x-vuz-session-token") or "").strip()
        if not provided_tok or not hmac.compare_digest(provided_tok, self.local_session_token):
            raise HttpError(401, "Missing or invalid X-Vuz-Session-Token", "LOCAL_TOKEN_REQUIRED")
        dev_id = (headers.get("x-vuz-device-id") or "").strip()
        if not dev_id or len(dev_id) > 128:
            raise HttpError(401, "Missing or invalid X-Vuz-Device-Id", "DEVICE_ID_REQUIRED")
        ts_s = (headers.get("x-vuz-timestamp") or "").strip()
        nonce = (headers.get("x-vuz-nonce") or "").strip()
        sig = (headers.get("x-vuz-signature") or "").strip()
        if not (ts_s and nonce and sig):
            raise HttpError(401, "Missing X-Vuz-Timestamp / X-Vuz-Nonce / X-Vuz-Signature", "SIGNATURE_REQUIRED")
        try:
            ts_val = int(ts_s)
        except ValueError:
            raise HttpError(400, "Invalid X-Vuz-Timestamp", "INVALID_TIMESTAMP")
        if abs(int(time.time()) - ts_val) > 60:
            raise HttpError(401, "Request timestamp outside allowed ±60s window", "TIMESTAMP_SKEW")
        if not self.db.check_and_store_nonce(f"local:{dev_id}:{nonce}", dev_id):
            self.db.audit("termux_bridge", "security.replay_blocked", path, f"device={dev_id},nonce={nonce[:12]}", "ALERT")
            raise HttpError(409, "Replay attack detected: duplicate nonce", "REPLAY_DETECTED")
        expected = compute_request_hmac(self.local_session_token, method, path, ts_s, nonce, body)
        if not hmac.compare_digest(expected, sig.lower()):
            self.db.audit("termux_bridge", "security.hmac_mismatch", path, f"device={dev_id}", "ALERT")
            raise HttpError(401, "Invalid HMAC request signature", "INVALID_SIGNATURE")

    # ==================== MAIN DISPATCH ====================
    def handle(
        self,
        method: str,
        raw_path: str,
        headers: Dict[str, str],
        body: bytes,
        client_ip: str = "127.0.0.1",
    ) -> Tuple[int, Dict[str, str], bytes]:
        parsed = urllib.parse.urlparse(raw_path)
        path = parsed.path or "/"
        query = urllib.parse.parse_qs(parsed.query)
        norm_headers = {k.lower(): v for k, v in headers.items()}

        try:
            if len(body) > 1_048_576:
                raise HttpError(413, "Request payload too large (max 1 MiB)", "PAYLOAD_TOO_LARGE")

            if method.upper() == "OPTIONS":
                raise HttpError(403, "CORS preflight disabled", "CORS_DISABLED")

            origin = norm_headers.get("origin", "").strip()
            if origin and (path.startswith("/api/termux/") or not self._is_allowed_origin(origin, norm_headers)):
                raise HttpError(403, "Cross-origin request blocked", "ORIGIN_BLOCKED")
            self._check_csrf_for_mutation(method.upper(), path, norm_headers)

            if not (path.startswith("/api/") or path.startswith("/v1/bot/")):
                return self._serve_web(path)

            if self.server_mode == "user" and (path == "/api/admin" or path.startswith("/api/admin/")):
                raise HttpError(404, "Not found", "NOT_FOUND")

            if path == "/api/local/unlock" and method.upper() == "POST":
                data = self._parse_json(body)
                tok = (norm_headers.get("x-vuz-session-token") or str(data.get("token", ""))).strip()
                if self.require_local_token:
                    if time.time() > self.local_token_expires_at:
                        raise HttpError(401, "Local session token expired", "LOCAL_TOKEN_REQUIRED")
                    if not tok or not hmac.compare_digest(tok, self.local_session_token):
                        raise HttpError(401, "Invalid local session token", "LOCAL_TOKEN_REQUIRED")
                proto = (norm_headers.get("x-forwarded-proto") or "").strip().lower()
                sec = "; Secure" if proto == "https" else ""
                cookie = f"vuz_local_token={urllib.parse.quote(tok, safe='')}; HttpOnly; SameSite=Strict; Path=/; Max-Age=86400{sec}"
                return self._json_resp(200, {"ok": True}, extra_headers={"Set-Cookie": cookie})

            if path.startswith("/api/termux/") or path == "/api/jobs" or path.startswith("/api/jobs/"):
                self._require_local_bridge_security(norm_headers, method.upper(), path, body, client_ip)
            else:
                self._require_local_session_token(norm_headers)
            return self._route_api(method.upper(), path, query, norm_headers, body, client_ip)
        except HttpError as he:
            return self._json_resp(he.status, {"ok": False, "error": he.message, "code": he.code})
        except Exception as exc:
            return self._json_resp(500, {"ok": False, "error": f"Internal server error: {exc}", "code": "INTERNAL_ERROR"})

    def _serve_web(self, path: str) -> Tuple[int, Dict[str, str], bytes]:
        if path in ("/favicon.svg", "/favicon.ico"):
            svg = (
                b'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32">'
                b'<rect width="32" height="32" rx="8" fill="#070b16"/>'
                b'<circle cx="16" cy="16" r="11" fill="none" stroke="#00d8f5" stroke-width="2.2"/>'
                b'<path d="M10.5 11.5L16 22.5L21.5 11.5" fill="none" stroke="#a78bfa" stroke-width="2.8" stroke-linecap="round" stroke-linejoin="round"/>'
                b"</svg>"
            )
            return 200, {
                "Content-Type": "image/svg+xml; charset=utf-8",
                "X-Content-Type-Options": "nosniff",
                "Referrer-Policy": "no-referrer",
                "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
                "Cross-Origin-Opener-Policy": "same-origin",
                "Cache-Control": "public, max-age=86400",
            }, svg
        if path == "/robots.txt":
            robots = (
                "User-agent: *\n"
                "Allow: /\n"
                "Disallow: /api/\n"
                "Disallow: /admin\n"
            ).encode("utf-8")
            return 200, {
                "Content-Type": "text/plain; charset=utf-8",
                "X-Content-Type-Options": "nosniff",
                "Referrer-Policy": "no-referrer",
                "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
                "Cross-Origin-Opener-Policy": "same-origin",
                "Cache-Control": "public, max-age=3600",
            }, robots
        if path == "/.well-known/security.txt":
            sec_txt = (
                "Contact: mailto:security@vuztool.local\n"
                "Preferred-Languages: vi, en\n"
                "Policy: https://github.com/vu451/VuzTool-v2.1/security\n"
                "Expires: 2027-12-31T23:59:59Z\n"
            ).encode("utf-8")
            return 200, {
                "Content-Type": "text/plain; charset=utf-8",
                "X-Content-Type-Options": "nosniff",
                "Referrer-Policy": "no-referrer",
                "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
                "Cross-Origin-Opener-Policy": "same-origin",
                "Cache-Control": "public, max-age=3600",
            }, sec_txt

        route_map: Dict[str, str] = {}
        if self.server_mode in ("user", "all"):
            route_map.update({
                "/": "index.html",
                "/portal": "portal.html",
                "/portal/": "portal.html",
            })
        if self.server_mode in ("admin", "all"):
            route_map[self.admin_path] = "admin.html"
            route_map[self.admin_path + "/"] = "admin.html"
            if self.server_mode == "admin":
                route_map["/"] = "admin.html"
        web_root = self.web_dir.resolve()
        if path in route_map:
            target = (web_root / route_map[path]).resolve()
        elif path.startswith("/static/"):
            rel = path[len("/static/"):].lstrip("/")
            if not rel or ".." in rel or "\\" in rel:
                raise HttpError(403, "Path traversal blocked", "FORBIDDEN")
            if self.server_mode == "user" and (rel == "admin" or rel.startswith("admin/") or rel.startswith("admin.")):
                raise HttpError(404, "Not found", "NOT_FOUND")
            target = (web_root / rel).resolve()
            if not target.is_relative_to(web_root):
                raise HttpError(403, "Path traversal blocked", "FORBIDDEN")
        else:
            raise HttpError(404, "Web route not found", "NOT_FOUND")

        if not target.exists() or not target.is_file():
            return self._json_resp(404, {"ok": False, "error": "Web portal asset not found", "code": "NOT_FOUND"})
        stat = target.stat()
        cache = getattr(self, "_web_cache", None)
        if cache is None:
            cache = {}
            self._web_cache = cache
        key = str(target)
        cached = cache.get(key)
        if cached is not None and cached[0] == stat.st_mtime_ns:
            ctype, content = cached[1], cached[2]
        else:
            ext = target.suffix.lower()
            explicit_types = {
                ".js": "application/javascript",
                ".mjs": "application/javascript",
                ".css": "text/css",
                ".html": "text/html",
                ".svg": "image/svg+xml",
                ".json": "application/json",
            }
            ctype = explicit_types.get(ext) or (mimetypes.guess_type(key)[0] or "application/octet-stream")
            content = target.read_bytes()
            cache[key] = (stat.st_mtime_ns, ctype, content)
        headers = {
            "Content-Type": f"{ctype}; charset=utf-8",
            "X-Content-Type-Options": "nosniff",
            "X-Frame-Options": "DENY",
            "Referrer-Policy": "no-referrer",
            "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
            "Cross-Origin-Opener-Policy": "same-origin",
            "Content-Security-Policy": (
                "default-src 'self'; script-src 'self'; style-src 'self'; "
                "img-src 'self' data: https:; connect-src 'self'; "
                "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none';"
            ),
            "Cache-Control": "public, max-age=300" if path.startswith("/static/") else "no-cache",
        }
        return 200, headers, content

    def _route_api(
        self,
        method: str,
        path: str,
        query: Dict[str, List[str]],
        headers: Dict[str, str],
        body: bytes,
        client_ip: str,
    ) -> Tuple[int, Dict[str, str], bytes]:
        # ---- Health & Public Config ----
        if path == "/api/health" and method == "GET":
            with self.db.connect() as conn:
                sa_exists = conn.execute("SELECT 1 FROM users WHERE role='super_admin'").fetchone() is not None
                users_cnt = conn.execute("SELECT COUNT(*) FROM users").fetchone()[0]
            return self._json_resp(
                200,
                {
                    "ok": True,
                    "service": "vuz-unified-backend",
                    "version": __version__,
                    "uptime_sec": round(time.time() - self.started_at, 2),
                    "super_admin_initialized": sa_exists,
                    "users_count": users_cnt,
                    "emergency_locked": self.db.is_emergency_locked(),
                    "ed25519_public_key_hex": self.keyring.ed25519_public_hex,
                },
            )

        if method == "GET" and (path.startswith("/v1/bot/") or path == "/api/bot/v2/manifest"):
            from .routers.vuzbot_bridge import handle_vuzbot_get

            routed = handle_vuzbot_get(path, __version__)
            if routed is not None:
                return self._json_resp(routed[0], routed[1])

        if path == "/api/staging/echo" and method in ("GET", "HEAD"):
            return self._json_resp(
                200,
                {
                    "ok": True,
                    "service": "vuz-staging-echo",
                    "version": __version__,
                    "ts_ms": now_ms(),
                    "echo": "vuz-staging",
                },
            )

        if path == "/api/diagnostics/auth" and method == "GET":
            return self._json_resp(
                200,
                diagnose_auth_request(
                    headers=headers,
                    cookies=self._parse_cookies(headers),
                    verify_jwt_fn=self.keyring.verify_jwt,
                    require_local_token=self.require_local_token,
                ),
            )

        if path == "/api/termux/doctor" and method == "GET":
            if client_ip not in ("127.0.0.1", "::1", "localhost"):
                raise HttpError(403, "Localhost only", "LOCALHOST_ONLY")
            return self._json_resp(200, inspect_termux_doctor())

        if path == "/api/termux/exec" and method == "POST":
            if client_ip not in ("127.0.0.1", "::1", "localhost"):
                raise HttpError(403, "Localhost only", "LOCALHOST_ONLY")
            data = self._parse_json(body)
            cmd = str(data.get("command", ""))
            timeout_sec = int(data.get("timeout_sec", 15) or 15)
            max_bytes = int(data.get("max_output_bytes", 65536) or 65536)
            ok, job_id, msg = self.termux_jobs.start_job(cmd, timeout_sec=timeout_sec, max_bytes=max_bytes)
            if not ok:
                self.db.audit("termux_bridge", "termux.exec_blocked", "local_server", f"{msg}: {cmd[:140]}", "ALERT")
                raise HttpError(403, msg, "POLICY_BLOCKED")
            self.db.audit("termux_bridge", "termux.exec_start", job_id, cmd[:140], "INFO")
            return self._json_resp(200, {"ok": True, "job_id": job_id})

        if path == "/api/termux/stop" and method == "POST":
            if client_ip not in ("127.0.0.1", "::1", "localhost"):
                raise HttpError(403, "Localhost only", "LOCALHOST_ONLY")
            data = self._parse_json(body)
            job_id = str(data.get("job_id", ""))
            stopped = self.termux_jobs.stop_job(job_id)
            self.db.audit("termux_bridge", "termux.exec_stop", job_id, f"stopped={stopped}", "INFO")
            return self._json_resp(200, {"ok": stopped, "job_id": job_id})

        # ---- Standardized Local Job API (/api/jobs) ----
        if path == "/api/jobs" and method == "GET":
            return self._json_resp(200, {"ok": True, "jobs": self.termux_jobs.list_jobs()})

        if path == "/api/jobs" and method == "POST":
            data = self._parse_json(body)
            cmd = str(data.get("command", ""))
            kind = str(data.get("kind", "command") or "command")
            timeout_sec = int(data.get("timeout_sec", 15) or 15)
            max_bytes = int(data.get("max_output_bytes", 65536) or 65536)
            ok, job_id, msg = self.termux_jobs.start_job(
                cmd, timeout_sec=timeout_sec, max_bytes=max_bytes, kind=kind
            )
            if not ok:
                self.db.audit("termux_bridge", "job.blocked", "local_server", f"{msg}: {cmd[:140]}", "ALERT")
                raise HttpError(403, msg, "POLICY_BLOCKED")
            self.db.audit("termux_bridge", "job.start", job_id, f"{kind}:{cmd[:130]}", "INFO")
            return self._json_resp(201, {"ok": True, "job_id": job_id, "job": self.termux_jobs.get_job(job_id)})

        if path.startswith("/api/jobs/"):
            parts = [p for p in path.strip("/").split("/") if p]
            if len(parts) == 3 and parts[0] == "api" and parts[1] == "jobs":
                job_id = parts[2]
                if method == "GET":
                    job = self.termux_jobs.get_job(job_id)
                    if job is None:
                        raise HttpError(404, "Job not found", "NOT_FOUND")
                    return self._json_resp(200, {"ok": True, "job": job})
                if method == "DELETE":
                    stopped = self.termux_jobs.stop_job(job_id)
                    if not stopped:
                        raise HttpError(404, "Job not found", "NOT_FOUND")
                    self.db.audit("termux_bridge", "job.stop", job_id, "cancelled_by_client", "INFO")
                    return self._json_resp(200, {"ok": True, "job_id": job_id, "stopped": True})

        if path == "/api/plans" and method == "GET":
            with self.db.connect() as conn:
                rows = [dict(r) for r in conn.execute("SELECT * FROM license_plans WHERE is_active=1").fetchall()]
            return self._json_resp(200, {"ok": True, "plans": rows})

        if path == "/api/ota/latest" and method == "GET":
            ch = (query.get("channel", ["Stable"])[0] or "Stable").capitalize()
            if ch not in ("Stable", "Beta", "Dev"):
                ch = "Stable"
            with self.db.connect() as conn:
                row = conn.execute("SELECT * FROM ota_releases WHERE channel=?", (ch,)).fetchone()
            return self._json_resp(200, {"ok": True, "release": dict(row) if row else None})

        if path == "/api/ota/update.json" and method == "GET":
            ch = (query.get("channel", ["Stable"])[0] or "Stable").capitalize()
            if ch not in ("Stable", "Beta", "Dev"):
                ch = "Stable"
            with self.db.connect() as conn:
                row = conn.execute("SELECT * FROM ota_releases WHERE channel=?", (ch,)).fetchone()
            if row is None:
                raise HttpError(404, f"No OTA release found for {ch}", "NOT_FOUND")
            vc = int(row["version_code"]) if "version_code" in row.keys() and int(row["version_code"]) > 0 else int(row["min_version_code"])
            keys = row.keys()
            return self._json_resp(
                200,
                {
                    "latestVersion": row["version"],
                    "latestVersionCode": vc,
                    "apkUrl": row["apk_url"],
                    "sha256": row["apk_sha256"],
                    "signerCertSha256": row["signer_cert_sha256"] if "signer_cert_sha256" in keys else "",
                    "sizeBytes": int(row["size_bytes"]) if "size_bytes" in keys else 0,
                    "minSdk": int(row["min_sdk"]) if "min_sdk" in keys else 26,
                    "mandatory": bool(row["is_mandatory"]) if "is_mandatory" in keys else False,
                    "minVersionCode": int(row["min_version_code"]),
                    "rolloutPct": int(row["rollout_pct"]) if "rollout_pct" in keys else 100,
                    "paused": bool(row["is_paused"]),
                    "lastVerifiedAt": int(row["last_verified_at"]) if "last_verified_at" in keys else 0,
                    "lastVerifyOk": bool(row["last_verify_ok"]) if "last_verify_ok" in keys else False,
                    "lastVerifyDetail": row["last_verify_detail"] if "last_verify_detail" in keys else "",
                    "releaseNotes": row["release_notes"] or "",
                    "releaseNotesVi": row["release_notes"] or "",
                    "releaseNotesEn": row["release_notes"] or "",
                },
            )

        if path == "/api/config/remote" and method == "GET":
            env_name = (query.get("env", ["production"])[0] or "production").strip().lower()
            if env_name not in ("production", "staging"):
                env_name = "production"
            target_username = (query.get("username", [""])[0] or "").strip()
            config_payload = self._build_remote_config_payload(env_name, target_username)
            signed = self.keyring.sign_license_envelope(config_payload)
            return self._json_resp(
                200,
                {
                    "ok": True,
                    "payload_b64": signed["payload_b64"],
                    "signature_b64": signed["signature_ed25519_b64"],
                    "public_key_hex": signed["public_key_hex"],
                    "config": config_payload,
                },
            )

        if path == "/api/ai/policy" and method == "GET":
            with self.db.connect() as conn:
                row = conn.execute("SELECT * FROM ai_policies WHERE id=1").fetchone()
            return self._json_resp(200, {"ok": True, "policy": dict(row) if row else None})

        if path == "/api/plugins" and method == "GET":
            status_f = (query.get("status", [""])[0] or "").strip().upper()
            q_str = (query.get("q", [""])[0] or "").strip().lower()
            clauses: List[str] = []
            params: List[Any] = []
            if status_f in ("PENDING", "APPROVED", "REJECTED", "REVOKED"):
                clauses.append("status=?")
                params.append(status_f)
            if q_str:
                clauses.append("(LOWER(id) LIKE ? OR LOWER(name) LIKE ? OR LOWER(author) LIKE ?)")
                like = f"%{q_str}%"
                params.extend([like, like, like])
            where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
            with self.db.connect() as conn:
                rows = [dict(r) for r in conn.execute(f"SELECT * FROM plugins {where_sql} ORDER BY created_at DESC", params).fetchall()]
            return self._json_resp(200, {"ok": True, "plugins": rows})

        if path == "/api/plugins/catalog" and method == "GET":
            with self.db.connect() as conn:
                rows = [dict(r) for r in conn.execute("SELECT * FROM plugins WHERE is_trusted=1 AND is_enabled=1 AND is_revoked=0 ORDER BY created_at DESC").fetchall()]
                revoked = [r["id"] for r in conn.execute("SELECT id FROM plugins WHERE is_revoked=1").fetchall()]
            catalog_payload = {
                "catalog_version": 2,
                "issued_at": now_ms(),
                "revoked_ids": revoked,
                "plugins": [
                    {
                        "id": r["id"],
                        "name": r["name"],
                        "version": r["version"],
                        "description": r["description"],
                        "author": r["author"],
                        "category": r["category"],
                        "plugin_type": r["plugin_type"],
                        "sha256": r["sha256"],
                        "download_url": r["download_url"],
                        "signer_cert_sha256": r["signer_cert_sha256"],
                        "manifest_json": r["manifest_json"],
                        "trust_level": r.get("trust_level", "OFFICIAL" if r.get("is_trusted") else "UNVERIFIED"),
                        "license_type": r.get("license_type", "MIT"),
                        "source_url": r.get("source_url", ""),
                        "permissions": json.loads(r.get("permissions_json") or "[]"),
                        "entrypoint": r.get("entrypoint", ""),
                        "signature_ed25519_b64": r.get("signature_ed25519_b64", ""),
                        "author_public_key_hex": r.get("author_public_key_hex", ""),
                        "install_count": int(r.get("install_count") or 0),
                        "rating_avg": round(float(r.get("rating_sum") or 0) / int(r["rating_count"]), 2) if int(r.get("rating_count") or 0) > 0 else 0.0,
                        "rating_count": int(r.get("rating_count") or 0),
                    }
                    for r in rows
                ],
            }
            signed = self.keyring.sign_license_envelope(catalog_payload)
            return self._json_resp(200, {"ok": True, "payload_b64": signed["payload_b64"], "signature_b64": signed["signature_ed25519_b64"], "public_key_hex": signed["public_key_hex"], "catalog": catalog_payload})

        if path == "/api/campaigns" and method == "GET":
            with self.db.connect() as conn:
                rows = [dict(r) for r in conn.execute("SELECT * FROM campaigns WHERE is_active=1").fetchall()]
            return self._json_resp(200, {"ok": True, "campaigns": rows})

        if path == "/api/catalog/ultra200" and method == "GET":
            cat = (query.get("category", [""])[0] or "").strip().upper() or None
            q_str = (query.get("q", [""])[0] or "").strip()
            items = filter_ultra_200_catalog(cat, q_str)
            return self._json_resp(
                200,
                {
                    "ok": True,
                    "total": len(items),
                    "categories": ULTRA_CATEGORIES,
                    "items": items,
                },
            )

        # ---- Auth & Security Endpoints ----
        if path == "/api/auth/register" and method == "POST":
            if not self.limiter.allow(f"reg:{client_ip}", max_requests=10, window_seconds=60):
                raise HttpError(429, "Too many registration attempts", "RATE_LIMITED")
            data = self._parse_json(body)
            # Reject any attempt to specify privileged role or plan during open signup
            if data.get("role") not in (None, "", "user") or data.get("plan_code") not in (None, "", "FREE"):
                self.db.audit(data.get("username", "anon"), "security.escalation_blocked", "/api/auth/register", json.dumps(data)[:180], "ALERT")
                raise HttpError(403, "Privilege or plan escalation during registration is strictly prohibited", "PRIVILEGE_ESCALATION_BLOCKED")
            username = str(data.get("username", "")).strip()
            password = str(data.get("password", ""))
            device_id = str(data.get("device_id", "WEB-PORTAL")).strip()[:64] or "WEB-PORTAL"
            if not USERNAME_RE.match(username) or username.lower() in RESERVED_USERNAMES:
                raise HttpError(400, "Username must be 3-32 chars (A-Z, 0-9, _, .)", "INVALID_USERNAME")
            prob = password_problem(password, username)
            if prob:
                raise HttpError(400, prob, "WEAK_PASSWORD")
            ts = now_ms()
            with self.db.connect() as conn:
                if conn.execute("SELECT 1 FROM users WHERE username=?", (username,)).fetchone() is not None:
                    raise HttpError(409, "Username already registered", "USERNAME_TAKEN")
                codes = generate_recovery_codes(4)
                cur = conn.execute(
                    """INSERT INTO users(username, pw_hash, role, permissions_json, recovery_hashes_json, created_at)
                       VALUES (?, ?, 'user', '[]', ?, ?)""",
                    (username, hash_password(password), json.dumps([sha256_hex(c) for c in codes]), ts),
                )
                uid = cur.lastrowid
                user_row = conn.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
            self._grant_license(int(uid), "FREE", device_id, "self_register")
            if self.db.is_emergency_locked():
                raise HttpError(503, "System is temporarily in Emergency Maintenance Lock", "MAINTENANCE_LOCKED")
            bundle = self._issue_session_tokens(user_row, device_id)
            bundle["recovery_codes"] = codes
            return self._json_resp(
                201,
                {"ok": True, **bundle},
                extra_headers=self._auth_cookie_headers(bundle["access_token"], bundle["refresh_token"], headers),
            )

        if path in ("/api/auth/login", "/api/login") and method == "POST":
            if not self.limiter.allow(f"login:{client_ip}", max_requests=20, window_seconds=60):
                raise HttpError(429, "Too many login attempts", "RATE_LIMITED")
            data = self._parse_json(body)
            username = str(data.get("username", "")).strip()
            password = str(data.get("password", ""))
            device_id = str(data.get("device_id", "WEB-PORTAL")).strip()[:64] or "WEB-PORTAL"
            ts = now_ms()
            with self.db.connect() as conn:
                user = conn.execute("SELECT * FROM users WHERE username=?", (username,)).fetchone()
                if user is None:
                    raise HttpError(401, "Invalid username or password", "INVALID_CREDENTIALS")
                if user["is_locked"]:
                    raise HttpError(403, "Account is locked", "ACCOUNT_LOCKED")
                if int(user["lockout_until"]) > ts:
                    raise HttpError(429, "Temporary lockout active due to failed attempts", "TEMP_LOCKOUT")
                if not verify_password(password, user["pw_hash"]):
                    attempts = int(user["failed_attempts"]) + 1
                    lock_until = ts + 60_000 if attempts >= 5 else 0
                    conn.execute("UPDATE users SET failed_attempts=?, lockout_until=? WHERE id=?", (attempts, lock_until, user["id"]))
                    self.db.audit(username, "auth.login_failed", username, f"attempt={attempts}", "ALERT" if attempts >= 5 else "WARN")
                    raise HttpError(401, f"Invalid credentials ({attempts}/5)", "INVALID_CREDENTIALS")
                if user["role"] in ("admin", "super_admin") and int(user["totp_enabled"] if "totp_enabled" in user.keys() else 0) == 1:
                    totp = str(data.get("totp_code", "") or data.get("otp", "")).strip()
                    if not totp:
                        raise HttpError(401, "2FA TOTP code required for admin login", "TOTP_REQUIRED")
                    if not verify_totp(user["totp_secret"], totp):
                        attempts = int(user["failed_attempts"]) + 1
                        lock_until = ts + 60_000 if attempts >= 5 else 0
                        conn.execute("UPDATE users SET failed_attempts=?, lockout_until=? WHERE id=?", (attempts, lock_until, user["id"]))
                        self.db.audit(username, "auth.totp_failed", username, f"attempt={attempts}", "ALERT")
                        raise HttpError(401, "Invalid 2FA TOTP code", "INVALID_TOTP")
                if user["pw_hash"].startswith("pbkdf2_sha256$"):
                    conn.execute(
                        "UPDATE users SET pw_hash=?, failed_attempts=0, lockout_until=0 WHERE id=?",
                        (hash_password(password), user["id"]),
                    )
                    self.db.audit(username, "auth.password_rehash", username, "Migrated pbkdf2_sha256 to modern KDF", "INFO")
                else:
                    conn.execute("UPDATE users SET failed_attempts=0, lockout_until=0 WHERE id=?", (user["id"],))
            if self.db.is_emergency_locked() and user["role"] != "super_admin":
                raise HttpError(503, "System is in Emergency Lock (Super Admin only)", "MAINTENANCE_LOCKED")
            self.db.audit(username, "auth.login", username, f"device={device_id}", "INFO")
            bundle = self._issue_session_tokens(user, device_id)
            return self._json_resp(
                200,
                {"ok": True, **bundle},
                extra_headers=self._auth_cookie_headers(bundle["access_token"], bundle["refresh_token"], headers),
            )

        if path == "/api/auth/refresh" and method == "POST":
            data = self._parse_json(body)
            cookies = self._parse_cookies(headers)
            rt = str(data.get("refresh_token", "")).strip() or cookies.get("vuz_refresh", "").strip()
            device_id = str(data.get("device_id", "")).strip()
            if not rt:
                raise HttpError(400, "refresh_token required", "BAD_REQUEST")
            r_hash = sha256_hex(rt)
            ts = now_ms()
            with self.db.connect() as conn:
                row = conn.execute("SELECT * FROM refresh_tokens WHERE token_hash=?", (r_hash,)).fetchone()
                if row is None:
                    raise HttpError(401, "Unknown refresh token", "INVALID_REFRESH")
                if row["is_revoked"] or row["replaced_by"] is not None:
                    # Reuse detection: revoke entire token family
                    conn.execute("UPDATE refresh_tokens SET is_revoked=1 WHERE family_id=?", (row["family_id"],))
                    self.db.audit(f"user:{row['user_id']}", "security.refresh_reuse", row["family_id"], "Revoked entire refresh family", "ALERT")
                    raise HttpError(401, "Refresh token reuse detected; session family revoked", "TOKEN_REUSE_REVOKED")
                if int(row["expires_at"]) < ts:
                    raise HttpError(401, "Refresh token expired", "REFRESH_EXPIRED")
                if device_id and row["device_id"] != device_id:
                    raise HttpError(403, "Device fingerprint mismatch for refresh token", "DEVICE_MISMATCH")
                user = conn.execute("SELECT * FROM users WHERE id=?", (row["user_id"],)).fetchone()
                if user is None or user["is_locked"]:
                    raise HttpError(403, "Account locked or removed", "ACCOUNT_LOCKED")
                if self.db.is_emergency_locked() and user["role"] != "super_admin":
                    raise HttpError(503, "System is in Emergency Lock", "MAINTENANCE_LOCKED")
                new_rt = f"vuzrt_{secrets.token_urlsafe(32)}"
                new_hash = sha256_hex(new_rt)
                conn.execute("UPDATE refresh_tokens SET is_revoked=1, replaced_by=? WHERE id=?", (new_hash, row["id"]))
                conn.execute(
                    """INSERT INTO refresh_tokens(
                        user_id, family_id, token_hash, device_id, device_secret, expires_at, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?)""",
                    (user["id"], row["family_id"], new_hash, row["device_id"], row["device_secret"], ts + 30 * 86400_000, ts),
                )
            access_token = self.keyring.issue_jwt(
                {
                    "sub": str(user["id"]),
                    "username": user["username"],
                    "role": user["role"],
                    "perms": json.loads(user["permissions_json"] or "[]"),
                    "device_id": row["device_id"],
                },
                ttl_seconds=900,
            )
            return self._json_resp(
                200,
                {"ok": True, "access_token": access_token, "refresh_token": new_rt, "expires_in": 900},
                extra_headers=self._auth_cookie_headers(access_token, new_rt, headers),
            )

        if path == "/api/auth/logout" and method == "POST":
            actor = self._require_auth(headers)
            data = self._parse_json(body)
            rt = str(data.get("refresh_token", "")).strip() or self._parse_cookies(headers).get("vuz_refresh", "").strip()
            with self.db.connect() as conn:
                if rt:
                    conn.execute("UPDATE refresh_tokens SET is_revoked=1 WHERE token_hash=? AND user_id=?", (sha256_hex(rt), actor["user_id"]))
                else:
                    conn.execute("UPDATE refresh_tokens SET is_revoked=1 WHERE user_id=? AND device_id=?", (actor["user_id"], actor["device_id"]))
            return self._json_resp(
                200,
                {"ok": True},
                extra_headers=self._auth_cookie_headers("", "", headers, clear=True),
            )

        # ---- Bank Webhook (HMAC signed) ----
        if path == "/api/payments/webhook" and method == "POST":
            data = self._parse_json(body)
            sig = headers.get("x-bank-signature", "")
            expected = hmac.new(self.keyring.webhook_secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
            if not sig or not hmac.compare_digest(sig.lower(), expected):
                raise HttpError(401, "Invalid bank webhook signature", "INVALID_WEBHOOK_SIG")
            ref = str(data.get("transfer_ref", "")).strip()
            amount = int(data.get("amount_vnd", 0))
            with self.db.connect() as conn:
                req = conn.execute("SELECT * FROM payment_requests WHERE transfer_ref=?", (ref,)).fetchone()
                if req is None:
                    raise HttpError(404, "Payment reference not found", "NOT_FOUND")
                if req["status"] != "PENDING":
                    return self._json_resp(200, {"ok": True, "already_resolved": True})
                if amount < int(req["amount_vnd"]):
                    raise HttpError(400, "Underpaid transfer amount", "AMOUNT_MISMATCH")
                conn.execute(
                    "UPDATE payment_requests SET status='APPROVED', resolved_by='bank_webhook', resolved_at=? WHERE id=?",
                    (now_ms(), req["id"]),
                )
                uid = int(req["user_id"])
                plan_code = req["plan_code"]
            self._grant_license(uid, plan_code, "", "bank_webhook")
            return self._json_resp(200, {"ok": True, "approved_ref": ref})

        # ---- CI Token OTA Manifest Sync (optional pre-auth when X-Vuz-Ci-Token header is provided) ----
        if path == "/api/admin/ota/import-manifest" and method == "POST":
            ci_token = headers.get("x-vuz-ci-token", "").strip()
            if ci_token:
                expected_ci = os.environ.get("VUZ_CI_OTA_TOKEN", "").strip()
                if not expected_ci or not hmac.compare_digest(ci_token, expected_ci):
                    self.db.audit("ci_webhook", "ota.ci_auth_failed", path, "Invalid or unconfigured X-Vuz-Ci-Token", "ALERT")
                    raise HttpError(401, "Invalid CI OTA token", "INVALID_CI_TOKEN")
                data = self._parse_json(body)
                return self._json_resp(200, self._import_ota_manifest(data, "github-actions-ci"))

        # ---- Authenticated User Routes ----
        actor = self._require_auth(headers)
        if self.db.is_emergency_locked() and actor["role"] != "super_admin" and method in ("POST", "PUT", "PATCH", "DELETE"):
            raise HttpError(503, "System is in Emergency Lock (Super Admin only)", "MAINTENANCE_LOCKED")
        self._verify_anti_replay_if_signed(actor, headers, method, path, body, require_signature=False)

        if path == "/api/me" and method == "GET":
            dev_id = actor["device_id"] or "WEB-PORTAL"
            with self.db.connect() as conn:
                u_row = conn.execute("SELECT totp_enabled FROM users WHERE id=?", (actor["user_id"],)).fetchone()
                pays = [dict(r) for r in conn.execute("SELECT * FROM payment_requests WHERE user_id=? ORDER BY id DESC LIMIT 15", (actor["user_id"],)).fetchall()]
                sessions = [
                    {"device_id": r["device_id"], "created_at": r["created_at"], "expires_at": r["expires_at"]}
                    for r in conn.execute("SELECT device_id, created_at, expires_at FROM refresh_tokens WHERE user_id=? AND is_revoked=0", (actor["user_id"],)).fetchall()
                ]
            return self._json_resp(
                200,
                {
                    "ok": True,
                    "user": {
                        "id": actor["user_id"],
                        "username": actor["username"],
                        "role": actor["role"],
                        "permissions": sorted(actor["permissions"]),
                        "totp_enabled": bool(u_row["totp_enabled"]) if u_row and "totp_enabled" in u_row.keys() else False,
                    },
                    "license_envelope": self._build_signed_license_envelope(actor["user_id"], dev_id),
                    "payments": pays,
                    "active_devices": sessions,
                },
            )

        if path == "/api/license/verify" and method == "POST":
            data = self._parse_json(body)
            dev_id = str(data.get("device_id") or actor["device_id"] or "WEB-PORTAL").strip()
            client_clock = int(data.get("client_clock_ms") or now_ms())
            ts = now_ms()
            with self.db.connect() as conn:
                lic = conn.execute(
                    "SELECT * FROM user_licenses WHERE user_id=? AND is_revoked=0 ORDER BY id DESC LIMIT 1",
                    (actor["user_id"],),
                ).fetchone()
                if lic is not None:
                    # Anti-rollback check: flag if client clock jumped backward by > 24h vs last verified
                    if int(lic["last_seen_client_clock"]) > client_clock + 86400_000:
                        conn.execute("UPDATE user_licenses SET anomaly_flag=1 WHERE id=?", (lic["id"],))
                        self.db.audit(actor["username"], "license.clock_rollback", dev_id, f"prev={lic['last_seen_client_clock']},now={client_clock}", "ALERT")
                        raise HttpError(409, "Device clock rollback detected; please sync system time", "CLOCK_ROLLBACK")
                    plan = conn.execute("SELECT offline_grace_hours FROM license_plans WHERE code=?", (lic["plan_code"],)).fetchone()
                    grace_h = int(plan["offline_grace_hours"]) if plan else 168
                    conn.execute(
                        "UPDATE user_licenses SET last_verified_at=?, offline_grace_until=?, last_seen_client_clock=? WHERE id=?",
                        (ts, ts + grace_h * 3600_000, max(client_clock, int(lic["last_seen_client_clock"])), lic["id"]),
                    )
            return self._json_resp(200, {"ok": True, "license_envelope": self._build_signed_license_envelope(actor["user_id"], dev_id)})

        if path == "/api/license/transfer" and method == "POST":
            data = self._parse_json(body)
            target_dev = str(data.get("device_id") or actor["device_id"]).strip()
            if not target_dev:
                raise HttpError(400, "device_id required", "BAD_REQUEST")
            target_hash = sha256_hex(target_dev)
            with self.db.connect() as conn:
                lic = conn.execute("SELECT * FROM user_licenses WHERE user_id=? AND is_revoked=0 ORDER BY id DESC LIMIT 1", (actor["user_id"],)).fetchone()
                if lic is None:
                    raise HttpError(404, "No active license to transfer", "NOT_FOUND")
                try:
                    bound_hashes = json.loads(lic["bound_device_hashes_json"] or "[]")
                except Exception:
                    bound_hashes = []
                if not bound_hashes and lic["device_id"] and lic["device_id"] != "UNBOUND":
                    bound_hashes = [sha256_hex(lic["device_id"])]
                if lic["device_id"] == target_dev or target_hash in bound_hashes:
                    return self._json_resp(200, {"ok": True, "license_envelope": self._build_signed_license_envelope(actor["user_id"], target_dev)})
                if len(bound_hashes) >= 2:
                    raise HttpError(403, "Device limit exceeded (max 2 devices per license)", "TRANSFER_LIMIT")
                bound_hashes.append(target_hash)
                ts = now_ms()
                conn.execute(
                    "UPDATE user_licenses SET device_id=?, bound_device_hashes_json=?, transfer_count=?, last_verified_at=? WHERE id=?",
                    (target_dev, json.dumps(bound_hashes), len(bound_hashes), ts, lic["id"]),
                )
            self.db.audit(actor["username"], "license.transfer", target_dev, f"Device bound ({len(bound_hashes)}/2)", "INFO")
            return self._json_resp(200, {"ok": True, "license_envelope": self._build_signed_license_envelope(actor["user_id"], target_dev)})

        if path == "/api/license/redeem" and method == "POST":
            if not self.limiter.allow(f"redeem:{actor['user_id']}", max_requests=10, window_seconds=60):
                raise HttpError(429, "Too many redeem attempts", "RATE_LIMITED")
            data = self._parse_json(body)
            raw_code = str(data.get("code", "")).strip().upper()
            dev_id = str(data.get("device_id") or actor["device_id"] or "WEB-PORTAL").strip()
            c_hash = sha256_hex(raw_code)
            with self.db.connect() as conn:
                code = conn.execute("SELECT * FROM activation_codes WHERE code_hash=?", (c_hash,)).fetchone()
                if code is None:
                    raise HttpError(404, "Activation code not found", "CODE_NOT_FOUND")
                if code["is_revoked"] or code["used_by"] is not None:
                    raise HttpError(409, "Activation code already redeemed or revoked", "CODE_USED")
                conn.execute("UPDATE activation_codes SET used_by=?, used_at=? WHERE code_hash=?", (actor["username"], now_ms(), c_hash))
                plan_code = code["plan_code"]
                days = int(code["duration_days"])
            self._grant_license(actor["user_id"], plan_code, dev_id, f"code:{raw_code[:8]}", override_days=days)
            return self._json_resp(200, {"ok": True, "plan_code": plan_code, "license_envelope": self._build_signed_license_envelope(actor["user_id"], dev_id)})

        if path in ("/api/payments/bank-transfer", "/api/payments/request") and method == "POST":
            data = self._parse_json(body)
            plan_code = str(data.get("plan_code", "")).strip().upper()
            pay_method = str(data.get("method", "BANK_TRANSFER")).strip().upper()
            if pay_method not in ("BANK_TRANSFER", "MOMO"):
                pay_method = "BANK_TRANSFER"
            with self.db.connect() as conn:
                plan = conn.execute("SELECT * FROM license_plans WHERE code=?", (plan_code,)).fetchone()
                if plan is None or int(plan["price_vnd"]) <= 0:
                    raise HttpError(400, "Invalid paid plan code", "INVALID_PLAN")
                prefix = "MOMO" if pay_method == "MOMO" else "VUZ"
                ref = f"{prefix}-{actor['username'][:6].upper()}-{secrets.token_hex(3).upper()}"
                note = "Momo wallet payment — pending Web Admin verification" if pay_method == "MOMO" else "Awaiting statement reconciliation"
                cur = conn.execute(
                    """INSERT INTO payment_requests(user_id, username, plan_code, amount_vnd, method, transfer_ref, status, note, created_at)
                       VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)""",
                    (actor["user_id"], actor["username"], plan_code, int(plan["price_vnd"]), pay_method, ref, note, now_ms()),
                )
                pay_id = int(cur.lastrowid)
            vietqr_url = f"https://img.vietqr.io/image/VCB-1029384756-compact2.png?amount={plan['price_vnd']}&addInfo={urllib.parse.quote(ref)}"
            return self._json_resp(201, {"ok": True, "id": pay_id, "status": "PENDING", "method": pay_method, "transfer_ref": ref, "amount_vnd": int(plan["price_vnd"]), "vietqr_url": vietqr_url})

        if path == "/api/campaigns/claim" and method == "POST":
            data = self._parse_json(body)
            cid = int(data.get("campaign_id", 1))
            proof = str(data.get("proof_code", "")).strip()[:24]
            with self.db.connect() as conn:
                camp = conn.execute("SELECT * FROM campaigns WHERE id=? AND is_active=1", (cid,)).fetchone()
                if camp is None:
                    raise HttpError(404, "Active campaign not found", "NOT_FOUND")
                since = now_ms() - int(camp["cooldown_hours"]) * 3600_000
                recent = conn.execute(
                    "SELECT 1 FROM payment_requests WHERE user_id=? AND campaign_id=? AND created_at>=?",
                    (actor["user_id"], cid, since),
                ).fetchone()
                if recent is not None:
                    raise HttpError(429, f"Cooldown active ({camp['cooldown_hours']}h)", "COOLDOWN_ACTIVE")
                ref = f"LNK-{cid}-{proof or secrets.token_hex(3).upper()}"
                conn.execute(
                    """INSERT INTO payment_requests(user_id, username, plan_code, amount_vnd, method, transfer_ref, campaign_id, status, note, created_at)
                       VALUES (?, ?, ?, 0, 'LINK_CAMPAIGN', ?, ?, 'PENDING', 'Link bypass verification queue', ?)""",
                    (actor["user_id"], actor["username"], camp["reward_plan_code"], ref, cid, now_ms()),
                )
            return self._json_resp(201, {"ok": True, "transfer_ref": ref, "status": "PENDING"})

        if path == "/api/plugins/register" and method == "POST":
            data = self._parse_json(body)
            pid = str(data.get("id", "")).strip().lower()
            name = str(data.get("name", "")).strip()
            manifest = data.get("manifest_json")
            if not pid or not name or not isinstance(manifest, str):
                raise HttpError(400, "id, name, and manifest_json string required", "BAD_REQUEST")
            if not re.match(r"^[a-z0-9._-]{3,64}$", pid):
                raise HttpError(400, "Invalid plugin id (3-64 chars: a-z, 0-9, ., _, -)", "INVALID_PLUGIN_ID")
            with self.db.connect() as conn:
                u_ban = conn.execute("SELECT is_plugin_banned FROM users WHERE id=?", (actor["user_id"],)).fetchone()
                if u_ban and int(u_ban["is_plugin_banned"]) == 1:
                    raise HttpError(403, "Author is banned from submitting plugins", "AUTHOR_BANNED")
                existing = conn.execute("SELECT author FROM plugins WHERE id=?", (pid,)).fetchone()
                if existing is not None and existing["author"] != actor["username"] and actor["role"] not in ("admin", "super_admin"):
                    raise HttpError(409, "Plugin ID already claimed by another author", "PLUGIN_ID_CONFLICT")
            try:
                parsed_manifest = json.loads(manifest)
                if parsed_manifest.get("action") not in ("http_get_status", "text_hash_sha256", "termux_script", "vuzpkg_bundle"):
                    raise ValueError("Unsupported declarative action")
            except Exception as exc:
                raise HttpError(400, f"Invalid plugin manifest: {exc}", "INVALID_MANIFEST")
            digest = sha256_hex(manifest)
            perms = data.get("permissions", parsed_manifest.get("permissions", []))
            if not isinstance(perms, list):
                perms = []
            perms_clean = [str(p).strip()[:48] for p in perms if str(p).strip()][:12]
            license_type = str(data.get("license_type", parsed_manifest.get("license", "MIT"))).strip()[:40] or "MIT"
            source_url = str(data.get("source_url", parsed_manifest.get("source_url", ""))).strip()[:240]
            entrypoint = str(data.get("entrypoint", parsed_manifest.get("entrypoint", ""))).strip()[:120]
            sig_b64 = str(data.get("signature_ed25519_b64", "")).strip()[:256]
            pub_hex = str(data.get("author_public_key_hex", "")).strip()[:128]
            trust_level = "VERIFIED_AUTHOR" if (sig_b64 and len(pub_hex) == 64) else "UNVERIFIED"
            with self.db.connect() as conn:
                conn.execute(
                    """INSERT OR REPLACE INTO plugins(
                        id, name, version, description, author, category, sha256, manifest_json,
                        plugin_type, download_url, is_revoked, is_trusted, is_enabled, status, trust_level,
                        license_type, source_url, permissions_json, entrypoint, signature_ed25519_b64, author_public_key_hex, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0, 'PENDING', ?, ?, ?, ?, ?, ?, ?, ?)""",
                    (
                        pid,
                        name[:80],
                        str(data.get("version", "1.0.0"))[:32],
                        str(data.get("description", ""))[:400],
                        actor["username"],
                        str(data.get("category", "custom"))[:32],
                        digest,
                        manifest,
                        str(data.get("plugin_type", "DECLARATIVE")).upper()[:24],
                        str(data.get("download_url", ""))[:300],
                        trust_level,
                        license_type,
                        source_url,
                        json.dumps(perms_clean),
                        entrypoint,
                        sig_b64,
                        pub_hex,
                        now_ms(),
                    ),
                )
            self.db.audit(actor["username"], "plugin.submit", pid, f"sha256={digest[:16]},trust={trust_level}", "INFO")
            return self._json_resp(201, {"ok": True, "id": pid, "sha256": digest, "is_trusted": False, "status": "PENDING", "trust_level": trust_level})

        if path.startswith("/api/plugins/") and method == "POST":
            parts = path.strip("/").split("/")
            if len(parts) == 4:
                pid = parts[2]
                sub_action = parts[3]
                if sub_action == "report":
                    data = self._parse_json(body)
                    reason = str(data.get("reason", "")).strip()[:80]
                    details = str(data.get("details", "")).strip()[:400]
                    if not reason:
                        raise HttpError(400, "Report reason required", "BAD_REQUEST")
                    with self.db.connect() as conn:
                        if conn.execute("SELECT 1 FROM plugins WHERE id=?", (pid,)).fetchone() is None:
                            raise HttpError(404, "Plugin not found", "NOT_FOUND")
                        cur = conn.execute(
                            "INSERT INTO plugin_reports(plugin_id, reporter_username, reason, details, status, created_at) VALUES (?, ?, ?, ?, 'OPEN', ?)",
                            (pid, actor["username"], reason, details, now_ms()),
                        )
                        rid = int(cur.lastrowid)
                    self.db.audit(actor["username"], "plugin.report", pid, f"reason={reason}", "WARN")
                    return self._json_resp(201, {"ok": True, "report_id": rid, "status": "OPEN"})
                if sub_action == "rate":
                    data = self._parse_json(body)
                    rating = int(data.get("rating", 0))
                    if rating < 1 or rating > 5:
                        raise HttpError(400, "Rating must be between 1 and 5", "INVALID_RATING")
                    comment = str(data.get("comment", "")).strip()[:300]
                    with self.db.connect() as conn:
                        if conn.execute("SELECT 1 FROM plugins WHERE id=?", (pid,)).fetchone() is None:
                            raise HttpError(404, "Plugin not found", "NOT_FOUND")
                        conn.execute(
                            "INSERT OR REPLACE INTO plugin_reviews(plugin_id, username, rating, comment, created_at) VALUES (?, ?, ?, ?, ?)",
                            (pid, actor["username"], rating, comment, now_ms()),
                        )
                        agg = conn.execute("SELECT COALESCE(SUM(rating),0) AS s, COUNT(*) AS c FROM plugin_reviews WHERE plugin_id=?", (pid,)).fetchone()
                        conn.execute("UPDATE plugins SET rating_sum=?, rating_count=? WHERE id=?", (int(agg["s"]), int(agg["c"]), pid))
                    return self._json_resp(200, {"ok": True, "rating_avg": round(float(agg["s"]) / max(1, int(agg["c"])), 2), "rating_count": int(agg["c"])})
                if sub_action == "install-hit":
                    with self.db.connect() as conn:
                        res = conn.execute("UPDATE plugins SET install_count = install_count + 1 WHERE id=?", (pid,))
                        if res.rowcount == 0:
                            raise HttpError(404, "Plugin not found", "NOT_FOUND")
                    return self._json_resp(200, {"ok": True})

        if path == "/api/telemetry/heartbeat" and method == "POST":
            data = self._parse_json(body)
            with self.db.connect() as conn:
                conn.execute(
                    "INSERT INTO telemetry_events(platform, device_id, cpu_pct, ram_pct, battery_temp, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    (
                        str(data.get("platform", "android"))[:16],
                        str(data.get("device_id") or actor["device_id"])[:64],
                        float(data.get("cpu_pct", 0.0)),
                        float(data.get("ram_pct", 0.0)),
                        float(data.get("battery_temp", 0.0)),
                        now_ms(),
                    ),
                )
            return self._json_resp(200, {"ok": True})

        if path == "/api/system/host-metrics" and method == "GET":
            if client_ip not in ("127.0.0.1", "::1", "localhost") and actor["role"] not in ("admin", "super_admin"):
                raise HttpError(403, "Host metrics require localhost or Admin role", "FORBIDDEN")
            return self._json_resp(200, collect_host_metrics(self.data_dir))

        if path == "/api/tools/web-inspect" and method == "POST":
            if not self.limiter.allow(f"web_inspect:{actor['user_id']}", max_requests=20, window_seconds=60):
                raise HttpError(429, "Too many web inspections", "RATE_LIMITED")
            data = self._parse_json(body)
            target_url = str(data.get("url", "")).strip()[:500]
            res = inspect_web_target(target_url, allow_loopback_for_test=self.allow_loopback_probes_for_test)
            if not res.get("ok"):
                raise HttpError(400, str(res.get("error", "Inspection failed")), str(res.get("code", "INSPECT_ERROR")))
            self.db.audit(actor["username"], "tools.web_inspect", target_url[:140], f"grade={res['grade']},score={res['score']}", "INFO")
            return self._json_resp(200, res)

        if path == "/api/tools/dns-lookup" and method == "POST":
            if not self.limiter.allow(f"dns_lookup:{actor['user_id']}", max_requests=30, window_seconds=60):
                raise HttpError(429, "Too many DNS lookup requests", "RATE_LIMITED")
            data = self._parse_json(body)
            host_q = str(data.get("host", "")).strip()[:255]
            include_sec = bool(data.get("include_security", False))
            res = dns_lookup_public(host_q, include_security=include_sec)
            if not res.get("ok"):
                raise HttpError(400, str(res.get("error", "DNS lookup failed")), str(res.get("code", "DNS_ERROR")))
            self.db.audit(actor["username"], "tools.dns_lookup", host_q[:140], f"ipv4={len(res.get('ipv4', []))}", "INFO")
            return self._json_resp(200, res)

        if path == "/api/links/export" and method == "GET":
            fmt = (query.get("format", ["json"])[0] or "json").strip().lower()
            with self.db.connect() as conn:
                rows = [
                    dict(r)
                    for r in conn.execute(
                        "SELECT id, slug, target_url, campaign, source_tag, last_status, last_http_code, redirect_target, last_checked_at, created_at FROM managed_links WHERE owner_user_id=? ORDER BY id DESC LIMIT 500",
                        (actor["user_id"],),
                    ).fetchall()
                ]
            if fmt == "csv":
                buf = io.StringIO()
                writer = csv.writer(buf)
                writer.writerow(["id", "slug", "target_url", "campaign", "source_tag", "last_status", "last_http_code", "redirect_target", "created_at"])
                for r in rows:
                    writer.writerow([
                        r["id"],
                        self._csv_safe(r["slug"]),
                        self._csv_safe(r["target_url"]),
                        self._csv_safe(r["campaign"]),
                        self._csv_safe(r["source_tag"]),
                        self._csv_safe(r["last_status"]),
                        r["last_http_code"],
                        self._csv_safe(r["redirect_target"]),
                        r["created_at"],
                    ])
                return 200, {
                    "Content-Type": "text/csv; charset=utf-8",
                    "Content-Disposition": 'attachment; filename="vuz_managed_links.csv"',
                    "X-Content-Type-Options": "nosniff",
                    "Cache-Control": "no-store",
                }, buf.getvalue().encode("utf-8")
            return self._json_resp(200, {"ok": True, "exported_at": now_ms(), "links": rows})

        # ---- VZ TOOL ULTRA: Lawful Link & Key Workflow Manager ----
        if path == "/api/links":
            if method == "GET":
                with self.db.connect() as conn:
                    rows = [
                        dict(r)
                        for r in conn.execute(
                            "SELECT * FROM managed_links WHERE owner_user_id=? ORDER BY id DESC LIMIT 100",
                            (actor["user_id"],),
                        ).fetchall()
                    ]
                return self._json_resp(200, {"ok": True, "links": rows})
            if method == "POST":
                data = self._parse_json(body)
                slug = re.sub(r"[^a-zA-Z0-9_-]", "", str(data.get("slug", "")).strip())[:48]
                target_url = str(data.get("target_url", "")).strip()[:500]
                campaign = str(data.get("campaign", "")).strip()[:80]
                source_tag = str(data.get("source_tag", "direct")).strip()[:40] or "direct"
                if not slug or len(slug) < 2:
                    raise HttpError(400, "slug must be 2-48 alphanumeric/_/- chars", "BAD_SLUG")
                ok_url, url_err = validate_public_http_url(
                    target_url, allow_loopback_for_test=self.allow_loopback_probes_for_test
                )
                if not ok_url:
                    raise HttpError(400, url_err, "INVALID_URL")
                ts = now_ms()
                with self.db.connect() as conn:
                    if conn.execute(
                        "SELECT 1 FROM managed_links WHERE owner_user_id=? AND slug=?",
                        (actor["user_id"], slug),
                    ).fetchone() is not None:
                        raise HttpError(409, f"Slug '{slug}' already exists", "SLUG_EXISTS")
                    cur = conn.execute(
                        """INSERT INTO managed_links(
                            owner_user_id, slug, target_url, campaign, source_tag, last_status, created_at
                        ) VALUES (?, ?, ?, ?, ?, 'UNCHECKED', ?)""",
                        (actor["user_id"], slug, target_url, campaign, source_tag, ts),
                    )
                    lid = int(cur.lastrowid)
                    row = dict(conn.execute("SELECT * FROM managed_links WHERE id=?", (lid,)).fetchone())
                self.db.audit(actor["username"], "link.create", slug, f"campaign={campaign}", "INFO")
                return self._json_resp(201, {"ok": True, "link": row})

        if path.startswith("/api/links/"):
            parts = [p for p in path.strip("/").split("/") if p]
            if len(parts) >= 3 and parts[2].isdigit():
                lid = int(parts[2])
                if len(parts) == 3 and method == "DELETE":
                    with self.db.connect() as conn:
                        res = conn.execute(
                            "DELETE FROM managed_links WHERE id=? AND owner_user_id=?",
                            (lid, actor["user_id"]),
                        )
                        if res.rowcount == 0:
                            raise HttpError(404, "Link not found", "NOT_FOUND")
                    self.db.audit(actor["username"], "link.delete", f"id:{lid}", "Deleted owned link", "INFO")
                    return self._json_resp(200, {"ok": True})
                if len(parts) == 4 and parts[3] == "check" and method == "POST":
                    if not self.limiter.allow(f"link_chk:{actor['user_id']}", max_requests=20, window_seconds=60):
                        raise HttpError(429, "Too many link checks", "RATE_LIMITED")
                    with self.db.connect() as conn:
                        row = conn.execute(
                            "SELECT * FROM managed_links WHERE id=? AND owner_user_id=?",
                            (lid, actor["user_id"]),
                        ).fetchone()
                        if row is None:
                            raise HttpError(404, "Link not found", "NOT_FOUND")
                        chk = check_public_link(
                            row["target_url"],
                            allow_loopback_for_test=self.allow_loopback_probes_for_test,
                        )
                        ts = now_ms()
                        conn.execute(
                            """UPDATE managed_links
                               SET last_status=?, last_http_code=?, redirect_target=?, last_checked_at=?
                               WHERE id=?""",
                            (chk["status"], int(chk["http_code"]), chk["redirect_target"], ts, lid),
                        )
                        updated = dict(conn.execute("SELECT * FROM managed_links WHERE id=?", (lid,)).fetchone())
                    self.db.audit(actor["username"], "link.check", row["slug"], f"status={chk['status']},code={chk['http_code']}", "INFO")
                    return self._json_resp(200, {"ok": True, "check": chk, "link": updated})

        if path == "/api/keys":
            if method == "GET":
                with self.db.connect() as conn:
                    rows = [
                        {
                            "id": r["id"],
                            "label": r["label"],
                            "key_preview": r["key_preview"],
                            "scope": r["scope"],
                            "usage_limit": int(r["usage_limit"]),
                            "usage_count": int(r["usage_count"]),
                            "expires_at": r["expires_at"],
                            "is_revoked": bool(r["is_revoked"]),
                            "created_at": r["created_at"],
                        }
                        for r in conn.execute(
                            "SELECT * FROM issued_api_keys WHERE owner_user_id=? ORDER BY id DESC LIMIT 100",
                            (actor["user_id"],),
                        ).fetchall()
                    ]
                return self._json_resp(200, {"ok": True, "keys": rows})
            if method == "POST":
                data = self._parse_json(body)
                label = str(data.get("label", "")).strip()[:64]
                if not label:
                    raise HttpError(400, "Key label required", "BAD_REQUEST")
                scope = str(data.get("scope", "read")).strip()[:40] or "read"
                if scope not in ("read", "read_write", "webhook", "analytics"):
                    scope = "read"
                days = min(365, max(0, int(data.get("expires_days", 30) or 0)))
                usage_limit = min(1_000_000, max(0, int(data.get("usage_limit", 0) or 0)))
                raw_key = f"vzk_{secrets.token_urlsafe(24)}"
                preview = f"{raw_key[:8]}...{raw_key[-4:]}"
                ts = now_ms()
                expires_at = None if days <= 0 else ts + days * 86_400_000
                with self.db.connect() as conn:
                    cur = conn.execute(
                        """INSERT INTO issued_api_keys(
                            owner_user_id, label, key_hash, key_preview, scope, usage_limit, expires_at, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                        (actor["user_id"], label, sha256_hex(raw_key), preview, scope, usage_limit, expires_at, ts),
                    )
                    kid = int(cur.lastrowid)
                self.db.audit(actor["username"], "apikey.issue", label, f"scope={scope},preview={preview}", "INFO")
                return self._json_resp(
                    201,
                    {
                        "ok": True,
                        "key_once": raw_key,
                        "key": {
                            "id": kid,
                            "label": label,
                            "key_preview": preview,
                            "scope": scope,
                            "usage_limit": usage_limit,
                            "usage_count": 0,
                            "expires_at": expires_at,
                            "is_revoked": False,
                            "created_at": ts,
                        },
                    },
                )

        if path.startswith("/api/keys/") and path.endswith("/revoke") and method == "POST":
            parts = [p for p in path.strip("/").split("/") if p]
            if len(parts) == 4 and parts[2].isdigit():
                kid = int(parts[2])
                with self.db.connect() as conn:
                    res = conn.execute(
                        "UPDATE issued_api_keys SET is_revoked=1 WHERE id=? AND owner_user_id=?",
                        (kid, actor["user_id"]),
                    )
                    if res.rowcount == 0:
                        raise HttpError(404, "API key not found", "NOT_FOUND")
                self.db.audit(actor["username"], "apikey.revoke", f"id:{kid}", "Revoked owner API key", "WARN")
                return self._json_resp(200, {"ok": True})

        # ---- VZ TOOL ULTRA: Social Watchtower (Public RSS/Atom Feeds Only) ----
        if path == "/api/watchtower/all" and method == "DELETE":
            with self.db.connect() as conn:
                conn.execute("DELETE FROM social_watch_sources WHERE owner_user_id=?", (actor["user_id"],))
            self.db.audit(actor["username"], "watchtower.purge_all", "all", "Deleted all synced Watchtower sources & cache", "INFO")
            return self._json_resp(200, {"ok": True})

        if path == "/api/watchtower/export" and method == "GET":
            fmt = (query.get("format", ["json"])[0] or "json").strip().lower()
            with self.db.connect() as conn:
                sources = []
                for r in conn.execute(
                    "SELECT * FROM social_watch_sources WHERE owner_user_id=? ORDER BY id DESC LIMIT 100",
                    (actor["user_id"],),
                ).fetchall():
                    d = dict(r)
                    d["keywords"] = json.loads(d.pop("keywords_json", "[]") or "[]")
                    d["items"] = json.loads(d.pop("items_json", "[]") or "[]")
                    d["tags"] = json.loads(d.pop("tags_json", "[]") or "[]")
                    d["is_paused"] = bool(d["is_paused"])
                    sources.append(d)
            if fmt == "md":
                lines = ["# VZ TOOL ULTRA — Social Watchtower Digest", ""]
                for s in sources:
                    lines.append(f"## [{s['platform']}] {s['handle_or_label']}")
                    lines.append(f"- Feed: {s['feed_url']}")
                    if s.get("tags"):
                        lines.append(f"- Tags: {', '.join(s['tags'])}")
                    if s.get("notes"):
                        lines.append(f"- Notes: {s['notes']}")
                    for it in s.get("items", []):
                        lines.append(f"  - [{it.get('title', 'Post')}]({it.get('url', '')}) ({it.get('published', '')})")
                    lines.append("")
                return 200, {
                    "Content-Type": "text/markdown; charset=utf-8",
                    "Content-Disposition": 'attachment; filename="vuz_watchtower_digest.md"',
                    "X-Content-Type-Options": "nosniff",
                    "Cache-Control": "no-store",
                }, "\n".join(lines).encode("utf-8")
            return self._json_resp(200, {"ok": True, "exported_at": now_ms(), "sources": sources})

        if path == "/api/watchtower/sources":
            if method == "GET":
                with self.db.connect() as conn:
                    rows = []
                    for r in conn.execute(
                        "SELECT * FROM social_watch_sources WHERE owner_user_id=? ORDER BY id DESC LIMIT 50",
                        (actor["user_id"],),
                    ).fetchall():
                        d = dict(r)
                        d["keywords"] = json.loads(d.pop("keywords_json", "[]") or "[]")
                        d["items"] = json.loads(d.pop("items_json", "[]") or "[]")
                        d["tags"] = json.loads(d.pop("tags_json", "[]") or "[]")
                        d["notes"] = d.get("notes", "")
                        d["is_paused"] = bool(d["is_paused"])
                        rows.append(d)
                return self._json_resp(200, {"ok": True, "sources": rows})
            if method == "POST":
                data = self._parse_json(body)
                platform_name = str(data.get("platform", "rss")).strip().lower()[:24] or "rss"
                if platform_name not in ("youtube", "reddit", "github", "telegram", "rss", "x", "discord"):
                    platform_name = "rss"
                handle = str(data.get("handle_or_label", "")).strip()[:80]
                feed_url = str(data.get("feed_url", "")).strip()[:500]
                raw_kws = data.get("keywords", [])
                if isinstance(raw_kws, str):
                    raw_kws = [x.strip() for x in raw_kws.split(",") if x.strip()]
                kws = [str(k).strip()[:40] for k in (raw_kws if isinstance(raw_kws, list) else []) if str(k).strip()][:10]
                if not handle:
                    raise HttpError(400, "handle_or_label required", "BAD_REQUEST")
                ok_url, url_err = validate_public_http_url(
                    feed_url, allow_loopback_for_test=self.allow_loopback_probes_for_test
                )
                if not ok_url:
                    raise HttpError(400, url_err, "INVALID_FEED_URL")
                ts = now_ms()
                with self.db.connect() as conn:
                    cur = conn.execute(
                        """INSERT INTO social_watch_sources(
                            owner_user_id, platform, handle_or_label, feed_url, keywords_json, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?)""",
                        (actor["user_id"], platform_name, handle, feed_url, json.dumps(kws), ts, ts),
                    )
                    sid = int(cur.lastrowid)
                self.db.audit(actor["username"], "watchtower.add", f"{platform_name}:{handle}", feed_url[:140], "INFO")
                return self._json_resp(201, {"ok": True, "id": sid})

        if path.startswith("/api/watchtower/sources/"):
            parts = [p for p in path.strip("/").split("/") if p]
            if len(parts) >= 4 and parts[3].isdigit():
                sid = int(parts[3])
                if len(parts) == 4 and method == "DELETE":
                    with self.db.connect() as conn:
                        res = conn.execute(
                            "DELETE FROM social_watch_sources WHERE id=? AND owner_user_id=?",
                            (sid, actor["user_id"]),
                        )
                        if res.rowcount == 0:
                            raise HttpError(404, "Watchtower source not found", "NOT_FOUND")
                    self.db.audit(actor["username"], "watchtower.delete", f"id:{sid}", "Disconnected watchtower source", "INFO")
                    return self._json_resp(200, {"ok": True})
                if len(parts) == 5 and parts[4] == "toggle" and method == "POST":
                    with self.db.connect() as conn:
                        row = conn.execute(
                            "SELECT is_paused FROM social_watch_sources WHERE id=? AND owner_user_id=?",
                            (sid, actor["user_id"]),
                        ).fetchone()
                        if row is None:
                            raise HttpError(404, "Watchtower source not found", "NOT_FOUND")
                        next_paused = 0 if int(row["is_paused"]) else 1
                        conn.execute(
                            "UPDATE social_watch_sources SET is_paused=?, updated_at=? WHERE id=?",
                            (next_paused, now_ms(), sid),
                        )
                    return self._json_resp(200, {"ok": True, "is_paused": bool(next_paused)})
                if len(parts) == 5 and parts[4] == "meta" and method == "POST":
                    data = self._parse_json(body)
                    notes = str(data.get("notes", "")).strip()[:400]
                    raw_tags = data.get("tags", [])
                    if isinstance(raw_tags, str):
                        raw_tags = [x.strip() for x in raw_tags.split(",") if x.strip()]
                    tags = [str(tg).strip()[:32] for tg in (raw_tags if isinstance(raw_tags, list) else []) if str(tg).strip()][:10]
                    with self.db.connect() as conn:
                        res = conn.execute(
                            "UPDATE social_watch_sources SET notes=?, tags_json=?, updated_at=? WHERE id=? AND owner_user_id=?",
                            (notes, json.dumps(tags), now_ms(), sid, actor["user_id"]),
                        )
                        if res.rowcount == 0:
                            raise HttpError(404, "Watchtower source not found", "NOT_FOUND")
                    return self._json_resp(200, {"ok": True, "notes": notes, "tags": tags})
                if len(parts) == 5 and parts[4] == "refresh" and method == "POST":
                    if not self.limiter.allow(f"wt_ref:{actor['user_id']}", max_requests=15, window_seconds=60):
                        raise HttpError(429, "Too many watchtower refreshes", "RATE_LIMITED")
                    with self.db.connect() as conn:
                        row = conn.execute(
                            "SELECT * FROM social_watch_sources WHERE id=? AND owner_user_id=?",
                            (sid, actor["user_id"]),
                        ).fetchone()
                        if row is None:
                            raise HttpError(404, "Watchtower source not found", "NOT_FOUND")
                        if int(row["is_paused"]):
                            raise HttpError(409, "Source is paused", "SOURCE_PAUSED")
                        kws = json.loads(row["keywords_json"] or "[]")
                        ok_feed, items, ferr = fetch_public_rss_feed(
                            row["feed_url"],
                            kws,
                            allow_loopback_for_test=self.allow_loopback_probes_for_test,
                        )
                        ts = now_ms()
                        if not ok_feed:
                            conn.execute(
                                "UPDATE social_watch_sources SET last_error=?, updated_at=? WHERE id=?",
                                (ferr[:200], ts, sid),
                            )
                            raise HttpError(502, ferr, "FEED_FETCH_FAILED")
                        top_title = items[0]["title"] if items else ""
                        top_url = items[0]["url"] if items else ""
                        conn.execute(
                            """UPDATE social_watch_sources
                               SET last_post_title=?, last_post_url=?, last_post_at=?, items_json=?, last_error='', updated_at=?
                               WHERE id=?""",
                            (top_title, top_url, ts, json.dumps(items, ensure_ascii=False), ts, sid),
                        )
                    return self._json_resp(200, {"ok": True, "items_count": len(items), "items": items})

        # ---- Admin & Super Admin Routes ----
        if path.startswith("/api/admin/"):
            if actor["role"] not in ("admin", "super_admin"):
                self.db.audit(actor["username"], "rbac.denied_admin", path, f"role={actor['role']}", "ALERT")
                raise HttpError(403, "Admin role required", "FORBIDDEN")

            if path == "/api/admin/overview" and method == "GET":
                self._require_perm(actor, "monitoring.view")
                with self.db.connect() as conn:
                    ota_stable = conn.execute("SELECT * FROM ota_releases WHERE channel='Stable'").fetchone()
                    last_backup_row = conn.execute("SELECT MAX(timestamp) FROM audit_logs WHERE action='backup.export'").fetchone()
                    super_admin_exists = conn.execute("SELECT 1 FROM users WHERE role='super_admin' LIMIT 1").fetchone() is not None
                    ota_dict = dict(ota_stable) if ota_stable else {}
                    ota_sha = str(ota_dict.get("apk_sha256") or "").strip().lower()
                    stats = {
                        "users": conn.execute("SELECT COUNT(*) FROM users").fetchone()[0],
                        "active_licenses": conn.execute("SELECT COUNT(*) FROM user_licenses WHERE is_revoked=0 AND plan_code!='FREE'").fetchone()[0],
                        "pending_payments": conn.execute("SELECT COUNT(*) FROM payment_requests WHERE status='PENDING'").fetchone()[0],
                        "plugins": conn.execute("SELECT COUNT(*) FROM plugins").fetchone()[0],
                        "pending_plugins": conn.execute("SELECT COUNT(*) FROM plugins WHERE status='PENDING' AND is_revoked=0").fetchone()[0],
                        "open_reports": conn.execute("SELECT COUNT(*) FROM plugin_reports WHERE status='OPEN'").fetchone()[0],
                        "alerts": conn.execute("SELECT COUNT(*) FROM audit_logs WHERE severity='ALERT'").fetchone()[0],
                        "telemetry_recent": [dict(r) for r in conn.execute("SELECT * FROM telemetry_events ORDER BY id DESC LIMIT 20").fetchall()],
                    }
                    setup_status = {
                        "has_super_admin": super_admin_exists,
                        "actor_totp_enabled": bool(actor.get("totp_enabled", False)),
                        "ota_channel": "Stable",
                        "ota_version": ota_dict.get("version", ""),
                        "ota_sha256_valid": bool(re.fullmatch(r"[0-9a-f]{64}", ota_sha)),
                        "ota_paused": bool(ota_dict.get("is_paused", 0)),
                        "ota_verify_ok": bool(ota_dict.get("last_verify_ok", 0)),
                        "ota_verified_at": int(ota_dict.get("last_verified_at") or 0),
                        "ota_verify_detail": ota_dict.get("last_verify_detail", ""),
                        "last_backup_at": int(last_backup_row[0] or 0) if last_backup_row else 0,
                        "emergency_locked": self.db.is_emergency_locked(),
                        "emergency_reason": self.db.get_flag("emergency_lock_reason", "")["value"],
                    }
                return self._json_resp(200, {"ok": True, "stats": stats, "setup": setup_status})

            if path == "/api/admin/server-diagnostics" and method == "GET":
                self._require_perm(actor, "monitoring.view")
                diag = collect_admin_server_diagnostics(
                    self.db,
                    self.termux_jobs,
                    self.data_dir,
                    server_started_at_ms=int(self.started_at * 1000),
                )
                return self._json_resp(200, diag)

            if path == "/api/admin/metrics/ai-health" and method == "GET":
                self._require_perm(actor, "monitoring.view")
                cutoff_ms = now_ms() - 86_400_000
                with self.db.connect() as conn:
                    rc_row = conn.execute("SELECT payload_json FROM remote_config_state WHERE env='production'").fetchone()
                    rc_cfg = json.loads(rc_row["payload_json"]) if rc_row else {}
                    telemetry_24h = int(conn.execute("SELECT COUNT(*) FROM telemetry_events WHERE created_at>=?", (cutoff_ms,)).fetchone()[0])
                    blocked_24h = int(conn.execute("SELECT COUNT(*) FROM audit_logs WHERE timestamp>=? AND (action='termux.exec_blocked' OR action='job.blocked')", (cutoff_ms,)).fetchone()[0])
                    security_alerts_24h = int(conn.execute("SELECT COUNT(*) FROM audit_logs WHERE timestamp>=? AND severity='ALERT'", (cutoff_ms,)).fetchone()[0])
                    bridge_starts_24h = int(conn.execute("SELECT COUNT(*) FROM audit_logs WHERE timestamp>=? AND (action='termux.exec_start' OR action='job.start')", (cutoff_ms,)).fetchone()[0])
                return self._json_resp(
                    200,
                    {
                        "ok": True,
                        "aggregate_only": True,
                        "ai_policy": {
                            "ai_enabled": bool(rc_cfg.get("ai_enabled", True)),
                            "default_ai_model": str(rc_cfg.get("default_ai_model", "gemini-3.5-flash-lite")),
                            "free_ai_daily_quota": int(rc_cfg.get("free_ai_daily_quota", 20)),
                        },
                        "termux_jobs": self.termux_jobs.metrics_snapshot(),
                        "last_24h": {
                            "bridge_jobs_started": bridge_starts_24h,
                            "policy_blocked": blocked_24h,
                            "security_alerts": security_alerts_24h,
                            "telemetry_heartbeats": telemetry_24h,
                        },
                    },
                )

            if path == "/api/admin/role-presets" and method == "GET":
                return self._json_resp(
                    200,
                    {
                        "ok": True,
                        "all_permissions": list(ADMIN_PERMISSIONS),
                        "presets": {k: list(v) for k, v in ADMIN_ROLE_PRESETS.items()},
                    },
                )

            if path == "/api/admin/emergency-lock":
                if method == "GET":
                    self._require_perm(actor, "monitoring.view")
                    flag = self.db.get_flag("emergency_lock", "0")
                    reason_flag = self.db.get_flag("emergency_lock_reason", "")
                    return self._json_resp(
                        200,
                        {
                            "ok": True,
                            "locked": flag["value"] == "1",
                            "reason": reason_flag["value"],
                            "updated_at": flag["updated_at"],
                            "updated_by": flag["updated_by"],
                        },
                    )
                if method == "POST":
                    if actor["role"] != "super_admin":
                        raise HttpError(403, "Only Super Admin can toggle Emergency Lock", "SUPER_ADMIN_ONLY")
                    data = self._parse_json(body)
                    locked = bool(data.get("locked", True))
                    reason = str(data.get("reason", "Manual maintenance lock")).strip()[:200]
                    ts = self.db.set_flag("emergency_lock", "1" if locked else "0", actor["username"])
                    self.db.set_flag("emergency_lock_reason", reason if locked else "", actor["username"])
                    if locked:
                        with self.db.connect() as conn:
                            conn.execute(
                                "UPDATE refresh_tokens SET is_revoked=1 WHERE user_id IN (SELECT id FROM users WHERE role!='super_admin')"
                            )
                    self.db.audit(
                        actor["username"],
                        "security.emergency_lock",
                        "system",
                        f"locked={locked},reason={reason}",
                        "ALERT" if locked else "WARN",
                    )
                    return self._json_resp(200, {"ok": True, "locked": locked, "reason": reason if locked else "", "updated_at": ts})

            if path == "/api/admin/admins" and method == "POST":
                if actor["role"] != "super_admin":
                    self.db.audit(actor["username"], "security.superadmin_escalation_blocked", "/api/admin/admins", "Non-super-admin tried to create Admin", "ALERT")
                    raise HttpError(403, "Only the single Super Admin can create or modify Admins", "SUPER_ADMIN_ONLY")
                data = self._parse_json(body)
                if data.get("role") == "super_admin":
                    raise HttpError(403, "Cannot create a second Super Admin", "SINGLE_SUPER_ADMIN")
                uname = str(data.get("username", "")).strip()
                pw = str(data.get("password", ""))
                preset = str(data.get("preset", "")).strip().lower()
                raw_perms = data.get("permissions")
                if preset in ("operator", "viewer", "admin") and not raw_perms:
                    perms = list(ADMIN_ROLE_PRESETS[preset])
                else:
                    perms = [p for p in (raw_perms or []) if p in ADMIN_PERMISSIONS]
                if not USERNAME_RE.match(uname):
                    raise HttpError(400, "Invalid admin username", "INVALID_USERNAME")
                prob = password_problem(pw, uname)
                if prob:
                    raise HttpError(400, prob, "WEAK_PASSWORD")
                with self.db.connect() as conn:
                    if conn.execute("SELECT 1 FROM users WHERE username=?", (uname,)).fetchone() is not None:
                        raise HttpError(409, "Username already exists", "USERNAME_TAKEN")
                    cur = conn.execute(
                        "INSERT INTO users(username, pw_hash, role, permissions_json, recovery_hashes_json, created_at) VALUES (?, ?, 'admin', ?, '[]', ?)",
                        (uname, hash_password(pw), json.dumps(perms), now_ms()),
                    )
                    aid = cur.lastrowid
                self._grant_license(int(aid), "LIFETIME", "ADMIN-CONSOLE", actor["username"])
                self.db.audit(actor["username"], "admin.create", uname, f"preset={preset or 'custom'},perms={perms}", "INFO")
                return self._json_resp(201, {"ok": True, "admin_id": aid, "username": uname, "permissions": perms})

            if path == "/api/admin/users" and method == "GET":
                self._require_perm(actor, "users.manage")
                page = max(1, int(query.get("page", ["1"])[0] or 1))
                page_size = min(100, max(1, int(query.get("page_size", ["50"])[0] or 50)))
                q_str = (query.get("q", [""])[0] or "").strip().lower()
                role_f = (query.get("role", [""])[0] or "").strip().lower()
                status_f = (query.get("status", [""])[0] or "").strip().lower()
                sort_dir = "DESC" if (query.get("sort", ["asc"])[0] or "").strip().lower() == "desc" else "ASC"
                clauses: List[str] = []
                params: List[Any] = []
                if q_str:
                    clauses.append("LOWER(username) LIKE ?")
                    params.append(f"%{q_str}%")
                if role_f in ("user", "admin", "super_admin"):
                    clauses.append("role=?")
                    params.append(role_f)
                if status_f == "locked":
                    clauses.append("is_locked=1")
                elif status_f == "active":
                    clauses.append("is_locked=0")
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                with self.db.connect() as conn:
                    total = int(conn.execute(f"SELECT COUNT(*) FROM users {where_sql}", params).fetchone()[0])
                    offset = (page - 1) * page_size
                    rows = []
                    for r in conn.execute(f"SELECT * FROM users {where_sql} ORDER BY id {sort_dir} LIMIT ? OFFSET ?", (*params, page_size, offset)).fetchall():
                        lic = conn.execute(
                            "SELECT plan_code, expires_at, transfer_count FROM user_licenses WHERE user_id=? AND is_revoked=0 ORDER BY id DESC LIMIT 1",
                            (r["id"],),
                        ).fetchone()
                        rows.append(
                            {
                                "id": r["id"],
                                "username": r["username"],
                                "role": r["role"],
                                "permissions": json.loads(r["permissions_json"] or "[]"),
                                "is_locked": bool(r["is_locked"]),
                                "failed_attempts": r["failed_attempts"],
                                "plan_code": lic["plan_code"] if lic else "FREE",
                                "license_expires_at": lic["expires_at"] if lic else None,
                                "transfer_count": int(lic["transfer_count"]) if lic else 0,
                                "created_at": r["created_at"],
                            }
                        )
                total_pages = max(1, (total + page_size - 1) // page_size)
                return self._json_resp(200, {"ok": True, "users": rows, "pagination": {"page": page, "page_size": page_size, "total": total, "total_pages": total_pages}})

            if path.startswith("/api/admin/users/") and method == "POST":
                parts = path.strip("/").split("/")
                if len(parts) == 5:
                    target_id = int(parts[3])
                    action = parts[4]
                    data = self._parse_json(body)
                    idem_key, cached_resp = self._check_idempotency(headers, data, actor["username"], path)
                    if cached_resp is not None:
                        return cached_resp
                    if action == "lock":
                        self._require_perm(actor, "users.manage")
                        locked = 1 if data.get("locked", True) else 0
                        with self.db.connect() as conn:
                            target = conn.execute("SELECT * FROM users WHERE id=?", (target_id,)).fetchone()
                            if target is None:
                                raise HttpError(404, "User not found", "NOT_FOUND")
                            if target["role"] == "super_admin":
                                raise HttpError(403, "Super Admin is immutable", "FORBIDDEN")
                            if target["role"] == "admin" and actor["role"] != "super_admin":
                                raise HttpError(403, "Only Super Admin can lock/unlock another Admin", "FORBIDDEN")
                            conn.execute("UPDATE users SET is_locked=? WHERE id=?", (locked, target_id))
                            if locked:
                                conn.execute("UPDATE refresh_tokens SET is_revoked=1 WHERE user_id=?", (target_id,))
                        self.db.audit(actor["username"], "user.lock_toggle", target["username"], f"locked={locked}", "WARN")
                        out_p = {"ok": True}
                        self._store_idempotency(idem_key, actor["username"], path, 200, out_p)
                        return self._json_resp(200, out_p)
                    if action == "grant-plan":
                        self._require_perm(actor, "licenses.manage")
                        p_code = str(data.get("plan_code", "MONTHLY")).strip().upper() or "FREE"
                        self._grant_license(target_id, p_code, str(data.get("device_id", "")), actor["username"])
                        out_p = {"ok": True, "user_id": target_id, "plan_code": p_code}
                        self._store_idempotency(idem_key, actor["username"], path, 200, out_p)
                        return self._json_resp(200, out_p)
                    if action in ("reset-device", "reset-devices"):
                        self._require_perm(actor, "licenses.manage")
                        with self.db.connect() as conn:
                            conn.execute("UPDATE user_licenses SET transfer_count=0, device_id='UNBOUND', bound_device_hashes_json='[]', anomaly_flag=0 WHERE user_id=? AND is_revoked=0", (target_id,))
                        self.db.audit(actor["username"], "license.reset_device", f"user:{target_id}", "Reset 2-device binding", "INFO")
                        out_p = {"ok": True}
                        self._store_idempotency(idem_key, actor["username"], path, 200, out_p)
                        return self._json_resp(200, out_p)

            if path == "/api/admin/payments" and method == "GET":
                self._require_perm(actor, "payments.confirm")
                page = max(1, int(query.get("page", ["1"])[0] or 1))
                page_size = min(100, max(1, int(query.get("page_size", ["50"])[0] or 50)))
                method_f = (query.get("method", [""])[0] or "").strip().upper()
                status_f = (query.get("status", [""])[0] or "").strip().upper()
                q_str = (query.get("q", [""])[0] or "").strip().lower()
                clauses: List[str] = []
                params: List[Any] = []
                if method_f and method_f != "ALL":
                    clauses.append("method=?")
                    params.append(method_f)
                if status_f and status_f != "ALL":
                    clauses.append("status=?")
                    params.append(status_f)
                if q_str:
                    clauses.append("(LOWER(username) LIKE ? OR LOWER(transfer_ref) LIKE ?)")
                    like = f"%{q_str}%"
                    params.extend([like, like])
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                with self.db.connect() as conn:
                    total = int(conn.execute(f"SELECT COUNT(*) FROM payment_requests {where_sql}", params).fetchone()[0])
                    offset = (page - 1) * page_size
                    rows = [dict(r) for r in conn.execute(f"SELECT * FROM payment_requests {where_sql} ORDER BY id DESC LIMIT ? OFFSET ?", (*params, page_size, offset)).fetchall()]
                total_pages = max(1, (total + page_size - 1) // page_size)
                return self._json_resp(200, {"ok": True, "payments": rows, "pagination": {"page": page, "page_size": page_size, "total": total, "total_pages": total_pages}})

            if path.startswith("/api/admin/payments/") and path.endswith("/resolve") and method == "POST":
                self._require_perm(actor, "payments.confirm")
                pid = int(path.strip("/").split("/")[3])
                data = self._parse_json(body)
                idem_key, cached_resp = self._check_idempotency(headers, data, actor["username"], path)
                if cached_resp is not None:
                    return cached_resp
                approve = bool(data.get("approve", True))
                with self.db.connect() as conn:
                    req = conn.execute("SELECT * FROM payment_requests WHERE id=?", (pid,)).fetchone()
                    if req is None:
                        raise HttpError(404, "Payment not found", "NOT_FOUND")
                    if req["status"] != "PENDING":
                        raise HttpError(409, "Already resolved", "ALREADY_RESOLVED")
                    conn.execute(
                        "UPDATE payment_requests SET status=?, resolved_by=?, resolved_at=? WHERE id=?",
                        ("APPROVED" if approve else "REJECTED", actor["username"], now_ms(), pid),
                    )
                    uid = int(req["user_id"])
                    pcode = req["plan_code"]
                if approve:
                    self._grant_license(uid, pcode, "", f"admin:{actor['username']}")
                self.db.audit(actor["username"], "payment.resolve", req["transfer_ref"], f"approve={approve}", "INFO")
                out_p = {"ok": True, "status": "APPROVED" if approve else "REJECTED"}
                self._store_idempotency(idem_key, actor["username"], path, 200, out_p)
                return self._json_resp(200, out_p)

            if path == "/api/admin/codes/generate" and method == "POST":
                self._require_perm(actor, "codes.manage")
                data = self._parse_json(body)
                plan_code = str(data.get("plan_code", "MONTHLY")).upper()
                days = int(data.get("duration_days", 30))
                count = min(max(int(data.get("count", 1)), 1), 25)
                generated = []
                with self.db.connect() as conn:
                    if conn.execute("SELECT 1 FROM license_plans WHERE code=?", (plan_code,)).fetchone() is None:
                        raise HttpError(404, f"Unknown plan_code: {plan_code}", "PLAN_NOT_FOUND")
                    for _ in range(count):
                        raw = generate_activation_code()
                        conn.execute(
                            "INSERT INTO activation_codes(code_hash, code_preview, plan_code, duration_days, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                            (sha256_hex(raw), raw[:8] + "••••" + raw[-4:], plan_code, days, actor["username"], now_ms()),
                        )
                        generated.append(raw)
                self.db.audit(actor["username"], "codes.generate", plan_code, f"count={count},days={days}", "INFO")
                return self._json_resp(201, {"ok": True, "codes": generated})

            if path == "/api/admin/plans":
                self._require_perm(actor, "licenses.manage")
                if method == "GET":
                    with self.db.connect() as conn:
                        rows = [dict(r) for r in conn.execute("SELECT * FROM license_plans ORDER BY price_vnd ASC").fetchall()]
                    return self._json_resp(200, {"ok": True, "plans": rows})
                if method == "POST":
                    data = self._parse_json(body)
                    code = str(data.get("code", "")).strip().upper()
                    if not code:
                        raise HttpError(400, "plan code required", "BAD_REQUEST")
                    with self.db.connect() as conn:
                        existing = conn.execute("SELECT * FROM license_plans WHERE code=?", (code,)).fetchone()
                        if existing is None:
                            raise HttpError(404, f"Unknown plan code: {code}", "PLAN_NOT_FOUND")
                        price_vnd = max(0, int(data.get("price_vnd", existing["price_vnd"])))
                        duration_days = max(0, int(data.get("duration_days", existing["duration_days"])))
                        max_dev = min(2, max(1, int(data.get("max_device_transfers", existing["max_device_transfers"]))))
                        grace_h = min(168, max(1, int(data.get("offline_grace_hours", existing["offline_grace_hours"]))))
                        promo = str(data.get("promo_text", existing["promo_text"]))
                        is_active = 1 if data.get("is_active", bool(existing["is_active"])) else 0
                        conn.execute(
                            """UPDATE license_plans
                               SET price_vnd=?, duration_days=?, max_device_transfers=?, offline_grace_hours=?, promo_text=?, is_active=?
                               WHERE code=?""",
                            (price_vnd, duration_days, max_dev, grace_h, promo, is_active, code),
                        )
                    self.db.audit(actor["username"], "plan.update", code, f"price={price_vnd},days={duration_days},grace={grace_h}", "INFO")
                    return self._json_resp(200, {"ok": True})

            if path == "/api/admin/plugins/queue" and method == "GET":
                self._require_perm(actor, "plugins.manage")
                status_f = (query.get("status", ["ALL"])[0] or "ALL").strip().upper()
                q_str = (query.get("q", [""])[0] or "").strip().lower()
                clauses: List[str] = []
                params: List[Any] = []
                if status_f in ("PENDING", "APPROVED", "REJECTED", "REVOKED"):
                    clauses.append("status=?")
                    params.append(status_f)
                if q_str:
                    clauses.append("(LOWER(id) LIKE ? OR LOWER(name) LIKE ? OR LOWER(author) LIKE ?)")
                    like = f"%{q_str}%"
                    params.extend([like, like, like])
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                with self.db.connect() as conn:
                    plugins_rows = [dict(r) for r in conn.execute(f"SELECT * FROM plugins {where_sql} ORDER BY created_at DESC LIMIT 100", params).fetchall()]
                    reports_rows = [dict(r) for r in conn.execute("SELECT * FROM plugin_reports ORDER BY CASE WHEN status='OPEN' THEN 0 ELSE 1 END, id DESC LIMIT 100").fetchall()]
                return self._json_resp(200, {"ok": True, "plugins": plugins_rows, "reports": reports_rows})

            if path == "/api/admin/plugins/publish" and method == "POST":
                self._require_perm(actor, "plugins.manage")
                data = self._parse_json(body)
                pid = str(data.get("id", "")).strip().lower()
                name = str(data.get("name", "")).strip()
                if not pid or not name:
                    raise HttpError(400, "id and name required", "BAD_REQUEST")
                manifest = str(data.get("manifest_json", "{}"))
                digest = str(data.get("sha256", "")).strip() or sha256_hex(manifest)
                trust_level = str(data.get("trust_level", "OFFICIAL")).strip().upper()
                if trust_level not in ("OFFICIAL", "VERIFIED_AUTHOR", "UNVERIFIED"):
                    trust_level = "OFFICIAL"
                with self.db.connect() as conn:
                    conn.execute(
                        """INSERT OR REPLACE INTO plugins(
                            id, name, version, description, author, category, sha256, manifest_json,
                            plugin_type, download_url, signer_cert_sha256, is_revoked, is_trusted, is_enabled,
                            status, trust_level, license_type, source_url, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 1, 1, 'APPROVED', ?, ?, ?, ?)""",
                        (
                            pid,
                            name,
                            str(data.get("version", "1.0.0")),
                            str(data.get("description", "")),
                            actor["username"],
                            str(data.get("category", "utility")),
                            digest,
                            manifest,
                            str(data.get("plugin_type", "DECLARATIVE")).upper(),
                            str(data.get("download_url", "")),
                            str(data.get("signer_cert_sha256", "")),
                            trust_level,
                            str(data.get("license_type", "MIT"))[:40],
                            str(data.get("source_url", ""))[:240],
                            now_ms(),
                        ),
                    )
                self.db.audit(actor["username"], "plugin.publish", pid, f"type={data.get('plugin_type')}", "INFO")
                return self._json_resp(201, {"ok": True, "id": pid, "sha256": digest})

            if path.startswith("/api/admin/plugins/") and path.endswith("/review") and method == "POST":
                self._require_perm(actor, "plugins.manage")
                pid = path.strip("/").split("/")[3]
                data = self._parse_json(body)
                idem_key, cached_resp = self._check_idempotency(headers, data, actor["username"], path)
                if cached_resp is not None:
                    return cached_resp
                approve = bool(data.get("approve", True))
                reason = str(data.get("reason", "")).strip()[:240]
                trust_level = str(data.get("trust_level", "")).strip().upper()
                with self.db.connect() as conn:
                    pl = conn.execute("SELECT * FROM plugins WHERE id=?", (pid,)).fetchone()
                    if pl is None:
                        raise HttpError(404, "Plugin not found", "NOT_FOUND")
                    if sha256_hex(pl["manifest_json"]) != pl["sha256"]:
                        raise HttpError(409, "Plugin SHA-256 integrity mismatch", "HASH_MISMATCH")
                    if approve:
                        final_trust = trust_level if trust_level in ("OFFICIAL", "VERIFIED_AUTHOR", "UNVERIFIED") else (pl["trust_level"] or "VERIFIED_AUTHOR")
                        conn.execute(
                            "UPDATE plugins SET status='APPROVED', is_trusted=1, is_enabled=1, is_revoked=0, rejection_reason='', trust_level=? WHERE id=?",
                            (final_trust, pid),
                        )
                    else:
                        conn.execute(
                            "UPDATE plugins SET status='REJECTED', is_trusted=0, is_enabled=0, rejection_reason=? WHERE id=?",
                            (reason or "Rejected by moderator", pid),
                        )
                self.db.audit(actor["username"], "plugin.review", pid, f"approve={approve},reason={reason}", "INFO" if approve else "WARN")
                out_p = {"ok": True, "id": pid, "status": "APPROVED" if approve else "REJECTED"}
                self._store_idempotency(idem_key, actor["username"], path, 200, out_p)
                return self._json_resp(200, out_p)

            if path.startswith("/api/admin/reports/") and path.endswith("/resolve") and method == "POST":
                self._require_perm(actor, "plugins.manage")
                rid = int(path.strip("/").split("/")[3])
                data = self._parse_json(body)
                idem_key, cached_resp = self._check_idempotency(headers, data, actor["username"], path)
                if cached_resp is not None:
                    return cached_resp
                act = str(data.get("action", "dismiss")).strip().lower()
                if act not in ("takedown", "takedown_ban_author", "dismiss"):
                    raise HttpError(400, "action must be takedown, takedown_ban_author, or dismiss", "BAD_REQUEST")
                with self.db.connect() as conn:
                    rep = conn.execute("SELECT * FROM plugin_reports WHERE id=?", (rid,)).fetchone()
                    if rep is None:
                        raise HttpError(404, "Report not found", "NOT_FOUND")
                    new_status = "DISMISSED" if act == "dismiss" else "TAKEDOWN"
                    conn.execute(
                        "UPDATE plugin_reports SET status=?, resolved_by=?, resolved_at=? WHERE id=?",
                        (new_status, actor["username"], now_ms(), rid),
                    )
                    if act in ("takedown", "takedown_ban_author"):
                        conn.execute(
                            "UPDATE plugins SET is_revoked=1, is_enabled=0, is_trusted=0, status='REVOKED', rejection_reason=? WHERE id=?",
                            (f"Takedown via report #{rid}", rep["plugin_id"]),
                        )
                        if act == "takedown_ban_author":
                            pl = conn.execute("SELECT author FROM plugins WHERE id=?", (rep["plugin_id"],)).fetchone()
                            if pl:
                                conn.execute("UPDATE users SET is_plugin_banned=1 WHERE username=?", (pl["author"],))
                self.db.audit(actor["username"], "plugin.report_resolve", f"report:{rid}", f"action={act},plugin={rep['plugin_id']}", "ALERT" if act != "dismiss" else "INFO")
                out_p = {"ok": True, "report_id": rid, "status": new_status}
                self._store_idempotency(idem_key, actor["username"], path, 200, out_p)
                return self._json_resp(200, out_p)

            if path.startswith("/api/admin/plugins/") and path.endswith("/trust") and method == "POST":
                self._require_perm(actor, "plugins.manage")
                pid = path.strip("/").split("/")[3]
                trust = 1 if self._parse_json(body).get("trust", True) else 0
                with self.db.connect() as conn:
                    pl = conn.execute("SELECT * FROM plugins WHERE id=?", (pid,)).fetchone()
                    if pl is None:
                        raise HttpError(404, "Plugin not found", "NOT_FOUND")
                    if sha256_hex(pl["manifest_json"]) != pl["sha256"]:
                        self.db.audit(actor["username"], "plugin.sha_mismatch", pid, "Integrity check failed", "ALERT")
                        raise HttpError(409, "Plugin SHA-256 integrity mismatch", "HASH_MISMATCH")
                    conn.execute(
                        "UPDATE plugins SET is_trusted=?, is_enabled=?, is_revoked=0, status=? WHERE id=?",
                        (trust, trust, "APPROVED" if trust else "PENDING", pid),
                    )
                self.db.audit(actor["username"], "plugin.trust", pid, f"trust={trust}", "INFO")
                return self._json_resp(200, {"ok": True})

            if path.startswith("/api/admin/plugins/") and path.endswith("/revoke") and method == "POST":
                self._require_perm(actor, "plugins.manage")
                pid = path.strip("/").split("/")[3]
                data = self._parse_json(body)
                idem_key, cached_resp = self._check_idempotency(headers, data, actor["username"], path)
                if cached_resp is not None:
                    return cached_resp
                revoked = 1 if data.get("revoked", True) else 0
                with self.db.connect() as conn:
                    pl = conn.execute("SELECT * FROM plugins WHERE id=?", (pid,)).fetchone()
                    if pl is None:
                        raise HttpError(404, "Plugin not found", "NOT_FOUND")
                    conn.execute(
                        "UPDATE plugins SET is_revoked=?, is_enabled=?, status=? WHERE id=?",
                        (revoked, 0 if revoked else 1, "REVOKED" if revoked else "APPROVED", pid),
                    )
                self.db.audit(actor["username"], "plugin.revoke", pid, f"revoked={revoked}", "WARN" if revoked else "INFO")
                out_p = {"ok": True}
                self._store_idempotency(idem_key, actor["username"], path, 200, out_p)
                return self._json_resp(200, out_p)

            if path == "/api/admin/ota/publish" and method == "POST":
                self._require_perm(actor, "ota.manage")
                data = self._parse_json(body)
                ch = str(data.get("channel", "Stable")).capitalize()
                if ch not in ("Stable", "Beta", "Dev"):
                    raise HttpError(400, "Invalid OTA channel", "BAD_CHANNEL")
                min_vc = max(1, int(data.get("min_version_code", 1)))
                ver_code = max(min_vc, int(data.get("version_code", min_vc)))
                rollout_pct = min(100, max(0, int(data.get("rollout_pct", 100))))
                is_mandatory = 1 if data.get("is_mandatory", False) else 0
                is_paused = 1 if data.get("is_paused", False) else 0
                with self.db.connect() as conn:
                    conn.execute(
                        """INSERT OR REPLACE INTO ota_releases(
                            channel, version, version_code, min_version_code, apk_url, apk_sha256,
                            termux_version, release_notes, is_paused, rollout_pct, is_mandatory, published_at, published_by
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        (
                            ch,
                            str(data.get("version", __version__)),
                            ver_code,
                            min_vc,
                            str(data.get("apk_url", "https://github.com/vu451/VuzTool-v2.1/releases/latest")),
                            str(data.get("apk_sha256", "")),
                            str(data.get("termux_version", __version__)),
                            str(data.get("release_notes", "")),
                            is_paused,
                            rollout_pct,
                            is_mandatory,
                            now_ms(),
                            actor["username"],
                        ),
                    )
                self.db.audit(actor["username"], "ota.publish", ch, f"ver={data.get('version')},vc={ver_code},rollout={rollout_pct}%,mandatory={is_mandatory}", "INFO")
                return self._json_resp(200, {"ok": True})

            if path == "/api/admin/ota/revoke" and method == "POST":
                self._require_perm(actor, "ota.manage")
                data = self._parse_json(body)
                ch = str(data.get("channel", "Stable")).capitalize()
                if ch not in ("Stable", "Beta", "Dev"):
                    raise HttpError(400, "Invalid OTA channel", "BAD_CHANNEL")
                paused = 1 if data.get("paused", True) else 0
                with self.db.connect() as conn:
                    res = conn.execute("UPDATE ota_releases SET is_paused=? WHERE channel=?", (paused, ch))
                    if res.rowcount == 0:
                        raise HttpError(404, f"OTA channel not found: {ch}", "NOT_FOUND")
                self.db.audit(actor["username"], "ota.revoke", ch, f"paused={paused}", "ALERT" if paused else "INFO")
                return self._json_resp(200, {"ok": True, "channel": ch, "is_paused": bool(paused)})

            if path == "/api/admin/ota/import-manifest" and method == "POST":
                self._require_perm(actor, "ota.manage")
                data = self._parse_json(body)
                return self._json_resp(200, self._import_ota_manifest(data, actor["username"]))

            if path == "/api/admin/ota/verify-url" and method == "POST":
                self._require_perm(actor, "ota.manage")
                data = self._parse_json(body)
                ch = str(data.get("channel", "Stable")).capitalize()
                if ch not in ("Stable", "Beta", "Dev"):
                    raise HttpError(400, "Invalid OTA channel", "BAD_CHANNEL")
                return self._json_resp(200, self._verify_ota_release_url(ch, actor["username"]))

            if path == "/api/admin/2fa/setup" and method == "POST":
                secret = generate_totp_secret()
                with self.db.connect() as conn:
                    row = conn.execute("SELECT totp_enabled FROM users WHERE id=?", (actor["user_id"],)).fetchone()
                    if row and int(row["totp_enabled"]) == 1:
                        raise HttpError(409, "2FA is already enabled; disable first before re-enrolling", "TOTP_ALREADY_ENABLED")
                    conn.execute("UPDATE users SET totp_secret=? WHERE id=?", (secret, actor["user_id"]))
                uri = totp_provisioning_uri(secret, actor["username"])
                self.db.audit(actor["username"], "admin.2fa_setup", actor["username"], "Generated pending TOTP secret", "INFO")
                return self._json_resp(200, {"ok": True, "secret": secret, "otpauth_uri": uri})

            if path == "/api/admin/2fa/enable" and method == "POST":
                data = self._parse_json(body)
                code = str(data.get("totp_code", "")).strip()
                with self.db.connect() as conn:
                    row = conn.execute("SELECT totp_secret FROM users WHERE id=?", (actor["user_id"],)).fetchone()
                    sec = row["totp_secret"] if row else ""
                    if not sec:
                        raise HttpError(400, "Call /api/admin/2fa/setup first", "TOTP_NOT_SETUP")
                    if not verify_totp(sec, code):
                        raise HttpError(401, "Invalid TOTP verification code", "INVALID_TOTP")
                    conn.execute("UPDATE users SET totp_enabled=1 WHERE id=?", (actor["user_id"],))
                self.db.audit(actor["username"], "admin.2fa_enabled", actor["username"], "2FA TOTP enabled", "INFO")
                return self._json_resp(200, {"ok": True, "totp_enabled": True})

            if path == "/api/admin/2fa/disable" and method == "POST":
                data = self._parse_json(body)
                code = str(data.get("totp_code", "")).strip()
                with self.db.connect() as conn:
                    row = conn.execute("SELECT totp_secret, totp_enabled FROM users WHERE id=?", (actor["user_id"],)).fetchone()
                    if not row or int(row["totp_enabled"]) == 0:
                        return self._json_resp(200, {"ok": True, "totp_enabled": False})
                    if not verify_totp(row["totp_secret"], code):
                        raise HttpError(401, "Valid TOTP code required to disable 2FA", "INVALID_TOTP")
                    conn.execute("UPDATE users SET totp_enabled=0, totp_secret='' WHERE id=?", (actor["user_id"],))
                self.db.audit(actor["username"], "admin.2fa_disabled", actor["username"], "2FA TOTP disabled", "WARN")
                return self._json_resp(200, {"ok": True, "totp_enabled": False})

            if path == "/api/admin/config" and method == "GET":
                self._require_perm(actor, "config.manage")
                env_name = self._normalize_env(query.get("env", ["production"])[0])
                payload = self._build_remote_config_payload(env_name)
                with self.db.connect() as conn:
                    history = [
                        {
                            "id": r["id"],
                            "env": r["env"],
                            "config_version": r["config_version"],
                            "payload": json.loads(r["payload_json"]),
                            "created_at": r["created_at"],
                            "created_by": r["created_by"],
                            "note": r["note"],
                        }
                        for r in conn.execute(
                            "SELECT * FROM remote_config_history WHERE env=? ORDER BY id DESC LIMIT 20",
                            (env_name,),
                        ).fetchall()
                    ]
                    overrides = [
                        dict(r)
                        for r in conn.execute("SELECT username, dev_allowed, updated_at, updated_by FROM user_dev_overrides ORDER BY updated_at DESC").fetchall()
                    ]
                return self._json_resp(200, {"ok": True, "env": env_name, "config": payload, "history": history, "user_dev_overrides": overrides})

            if path == "/api/admin/config" and method == "POST":
                self._require_perm(actor, "config.manage")
                data = self._parse_json(body)
                env_name = self._normalize_env(str(data.get("env", "production")))
                ts = now_ms()
                with self.db.connect() as conn:
                    cur_row = conn.execute("SELECT * FROM remote_config_state WHERE env=?", (env_name,)).fetchone()
                    cur_cfg = json.loads(cur_row["payload_json"]) if cur_row else {}
                    cur_ver = int(cur_row["config_version"]) if cur_row else 0
                    raw_kw = data.get("blocked_keywords", cur_cfg.get("blocked_keywords", []))
                    if isinstance(raw_kw, str):
                        kw_list = [k.strip() for k in re.split(r"[\n,]+", raw_kw) if k.strip()]
                    elif isinstance(raw_kw, list):
                        kw_list = [str(k).strip() for k in raw_kw if str(k).strip()]
                    else:
                        kw_list = list(cur_cfg.get("blocked_keywords", []))
                    next_cfg = {
                        "developer_mode_allowed": bool(data.get("developer_mode_allowed", cur_cfg.get("developer_mode_allowed", True))),
                        "ai_enabled": bool(data.get("ai_enabled", cur_cfg.get("ai_enabled", True))),
                        "default_ai_model": str(data.get("default_ai_model", cur_cfg.get("default_ai_model", "gemini-3.5-flash-lite"))).strip() or "gemini-3.5-flash-lite",
                        "free_ai_daily_quota": max(0, min(5000, int(data.get("free_ai_daily_quota", cur_cfg.get("free_ai_daily_quota", 20))))),
                        "blocked_keywords": kw_list[:50],
                        "maintenance_message": str(data.get("maintenance_message", cur_cfg.get("maintenance_message", ""))).strip()[:300],
                    }
                    next_ver = cur_ver + 1
                    payload_str = json.dumps(next_cfg, sort_keys=True)
                    conn.execute(
                        "INSERT OR REPLACE INTO remote_config_state(env, config_version, payload_json, updated_at, updated_by) VALUES (?, ?, ?, ?, ?)",
                        (env_name, next_ver, payload_str, ts, actor["username"]),
                    )
                    conn.execute(
                        "INSERT INTO remote_config_history(env, config_version, payload_json, created_at, created_by, note) VALUES (?, ?, ?, ?, ?, ?)",
                        (env_name, next_ver, payload_str, ts, actor["username"], str(data.get("note", "Manual update"))[:160]),
                    )
                    if env_name == "production":
                        conn.execute(
                            "UPDATE ai_policies SET daily_free_quota=?, updated_at=? WHERE id=1",
                            (next_cfg["free_ai_daily_quota"], ts),
                        )
                self.db.audit(actor["username"], "config.update", env_name, f"v={next_ver},dev={next_cfg['developer_mode_allowed']},ai={next_cfg['ai_enabled']}", "INFO")
                return self._json_resp(200, {"ok": True, "env": env_name, "config_version": next_ver, "config": self._build_remote_config_payload(env_name)})

            if path == "/api/admin/config/promote" and method == "POST":
                self._require_perm(actor, "config.manage")
                ts = now_ms()
                with self.db.connect() as conn:
                    stg = conn.execute("SELECT * FROM remote_config_state WHERE env='staging'").fetchone()
                    if stg is None:
                        raise HttpError(404, "Staging config not initialized", "NOT_FOUND")
                    prod = conn.execute("SELECT config_version FROM remote_config_state WHERE env='production'").fetchone()
                    next_ver = (int(prod["config_version"]) if prod else 0) + 1
                    conn.execute(
                        "INSERT OR REPLACE INTO remote_config_state(env, config_version, payload_json, updated_at, updated_by) VALUES ('production', ?, ?, ?, ?)",
                        (next_ver, stg["payload_json"], ts, actor["username"]),
                    )
                    conn.execute(
                        "INSERT INTO remote_config_history(env, config_version, payload_json, created_at, created_by, note) VALUES ('production', ?, ?, ?, ?, ?)",
                        (next_ver, stg["payload_json"], ts, actor["username"], f"Promoted from staging v{stg['config_version']}"),
                    )
                    stg_flags = conn.execute("SELECT * FROM feature_flags WHERE env='staging'").fetchall()
                    conn.execute("DELETE FROM feature_flags WHERE env='production'")
                    for f in stg_flags:
                        conn.execute(
                            """INSERT INTO feature_flags(flag_key, env, enabled, kill_switch, min_version_code, rollout_pct, target, region, description, updated_at)
                               VALUES (?, 'production', ?, ?, ?, ?, ?, ?, ?, ?)""",
                            (f["flag_key"], f["enabled"], f["kill_switch"], f["min_version_code"], f["rollout_pct"], f["target"], f["region"], f["description"], ts),
                        )
                self.db.audit(actor["username"], "config.promote", "staging->production", f"prod_v={next_ver}", "INFO")
                return self._json_resp(200, {"ok": True, "config_version": next_ver, "config": self._build_remote_config_payload("production")})

            if path == "/api/admin/config/rollback" and method == "POST":
                self._require_perm(actor, "config.manage")
                data = self._parse_json(body)
                env_name = self._normalize_env(str(data.get("env", "production")))
                hid = int(data.get("history_id", 0))
                if hid <= 0:
                    raise HttpError(400, "history_id required", "BAD_REQUEST")
                ts = now_ms()
                with self.db.connect() as conn:
                    hist = conn.execute("SELECT * FROM remote_config_history WHERE id=? AND env=?", (hid, env_name)).fetchone()
                    if hist is None:
                        raise HttpError(404, "Config history snapshot not found", "NOT_FOUND")
                    cur = conn.execute("SELECT config_version FROM remote_config_state WHERE env=?", (env_name,)).fetchone()
                    next_ver = (int(cur["config_version"]) if cur else 0) + 1
                    conn.execute(
                        "INSERT OR REPLACE INTO remote_config_state(env, config_version, payload_json, updated_at, updated_by) VALUES (?, ?, ?, ?, ?)",
                        (env_name, next_ver, hist["payload_json"], ts, actor["username"]),
                    )
                    conn.execute(
                        "INSERT INTO remote_config_history(env, config_version, payload_json, created_at, created_by, note) VALUES (?, ?, ?, ?, ?, ?)",
                        (env_name, next_ver, hist["payload_json"], ts, actor["username"], f"Rollback to v{hist['config_version']}"),
                    )
                self.db.audit(actor["username"], "config.rollback", env_name, f"restored_v={hist['config_version']},new_v={next_ver}", "WARN")
                return self._json_resp(200, {"ok": True, "env": env_name, "config_version": next_ver, "config": self._build_remote_config_payload(env_name)})

            if path == "/api/admin/flags" and method == "POST":
                self._require_perm(actor, "flags.manage")
                data = self._parse_json(body)
                env_name = self._normalize_env(str(data.get("env", "production")))
                flag_key = str(data.get("flag_key", "")).strip().lower()
                if not flag_key or not re.match(r"^[a-z0-9_]{2,48}$", flag_key):
                    raise HttpError(400, "flag_key must be lowercase snake_case (2-48 chars)", "INVALID_FLAG")
                enabled = 1 if data.get("enabled", True) else 0
                kill_switch = 1 if data.get("kill_switch", False) else 0
                min_vc = max(1, int(data.get("min_version_code", 1)))
                rollout_pct = min(100, max(0, int(data.get("rollout_pct", 100))))
                target = str(data.get("target", "all")).strip().lower() or "all"
                region = str(data.get("region", "ALL")).strip().upper() or "ALL"
                desc = str(data.get("description", "")).strip()[:200]
                ts = now_ms()
                with self.db.connect() as conn:
                    conn.execute(
                        """INSERT OR REPLACE INTO feature_flags(
                            flag_key, env, enabled, kill_switch, min_version_code, rollout_pct, target, region, description, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        (flag_key, env_name, enabled, kill_switch, min_vc, rollout_pct, target, region, desc, ts),
                    )
                    conn.execute(
                        "UPDATE remote_config_state SET config_version = config_version + 1, updated_at=?, updated_by=? WHERE env=?",
                        (ts, actor["username"], env_name),
                    )
                self.db.audit(actor["username"], "flag.upsert", f"{env_name}:{flag_key}", f"enabled={enabled},kill={kill_switch},pct={rollout_pct}", "WARN" if kill_switch else "INFO")
                return self._json_resp(200, {"ok": True, "env": env_name, "flag_key": flag_key, "config": self._build_remote_config_payload(env_name)})

            if path == "/api/admin/dev-mode/user" and method == "POST":
                self._require_perm(actor, "config.manage")
                data = self._parse_json(body)
                target_user = str(data.get("username", "")).strip()
                if not target_user:
                    raise HttpError(400, "username required", "BAD_REQUEST")
                dev_allowed = 1 if data.get("dev_allowed", True) else 0
                ts = now_ms()
                with self.db.connect() as conn:
                    conn.execute(
                        "INSERT OR REPLACE INTO user_dev_overrides(username, dev_allowed, updated_at, updated_by) VALUES (?, ?, ?, ?)",
                        (target_user, dev_allowed, ts, actor["username"]),
                    )
                    conn.execute(
                        "UPDATE remote_config_state SET config_version = config_version + 1, updated_at=?, updated_by=? WHERE env='production'",
                        (ts, actor["username"]),
                    )
                self.db.audit(actor["username"], "dev_mode.user_override", target_user, f"dev_allowed={bool(dev_allowed)}", "WARN" if not dev_allowed else "INFO")
                return self._json_resp(200, {"ok": True, "username": target_user, "dev_allowed": bool(dev_allowed)})

            if path == "/api/admin/audit" and method == "GET":
                self._require_perm(actor, "audit.view")
                page = max(1, int(query.get("page", ["1"])[0] or 1))
                page_size = min(100, max(1, int(query.get("page_size", ["50"])[0] or 50)))
                sev_f = (query.get("severity", [""])[0] or "").strip().upper()
                q_str = (query.get("q", [""])[0] or "").strip().lower()
                clauses: List[str] = []
                params: List[Any] = []
                if sev_f in ("INFO", "WARN", "ALERT"):
                    clauses.append("severity=?")
                    params.append(sev_f)
                if q_str:
                    clauses.append("(LOWER(actor) LIKE ? OR LOWER(action) LIKE ? OR LOWER(target) LIKE ? OR LOWER(details) LIKE ?)")
                    like = f"%{q_str}%"
                    params.extend([like, like, like, like])
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                with self.db.connect() as conn:
                    total = int(conn.execute(f"SELECT COUNT(*) FROM audit_logs {where_sql}", params).fetchone()[0])
                    offset = (page - 1) * page_size
                    rows = [dict(r) for r in conn.execute(f"SELECT * FROM audit_logs {where_sql} ORDER BY id DESC LIMIT ? OFFSET ?", (*params, page_size, offset)).fetchall()]
                total_pages = max(1, (total + page_size - 1) // page_size)
                return self._json_resp(200, {"ok": True, "logs": rows, "pagination": {"page": page, "page_size": page_size, "total": total, "total_pages": total_pages}})

            if path == "/api/admin/audit/verify" and method == "GET":
                self._require_perm(actor, "audit.view")
                result = self.db.verify_audit_chain()
                return self._json_resp(200, {"ok": True, **result})

            if path == "/api/admin/audit/export" and method == "GET":
                self._require_perm(actor, "audit.view")
                with self.db.connect() as conn:
                    rows = conn.execute("SELECT id, timestamp, actor, action, target, details, severity FROM audit_logs ORDER BY id DESC LIMIT 1000").fetchall()
                buf = io.StringIO()
                writer = csv.writer(buf)
                writer.writerow(["id", "timestamp", "actor", "action", "target", "details", "severity"])
                for r in rows:
                    writer.writerow([
                        r["id"],
                        r["timestamp"],
                        self._csv_safe(r["actor"]),
                        self._csv_safe(r["action"]),
                        self._csv_safe(r["target"]),
                        self._csv_safe(r["details"]),
                        self._csv_safe(r["severity"]),
                    ])
                self.db.audit(actor["username"], "audit.export_csv", "audit_logs", f"rows={len(rows)}", "INFO")
                return 200, {
                    "Content-Type": "text/csv; charset=utf-8",
                    "Content-Disposition": 'attachment; filename="vuz_audit_logs.csv"',
                    "X-Content-Type-Options": "nosniff",
                    "Cache-Control": "no-store",
                }, buf.getvalue().encode("utf-8")

            if path == "/api/admin/backup" and method == "GET":
                if actor["role"] != "super_admin":
                    raise HttpError(403, "Super Admin only", "SUPER_ADMIN_ONLY")
                with self.db.connect() as conn:
                    snapshot = {
                        "exported_at": now_ms(),
                        "exported_by": actor["username"],
                        "plans": [dict(r) for r in conn.execute("SELECT * FROM license_plans").fetchall()],
                        "campaigns": [dict(r) for r in conn.execute("SELECT * FROM campaigns").fetchall()],
                        "ota_releases": [dict(r) for r in conn.execute("SELECT * FROM ota_releases").fetchall()],
                        "plugins": [dict(r) for r in conn.execute("SELECT id,name,version,sha256,is_trusted FROM plugins").fetchall()],
                        "remote_config_state": [dict(r) for r in conn.execute("SELECT * FROM remote_config_state").fetchall()],
                        "feature_flags": [dict(r) for r in conn.execute("SELECT * FROM feature_flags").fetchall()],
                    }
                self.db.audit(actor["username"], "backup.export", "snapshot", "JSON backup exported", "INFO")
                return self._json_resp(200, {"ok": True, "backup": snapshot})

            if path == "/api/admin/backup/restore" and method == "POST":
                if actor["role"] != "super_admin":
                    raise HttpError(403, "Super Admin only", "SUPER_ADMIN_ONLY")
                data = self._parse_json(body)
                snap = data.get("backup") if isinstance(data.get("backup"), dict) else data
                if not isinstance(snap, dict) or not any(
                    k in snap for k in ("plans", "campaigns", "remote_config_state", "feature_flags")
                ):
                    raise HttpError(400, "Invalid backup JSON schema", "INVALID_BACKUP")
                restored_counts = {"plans": 0, "campaigns": 0, "remote_config_state": 0, "feature_flags": 0}
                ts_now = now_ms()
                with self.db.connect() as conn:
                    conn.execute("BEGIN IMMEDIATE")
                    try:
                        for p in snap.get("plans", []) if isinstance(snap.get("plans"), list) else []:
                            if not isinstance(p, dict) or not p.get("code"):
                                continue
                            conn.execute(
                                """INSERT OR REPLACE INTO license_plans(
                                    code, name_vi, name_en, price_vnd, duration_days,
                                    allowed_categories_json, max_device_transfers, offline_grace_hours, promo_text, is_active
                                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                                (
                                    str(p["code"])[:32],
                                    str(p.get("name_vi", p["code"])),
                                    str(p.get("name_en", p["code"])),
                                    max(0, int(p.get("price_vnd", 0))),
                                    max(0, int(p.get("duration_days", 0))),
                                    str(p.get("allowed_categories_json", "[]")),
                                    min(2, max(1, int(p.get("max_device_transfers", 2)))),
                                    min(168, max(1, int(p.get("offline_grace_hours", 168)))),
                                    str(p.get("promo_text", "")),
                                    1 if p.get("is_active", 1) else 0,
                                ),
                            )
                            restored_counts["plans"] += 1

                        if isinstance(snap.get("campaigns"), list):
                            for c in snap["campaigns"]:
                                if not isinstance(c, dict) or not c.get("name") or not c.get("target_url"):
                                    continue
                                if c.get("id") is not None:
                                    conn.execute(
                                        """INSERT OR REPLACE INTO campaigns(id, name, target_url, steps_count, reward_plan_code, reward_days, cooldown_hours, is_active)
                                           VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                                        (
                                            int(c["id"]),
                                            str(c["name"])[:120],
                                            str(c["target_url"])[:400],
                                            max(1, int(c.get("steps_count", 2))),
                                            str(c.get("reward_plan_code", "TRIAL"))[:24],
                                            max(1, int(c.get("reward_days", 3))),
                                            max(1, int(c.get("cooldown_hours", 24))),
                                            1 if c.get("is_active", 1) else 0,
                                        ),
                                    )
                                    restored_counts["campaigns"] += 1

                        for rc in snap.get("remote_config_state", []) if isinstance(snap.get("remote_config_state"), list) else []:
                            if not isinstance(rc, dict) or rc.get("env") not in ("production", "staging"):
                                continue
                            payload_str = str(rc.get("payload_json", "{}"))
                            json.loads(payload_str)
                            conn.execute(
                                "INSERT OR REPLACE INTO remote_config_state(env, config_version, payload_json, updated_at, updated_by) VALUES (?, ?, ?, ?, ?)",
                                (rc["env"], max(1, int(rc.get("config_version", 1))), payload_str, ts_now, actor["username"]),
                            )
                            restored_counts["remote_config_state"] += 1

                        for fl in snap.get("feature_flags", []) if isinstance(snap.get("feature_flags"), list) else []:
                            if not isinstance(fl, dict) or not fl.get("flag_key") or fl.get("env") not in ("production", "staging"):
                                continue
                            conn.execute(
                                """INSERT OR REPLACE INTO feature_flags(
                                    flag_key, env, enabled, kill_switch, min_version_code, rollout_pct, target, region, description, updated_at
                                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                                (
                                    str(fl["flag_key"])[:48],
                                    fl["env"],
                                    1 if fl.get("enabled", 1) else 0,
                                    1 if fl.get("kill_switch", 0) else 0,
                                    max(1, int(fl.get("min_version_code", 1))),
                                    min(100, max(0, int(fl.get("rollout_pct", 100)))),
                                    str(fl.get("target", "all"))[:24],
                                    str(fl.get("region", "ALL"))[:16],
                                    str(fl.get("description", ""))[:200],
                                    ts_now,
                                ),
                            )
                            restored_counts["feature_flags"] += 1
                        conn.execute("COMMIT")
                    except Exception as exc:
                        conn.execute("ROLLBACK")
                        raise HttpError(400, f"Backup restore aborted cleanly: {exc}", "RESTORE_FAILED")
                self.db.audit(actor["username"], "backup.restore", "snapshot", json.dumps(restored_counts), "WARN")
                return self._json_resp(200, {"ok": True, "restored": restored_counts})

        raise HttpError(404, f"Endpoint not found: {method} {path}", "NOT_FOUND")

    def _normalize_env(self, raw: str) -> str:
        clean = (raw or "production").strip().lower()
        return clean if clean in ("production", "staging") else "production"

    def _csv_safe(self, value: Any) -> str:
        s = str(value or "")
        if s.startswith(("=", "+", "-", "@", "\t", "\r")):
            return "'" + s
        return s

    def _build_remote_config_payload(self, env_name: str, username: str = "") -> Dict[str, Any]:
        env_clean = self._normalize_env(env_name)
        with self.db.connect() as conn:
            state = conn.execute("SELECT * FROM remote_config_state WHERE env=?", (env_clean,)).fetchone()
            flags = conn.execute("SELECT * FROM feature_flags WHERE env=? ORDER BY flag_key ASC", (env_clean,)).fetchall()
            override = (
                conn.execute("SELECT dev_allowed FROM user_dev_overrides WHERE username=?", (username,)).fetchone()
                if username
                else None
            )
        cfg = json.loads(state["payload_json"]) if state else {}
        cfg_version = int(state["config_version"]) if state else 1
        global_dev = bool(cfg.get("developer_mode_allowed", True))
        user_dev_ok = True if override is None else bool(override["dev_allowed"])
        effective_dev = global_dev and user_dev_ok
        return {
            "env": env_clean,
            "config_version": cfg_version,
            "issued_at": now_ms(),
            "developer_mode_allowed": effective_dev,
            "global_developer_mode_allowed": global_dev,
            "ai_enabled": bool(cfg.get("ai_enabled", True)),
            "default_ai_model": str(cfg.get("default_ai_model", "gemini-3.5-flash-lite")),
            "free_ai_daily_quota": int(cfg.get("free_ai_daily_quota", 20)),
            "blocked_keywords": list(cfg.get("blocked_keywords", [])),
            "maintenance_message": str(cfg.get("maintenance_message", "")),
            "feature_flags": {
                r["flag_key"]: {
                    "enabled": bool(r["enabled"]),
                    "kill_switch": bool(r["kill_switch"]),
                    "min_version_code": int(r["min_version_code"]),
                    "rollout_pct": int(r["rollout_pct"]),
                    "target": r["target"],
                    "region": r["region"],
                    "description": r["description"],
                }
                for r in flags
            },
        }

    def _import_ota_manifest(self, data: Dict[str, Any], actor_name: str) -> Dict[str, Any]:
        ch = str(data.get("channel", "Stable")).strip().capitalize()
        if ch not in ("Stable", "Beta", "Dev"):
            raise HttpError(400, "Invalid OTA channel", "BAD_CHANNEL")
        version_name = str(data.get("versionName") or data.get("version") or __version__).strip()
        min_vc = max(1, int(data.get("minVersionCode", data.get("min_version_code", 1)) or 1))
        ver_code = max(min_vc, int(data.get("versionCode", data.get("version_code", min_vc)) or min_vc))
        apk_url = str(data.get("apkUrl") or data.get("apk_url") or "").strip()
        if not apk_url:
            assets = data.get("assets") or {}
            if isinstance(assets, dict):
                uni = assets.get("universal") or assets.get("arm64-v8a") or (next(iter(assets.values())) if assets else None)
                if isinstance(uni, dict):
                    apk_url = str(uni.get("url") or "").strip()
        if not apk_url or not (
            apk_url.startswith("https://")
            or apk_url.startswith("http://127.0.0.1")
            or apk_url.startswith("http://localhost")
        ):
            raise HttpError(400, "Manifest apkUrl must be HTTPS (or localhost in tests)", "INVALID_OTA_URL")
        if "debug" in apk_url.lower() and apk_url.lower().endswith(".apk"):
            raise HttpError(400, "Refusing to import a debug APK into OTA release manifest", "DEBUG_APK_FORBIDDEN")

        raw_sha = str(data.get("sha256") or data.get("apk_sha256") or "").strip().replace(":", "").lower()
        if not re.fullmatch(r"[0-9a-f]{64}", raw_sha):
            raise HttpError(400, "Manifest sha256 must be 64 lowercase hex characters", "INVALID_SHA256")

        signer_sha = str(data.get("signerCertSha256") or data.get("signer_cert_sha256") or "").strip().replace(":", "").lower()
        if signer_sha and not re.fullmatch(r"[0-9a-f]{64}", signer_sha):
            raise HttpError(400, "signerCertSha256 must be 64 hex characters", "INVALID_SIGNER_SHA256")

        size_bytes = max(0, int(data.get("sizeBytes", data.get("size_bytes", 0)) or 0))
        min_sdk = max(21, int(data.get("minSdk", data.get("min_sdk", 26)) or 26))
        mandatory = 1 if data.get("mandatory") else 0
        rollout_pct = min(100, max(0, int(data.get("rolloutPct", data.get("rollout_pct", 100)) or 100)))
        notes = str(data.get("releaseNotesVi") or data.get("releaseNotes") or data.get("release_notes") or "").strip()
        manifest_str = json.dumps(data, ensure_ascii=False)
        ts = now_ms()

        with self.db.connect() as conn:
            conn.execute(
                """INSERT OR REPLACE INTO ota_releases(
                    channel, version, version_code, min_version_code, apk_url, apk_sha256,
                    termux_version, release_notes, is_paused, rollout_pct, is_mandatory,
                    signer_cert_sha256, size_bytes, min_sdk, manifest_json,
                    last_verified_at, last_verify_ok, last_verify_detail, published_at, published_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, 0, 0, '', ?, ?)""",
                (
                    ch,
                    version_name,
                    ver_code,
                    min_vc,
                    apk_url,
                    raw_sha,
                    version_name,
                    notes,
                    rollout_pct,
                    mandatory,
                    signer_sha,
                    size_bytes,
                    min_sdk,
                    manifest_str,
                    ts,
                    actor_name,
                ),
            )
        self.db.audit(actor_name, "ota.import_manifest", ch, f"ver={version_name},vc={ver_code},sha={raw_sha[:12]}", "INFO")
        return {
            "ok": True,
            "channel": ch,
            "version": version_name,
            "version_code": ver_code,
            "apk_url": apk_url,
            "apk_sha256": raw_sha,
            "signer_cert_sha256": signer_sha,
            "size_bytes": size_bytes,
            "min_sdk": min_sdk,
        }

    def _verify_ota_release_url(self, channel: str, actor_name: str) -> Dict[str, Any]:
        with self.db.connect() as conn:
            row = conn.execute("SELECT * FROM ota_releases WHERE channel=?", (channel,)).fetchone()
        if row is None:
            raise HttpError(404, f"OTA channel not found: {channel}", "NOT_FOUND")
        rdict = dict(row)
        url = str(rdict.get("apk_url") or "").strip()
        exp_sha = str(rdict.get("apk_sha256") or "").strip().replace(":", "").lower()
        exp_size = int(rdict.get("size_bytes") or 0)
        ts = now_ms()
        ok = False
        detail = ""
        got_sha = ""
        got_size = 0
        try:
            if not (url.startswith("https://") or url.startswith("http://127.0.0.1") or url.startswith("http://localhost")):
                raise ValueError("Unsupported non-HTTPS URL")
            req = urllib.request.Request(url, headers={"User-Agent": "VuzBackend-OTA-Verifier/1.0"})
            with urllib.request.urlopen(req, timeout=20) as resp:
                if resp.status != 200:
                    raise RuntimeError(f"HTTP {resp.status}")
                h = hashlib.sha256()
                while True:
                    chunk = resp.read(65536)
                    if not chunk:
                        break
                    h.update(chunk)
                    got_size += len(chunk)
                    if got_size > 250 * 1024 * 1024:
                        raise RuntimeError("Artifact exceeds 250 MB safety limit")
                got_sha = h.hexdigest().lower()
            if exp_size > 0 and got_size != exp_size:
                detail = f"Size mismatch: expected {exp_size} bytes, got {got_size} bytes"
            elif re.fullmatch(r"[0-9a-f]{64}", exp_sha) and got_sha != exp_sha:
                detail = f"SHA-256 mismatch: expected {exp_sha[:12]}..., got {got_sha[:12]}..."
            else:
                ok = True
                detail = f"Verified HTTP 200 ({got_size} bytes, sha256={got_sha[:12]}...)"
        except Exception as exc:
            detail = f"Verify failed: {exc}"

        with self.db.connect() as conn:
            conn.execute(
                "UPDATE ota_releases SET last_verified_at=?, last_verify_ok=?, last_verify_detail=? WHERE channel=?",
                (ts, 1 if ok else 0, detail[:300], channel),
            )
        self.db.audit(actor_name, "ota.verify_url", channel, f"ok={ok}; {detail[:180]}", "INFO" if ok else "WARN")
        return {
            "ok": ok,
            "channel": channel,
            "verified_at": ts,
            "detail": detail,
            "actual_sha256": got_sha,
            "actual_size_bytes": got_size,
        }

