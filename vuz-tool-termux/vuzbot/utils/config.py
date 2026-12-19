"""Configuration management, secret resolution, safe deep merge, and migration."""
from __future__ import annotations

import copy
import json
import os
import shutil
import time
from typing import Any, Callable, Dict, Optional, Tuple

from .. import SCHEMA_VERSION as _PKG_SCHEMA_VERSION

SCHEMA_VERSION = _PKG_SCHEMA_VERSION
HOME = os.environ.get("VUZBOT_HOME", os.path.expanduser("~/.vuztool/bot"))
CONFIG_PATH = os.path.join(HOME, "config.json")
STATE_PATH = os.path.join(HOME, "state.json")
PID_PATH = os.path.join(HOME, "bot.pid")
AUDIT_PATH = os.path.join(HOME, "audit.jsonl")
VAULT_PATH = os.path.join(HOME, "vault.enc")
HISTORY_DB_PATH = os.path.join(HOME, "history.db")
CACHE_DB_PATH = os.path.join(HOME, "ai_cache.db")
COST_DB_PATH = os.path.join(HOME, "ai_cost.db")
ZALO_TOKEN_PATH = os.path.join(HOME, "zalo_token.json")

SecretVaultGetter = Callable[[str], Optional[str]]

DEFAULT_CONFIG: Dict[str, Any] = {
    "schema_version": SCHEMA_VERSION,
    # Chỉ ID trong danh sách này mới được ra lệnh. "*" áp dụng cho mọi nền tảng.
    "owner_ids": {
        "telegram": [],
        "zalo": [],
        "discord": [],
        "matrix": [],
        "email": [],
        "sms": [],
        "webchat": [],
        "webhook": [],
        "*": [],
    },
    "ai": {
        "base_url": "http://127.0.0.1:20128/v1",
        "model": "auto",
        "api_key": "",  # Hỗ trợ "@env:NAME", "@file:/path", "@vault:NAME"
        "timeout": 60,
        "max_history": 8,
        "summarize_threshold": 16,
        "persona": "default",
        "cache_enabled": True,
        "cache_ttl_sec": 3600,
        "daily_token_limit": 200000,
        "daily_cost_limit": 1.0,
        "retry_attempts": 3,
        "system_prompt": (
            "Bạn là VuzBot, trợ lý của app VuzTool trên Android/Termux. "
            "Trả lời ngắn gọn, đúng ngôn ngữ người dùng đang dùng. "
            "Không bao giờ yêu cầu hoặc tiết lộ khóa, token, mật khẩu."
        ),
        "providers": [
            {
                "name": "local_router",
                "type": "openai_compatible",
                "base_url": "http://127.0.0.1:20128/v1",
                "model": "auto",
                "api_key": "",
                "priority": 10,
                "max_tokens": 1024,
                "cost_per_1k": 0.0,
                "timeout": 60,
                "enabled": True,
            },
        ],
    },
    "telegram": {
        "enabled": False,
        "token": "",
        "api_base": "https://api.telegram.org",
        "poll_timeout": 30,
    },
    "zalo": {
        "enabled": False,
        "app_id": "",
        "oa_secret_key": "",
        "oa_access_token": "",
        "oa_refresh_token": "",
        "verify_signature": True,
        "api_base": "https://openapi.zalo.me",
        "oauth_base": "https://oauth.zaloapp.com",
        "path": "/zalo/webhook",
    },
    "discord": {"enabled": False, "token": "", "allowed_channels": []},
    "matrix": {"enabled": False, "homeserver": "", "access_token": "", "user_id": ""},
    "email": {"enabled": False, "imap_host": "", "smtp_host": "", "user": "", "password": ""},
    "sms": {"enabled": False, "poll_interval": 15},
    "webchat": {"enabled": False, "path": "/chat"},
    "webhook": {
        "enabled": False,
        "secret": "",
        "path": "/hook",
        "notify_path": "/notify",
        "max_skew": 300,
    },
    "gateway": {"host": "127.0.0.1", "port": 8790},
    "tools": {
        "enabled": False,
        "timeout": 30,
        "commands": {
            "bridge_ping": {"cmd": "vuz --bridge-ping", "confirm": False, "desc": "Kiểm tra cầu nối Termux"},
            "kit_status": {"cmd": "vuz --kit-status --json", "confirm": False, "desc": "Trạng thái VuzKit"},
            "x11_status": {"cmd": "vuz --x11-status --json", "confirm": False, "desc": "Trạng thái Desktop X11"},
            "sys_diag": {"cmd": "vuz --diag --json", "confirm": False, "desc": "Chẩn đoán CPU/RAM/Pin"},
            "py_tools": {"cmd": "vuz --py-tools --json", "confirm": False, "desc": "Liệt kê công cụ Python"},
            "net_probe": {
                "cmd": "python3 ~/.vuztool/py_tools/net_probe.py --host cloudflare.com --json",
                "confirm": False,
                "desc": "Kiểm tra DNS/TLS/HTTP nhanh",
            },
            "kit_start": {"cmd": "vuz --kit-start", "confirm": True, "desc": "Bật VuzKit"},
            "kit_stop": {"cmd": "vuz --kit-stop", "confirm": True, "desc": "Tắt VuzKit"},
            "x11_stop": {"cmd": "vuz --x11-stop --json", "confirm": True, "desc": "Dừng và dọn Desktop X11"},
        },
    },
    "rate_limit": {"per_minute": 20, "per_day": 1000},
    "vault": {"enabled": True, "path": ""},
}


def get_home(home: Optional[str] = None) -> str:
    """Resolve the active VuzBot home directory respecting ``VUZBOT_HOME``."""
    return home or os.environ.get("VUZBOT_HOME", os.path.expanduser("~/.vuztool/bot"))


def ensure_home(home: Optional[str] = None) -> str:
    """Create the bot home directory with owner-only permissions (0o700)."""
    target = get_home(home)
    os.makedirs(target, exist_ok=True)
    try:
        os.chmod(target, 0o700)
    except OSError:
        pass
    return target


def write_private_json(path: str, data: Any) -> None:
    """Atomically write JSON with 0o600 permissions inside a 0o700 parent dir."""
    parent = os.path.dirname(os.path.abspath(path))
    if parent:
        os.makedirs(parent, exist_ok=True)
        try:
            os.chmod(parent, 0o700)
        except OSError:
            pass
    tmp = f"{path}.tmp.{os.getpid()}"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
    try:
        os.chmod(tmp, 0o600)
    except OSError:
        pass
    os.replace(tmp, path)


def resolve_secret(
    value: Any,
    vault_getter: Optional[SecretVaultGetter] = None,
) -> Any:
    """Resolve secret references: ``@env:NAME``, ``@file:/path``, ``@vault:NAME``.

    Plain values are returned unchanged. Missing references resolve to ``""``.
    """
    if not isinstance(value, str):
        return value
    if value.startswith("@env:"):
        return os.environ.get(value[5:].strip(), "")
    if value.startswith("@file:"):
        raw_path = os.path.expanduser(value[6:].strip())
        if not raw_path:
            return ""
        try:
            with open(raw_path, encoding="utf-8") as fh:
                return fh.read().strip()
        except OSError:
            return ""
    if value.startswith("@vault:"):
        name = value[7:].strip()
        if not name:
            return ""
        if vault_getter is not None:
            found = vault_getter(name)
            return "" if found is None else found
        # Lazy import to avoid circular dependency between config and vault.
        try:
            from ..security.vault import SecretVault

            passphrase = os.environ.get("VUZBOT_VAULT_PASSPHRASE", "")
            if not passphrase:
                return ""
            vault = SecretVault(passphrase=passphrase)
            found = vault.get(name)
            return "" if found is None else found
        except Exception:
            return ""
    return value


def deep_merge(base: Dict[str, Any], extra: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    """Deep-merge dictionaries without losing sibling keys.

    Unlike legacy v1.2, per-command entries inside ``tools.commands`` are merged
    key-by-key instead of overwriting the entire default dictionary. To disable
    a built-in command explicitly, set its value to ``None`` or ``{"enabled": False}``.
    """
    out = copy.deepcopy(base)
    if not isinstance(extra, dict):
        return out
    for k, v in extra.items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = deep_merge(out[k], v)
        else:
            out[k] = copy.deepcopy(v)
    return out


def _sync_default_provider(cfg: Dict[str, Any]) -> None:
    """Keep legacy ``ai.base_url/model/api_key`` synchronized with ``ai.providers``."""
    ai = cfg.setdefault("ai", {})
    providers = ai.get("providers")
    if not isinstance(providers, list) or not providers:
        ai["providers"] = [
            {
                "name": "local_router",
                "type": "openai_compatible",
                "base_url": ai.get("base_url", "http://127.0.0.1:20128/v1"),
                "model": ai.get("model", "auto"),
                "api_key": ai.get("api_key", ""),
                "priority": 10,
                "max_tokens": 1024,
                "cost_per_1k": 0.0,
                "timeout": ai.get("timeout", 60),
                "enabled": True,
            }
        ]
        return
    # If caller customized legacy base_url/model/api_key without changing providers,
    # mirror them onto the primary local_router entry so v1 configs keep working.
    first = providers[0]
    if isinstance(first, dict) and first.get("name") == "local_router":
        if ai.get("base_url") and first.get("base_url") == "http://127.0.0.1:20128/v1":
            first["base_url"] = ai["base_url"]
        if ai.get("model") and first.get("model") == "auto":
            first["model"] = ai["model"]
        if ai.get("api_key") and not first.get("api_key"):
            first["api_key"] = ai["api_key"]


def migrate_config(raw: Dict[str, Any], path: Optional[str] = None) -> Tuple[Dict[str, Any], bool, Optional[str]]:
    """Upgrade an older v1 config dict to ``SCHEMA_VERSION``.

    When ``path`` is supplied and migration occurred, creates a ``.bak`` backup
    before atomically writing the upgraded config.
    Returns ``(migrated_config, did_migrate, backup_path)``.
    """
    old_ver = int(raw.get("schema_version", 1) or 1)
    did_migrate = old_ver < SCHEMA_VERSION
    merged = deep_merge(DEFAULT_CONFIG, raw)
    merged["schema_version"] = SCHEMA_VERSION

    # Ensure disabled commands explicitly set to None are stripped cleanly.
    cmds = merged.get("tools", {}).get("commands", {})
    if isinstance(cmds, dict):
        merged["tools"]["commands"] = {
            name: spec for name, spec in cmds.items() if isinstance(spec, dict)
        }

    # Ensure legacy single-provider fields map into ai.providers list.
    if "providers" not in (raw.get("ai") or {}):
        merged["ai"]["providers"] = [
            {
                "name": "local_router",
                "type": "openai_compatible",
                "base_url": merged["ai"].get("base_url", "http://127.0.0.1:20128/v1"),
                "model": merged["ai"].get("model", "auto"),
                "api_key": merged["ai"].get("api_key", ""),
                "priority": 10,
                "max_tokens": 1024,
                "cost_per_1k": 0.0,
                "timeout": merged["ai"].get("timeout", 60),
                "enabled": True,
            }
        ]
    else:
        _sync_default_provider(merged)

    backup_path: Optional[str] = None
    if did_migrate and path and os.path.isfile(path):
        stamp = time.strftime("%Y%m%d%H%M%S")
        backup_path = f"{path}.v{old_ver}.{stamp}.bak"
        shutil.copy2(path, backup_path)
        try:
            os.chmod(backup_path, 0o600)
        except OSError:
            pass
        write_private_json(path, merged)

    return merged, did_migrate, backup_path


def load_config(path: Optional[str] = None, auto_migrate: bool = True) -> Dict[str, Any]:
    """Load config JSON, merge with defaults, and auto-migrate legacy schemas."""
    cfg_path = path or os.path.join(get_home(), "config.json")
    raw: Dict[str, Any] = {}
    if os.path.exists(cfg_path):
        with open(cfg_path, encoding="utf-8") as fh:
            loaded = json.load(fh)
            if not isinstance(loaded, dict):
                raise ValueError("Config JSON phải là object")
            raw = loaded
        if auto_migrate:
            migrated, _did, _bak = migrate_config(raw, path=cfg_path)
            return migrated
    merged = deep_merge(DEFAULT_CONFIG, raw)
    _sync_default_provider(merged)
    return merged
