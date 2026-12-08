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
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from .db import Database, now_ms
from .security import (
    ADMIN_PERMISSIONS,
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
    ):
        self.data_dir = data_dir
        self.data_dir.mkdir(parents=True, exist_ok=True)
        self.db = Database(self.data_dir / "vuz_backend.db")
        self.keyring = KeyRing(self.data_dir / "server_keys.json")
        self.limiter = SlidingRateLimiter()
        self.termux_jobs = TermuxJobManager()
        self.started_at = time.time()
        self.web_dir = web_dir or (Path(__file__).resolve().parent.parent / "web")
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
        if not auth.lower().startswith("bearer "):
            raise HttpError(401, "Missing Bearer access token", "UNAUTHORIZED")
        token = auth[7:].strip()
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
    def _is_allowed_local_origin(origin: str) -> bool:
        if not origin:
            return True
        parsed = urllib.parse.urlparse(origin)
        return parsed.scheme == "http" and (parsed.hostname or "") in ("127.0.0.1", "localhost")

    def _require_local_session_token(self, headers: Dict[str, str]) -> None:
        if not self.require_local_token:
            return
        if time.time() > self.local_token_expires_at:
            raise HttpError(401, "Local session token expired", "LOCAL_TOKEN_EXPIRED")
        provided = (headers.get("x-vuz-session-token") or "").strip()
        if not provided or not hmac.compare_digest(provided, self.local_session_token):
            raise HttpError(401, "Missing or invalid X-Vuz-Session-Token", "LOCAL_TOKEN_REQUIRED")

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
            if method.upper() == "OPTIONS":
                raise HttpError(403, "CORS preflight disabled", "CORS_DISABLED")

            origin = norm_headers.get("origin", "").strip()
            if origin and (path.startswith("/api/termux/") or not self._is_allowed_local_origin(origin)):
                raise HttpError(403, "Cross-origin request blocked", "ORIGIN_BLOCKED")

            if not path.startswith("/api/"):
                return self._serve_web(path)

            if path.startswith("/api/termux/"):
                self._require_local_bridge_security(norm_headers, method.upper(), path, body, client_ip)
            else:
                self._require_local_session_token(norm_headers)
            return self._route_api(method.upper(), path, query, norm_headers, body, client_ip)
        except HttpError as he:
            return self._json_resp(he.status, {"ok": False, "error": he.message, "code": he.code})
        except Exception as exc:
            return self._json_resp(500, {"ok": False, "error": f"Internal server error: {exc}", "code": "INTERNAL_ERROR"})

    def _serve_web(self, path: str) -> Tuple[int, Dict[str, str], bytes]:
        route_map = {
            "/": "index.html",
            "/portal": "portal.html",
            "/portal/": "portal.html",
            "/admin": "admin.html",
            "/admin/": "admin.html",
        }
        if path in route_map:
            target = self.web_dir / route_map[path]
        elif path.startswith("/static/"):
            rel = path[len("/static/"):].lstrip("/")
            if ".." in rel:
                raise HttpError(403, "Path traversal blocked", "FORBIDDEN")
            target = (self.web_dir / rel).resolve()
            if not str(target).startswith(str(self.web_dir.resolve())):
                raise HttpError(403, "Path traversal blocked", "FORBIDDEN")
        else:
            raise HttpError(404, "Web route not found", "NOT_FOUND")

        if not target.exists() or not target.is_file():
            return self._json_resp(404, {"ok": False, "error": "Web portal asset not built yet"})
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
            ctype, _ = mimetypes.guess_type(key)
            content = target.read_bytes()
            cache[key] = (stat.st_mtime_ns, ctype, content)
        headers = {
            "Content-Type": f"{ctype or 'text/html'}; charset=utf-8",
            "X-Content-Type-Options": "nosniff",
            "X-Frame-Options": "DENY",
            "Content-Security-Policy": "default-src 'self' 'unsafe-inline' data:; img-src 'self' data: https:; connect-src 'self';",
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
                    "version": "2.1.0",
                    "uptime_sec": round(time.time() - self.started_at, 2),
                    "super_admin_initialized": sa_exists,
                    "users_count": users_cnt,
                    "ed25519_public_key_hex": self.keyring.ed25519_public_hex,
                },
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
            return self._json_resp(
                200,
                {
                    "latestVersion": row["version"],
                    "latestVersionCode": vc,
                    "apkUrl": row["apk_url"],
                    "sha256": row["apk_sha256"],
                    "mandatory": bool(row["is_mandatory"]) if "is_mandatory" in row.keys() else False,
                    "minVersionCode": int(row["min_version_code"]),
                    "rolloutPct": int(row["rollout_pct"]) if "rollout_pct" in row.keys() else 100,
                    "paused": bool(row["is_paused"]),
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
            with self.db.connect() as conn:
                rows = [dict(r) for r in conn.execute("SELECT * FROM plugins ORDER BY created_at DESC").fetchall()]
            return self._json_resp(200, {"ok": True, "plugins": rows})

        if path == "/api/plugins/catalog" and method == "GET":
            with self.db.connect() as conn:
                rows = [dict(r) for r in conn.execute("SELECT * FROM plugins WHERE is_trusted=1 AND is_enabled=1 AND is_revoked=0 ORDER BY created_at DESC").fetchall()]
                revoked = [r["id"] for r in conn.execute("SELECT id FROM plugins WHERE is_revoked=1").fetchall()]
            catalog_payload = {
                "catalog_version": 1,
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
            bundle = self._issue_session_tokens(user_row, device_id)
            bundle["recovery_codes"] = codes
            return self._json_resp(201, {"ok": True, **bundle})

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
            self.db.audit(username, "auth.login", username, f"device={device_id}", "INFO")
            return self._json_resp(200, {"ok": True, **self._issue_session_tokens(user, device_id)})

        if path == "/api/auth/refresh" and method == "POST":
            data = self._parse_json(body)
            rt = str(data.get("refresh_token", "")).strip()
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
            return self._json_resp(200, {"ok": True, "access_token": access_token, "refresh_token": new_rt, "expires_in": 900})

        if path == "/api/auth/logout" and method == "POST":
            actor = self._require_auth(headers)
            data = self._parse_json(body)
            rt = str(data.get("refresh_token", "")).strip()
            with self.db.connect() as conn:
                if rt:
                    conn.execute("UPDATE refresh_tokens SET is_revoked=1 WHERE token_hash=? AND user_id=?", (sha256_hex(rt), actor["user_id"]))
                else:
                    conn.execute("UPDATE refresh_tokens SET is_revoked=1 WHERE user_id=? AND device_id=?", (actor["user_id"], actor["device_id"]))
            return self._json_resp(200, {"ok": True})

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

        # ---- Authenticated User Routes ----
        actor = self._require_auth(headers)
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
            try:
                parsed_manifest = json.loads(manifest)
                if parsed_manifest.get("action") not in ("http_get_status", "text_hash_sha256", "termux_script"):
                    raise ValueError("Unsupported declarative action")
            except Exception as exc:
                raise HttpError(400, f"Invalid plugin manifest: {exc}", "INVALID_MANIFEST")
            digest = sha256_hex(manifest)
            with self.db.connect() as conn:
                conn.execute(
                    """INSERT OR REPLACE INTO plugins(id, name, version, description, author, category, sha256, manifest_json, is_trusted, is_enabled, created_at)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, ?)""",
                    (pid, name, str(data.get("version", "1.0.0")), str(data.get("description", "")), actor["username"], str(data.get("category", "custom")), digest, manifest, now_ms()),
                )
            self.db.audit(actor["username"], "plugin.submit", pid, f"sha256={digest[:16]}", "INFO")
            return self._json_resp(201, {"ok": True, "id": pid, "sha256": digest, "is_trusted": False})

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

        # ---- Admin & Super Admin Routes ----
        if path.startswith("/api/admin/"):
            if actor["role"] not in ("admin", "super_admin"):
                self.db.audit(actor["username"], "rbac.denied_admin", path, f"role={actor['role']}", "ALERT")
                raise HttpError(403, "Admin role required", "FORBIDDEN")

            if path == "/api/admin/overview" and method == "GET":
                self._require_perm(actor, "monitoring.view")
                with self.db.connect() as conn:
                    stats = {
                        "users": conn.execute("SELECT COUNT(*) FROM users").fetchone()[0],
                        "active_licenses": conn.execute("SELECT COUNT(*) FROM user_licenses WHERE is_revoked=0 AND plan_code!='FREE'").fetchone()[0],
                        "pending_payments": conn.execute("SELECT COUNT(*) FROM payment_requests WHERE status='PENDING'").fetchone()[0],
                        "plugins": conn.execute("SELECT COUNT(*) FROM plugins").fetchone()[0],
                        "alerts": conn.execute("SELECT COUNT(*) FROM audit_logs WHERE severity='ALERT'").fetchone()[0],
                        "telemetry_recent": [dict(r) for r in conn.execute("SELECT * FROM telemetry_events ORDER BY id DESC LIMIT 20").fetchall()],
                    }
                return self._json_resp(200, {"ok": True, "stats": stats})

            if path == "/api/admin/admins" and method == "POST":
                if actor["role"] != "super_admin":
                    self.db.audit(actor["username"], "security.superadmin_escalation_blocked", "/api/admin/admins", "Non-super-admin tried to create Admin", "ALERT")
                    raise HttpError(403, "Only the single Super Admin can create or modify Admins", "SUPER_ADMIN_ONLY")
                data = self._parse_json(body)
                if data.get("role") == "super_admin":
                    raise HttpError(403, "Cannot create a second Super Admin", "SINGLE_SUPER_ADMIN")
                uname = str(data.get("username", "")).strip()
                pw = str(data.get("password", ""))
                perms = [p for p in data.get("permissions", []) if p in ADMIN_PERMISSIONS]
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
                self.db.audit(actor["username"], "admin.create", uname, f"perms={perms}", "INFO")
                return self._json_resp(201, {"ok": True, "admin_id": aid, "username": uname, "permissions": perms})

            if path == "/api/admin/users" and method == "GET":
                self._require_perm(actor, "users.manage")
                with self.db.connect() as conn:
                    rows = []
                    for r in conn.execute("SELECT * FROM users ORDER BY id ASC").fetchall():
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
                return self._json_resp(200, {"ok": True, "users": rows})

            if path.startswith("/api/admin/users/") and method == "POST":
                parts = path.strip("/").split("/")
                if len(parts) == 5:
                    target_id = int(parts[3])
                    action = parts[4]
                    if action == "lock":
                        self._require_perm(actor, "users.manage")
                        data = self._parse_json(body)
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
                        return self._json_resp(200, {"ok": True})
                    if action == "grant-plan":
                        self._require_perm(actor, "licenses.manage")
                        data = self._parse_json(body)
                        p_code = str(data.get("plan_code", "MONTHLY")).strip().upper() or "FREE"
                        self._grant_license(target_id, p_code, str(data.get("device_id", "")), actor["username"])
                        return self._json_resp(200, {"ok": True, "user_id": target_id, "plan_code": p_code})
                    if action in ("reset-device", "reset-devices"):
                        self._require_perm(actor, "licenses.manage")
                        with self.db.connect() as conn:
                            conn.execute("UPDATE user_licenses SET transfer_count=0, device_id='UNBOUND', bound_device_hashes_json='[]', anomaly_flag=0 WHERE user_id=? AND is_revoked=0", (target_id,))
                        self.db.audit(actor["username"], "license.reset_device", f"user:{target_id}", "Reset 2-device binding", "INFO")
                        return self._json_resp(200, {"ok": True})

            if path == "/api/admin/payments" and method == "GET":
                self._require_perm(actor, "payments.confirm")
                with self.db.connect() as conn:
                    rows = [dict(r) for r in conn.execute("SELECT * FROM payment_requests ORDER BY id DESC LIMIT 100").fetchall()]
                return self._json_resp(200, {"ok": True, "payments": rows})

            if path.startswith("/api/admin/payments/") and path.endswith("/resolve") and method == "POST":
                self._require_perm(actor, "payments.confirm")
                pid = int(path.strip("/").split("/")[3])
                approve = bool(self._parse_json(body).get("approve", True))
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
                return self._json_resp(200, {"ok": True})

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

            if path == "/api/admin/plugins/publish" and method == "POST":
                self._require_perm(actor, "plugins.manage")
                data = self._parse_json(body)
                pid = str(data.get("id", "")).strip().lower()
                name = str(data.get("name", "")).strip()
                if not pid or not name:
                    raise HttpError(400, "id and name required", "BAD_REQUEST")
                manifest = str(data.get("manifest_json", "{}"))
                digest = str(data.get("sha256", "")).strip() or sha256_hex(manifest)
                with self.db.connect() as conn:
                    conn.execute(
                        """INSERT OR REPLACE INTO plugins(
                            id, name, version, description, author, category, sha256, manifest_json,
                            plugin_type, download_url, signer_cert_sha256, is_revoked, is_trusted, is_enabled, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 1, 1, ?)""",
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
                            now_ms(),
                        ),
                    )
                self.db.audit(actor["username"], "plugin.publish", pid, f"type={data.get('plugin_type')}", "INFO")
                return self._json_resp(201, {"ok": True, "id": pid, "sha256": digest})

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
                    conn.execute("UPDATE plugins SET is_trusted=?, is_enabled=?, is_revoked=0 WHERE id=?", (trust, trust, pid))
                self.db.audit(actor["username"], "plugin.trust", pid, f"trust={trust}", "INFO")
                return self._json_resp(200, {"ok": True})

            if path.startswith("/api/admin/plugins/") and path.endswith("/revoke") and method == "POST":
                self._require_perm(actor, "plugins.manage")
                pid = path.strip("/").split("/")[3]
                revoked = 1 if self._parse_json(body).get("revoked", True) else 0
                with self.db.connect() as conn:
                    pl = conn.execute("SELECT * FROM plugins WHERE id=?", (pid,)).fetchone()
                    if pl is None:
                        raise HttpError(404, "Plugin not found", "NOT_FOUND")
                    conn.execute("UPDATE plugins SET is_revoked=?, is_enabled=? WHERE id=?", (revoked, 0 if revoked else 1, pid))
                self.db.audit(actor["username"], "plugin.revoke", pid, f"revoked={revoked}", "WARN" if revoked else "INFO")
                return self._json_resp(200, {"ok": True})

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
                            str(data.get("version", "1.0.0")),
                            ver_code,
                            min_vc,
                            str(data.get("apk_url", "https://github.com/vu451/VuzTool-v2.1/releases/latest/download/kim-vu-universal.apk")),
                            str(data.get("apk_sha256", "")),
                            str(data.get("termux_version", "1.0.0")),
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
                        "default_ai_model": str(data.get("default_ai_model", cur_cfg.get("default_ai_model", "gemini-2.5-flash"))).strip() or "gemini-2.5-flash",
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
                with self.db.connect() as conn:
                    rows = [dict(r) for r in conn.execute("SELECT * FROM audit_logs ORDER BY id DESC LIMIT 100").fetchall()]
                return self._json_resp(200, {"ok": True, "logs": rows})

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
            "default_ai_model": str(cfg.get("default_ai_model", "gemini-2.5-flash")),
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
