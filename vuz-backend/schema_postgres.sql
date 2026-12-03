-- PostgreSQL Production Reference Schema for Vuz Tool Unified Backend

CREATE TABLE IF NOT EXISTS users (
  id BIGSERIAL PRIMARY KEY,
  username VARCHAR(32) NOT NULL UNIQUE,
  pw_hash TEXT NOT NULL,
  role VARCHAR(16) NOT NULL CHECK (role IN ('user', 'admin', 'super_admin')),
  permissions_json JSONB NOT NULL DEFAULT '[]'::jsonb,
  is_locked BOOLEAN NOT NULL DEFAULT FALSE,
  failed_attempts INT NOT NULL DEFAULT 0,
  lockout_until BIGINT NOT NULL DEFAULT 0,
  recovery_hashes_json JSONB NOT NULL DEFAULT '[]'::jsonb,
  created_at BIGINT NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_single_super_admin
  ON users(role) WHERE role = 'super_admin';

CREATE TABLE IF NOT EXISTS refresh_tokens (
  id BIGSERIAL PRIMARY KEY,
  user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  family_id VARCHAR(64) NOT NULL,
  token_hash CHAR(64) NOT NULL UNIQUE,
  device_id VARCHAR(64) NOT NULL,
  device_secret VARCHAR(128) NOT NULL,
  expires_at BIGINT NOT NULL,
  is_revoked BOOLEAN NOT NULL DEFAULT FALSE,
  replaced_by CHAR(64),
  created_at BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS user_licenses (
  id BIGSERIAL PRIMARY KEY,
  user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  plan_code VARCHAR(24) NOT NULL,
  device_id VARCHAR(64) NOT NULL,
  transfer_count INT NOT NULL DEFAULT 0,
  activated_at BIGINT NOT NULL,
  expires_at BIGINT,
  last_verified_at BIGINT NOT NULL,
  offline_grace_until BIGINT NOT NULL,
  last_seen_client_clock BIGINT NOT NULL DEFAULT 0,
  is_revoked BOOLEAN NOT NULL DEFAULT FALSE,
  anomaly_flag BOOLEAN NOT NULL DEFAULT FALSE
);
