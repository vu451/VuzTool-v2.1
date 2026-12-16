"""SQLite WAL Database layer for Vuz Unified Backend."""

from __future__ import annotations

import json
import sqlite3
import time
from pathlib import Path
from typing import Any, Dict, List, Optional

from . import __version__
from .security import ADMIN_PERMISSIONS, generate_recovery_codes, hash_password, sha256_hex


SCHEMA_SQL = """
PRAGMA journal_mode=WAL;
PRAGMA synchronous=NORMAL;
PRAGMA foreign_keys=ON;

CREATE TABLE IF NOT EXISTS users (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT NOT NULL UNIQUE,
  pw_hash TEXT NOT NULL,
  role TEXT NOT NULL CHECK (role IN ('user', 'admin', 'super_admin')),
  permissions_json TEXT NOT NULL DEFAULT '[]',
  is_locked INTEGER NOT NULL DEFAULT 0,
  failed_attempts INTEGER NOT NULL DEFAULT 0,
  lockout_until INTEGER NOT NULL DEFAULT 0,
  recovery_hashes_json TEXT NOT NULL DEFAULT '[]',
  totp_secret TEXT NOT NULL DEFAULT '',
  totp_enabled INTEGER NOT NULL DEFAULT 0,
  is_plugin_banned INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);

-- Enforce strictly at most ONE Super Admin across the entire database
CREATE UNIQUE INDEX IF NOT EXISTS idx_single_super_admin
  ON users(role) WHERE role = 'super_admin';

CREATE TABLE IF NOT EXISTS refresh_tokens (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  family_id TEXT NOT NULL,
  token_hash TEXT NOT NULL UNIQUE,
  device_id TEXT NOT NULL,
  device_secret TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  is_revoked INTEGER NOT NULL DEFAULT 0,
  replaced_by TEXT,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS replay_nonces (
  nonce TEXT PRIMARY KEY,
  device_id TEXT NOT NULL,
  seen_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS license_plans (
  code TEXT PRIMARY KEY,
  name_vi TEXT NOT NULL,
  name_en TEXT NOT NULL,
  price_vnd INTEGER NOT NULL,
  duration_days INTEGER NOT NULL,
  allowed_categories_json TEXT NOT NULL,
  max_device_transfers INTEGER NOT NULL DEFAULT 3,
  offline_grace_hours INTEGER NOT NULL DEFAULT 168,
  promo_text TEXT NOT NULL DEFAULT '',
  is_active INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS user_licenses (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  plan_code TEXT NOT NULL REFERENCES license_plans(code),
  device_id TEXT NOT NULL,
  bound_device_hashes_json TEXT NOT NULL DEFAULT '[]',
  transfer_count INTEGER NOT NULL DEFAULT 0,
  activated_at INTEGER NOT NULL,
  expires_at INTEGER,
  last_verified_at INTEGER NOT NULL,
  offline_grace_until INTEGER NOT NULL,
  last_seen_client_clock INTEGER NOT NULL DEFAULT 0,
  is_revoked INTEGER NOT NULL DEFAULT 0,
  anomaly_flag INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS activation_codes (
  code_hash TEXT PRIMARY KEY,
  code_preview TEXT NOT NULL,
  plan_code TEXT NOT NULL,
  duration_days INTEGER NOT NULL,
  created_by TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  used_by TEXT,
  used_at INTEGER,
  is_revoked INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS payment_requests (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  username TEXT NOT NULL,
  plan_code TEXT NOT NULL,
  amount_vnd INTEGER NOT NULL,
  method TEXT NOT NULL,
  transfer_ref TEXT NOT NULL UNIQUE,
  campaign_id INTEGER,
  status TEXT NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
  note TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  resolved_by TEXT,
  resolved_at INTEGER
);

CREATE TABLE IF NOT EXISTS campaigns (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  target_url TEXT NOT NULL,
  steps_count INTEGER NOT NULL DEFAULT 2,
  reward_plan_code TEXT NOT NULL DEFAULT 'TRIAL',
  reward_days INTEGER NOT NULL DEFAULT 3,
  cooldown_hours INTEGER NOT NULL DEFAULT 24,
  is_active INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS plugins (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  version TEXT NOT NULL,
  description TEXT NOT NULL,
  author TEXT NOT NULL,
  category TEXT NOT NULL,
  sha256 TEXT NOT NULL,
  manifest_json TEXT NOT NULL,
  plugin_type TEXT NOT NULL DEFAULT 'DECLARATIVE',
  download_url TEXT NOT NULL DEFAULT '',
  signer_cert_sha256 TEXT NOT NULL DEFAULT '',
  is_revoked INTEGER NOT NULL DEFAULT 0,
  is_trusted INTEGER NOT NULL DEFAULT 0,
  is_enabled INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'PENDING',
  rejection_reason TEXT NOT NULL DEFAULT '',
  trust_level TEXT NOT NULL DEFAULT 'UNVERIFIED',
  license_type TEXT NOT NULL DEFAULT 'MIT',
  source_url TEXT NOT NULL DEFAULT '',
  permissions_json TEXT NOT NULL DEFAULT '[]',
  entrypoint TEXT NOT NULL DEFAULT '',
  signature_ed25519_b64 TEXT NOT NULL DEFAULT '',
  author_public_key_hex TEXT NOT NULL DEFAULT '',
  install_count INTEGER NOT NULL DEFAULT 0,
  rating_sum INTEGER NOT NULL DEFAULT 0,
  rating_count INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS plugin_reports (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  plugin_id TEXT NOT NULL,
  reporter_username TEXT NOT NULL,
  reason TEXT NOT NULL,
  details TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'TAKEDOWN', 'DISMISSED')),
  created_at INTEGER NOT NULL,
  resolved_by TEXT,
  resolved_at INTEGER
);

CREATE TABLE IF NOT EXISTS plugin_reviews (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  plugin_id TEXT NOT NULL,
  username TEXT NOT NULL,
  rating INTEGER NOT NULL CHECK (rating BETWEEN 1 AND 5),
  comment TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  UNIQUE (plugin_id, username)
);

CREATE TABLE IF NOT EXISTS idempotency_keys (
  idem_key TEXT PRIMARY KEY,
  actor TEXT NOT NULL,
  route TEXT NOT NULL,
  status_code INTEGER NOT NULL,
  response_json TEXT NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS schema_meta (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS ota_releases (
  channel TEXT PRIMARY KEY CHECK (channel IN ('Stable', 'Beta', 'Dev')),
  version TEXT NOT NULL,
  version_code INTEGER NOT NULL DEFAULT 1,
  min_version_code INTEGER NOT NULL DEFAULT 1,
  apk_url TEXT NOT NULL,
  apk_sha256 TEXT NOT NULL,
  termux_version TEXT NOT NULL,
  release_notes TEXT NOT NULL,
  is_paused INTEGER NOT NULL DEFAULT 0,
  rollout_pct INTEGER NOT NULL DEFAULT 100,
  is_mandatory INTEGER NOT NULL DEFAULT 0,
  published_at INTEGER NOT NULL,
  published_by TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS ai_policies (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  daily_free_quota INTEGER NOT NULL DEFAULT 30,
  daily_pro_quota INTEGER NOT NULL DEFAULT 500,
  allowed_providers_json TEXT NOT NULL,
  require_agent_risk_confirmation INTEGER NOT NULL DEFAULT 1,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS telemetry_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  platform TEXT NOT NULL,
  device_id TEXT NOT NULL,
  cpu_pct REAL NOT NULL DEFAULT 0,
  ram_pct REAL NOT NULL DEFAULT 0,
  battery_temp REAL NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS audit_logs (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  timestamp INTEGER NOT NULL,
  actor TEXT NOT NULL,
  action TEXT NOT NULL,
  target TEXT NOT NULL,
  details TEXT NOT NULL,
  severity TEXT NOT NULL DEFAULT 'INFO',
  prev_hash TEXT NOT NULL DEFAULT '',
  entry_hash TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS remote_config_state (
  env TEXT PRIMARY KEY CHECK (env IN ('production', 'staging')),
  config_version INTEGER NOT NULL DEFAULT 1,
  payload_json TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  updated_by TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS remote_config_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  env TEXT NOT NULL CHECK (env IN ('production', 'staging')),
  config_version INTEGER NOT NULL,
  payload_json TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  created_by TEXT NOT NULL,
  note TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS feature_flags (
  flag_key TEXT NOT NULL,
  env TEXT NOT NULL CHECK (env IN ('production', 'staging')),
  enabled INTEGER NOT NULL DEFAULT 1,
  kill_switch INTEGER NOT NULL DEFAULT 0,
  min_version_code INTEGER NOT NULL DEFAULT 1,
  rollout_pct INTEGER NOT NULL DEFAULT 100,
  target TEXT NOT NULL DEFAULT 'all',
  region TEXT NOT NULL DEFAULT 'ALL',
  description TEXT NOT NULL DEFAULT '',
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (flag_key, env)
);

CREATE TABLE IF NOT EXISTS user_dev_overrides (
  username TEXT PRIMARY KEY,
  dev_allowed INTEGER NOT NULL DEFAULT 1,
  updated_at INTEGER NOT NULL,
  updated_by TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS managed_links (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  slug TEXT NOT NULL,
  target_url TEXT NOT NULL,
  campaign TEXT NOT NULL DEFAULT '',
  source_tag TEXT NOT NULL DEFAULT 'direct',
  last_status TEXT NOT NULL DEFAULT 'UNCHECKED',
  last_http_code INTEGER NOT NULL DEFAULT 0,
  redirect_target TEXT NOT NULL DEFAULT '',
  last_checked_at INTEGER NOT NULL DEFAULT 0,
  click_count INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL,
  UNIQUE (owner_user_id, slug)
);

CREATE TABLE IF NOT EXISTS issued_api_keys (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  label TEXT NOT NULL,
  key_hash TEXT NOT NULL UNIQUE,
  key_preview TEXT NOT NULL,
  scope TEXT NOT NULL DEFAULT 'read',
  usage_limit INTEGER NOT NULL DEFAULT 0,
  usage_count INTEGER NOT NULL DEFAULT 0,
  expires_at INTEGER,
  is_revoked INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS social_watch_sources (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  platform TEXT NOT NULL,
  handle_or_label TEXT NOT NULL,
  feed_url TEXT NOT NULL,
  keywords_json TEXT NOT NULL DEFAULT '[]',
  last_post_title TEXT NOT NULL DEFAULT '',
  last_post_url TEXT NOT NULL DEFAULT '',
  last_post_at INTEGER NOT NULL DEFAULT 0,
  items_json TEXT NOT NULL DEFAULT '[]',
  is_paused INTEGER NOT NULL DEFAULT 0,
  last_error TEXT NOT NULL DEFAULT '',
  notes TEXT NOT NULL DEFAULT '',
  tags_json TEXT NOT NULL DEFAULT '[]',
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS system_flags (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  updated_by TEXT NOT NULL DEFAULT 'system'
);
"""


def now_ms() -> int:
    return int(time.time() * 1000)


class Database:
    def __init__(self, db_path: Path):
        self.db_path = db_path
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._init_schema()
        self.seed_defaults()

    def connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.db_path, timeout=15.0, isolation_level=None)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys=ON;")
        return conn

    def _init_schema(self) -> None:
        with self.connect() as conn:
            conn.execute("PRAGMA journal_mode=WAL;")
            conn.executescript(SCHEMA_SQL)
            for alter in (
                "ALTER TABLE user_licenses ADD COLUMN bound_device_hashes_json TEXT NOT NULL DEFAULT '[]'",
                "ALTER TABLE ota_releases ADD COLUMN min_version_code INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE ota_releases ADD COLUMN version_code INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE ota_releases ADD COLUMN rollout_pct INTEGER NOT NULL DEFAULT 100",
                "ALTER TABLE ota_releases ADD COLUMN is_mandatory INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE ota_releases ADD COLUMN signer_cert_sha256 TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE ota_releases ADD COLUMN size_bytes INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE ota_releases ADD COLUMN min_sdk INTEGER NOT NULL DEFAULT 26",
                "ALTER TABLE ota_releases ADD COLUMN manifest_json TEXT NOT NULL DEFAULT '{}'",
                "ALTER TABLE ota_releases ADD COLUMN last_verified_at INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE ota_releases ADD COLUMN last_verify_ok INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE ota_releases ADD COLUMN last_verify_detail TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN plugin_type TEXT NOT NULL DEFAULT 'DECLARATIVE'",
                "ALTER TABLE plugins ADD COLUMN download_url TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN signer_cert_sha256 TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN is_revoked INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE plugins ADD COLUMN status TEXT NOT NULL DEFAULT 'PENDING'",
                "ALTER TABLE plugins ADD COLUMN rejection_reason TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN trust_level TEXT NOT NULL DEFAULT 'UNVERIFIED'",
                "ALTER TABLE plugins ADD COLUMN license_type TEXT NOT NULL DEFAULT 'MIT'",
                "ALTER TABLE plugins ADD COLUMN source_url TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN permissions_json TEXT NOT NULL DEFAULT '[]'",
                "ALTER TABLE plugins ADD COLUMN entrypoint TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN signature_ed25519_b64 TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN author_public_key_hex TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE plugins ADD COLUMN install_count INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE plugins ADD COLUMN rating_sum INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE plugins ADD COLUMN rating_count INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE users ADD COLUMN totp_secret TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE users ADD COLUMN totp_enabled INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE users ADD COLUMN is_plugin_banned INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE audit_logs ADD COLUMN prev_hash TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE audit_logs ADD COLUMN entry_hash TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE social_watch_sources ADD COLUMN notes TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE social_watch_sources ADD COLUMN tags_json TEXT NOT NULL DEFAULT '[]'",
            ):
                try:
                    conn.execute(alter)
                except sqlite3.OperationalError:
                    pass
            conn.execute(
                "UPDATE plugins SET status='APPROVED' WHERE is_trusted=1 AND is_revoked=0 AND status='PENDING'"
            )
            conn.execute(
                "UPDATE plugins SET status='REVOKED' WHERE is_revoked=1 AND status!='REVOKED'"
            )
            conn.execute("INSERT OR REPLACE INTO schema_meta(key, value) VALUES ('schema_version', '2')")

    def seed_defaults(self) -> None:
        all_cats = json.dumps(["network", "security", "system", "ai", "developer", "file", "diagnostic", "privacy"])
        free_cats = json.dumps(["network", "system", "developer", "file", "diagnostic"])
        with self.connect() as conn:
            if conn.execute("SELECT 1 FROM license_plans WHERE code='FREE'").fetchone() is None:
                plans = [
                    ("FREE", "Miễn phí", "Free", 0, 0, free_cats, 1, 168, "Cơ bản • Hạn mức Free hàng ngày", 1),
                    ("TRIAL", "Dùng thử 7 ngày", "7-Day Trial", 0, 7, all_cats, 2, 168, "Lưu trữ nội bộ", 0),
                    ("MONTHLY", "Pro Hàng tháng", "Pro Monthly", 79000, 30, all_cats, 2, 168, "2 thiết bị • 7 ngày Offline Grace • AI & VPN DNS", 1),
                    ("YEARLY", "Pro Hàng năm", "Pro Yearly", 690000, 365, all_cats, 2, 168, "Tiết kiệm 27% • 2 thiết bị • 7 ngày Offline", 1),
                    ("LIFETIME", "Trọn đời (Legacy)", "Lifetime (Legacy)", 1990000, 0, all_cats, 2, 168, "Gói cũ", 0),
                ]
                conn.executemany(
                    """INSERT INTO license_plans(
                        code, name_vi, name_en, price_vnd, duration_days,
                        allowed_categories_json, max_device_transfers, offline_grace_hours, promo_text, is_active
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    plans,
                )

            if conn.execute("SELECT 1 FROM campaigns").fetchone() is None:
                conn.execute(
                    """INSERT INTO campaigns(name, target_url, steps_count, reward_plan_code, reward_days, cooldown_hours)
                       VALUES (?, ?, ?, ?, ?, ?)""",
                    ("Vuz Hub Link Campaign (Trial 3d)", "https://github.com/vu451/VuzTool-v2.1", 2, "TRIAL", 3, 24),
                )

            if conn.execute("SELECT 1 FROM ota_releases").fetchone() is None:
                ts = now_ms()
                rel_url = "https://github.com/vu451/VuzTool-v2.1/releases/latest"
                for ch, ver, notes in [
                    ("Stable", __version__, f"VZ TOOL ULTRA {__version__}: Liquid Glass UI, P0 Auth/HTTPS Diagnostics, Web Security Inspector, Authorized Load Tester & Lawful Link/Watchtower"),
                    ("Beta", f"{__version__}-beta", "Pre-release channel for VZ TOOL ULTRA Web Admin & Termux X11 validation"),
                    ("Dev", f"{__version__}-dev", "Nightly experimental build"),
                ]:
                    conn.execute(
                        """INSERT INTO ota_releases(channel, version, apk_url, apk_sha256, termux_version, release_notes, is_paused, published_at, published_by)
                           VALUES (?, ?, ?, ?, ?, ?, 0, ?, 'system')""",
                        (ch, ver, rel_url, "pending-ci-sha256", __version__, notes, ts),
                    )

            if conn.execute("SELECT 1 FROM ai_policies WHERE id=1").fetchone() is None:
                conn.execute(
                    """INSERT INTO ai_policies(id, daily_free_quota, daily_pro_quota, allowed_providers_json, require_agent_risk_confirmation, updated_at)
                       VALUES (1, 30, 500, ?, 1, ?)""",
                    (json.dumps(["firebase_ai", "gemini", "openai", "claude", "deepseek", "custom", "local"]), now_ms()),
                )

            if conn.execute("SELECT 1 FROM plugins").fetchone() is None:
                manifest = json.dumps({"action": "http_get_status", "url": "https://{{input}}"})
                conn.execute(
                    """INSERT INTO plugins(
                        id, name, version, description, author, category, sha256, manifest_json,
                        plugin_type, is_trusted, is_enabled, status, trust_level, license_type, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'DECLARATIVE', 1, 1, 'APPROVED', 'OFFICIAL', 'MIT', ?)""",
                    ("https_status_probe", "HTTPS Status Probe", "1.0.0", "Verify TLS/HTTP health for HTTPS domains", "Vuz Core", "network", sha256_hex(manifest), manifest, now_ms()),
                )

            default_remote_cfg = json.dumps(
                {
                    "developer_mode_allowed": True,
                    "ai_enabled": True,
                    "default_ai_model": "gemini-3.5-flash-lite",
                    "free_ai_daily_quota": 20,
                    "blocked_keywords": [],
                    "maintenance_message": "",
                }
            )
            ts_cfg = now_ms()
            for env_name in ("production", "staging"):
                if conn.execute("SELECT 1 FROM remote_config_state WHERE env=?", (env_name,)).fetchone() is None:
                    conn.execute(
                        """INSERT INTO remote_config_state(env, config_version, payload_json, updated_at, updated_by)
                           VALUES (?, 1, ?, ?, 'system')""",
                        (env_name, default_remote_cfg, ts_cfg),
                    )
                    conn.execute(
                        """INSERT INTO remote_config_history(env, config_version, payload_json, created_at, created_by, note)
                           VALUES (?, 1, ?, ?, 'system', 'Initial default remote configuration')""",
                        (env_name, default_remote_cfg, ts_cfg),
                    )
                if conn.execute("SELECT 1 FROM feature_flags WHERE env=?", (env_name,)).fetchone() is None:
                    default_flags = [
                        ("ai_assistant", env_name, 1, 0, 1, 100, "all", "ALL", "Enable everyday AI Assistant", ts_cfg),
                        ("daily_vault", env_name, 1, 0, 1, 100, "all", "ALL", "Enable encrypted Password Vault", ts_cfg),
                        ("developer_mode_unlock", env_name, 1, 0, 1, 100, "all", "ALL", "Allow 7-tap Developer Mode unlock", ts_cfg),
                        ("ota_self_update", env_name, 1, 0, 1, 100, "direct", "ALL", "Allow direct-channel self OTA check", ts_cfg),
                    ]
                    conn.executemany(
                        """INSERT INTO feature_flags(
                            flag_key, env, enabled, kill_switch, min_version_code, rollout_pct, target, region, description, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        default_flags,
                    )

    @staticmethod
    def _compute_audit_hash(prev_hash: str, ts: int, actor: str, action: str, target: str, details: str, severity: str) -> str:
        raw = f"{prev_hash}|{ts}|{actor}|{action}|{target}|{details}|{severity}"
        return sha256_hex(raw)

    def audit(self, actor: str, action: str, target: str, details: str, severity: str = "INFO") -> None:
        ts = now_ms()
        with self.connect() as conn:
            last = conn.execute("SELECT entry_hash FROM audit_logs ORDER BY id DESC LIMIT 1").fetchone()
            prev_hash = last["entry_hash"] if last and last["entry_hash"] else "GENESIS"
            entry_hash = self._compute_audit_hash(prev_hash, ts, actor, action, target, details, severity)
            conn.execute(
                """INSERT INTO audit_logs(timestamp, actor, action, target, details, severity, prev_hash, entry_hash)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                (ts, actor, action, target, details, severity, prev_hash, entry_hash),
            )

    def verify_audit_chain(self) -> Dict[str, Any]:
        with self.connect() as conn:
            rows = conn.execute(
                "SELECT id, timestamp, actor, action, target, details, severity, prev_hash, entry_hash FROM audit_logs ORDER BY id ASC"
            ).fetchall()
        expected_prev = "GENESIS"
        checked = 0
        for row in rows:
            checked += 1
            if not row["entry_hash"]:
                # Legacy row prior to hash-chain migration; reset anchor cleanly if unhashed
                expected_prev = "GENESIS"
                continue
            if row["prev_hash"] != expected_prev:
                return {"valid": False, "checked": checked, "broken_at_id": row["id"], "reason": "prev_hash mismatch"}
            expected = self._compute_audit_hash(
                row["prev_hash"],
                int(row["timestamp"]),
                row["actor"],
                row["action"],
                row["target"],
                row["details"],
                row["severity"],
            )
            if row["entry_hash"] != expected:
                return {"valid": False, "checked": checked, "broken_at_id": row["id"], "reason": "entry_hash tampered"}
            expected_prev = row["entry_hash"]
        return {"valid": True, "checked": checked, "broken_at_id": None, "head_hash": expected_prev}

    def bootstrap_super_admin(self, username: str, password: str) -> Dict[str, Any]:
        with self.connect() as conn:
            existing = conn.execute("SELECT id, username FROM users WHERE role='super_admin'").fetchone()
            if existing is not None:
                raise RuntimeError(f"Super Admin already initialized ({existing['username']}). Only one Super Admin is permitted.")
            codes = generate_recovery_codes(4)
            rec_hashes = json.dumps([sha256_hex(c) for c in codes])
            perms = json.dumps(list(ADMIN_PERMISSIONS))
            ts = now_ms()
            cur = conn.execute(
                """INSERT INTO users(username, pw_hash, role, permissions_json, recovery_hashes_json, created_at)
                   VALUES (?, ?, 'super_admin', ?, ?, ?)""",
                (username, hash_password(password), perms, rec_hashes, ts),
            )
            uid = cur.lastrowid
            conn.execute(
                """INSERT INTO user_licenses(user_id, plan_code, device_id, transfer_count, activated_at, expires_at, last_verified_at, offline_grace_until)
                   VALUES (?, 'LIFETIME', 'SERVER-MASTER', 0, ?, NULL, ?, ?)""",
                (uid, ts, ts, ts + 720 * 3600_000),
            )
        self.audit(username, "superadmin.bootstrap", username, "Single Super Admin initialized via server CLI/env", "INFO")
        return {"user_id": uid, "username": username, "recovery_codes": codes}

    def check_and_store_nonce(self, nonce: str, device_id: str, max_age_ms: int = 600_000) -> bool:
        ts = now_ms()
        with self.connect() as conn:
            conn.execute("DELETE FROM replay_nonces WHERE seen_at < ?", (ts - max_age_ms,))
            if conn.execute("SELECT 1 FROM replay_nonces WHERE nonce=?", (nonce,)).fetchone() is not None:
                return False
            conn.execute("INSERT INTO replay_nonces(nonce, device_id, seen_at) VALUES (?, ?, ?)", (nonce, device_id, ts))
            return True

    def get_flag(self, key: str, default: str = "") -> Dict[str, Any]:
        with self.connect() as conn:
            row = conn.execute(
                "SELECT key, value, updated_at, updated_by FROM system_flags WHERE key=?",
                (key,),
            ).fetchone()
        if row is None:
            return {"key": key, "value": default, "updated_at": 0, "updated_by": "system"}
        return dict(row)

    def set_flag(self, key: str, value: str, actor: str = "system") -> int:
        ts = now_ms()
        with self.connect() as conn:
            conn.execute(
                "INSERT OR REPLACE INTO system_flags(key, value, updated_at, updated_by) VALUES (?, ?, ?, ?)",
                (key, str(value), ts, actor),
            )
        return ts

    def is_emergency_locked(self) -> bool:
        return self.get_flag("emergency_lock", "0")["value"] == "1"
