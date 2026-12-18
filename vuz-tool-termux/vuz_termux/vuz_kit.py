#!/usr/bin/env python3
"""
VUZ AI KIT PRO v3.1 — Integrated Deep Architecture & Dark Neon TUI for Termux
Integrated cleanly with Vuz Tool (zero hardcoded API keys; uses ROUTER_KEY env, 9Router auto-detect, or user input).

Architecture:
  1. Theme & BoxRenderer    : 24-bit TrueColor Cyan/Purple Neon on Pure Black
  2. SystemTelemetry        : Device RAM, Battery, X11/Code/VNC status, CLI Audit
  3. ConfigStore            : Atomic JSON State (0o600), Env Sync, OpenCode Sync, Token Profiles, 9Router Key Auto-Detect
  4. RouterSupervisor       : Real TCP Probe, 9Router Live API Client, 4-Endpoint Diagnostic Test, Log Inspector
  5. WorkspaceEngine        : Space-safe Scanner, Prompt Detector, Token Estimator, Packer
  6. NeonDashboardApp       : 5-Tab Interactive TUI (LAUNCH / 9ROUTER / CONTEXT / SYSTEM / X11) + Headless CLI
"""

from __future__ import annotations

import argparse
import datetime
import json
import os
import re
import select
import shutil
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

try:
    import termios
    import tty
except ImportError:  # pragma: no cover - non-POSIX fallback
    termios = None  # type: ignore[assignment]
    tty = None  # type: ignore[assignment]


KIT_VERSION = "3.1.0"


# ==============================================================================
# 1. THEME & 24-BIT TRUECOLOR ANSI RENDERER
# ==============================================================================


class Theme:
    RESET = "\033[0m"
    BOLD = "\033[1m"
    DIM = "\033[2m"
    ITALIC = "\033[3m"
    REVERSE = "\033[7m"

    BG_BLACK = "\033[48;2;0;0;0m"
    BG_CARD = "\033[48;2;10;14;23m"
    BG_SELECT = "\033[48;2;22;33;54m"
    BG_CYAN_DIM = "\033[48;2;0;42;52m"
    BG_PURPLE_DIM = "\033[48;2;38;16;64m"

    CYAN = "\033[38;2;0;245;255m"
    CYAN_SOFT = "\033[38;2;103;232;249m"
    PURPLE = "\033[38;2;180;76;255m"
    PURPLE_SOFT = "\033[38;2;216;180;254m"
    WHITE = "\033[38;2;241;245;249m"
    GRAY = "\033[38;2;148;163;184m"
    MUTED = "\033[38;2;71;85;105m"

    GREEN = "\033[38;2;16;185;129m"
    AMBER = "\033[38;2;245;158;11m"
    RED = "\033[38;2;244;63;94m"

    ANSI_RE = re.compile(r"\033\[[0-9;]*m")

    @classmethod
    def strip_ansi(cls, text: str) -> str:
        return cls.ANSI_RE.sub("", text)

    @classmethod
    def visible_len(cls, text: str) -> int:
        return len(cls.strip_ansi(text))

    @classmethod
    def pad_right(cls, text: str, width: int) -> str:
        vlen = cls.visible_len(text)
        if vlen >= width:
            return cls.truncate(text, width)
        return text + (" " * (width - vlen))

    @classmethod
    def truncate(cls, text: str, max_width: int) -> str:
        if max_width <= 0:
            return ""
        if cls.visible_len(text) <= max_width:
            return text
        out: List[str] = []
        vis = 0
        i = 0
        n = len(text)
        target = max(1, max_width - 1)
        while i < n and vis < target:
            if text[i] == "\033":
                m = cls.ANSI_RE.match(text, i)
                if m:
                    out.append(m.group(0))
                    i = m.end()
                    continue
            out.append(text[i])
            vis += 1
            i += 1
        out.append("…" + cls.RESET)
        return "".join(out)


class BoxRenderer:
    """Renders soft rounded-corner neon cards calibrated for mobile terminal width."""

    def __init__(self, width: int):
        self.width = max(44, min(width, 96))
        self.inner = self.width - 2

    def top(self, title: str = "", badge: str = "", border_color: str = Theme.CYAN) -> str:
        if not title:
            return f"{border_color}╭{'─' * self.inner}╮{Theme.RESET}"
        t_str = f" {Theme.BOLD}{Theme.CYAN}{title}{Theme.RESET} "
        b_str = f" {badge} " if badge else ""
        used = Theme.visible_len(t_str) + Theme.visible_len(b_str) + 2
        fill = max(1, self.inner - used)
        return (
            f"{border_color}╭─{Theme.RESET}{t_str}"
            f"{border_color}{'─' * fill}{Theme.RESET}{b_str}"
            f"{border_color}─╮{Theme.RESET}"
        )

    def row(self, content: str = "", border_color: str = Theme.CYAN, bg: str = "") -> str:
        padded = Theme.pad_right(content, self.inner - 2)
        if bg:
            return f"{border_color}│{Theme.RESET}{bg} {padded} {Theme.RESET}{border_color}│{Theme.RESET}"
        return f"{border_color}│{Theme.RESET} {padded} {border_color}│{Theme.RESET}"

    def divider(self, label: str = "", border_color: str = Theme.MUTED) -> str:
        if not label:
            return f"{border_color}├{'─' * self.inner}┤{Theme.RESET}"
        l_str = f" {Theme.PURPLE_SOFT}{Theme.BOLD}{label}{Theme.RESET} "
        fill = max(1, self.inner - Theme.visible_len(l_str) - 1)
        return f"{border_color}├─{Theme.RESET}{l_str}{border_color}{'─' * fill}┤{Theme.RESET}"

    def bottom(self, hint: str = "", border_color: str = Theme.PURPLE) -> str:
        if not hint:
            return f"{border_color}╰{'─' * self.inner}╯{Theme.RESET}"
        h_str = f" {Theme.GRAY}{hint}{Theme.RESET} "
        fill = max(1, self.inner - Theme.visible_len(h_str) - 1)
        return f"{border_color}╰─{Theme.RESET}{h_str}{border_color}{'─' * fill}╯{Theme.RESET}"


# ==============================================================================
# 2. SYSTEM, X11 & CLI TELEMETRY
# ==============================================================================


class SystemTelemetry:
    CLI_SPECS = [
        ("claude", "Claude Code", "Deep multi-file refactor & test", "Termux / proot"),
        ("opencode", "OpenCode TUI", "Switch models mid-session", "Termux native"),
        ("gemini", "Gemini CLI", "Long-context repo analysis", "Termux native"),
        ("qwen", "Qwen Code", "Fast & lightweight agent", "Termux native"),
        ("codex", "Codex CLI", "OpenAI structured coding", "proot Ubuntu ARM64"),
        ("agy", "Antigravity", "Google agent ecosystem", "proot / Desktop"),
    ]

    @staticmethod
    def get_terminal_size() -> Tuple[int, int]:
        size = shutil.get_terminal_size(fallback=(60, 28))
        return size.columns, size.lines

    @staticmethod
    def get_ram_summary() -> str:
        try:
            meminfo: Dict[str, int] = {}
            with open("/proc/meminfo", "r", encoding="utf-8") as f:
                for line in f:
                    parts = line.split(":")
                    if len(parts) == 2:
                        val = parts[1].strip().split()[0]
                        meminfo[parts[0]] = int(val)
            total_gb = meminfo.get("MemTotal", 0) / (1024 * 1024)
            avail_gb = meminfo.get("MemAvailable", 0) / (1024 * 1024)
            used_gb = max(0.0, total_gb - avail_gb)
            return f"{used_gb:.1f}/{total_gb:.1f}GB"
        except Exception:
            return "N/A"

    @staticmethod
    def get_battery_pct() -> str:
        try:
            if not shutil.which("termux-battery-status"):
                return ""
            res = subprocess.run(
                ["termux-battery-status"],
                capture_output=True,
                text=True,
                timeout=1.2,
            )
            if res.returncode == 0 and res.stdout.strip():
                data = json.loads(res.stdout)
                pct = data.get("percentage")
                if pct is not None:
                    return f"{pct}%"
        except Exception:
            pass
        return ""

    @staticmethod
    def x11_status() -> Dict[str, bool]:
        def alive(pattern: str) -> bool:
            if not shutil.which("pgrep"):
                return False
            return subprocess.run(["pgrep", "-f", pattern], capture_output=True).returncode == 0

        code = False
        if shutil.which("tmux"):
            code = subprocess.run(["tmux", "has-session", "-t", "code"], capture_output=True).returncode == 0
        vnc = False
        try:
            with socket.create_connection(("127.0.0.1", 5901), timeout=0.2):
                vnc = True
        except OSError:
            pass
        return {"x11": alive("termux.x11") and alive("xfce4-session"), "code": code, "vnc": vnc}

    @classmethod
    def audit_clis(cls) -> List[Dict[str, Any]]:
        results = []
        for cmd, label, desc, runtime_note in cls.CLI_SPECS:
            path = shutil.which(cmd)
            results.append(
                {
                    "cmd": cmd,
                    "label": label,
                    "desc": desc,
                    "runtime": runtime_note,
                    "installed": bool(path),
                    "path": path or "Not installed",
                }
            )
        return results


# ==============================================================================
# 3. ATOMIC CONFIG & MULTI-TOOL SYNCHRONIZER
# ==============================================================================


class ConfigStore:
    PLACEHOLDER_KEYS = ("", "sk-key-9router-cua-ban", "sk-key-lay-tu-9router", "CHANGE_ME")

    TOKEN_PROFILES: Dict[str, Dict[str, Any]] = {
        "ultra-save": {
            "label": "Ultra-Save (-65% token)",
            "max_thinking": "0",
            "disable_traffic": "1",
            "desc": "Tat thinking ngam, tat telemetry, toi uu goi tiet kiem",
        },
        "balanced": {
            "label": "Balanced (2048 thinking)",
            "max_thinking": "2048",
            "disable_traffic": "1",
            "desc": "Suy luan ngan gon cho bug trung binh",
        },
        "deep-think": {
            "label": "Deep-Think (8192 thinking)",
            "max_thinking": "8192",
            "disable_traffic": "1",
            "desc": "Phan tich kien truc sau, ton nhieu output token",
        },
    }

    DEFAULT_MODELS = [
        "auto-code",
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "apihub/claude-sonnet-4-6",
        "kr/claude-sonnet-4.5",
        "qw/qwen3-coder-plus",
    ]

    def __init__(self, kit_dir: Optional[Path] = None, opencode_config: Optional[Path] = None):
        self.kit_dir = Path(kit_dir) if kit_dir else Path.home() / ".ai-kit"
        self.state_file = self.kit_dir / "state.json"
        self.env_file = self.kit_dir / "env.sh"
        self.x11_conf = self.kit_dir / "x11.conf"
        self.export_dir = self.kit_dir / "exports"
        self.opencode_config = (
            Path(opencode_config)
            if opencode_config
            else Path.home() / ".config" / "opencode" / "opencode.json"
        )
        self.kit_dir.mkdir(parents=True, exist_ok=True)
        self.export_dir.mkdir(parents=True, exist_ok=True)
        self.state = self._load_or_init()

    @classmethod
    def _sanitize_router_key(cls, raw: str) -> str:
        val = (raw or "").strip()
        if val in cls.PLACEHOLDER_KEYS:
            return ""
        return val

    def _default_state(self) -> Dict[str, Any]:
        existing_key = self._sanitize_router_key(os.environ.get("ROUTER_KEY", ""))
        return {
            "router_host": "127.0.0.1",
            "router_port": 20128,
            "router_key": existing_key,
            "default_model": os.environ.get("DEFAULT_MODEL", "auto-code") or "auto-code",
            "token_profile": "ultra-save",
            "custom_models": list(self.DEFAULT_MODELS),
            "bookmarks": [
                {"name": "Vuz Tool (Termux Home)", "path": str(Path.home() / "VuzTool")},
                {"name": "Vuz Tool (SDCard)", "path": "/sdcard/Vz Tool"},
                {"name": "Downloads", "path": "/sdcard/Download"},
            ],
            "recent_dirs": [],
            "last_prompt_file": "",
        }

    def _load_or_init(self) -> Dict[str, Any]:
        default = self._default_state()
        if not self.state_file.exists():
            self.save(default)
            return default
        try:
            loaded = json.loads(self.state_file.read_text(encoding="utf-8"))
            if not isinstance(loaded, dict):
                raise ValueError("Invalid state format")
            for k, v in default.items():
                loaded.setdefault(k, v)
            return loaded
        except Exception:
            self.save(default)
            return default

    def save(self, new_state: Optional[Dict[str, Any]] = None) -> None:
        if new_state is not None:
            self.state = new_state
        self._atomic_write_json(self.state_file, self.state)
        self._sync_env_file()
        self._sync_opencode_config()

    def has_key(self) -> bool:
        k = self._sanitize_router_key(str(self.state.get("router_key", "")))
        return len(k) >= 8

    def set_key(self, key: str) -> None:
        self.state["router_key"] = self._sanitize_router_key(key)
        self.save()

    @staticmethod
    def _find_api_keys(node: Any) -> List[str]:
        found: List[str] = []
        if isinstance(node, dict):
            for k, v in node.items():
                if k == "apiKeys" and isinstance(v, list):
                    for it in v:
                        if isinstance(it, dict) and isinstance(it.get("key"), str):
                            if it.get("isActive", True):
                                found.append(it["key"])
                else:
                    found.extend(ConfigStore._find_api_keys(v))
        elif isinstance(node, list):
            for it in node:
                found.extend(ConfigStore._find_api_keys(it))
        return found

    @classmethod
    def detect_router_key(cls, home_dir: Optional[Path] = None) -> str:
        """Best-effort read of 9Router API key from local JSON/SQLite stores (returns '' if unavailable)."""
        home = Path(home_dir) if home_dir else Path.home()
        cands = [
            home / ".9router" / "db.json",
            home / ".9router" / "data.json",
            home / ".config" / "9router" / "db.json",
            home / ".local" / "share" / "9router" / "db.json",
        ]
        for p in cands:
            try:
                if p.exists():
                    with open(p, "r", encoding="utf-8") as f:
                        keys = cls._find_api_keys(json.load(f))
                    for k in keys:
                        clean = cls._sanitize_router_key(k)
                        if len(clean) >= 8:
                            return clean
            except Exception:
                continue

        base = home / ".9router"
        files: List[Path] = []
        try:
            for pat in ("*.sqlite", "*.sqlite3", "*.db"):
                files.extend(base.glob(pat))
        except Exception:
            pass
        for p in files:
            try:
                con = sqlite3.connect(f"file:{p}?mode=ro", uri=True, timeout=1)
                try:
                    tabs = [r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")]
                    for t in tabs:
                        if t.lower().replace("_", "") not in ("apikeys", "apikey"):
                            continue
                        cols = [r[1] for r in con.execute(f'PRAGMA table_info("{t}")')]
                        if "key" not in cols:
                            continue
                        for (k,) in con.execute(f'SELECT key FROM "{t}"'):
                            if isinstance(k, str):
                                clean = cls._sanitize_router_key(k)
                                if len(clean) >= 8:
                                    return clean
                finally:
                    con.close()
            except Exception:
                continue
        return ""

    def read_x11_conf(self) -> Dict[str, str]:
        conf = {"GPU": "off", "DPI": "120"}
        try:
            for ln in self.x11_conf.read_text(encoding="utf-8").splitlines():
                if "=" in ln:
                    k, v = ln.split("=", 1)
                    conf[k.strip()] = v.strip()
        except Exception:
            pass
        return conf

    @staticmethod
    def _atomic_write_json(target: Path, data: Dict[str, Any]) -> None:
        target.parent.mkdir(parents=True, exist_ok=True)
        fd, tmp_path = tempfile.mkstemp(dir=str(target.parent), prefix=".tmp_")
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump(data, f, indent=2, ensure_ascii=False)
            os.replace(tmp_path, target)
            try:
                os.chmod(target, 0o600)
            except OSError:
                pass
        except Exception:
            if os.path.exists(tmp_path):
                os.unlink(tmp_path)
            raise

    @staticmethod
    def _sh_quote(val: str) -> str:
        return "'" + str(val).replace("'", "'\"'\"'") + "'"

    def _sync_env_file(self) -> None:
        host = self.state.get("router_host", "127.0.0.1")
        port = int(self.state.get("router_port", 20128))
        key = self.state.get("router_key", "")
        model = self.state.get("default_model", "auto-code")
        prof_id = self.state.get("token_profile", "ultra-save")
        prof = self.TOKEN_PROFILES.get(prof_id, self.TOKEN_PROFILES["ultra-save"])

        base_url = f"http://{host}:{port}"
        v1_url = f"{base_url}/v1"

        lines = [
            "# Auto-generated by Vuz AI Kit Pro - Do not edit manually",
            "export USE_BUILTIN_RIPGREP=0",
            f"export ROUTER_KEY={self._sh_quote(key)}",
            f"export DEFAULT_MODEL={self._sh_quote(model)}",
            f"export ANTHROPIC_BASE_URL={self._sh_quote(base_url)}",
            f"export ANTHROPIC_AUTH_TOKEN={self._sh_quote(key)}",
            f"export ANTHROPIC_MODEL={self._sh_quote(model)}",
            f"export ANTHROPIC_SMALL_FAST_MODEL={self._sh_quote(model)}",
            f"export MAX_THINKING_TOKENS={self._sh_quote(prof['max_thinking'])}",
            f"export CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC={self._sh_quote(prof['disable_traffic'])}",
            "export DISABLE_AUTOUPDATER='1'",
            f"export GOOGLE_GEMINI_BASE_URL={self._sh_quote(base_url)}",
            f"export OPENAI_BASE_URL={self._sh_quote(v1_url)}",
            f"export OPENAI_MODEL={self._sh_quote(model)}",
        ]
        if key:
            lines.append(f"export GEMINI_API_KEY={self._sh_quote(key)}")
            lines.append(f"export OPENAI_API_KEY={self._sh_quote(key)}")

        fd, tmp_path = tempfile.mkstemp(dir=str(self.kit_dir), prefix=".env_")
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                f.write("\n".join(lines) + "\n")
            os.replace(tmp_path, self.env_file)
            try:
                os.chmod(self.env_file, 0o600)
            except OSError:
                pass
        except Exception:
            if os.path.exists(tmp_path):
                os.unlink(tmp_path)
            raise

    def _sync_opencode_config(self) -> None:
        host = self.state.get("router_host", "127.0.0.1")
        port = int(self.state.get("router_port", 20128))
        default_model = self.state.get("default_model", "auto-code")
        models_dict: Dict[str, Dict[str, str]] = {}
        all_models = list(dict.fromkeys([default_model] + self.state.get("custom_models", [])))
        for m in all_models:
            models_dict[m] = {"name": f"{m} (9Router)"}

        cfg = {
            "$schema": "https://opencode.ai/config.json",
            "model": f"9router/{default_model}",
            "provider": {
                "9router": {
                    "npm": "@ai-sdk/openai-compatible",
                    "name": "9Router",
                    "options": {
                        "baseURL": f"http://{host}:{port}/v1",
                        "apiKey": "{env:ROUTER_KEY}",
                    },
                    "models": models_dict,
                }
            },
        }
        self._atomic_write_json(self.opencode_config, cfg)

    def add_recent_dir(self, path_str: str) -> None:
        recents = [p for p in self.state.get("recent_dirs", []) if p != path_str]
        recents.insert(0, path_str)
        self.state["recent_dirs"] = recents[:6]
        self.save()


# ==============================================================================
# 4. 9ROUTER PROCESS SUPERVISOR & LIVE API CLIENT
# ==============================================================================


class RouterSupervisor:
    SESSION_NAME = "9r"

    def __init__(self, config: ConfigStore):
        self.config = config

    @property
    def host(self) -> str:
        return str(self.config.state.get("router_host", "127.0.0.1"))

    @property
    def port(self) -> int:
        return int(self.config.state.get("router_port", 20128))

    @property
    def base_url(self) -> str:
        return f"http://{self.host}:{self.port}"

    def is_port_open(self, timeout: float = 0.35) -> bool:
        try:
            with socket.create_connection((self.host, self.port), timeout=timeout):
                return True
        except OSError:
            return False

    def has_tmux_session(self) -> bool:
        if not shutil.which("tmux"):
            return False
        res = subprocess.run(["tmux", "has-session", "-t", self.SESSION_NAME], capture_output=True)
        return res.returncode == 0

    def ensure_running(self) -> Tuple[bool, str]:
        if self.is_port_open():
            return True, f"Online ({self.host}:{self.port})"
        if shutil.which("termux-wake-lock"):
            subprocess.run(["termux-wake-lock"], capture_output=True)
        if not shutil.which("9router"):
            return False, "Chua cai 9router (npm i -g 9router)"
        if not shutil.which("tmux"):
            return False, "Chua cai tmux (pkg install tmux -y)"

        if self.has_tmux_session():
            subprocess.run(["tmux", "kill-session", "-t", self.SESSION_NAME], capture_output=True)

        subprocess.run(
            ["tmux", "new-session", "-d", "-s", self.SESSION_NAME, "9router --no-browser"],
            capture_output=True,
        )
        for _ in range(12):
            time.sleep(0.25)
            if self.is_port_open(timeout=0.25):
                return True, f"Started ({self.host}:{self.port})"
        return False, "Khoi dong that bai - kiem tra tab Log"

    def stop(self) -> str:
        if shutil.which("tmux"):
            subprocess.run(["tmux", "kill-session", "-t", self.SESSION_NAME], capture_output=True)
        subprocess.run(["pkill", "-f", "9router"], capture_output=True)
        if shutil.which("termux-wake-unlock"):
            subprocess.run(["termux-wake-unlock"], capture_output=True)
        return "Da tat han 9Router & giai phong wake-lock."

    def capture_logs(self, lines: int = 16) -> List[str]:
        if not self.has_tmux_session():
            return ["[9Router hien dang OFF - bam 'r' de bat server]"]
        res = subprocess.run(
            ["tmux", "capture-pane", "-pt", self.SESSION_NAME, "-S", f"-{lines}"],
            capture_output=True,
            text=True,
        )
        if res.returncode != 0:
            return ["[Khong doc duoc log tu tmux]"]
        raw = [ln.rstrip() for ln in res.stdout.splitlines() if ln.strip()]
        return raw[-lines:] if raw else ["[Chua co log moi]"]

    def probe_api(self) -> Dict[str, Any]:
        if not self.is_port_open():
            return {"ok": False, "status": "OFFLINE", "latency_ms": 0, "models": [], "error": f"Port {self.port} closed"}

        url = f"{self.base_url}/v1/models"
        key = str(self.config.state.get("router_key", "") or "")
        headers = {"Accept": "application/json"}
        if key:
            headers["Authorization"] = f"Bearer {key}"
        req = urllib.request.Request(url, headers=headers)
        t0 = time.perf_counter()
        try:
            with urllib.request.urlopen(req, timeout=2.0) as resp:
                latency = int((time.perf_counter() - t0) * 1000)
                payload = json.loads(resp.read().decode("utf-8", errors="replace"))
                items = payload.get("data", []) if isinstance(payload, dict) else []
                model_ids = [m.get("id") for m in items if isinstance(m, dict) and m.get("id")]
                return {
                    "ok": True,
                    "status": "AUTHENTICATED" if key else "ONLINE_NO_KEY",
                    "latency_ms": latency,
                    "models": model_ids,
                    "error": "",
                }
        except urllib.error.HTTPError as e:
            latency = int((time.perf_counter() - t0) * 1000)
            msg = "Sai / Thieu ROUTER_KEY (401)" if e.code == 401 else f"HTTP {e.code}"
            return {"ok": False, "status": "KEY ERROR", "latency_ms": latency, "models": [], "error": msg}
        except Exception as e:
            return {"ok": False, "status": "UNREACHABLE", "latency_ms": 0, "models": [], "error": str(e)[:40]}

    def probe_all_endpoints(self, timeout: float = 15.0) -> Dict[str, Any]:
        """Run 4-endpoint diagnostic matrix against active 9Router."""
        key = str(self.config.state.get("router_key", "")).strip()
        model = str(self.config.state.get("default_model", "auto-code") or "auto-code")
        if not self.config.has_key():
            return {
                "ok": False,
                "error": "NO_ROUTER_KEY",
                "diagnosis": "Chua co ROUTER_KEY -> chay: ai key",
                "endpoints": [],
            }
        if not self.is_port_open():
            return {
                "ok": False,
                "error": "ROUTER_OFFLINE",
                "diagnosis": "9Router dang tat -> chay: ai on",
                "endpoints": [],
            }

        def call(method: str, path: str, headers: Dict[str, str], body: Optional[Dict[str, Any]] = None) -> Tuple[int, str, int]:
            data = json.dumps(body).encode("utf-8") if body is not None else None
            hdrs = {"Accept": "application/json"}
            if body is not None:
                hdrs["Content-Type"] = "application/json"
            hdrs.update(headers)
            req = urllib.request.Request(self.base_url + path, data=data, headers=hdrs, method=method)
            t0 = time.perf_counter()
            try:
                with urllib.request.urlopen(req, timeout=timeout) as r:
                    return r.status, r.read().decode("utf-8", errors="replace"), int((time.perf_counter() - t0) * 1000)
            except urllib.error.HTTPError as e:
                return e.code, e.read().decode("utf-8", errors="replace"), int((time.perf_counter() - t0) * 1000)
            except Exception as e:
                return 0, str(e), int((time.perf_counter() - t0) * 1000)

        def brief(txt: str) -> str:
            try:
                j = json.loads(txt)
                if isinstance(j, dict) and "error" in j:
                    err = j["error"]
                    return str(err.get("message", err) if isinstance(err, dict) else err)[:90]
            except Exception:
                pass
            return " ".join(txt.split())[:90]

        chat_body = {"model": model, "max_tokens": 16, "stream": False, "messages": [{"role": "user", "content": "hi"}]}
        gem_body = {"contents": [{"role": "user", "parts": [{"text": "hi"}]}]}
        specs = [
            ("OpenAI /v1/models (Bearer)", "GET", "/v1/models", {"Authorization": f"Bearer {key}"}, None),
            ("OpenAI /v1/chat/completions (Bearer)", "POST", "/v1/chat/completions", {"Authorization": f"Bearer {key}"}, chat_body),
            ("Claude /v1/messages (x-api-key)", "POST", "/v1/messages", {"x-api-key": key, "anthropic-version": "2023-06-01"}, chat_body),
            ("Gemini generateContent (x-goog-api-key)", "POST", f"/v1beta/models/{model}:generateContent", {"x-goog-api-key": key}, gem_body),
        ]
        results: List[Dict[str, Any]] = []
        for label, method, path, headers, body in specs:
            code, txt, latency = call(method, path, headers, body)
            ok = 200 <= code < 300
            results.append(
                {
                    "label": label,
                    "method": method,
                    "path": path,
                    "status_code": code,
                    "ok": ok,
                    "latency_ms": latency,
                    "detail": "" if ok else brief(txt),
                }
            )

        r_ok = [bool(r["ok"]) for r in results]
        if not r_ok[0] and not r_ok[1]:
            diag = "Key bi tu choi o /v1: lay lai key trong dashboard 9Router roi chay 'ai key'."
        elif r_ok[1] and not r_ok[3]:
            diag = "/v1 OK nhung route Gemini that bai: dung 'ai opencode' / 'ai claude' / 'ai qwen' (di qua /v1)."
        elif r_ok[0] and not r_ok[1]:
            diag = f"Key hop le nhung model '{model}' loi: doi model hoac kiem tra provider trong 9Router."
        elif all(r_ok):
            diag = "Tat ca 4 endpoint OK."
        else:
            diag = "Mot so endpoint loi — xem chi tiet tung dong."

        return {
            "ok": all(r_ok),
            "base_url": self.base_url,
            "model": model,
            "endpoints": results,
            "diagnosis": diag,
        }


# ==============================================================================
# 5. WORKSPACE INSPECTOR, PROMPT DETECTOR & CONTEXT PACKER
# ==============================================================================


class WorkspaceEngine:
    IGNORE_DIRS = {
        ".git", ".gradle", "build", "node_modules", "__pycache__",
        ".idea", ".vscode", ".cxx", "dist", "out", ".next", "venv", ".venv",
    }
    CODE_EXTS = {
        ".py", ".kt", ".java", ".xml", ".gradle", ".kts", ".js", ".ts",
        ".tsx", ".jsx", ".html", ".css", ".json", ".sh", ".sql", ".yaml", ".yml",
    }

    @classmethod
    def resolve_best_dir(cls, raw_path: str) -> Optional[Path]:
        p = Path(raw_path).expanduser()
        if not p.exists() or not p.is_dir():
            return None
        try:
            children = [c for c in p.iterdir() if not c.name.startswith(".")]
            if len(children) == 1 and children[0].is_dir():
                return children[0]
        except PermissionError:
            pass
        return p

    @classmethod
    def discover_projects(cls, bookmarks: List[Dict[str, str]]) -> List[Dict[str, str]]:
        found: List[Dict[str, str]] = []
        seen: set[str] = set()

        for bm in bookmarks:
            resolved = cls.resolve_best_dir(bm["path"])
            if resolved:
                key = str(resolved)
                if key not in seen:
                    seen.add(key)
                    found.append({"name": bm["name"], "path": key, "tag": "PIN"})

        scan_roots = [Path("/sdcard/Vz Tool"), Path("/sdcard/Download"), Path.home()]
        for root in scan_roots:
            if not root.exists() or not root.is_dir():
                continue
            try:
                for entry in sorted(root.iterdir(), key=lambda x: x.name.lower()):
                    if not entry.is_dir() or entry.name.startswith("."):
                        continue
                    if entry.name in {"storage", "kali-arm64", "Android", "DCIM", "Pictures", "Music"}:
                        continue
                    resolved = cls.resolve_best_dir(str(entry)) or entry
                    key = str(resolved)
                    if key not in seen:
                        seen.add(key)
                        found.append({"name": resolved.name, "path": key, "tag": "SCAN"})
            except PermissionError:
                continue
        return found[:18]

    @classmethod
    def inspect_dir(cls, target_dir: Path) -> Dict[str, Any]:
        info: Dict[str, Any] = {
            "path": str(target_dir),
            "name": target_dir.name,
            "stack": "General / Mixed",
            "file_count": 0,
            "total_bytes": 0,
            "est_tokens": 0,
            "prompts": [],
            "has_claudeignore": (target_dir / ".claudeignore").exists(),
        }
        if not target_dir.exists() or not target_dir.is_dir():
            return info

        if (target_dir / "build.gradle").exists() or (target_dir / "build.gradle.kts").exists() or (target_dir / "app").is_dir():
            info["stack"] = "Android / Gradle"
        elif (target_dir / "package.json").exists():
            info["stack"] = "Node.js / Web"
        elif any(target_dir.glob("*.py")):
            info["stack"] = "Python / Termux"

        prompts: List[Tuple[float, str, int]] = []
        try:
            for item in target_dir.iterdir():
                if item.is_file() and item.suffix.lower() == ".md":
                    st = item.stat()
                    prompts.append((st.st_mtime, item.name, st.st_size))
            if target_dir.parent != target_dir:
                for item in target_dir.parent.iterdir():
                    if item.is_file() and item.suffix.lower() == ".md" and "PROMPT" in item.name.upper():
                        st = item.stat()
                        prompts.append((st.st_mtime, f"../{item.name}", st.st_size))
        except PermissionError:
            pass

        prompts.sort(key=lambda x: x[0], reverse=True)
        info["prompts"] = [
            {"name": name, "kb": round(sz / 1024, 1), "tokens": int(sz / 3.8)}
            for _, name, sz in prompts[:6]
        ]

        file_count = 0
        total_bytes = 0
        for root, dirs, files in os.walk(target_dir):
            dirs[:] = [d for d in dirs if d not in cls.IGNORE_DIRS and not d.startswith(".")]
            for fn in files:
                fp = Path(root) / fn
                if fp.suffix.lower() in cls.CODE_EXTS:
                    try:
                        sz = fp.stat().st_size
                        if sz <= 512_000:
                            file_count += 1
                            total_bytes += sz
                    except OSError:
                        pass
            if file_count >= 400:
                break

        info["file_count"] = file_count
        info["total_bytes"] = total_bytes
        info["est_tokens"] = int(total_bytes / 3.8)
        return info

    @classmethod
    def generate_claudeignore(cls, target_dir: Path) -> Path:
        ignore_file = target_dir / ".claudeignore"
        rules = [
            "# Generated by Vuz AI Kit Pro",
            "build/",
            ".gradle/",
            ".cxx/",
            ".git/",
            ".idea/",
            "node_modules/",
            "__pycache__/",
            "*.apk",
            "*.aab",
            "*.dex",
            "*.so",
            "*.zip",
            "*.tar.gz",
            "*.png",
            "*.jpg",
            "*.webp",
            "*.ttf",
            "*.mp3",
            "*.mp4",
            "*.db",
            "*.sqlite",
        ]
        ignore_file.write_text("\n".join(rules) + "\n", encoding="utf-8")
        return ignore_file

    @classmethod
    def pack_project_context(cls, target_dir: Path, out_file: Path) -> Tuple[int, int]:
        """Merges clean project source files into a single structured text file."""
        packed_files = 0
        total_chars = 0
        out_file.parent.mkdir(parents=True, exist_ok=True)
        with open(out_file, "w", encoding="utf-8") as out:
            out.write(f"# VUZ AI KIT CONTEXT PACK | PROJECT: {target_dir.name}\n")
            out.write(f"# GENERATED: {datetime.datetime.now().isoformat(timespec='seconds')}\n\n")
            for root, dirs, files in os.walk(target_dir):
                dirs[:] = sorted([d for d in dirs if d not in cls.IGNORE_DIRS and not d.startswith(".")])
                for fn in sorted(files):
                    fp = Path(root) / fn
                    if fp.suffix.lower() not in cls.CODE_EXTS:
                        continue
                    try:
                        if fp.stat().st_size > 150_000:
                            continue
                        rel = fp.relative_to(target_dir)
                        content = fp.read_text(encoding="utf-8", errors="replace")
                        block = f"\n{'=' * 60}\nFILE: {rel}\n{'=' * 60}\n{content}\n"
                        out.write(block)
                        packed_files += 1
                        total_chars += len(block)
                    except OSError:
                        continue
        return packed_files, int(total_chars / 3.8)


# ==============================================================================
# 6. INTERACTIVE 5-TAB DARK NEON TUI CONTROLLER
# ==============================================================================


class RawKeyboard:
    """Non-blocking terminal reader supporting Arrow Keys, Enter, Esc, and single-char hotkeys."""

    @staticmethod
    def read_key() -> str:
        if termios is None or tty is None:
            return sys.stdin.read(1)
        fd = sys.stdin.fileno()
        old = termios.tcgetattr(fd)
        try:
            tty.setraw(fd)
            ch = os.read(fd, 1)
            if not ch:
                return ""
            if ch == b"\x1b":
                r, _, _ = select.select([fd], [], [], 0.05)
                if r:
                    seq = os.read(fd, 4)
                    if seq.startswith(b"[A"):
                        return "UP"
                    if seq.startswith(b"[B"):
                        return "DOWN"
                    if seq.startswith(b"[C"):
                        return "RIGHT"
                    if seq.startswith(b"[D"):
                        return "LEFT"
                return "ESC"
            if ch in (b"\r", b"\n"):
                return "ENTER"
            if ch == b"\t":
                return "TAB"
            if ch in (b"\x7f", b"\x08"):
                return "BACKSPACE"
            if ch == b"\x03":
                return "CTRL_C"
            return ch.decode("utf-8", errors="ignore")
        finally:
            termios.tcsetattr(fd, termios.TCSADRAIN, old)


class NeonDashboardApp:
    TABS = [
        ("1", "LAUNCH"),
        ("2", "9ROUTER"),
        ("3", "CONTEXT"),
        ("4", "SYSTEM"),
        ("5", "X11"),
    ]

    def __init__(self, action_file: Optional[str] = None, config: Optional[ConfigStore] = None):
        self.action_file = action_file
        self.config = config or ConfigStore()
        self.router = RouterSupervisor(self.config)
        self.current_dir = Path.cwd()
        self.active_tab = 0
        self.cursor = 0
        self.status_msg = "Dung phim mui ten [↑↓←→] + Enter hoac bam phim tat nhanh."
        self.status_tone = Theme.CYAN_SOFT
        self.selected_prompt: Optional[str] = None

        self.api_health: Dict[str, Any] = {"ok": False, "status": "CHECKING", "latency_ms": 0, "models": [], "error": ""}
        self.projects: List[Dict[str, str]] = []
        self.dir_info: Dict[str, Any] = {}
        self.cli_audit: List[Dict[str, Any]] = []
        self.ram_str = SystemTelemetry.get_ram_summary()
        self.bat_str = SystemTelemetry.get_battery_pct()
        self.x11: Dict[str, bool] = {"x11": False, "code": False, "vnc": False}

    def refresh_all(self, auto_start_router: bool = False) -> None:
        if auto_start_router:
            ok, msg = self.router.ensure_running()
            if not ok:
                self.set_status(msg, Theme.AMBER)
        self.api_health = self.router.probe_api()
        live_models = self.api_health.get("models", [])
        if live_models:
            merged = list(dict.fromkeys(self.config.state.get("custom_models", []) + live_models))
            if merged != self.config.state.get("custom_models"):
                self.config.state["custom_models"] = merged
                self.config.save()
        self.projects = WorkspaceEngine.discover_projects(self.config.state.get("bookmarks", []))
        self.dir_info = WorkspaceEngine.inspect_dir(self.current_dir)
        self.cli_audit = SystemTelemetry.audit_clis()
        self.ram_str = SystemTelemetry.get_ram_summary()
        self.x11 = SystemTelemetry.x11_status()

    def set_status(self, msg: str, tone: str = Theme.CYAN_SOFT) -> None:
        self.status_msg = msg
        self.status_tone = tone

    def emit_action_and_exit(
        self,
        target_dir: Optional[str] = None,
        exec_cmd: Optional[str] = None,
        args: Optional[List[str]] = None,
    ) -> None:
        if target_dir:
            self.config.add_recent_dir(target_dir)
        if self.action_file:
            payload = {
                "cd": target_dir or "",
                "exec": exec_cmd or "",
                "args": args or [],
            }
            Path(self.action_file).write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        sys.stdout.write(Theme.RESET + "\033[?25h\n")
        sys.stdout.flush()
        sys.exit(0)

    def prompt_text(self, label: str, default_val: str = "") -> str:
        sys.stdout.write("\033[?25h\n")
        sys.stdout.write(f"  {Theme.PURPLE}❯{Theme.RESET} {Theme.BOLD}{Theme.WHITE}{label}{Theme.RESET}")
        if default_val:
            sys.stdout.write(f" {Theme.GRAY}[{default_val}]{Theme.RESET}")
        sys.stdout.write(f"\n  {Theme.CYAN}» {Theme.RESET}")
        sys.stdout.flush()
        try:
            val = input().strip()
        except (EOFError, KeyboardInterrupt):
            val = ""
        sys.stdout.write("\033[?25l")
        return val if val else default_val

    def _render_header(self, box: BoxRenderer) -> List[str]:
        lines: List[str] = []
        if self.api_health["ok"]:
            r_badge = f"{Theme.GREEN}● 9ROUTER {self.api_health['latency_ms']}ms{Theme.RESET}"
        elif self.router.is_port_open():
            r_badge = f"{Theme.AMBER}▲ {self.api_health['error']}{Theme.RESET}"
        else:
            r_badge = f"{Theme.RED}○ 9ROUTER OFF{Theme.RESET}"

        lines.append(box.top(f"⚡ VUZ AI KIT PRO v{KIT_VERSION}", r_badge, Theme.CYAN))

        model_name = self.config.state["default_model"]
        bat_part = f" {Theme.MUTED}│{Theme.RESET} {Theme.GREEN}BAT {self.bat_str}{Theme.RESET}" if self.bat_str else ""
        meta = (
            f"{Theme.PURPLE_SOFT}MODEL:{Theme.RESET} {Theme.BOLD}{Theme.WHITE}{model_name}{Theme.RESET} "
            f"{Theme.MUTED}│{Theme.RESET} {Theme.CYAN_SOFT}RAM {self.ram_str}{Theme.RESET}{bat_part}"
        )
        lines.append(box.row(meta, Theme.CYAN, Theme.BG_CARD))

        xs = self.x11

        def dot(on: bool) -> str:
            return f"{Theme.GREEN}●{Theme.RESET}" if on else f"{Theme.MUTED}○{Theme.RESET}"

        key_part = (
            f"{Theme.GREEN}KEY ✔{Theme.RESET}"
            if self.config.has_key()
            else f"{Theme.RED}KEY ✖ bam [k]{Theme.RESET}"
        )
        sep = f" {Theme.MUTED}│{Theme.RESET} "
        lines.append(
            box.row(
                f"{Theme.CYAN_SOFT}X11{Theme.RESET} {dot(xs['x11'])}{sep}"
                f"{Theme.CYAN_SOFT}CODE{Theme.RESET} {dot(xs['code'])}{sep}"
                f"{Theme.CYAN_SOFT}VNC{Theme.RESET} {dot(xs['vnc'])}{sep}{key_part}",
                Theme.CYAN,
                Theme.BG_CARD,
            )
        )

        stack = self.dir_info.get("stack", "Mixed")
        tok = self.dir_info.get("est_tokens", 0)
        p_label = self.selected_prompt if self.selected_prompt else "None"
        proj_line = (
            f"{Theme.CYAN}DIR:{Theme.RESET} {Theme.WHITE}{self.current_dir.name}{Theme.RESET} "
            f"{Theme.GRAY}({stack}, ~{tok:,} tok){Theme.RESET} "
            f"{Theme.MUTED}│{Theme.RESET} {Theme.PURPLE_SOFT}PROMPT:{Theme.RESET} {Theme.AMBER}{p_label}{Theme.RESET}"
        )
        lines.append(box.row(proj_line, Theme.CYAN, Theme.BG_CARD))

        tab_cells = []
        for idx, (num, title) in enumerate(self.TABS):
            if idx == self.active_tab:
                tab_cells.append(f"{Theme.BG_PURPLE_DIM}{Theme.BOLD}{Theme.CYAN} {num}·{title} {Theme.RESET}")
            else:
                tab_cells.append(f"{Theme.GRAY} {num}·{title} {Theme.RESET}")
        lines.append(box.divider("", Theme.PURPLE))
        lines.append(box.row(" ".join(tab_cells), Theme.PURPLE))
        lines.append(box.divider("", Theme.PURPLE))
        return lines

    def _get_tab_items(self) -> List[Dict[str, Any]]:
        items: List[Dict[str, Any]] = []
        if self.active_tab == 0:
            for idx, cli in enumerate(self.cli_audit, start=1):
                st = f"{Theme.GREEN}READY{Theme.RESET}" if cli["installed"] else f"{Theme.RED}MISSING{Theme.RESET}"
                items.append(
                    {
                        "kind": "launch_cli",
                        "hotkey": str(idx),
                        "title": f"Launch {cli['label']}",
                        "meta": f"[{st}] {Theme.GRAY}{cli['desc']} ({cli['runtime']}){Theme.RESET}",
                        "payload": cli,
                    }
                )
            prompts = self.dir_info.get("prompts", [])
            if prompts:
                top_p = prompts[0]
                items.append(
                    {
                        "kind": "toggle_prompt",
                        "hotkey": "p",
                        "title": f"Nap Prompt: {top_p['name']}",
                        "meta": f"{Theme.AMBER}{top_p['kb']}KB (~{top_p['tokens']:,} tok){Theme.RESET}",
                        "payload": top_p["name"],
                    }
                )
            for p_idx, proj in enumerate(self.projects[:6]):
                items.append(
                    {
                        "kind": "cd_project",
                        "hotkey": f"f{p_idx + 1}",
                        "title": f"Vao thu muc: {proj['name']}",
                        "meta": f"{Theme.MUTED}[{proj['tag']}]{Theme.RESET} {Theme.GRAY}{proj['path']}{Theme.RESET}",
                        "payload": proj["path"],
                    }
                )

        elif self.active_tab == 1:
            items.append(
                {
                    "kind": "router_restart",
                    "hotkey": "r",
                    "title": "Khoi dong / Restart 9Router (tmux)",
                    "meta": f"{Theme.CYAN_SOFT}{self.router.base_url}{Theme.RESET}",
                    "payload": None,
                }
            )
            items.append(
                {
                    "kind": "router_stop",
                    "hotkey": "0",
                    "title": "Tat han 9Router & Giai phong Pin",
                    "meta": f"{Theme.RED}Kill tmux 9r + wake-unlock{Theme.RESET}",
                    "payload": None,
                }
            )
            items.append(
                {
                    "kind": "add_custom_model",
                    "hotkey": "+",
                    "title": "Nhap tay ten Model / Combo moi",
                    "meta": f"{Theme.PURPLE_SOFT}VD: apihub/claude-opus-4-6{Theme.RESET}",
                    "payload": None,
                }
            )
            cur_m = self.config.state["default_model"]
            for m in self.config.state.get("custom_models", [])[:12]:
                active_tag = f"{Theme.GREEN}★ ACTIVE{Theme.RESET}" if m == cur_m else f"{Theme.GRAY}Select{Theme.RESET}"
                items.append({"kind": "set_model", "hotkey": "m", "title": m, "meta": active_tag, "payload": m})

        elif self.active_tab == 2:
            cur_prof = self.config.state.get("token_profile", "ultra-save")
            for pid, pinfo in self.config.TOKEN_PROFILES.items():
                mark = f"{Theme.GREEN}● DANG DUNG{Theme.RESET}" if pid == cur_prof else f"{Theme.GRAY}Chon{Theme.RESET}"
                items.append(
                    {
                        "kind": "set_profile",
                        "hotkey": "t",
                        "title": f"Token Profile: {pinfo['label']}",
                        "meta": f"[{mark}] {Theme.GRAY}{pinfo['desc']}{Theme.RESET}",
                        "payload": pid,
                    }
                )
            items.append(
                {
                    "kind": "gen_ignore",
                    "hotkey": "i",
                    "title": "Tao / Cap nhat .claudeignore chong doc rac",
                    "meta": f"{Theme.GREEN}Da co{Theme.RESET}" if self.dir_info.get("has_claudeignore") else f"{Theme.AMBER}Chua co{Theme.RESET}",
                    "payload": None,
                }
            )
            items.append(
                {
                    "kind": "pack_context",
                    "hotkey": "c",
                    "title": "Dong goi toan bo code sach -> context_pack.txt",
                    "meta": f"{Theme.CYAN_SOFT}Quet {self.dir_info.get('file_count', 0)} file code{Theme.RESET}",
                    "payload": None,
                }
            )
            for pr in self.dir_info.get("prompts", []):
                items.append(
                    {
                        "kind": "toggle_prompt",
                        "hotkey": "p",
                        "title": f"Chon Prompt chay kem: {pr['name']}",
                        "meta": f"{Theme.AMBER}{pr['kb']}KB (~{pr['tokens']:,} tok){Theme.RESET}",
                        "payload": pr["name"],
                    }
                )

        elif self.active_tab == 3:
            items.append(
                {
                    "kind": "run_test",
                    "hotkey": "z",
                    "title": "Test ket noi 9Router (4 endpoint OpenAI/Claude/Gemini)",
                    "meta": f"{Theme.AMBER}chan doan Invalid API key{Theme.RESET}",
                    "payload": None,
                }
            )
            k_preview = self.config.state.get("router_key", "")
            k_label = f"{k_preview[:6]}••••" if k_preview else "(chua dat - bam k de nhap)"
            items.append(
                {
                    "kind": "edit_key",
                    "hotkey": "k",
                    "title": "Cap nhat ROUTER_KEY (API Key 9Router)",
                    "meta": f"{Theme.CYAN_SOFT}{k_label}{Theme.RESET}",
                    "payload": None,
                }
            )
            items.append(
                {
                    "kind": "add_bookmark",
                    "hotkey": "b",
                    "title": "Ghim thu muc hien tai vao Bookmark",
                    "meta": f"{Theme.GRAY}{self.current_dir}{Theme.RESET}",
                    "payload": None,
                }
            )
            items.append(
                {
                    "kind": "cd_custom",
                    "hotkey": "g",
                    "title": "Nhap duong dan thu muc bat ky de nhay toi",
                    "meta": f"{Theme.PURPLE_SOFT}Ho tro path co dau cach{Theme.RESET}",
                    "payload": None,
                }
            )
            for bm in self.config.state.get("bookmarks", []):
                exists = Path(bm["path"]).exists()
                st = f"{Theme.GREEN}OK{Theme.RESET}" if exists else f"{Theme.RED}404{Theme.RESET}"
                items.append(
                    {
                        "kind": "cd_project",
                        "hotkey": "Enter",
                        "title": f"Bookmark: {bm['name']}",
                        "meta": f"[{st}] {Theme.GRAY}{bm['path']}{Theme.RESET}",
                        "payload": bm["path"],
                    }
                )

        elif self.active_tab == 4:
            xs = self.x11
            conf = self.config.read_x11_conf()
            on = f"{Theme.GREEN}ON{Theme.RESET}"
            off = f"{Theme.MUTED}OFF{Theme.RESET}"
            items.append({"kind": "x11_cmd", "hotkey": "s", "title": "Bat desktop XFCE (Termux:X11)",
                          "meta": f"[{on if xs['x11'] else off}]", "payload": ["start"]})
            items.append({"kind": "x11_cmd", "hotkey": "d", "title": "Dev mode: XFCE + VS Code + Claude",
                          "meta": f"{Theme.GRAY}1 cham vao lam viec{Theme.RESET}", "payload": ["dev", str(self.current_dir)]})
            items.append({"kind": "x11_cmd", "hotkey": "w", "title": "Mo VS Code (code-server)",
                          "meta": f"[{on if xs['code'] else off}] {Theme.GRAY}127.0.0.1:8080{Theme.RESET}",
                          "payload": ["code", str(self.current_dir)]})
            items.append({"kind": "x11_cmd", "hotkey": "e", "title": "Mo terminal trong X11",
                          "meta": f"{Theme.GRAY}xfce4-terminal{Theme.RESET}", "payload": ["term", str(self.current_dir)]})
            items.append({"kind": "x11_gpu", "hotkey": "u", "title": "Doi che do GPU (off > virgl > zink)",
                          "meta": f"{Theme.AMBER}{conf.get('GPU', 'off').upper()}{Theme.RESET} {Theme.GRAY}ap dung lan bat sau{Theme.RESET}",
                          "payload": conf.get("GPU", "off")})
            items.append({"kind": "x11_exec", "hotkey": "v", "title": "Bat VNC (xem tu may tinh)",
                          "meta": f"[{on if xs['vnc'] else off}] {Theme.GRAY}can mat khau lan dau{Theme.RESET}", "payload": ["vnc"]})
            items.append({"kind": "x11_cmd", "hotkey": "x", "title": "Tat desktop X11",
                          "meta": f"{Theme.RED}stop xfce + x11{Theme.RESET}", "payload": ["stop"]})
            items.append({"kind": "x11_cmd", "hotkey": "o", "title": "Tat VS Code & VNC",
                          "meta": f"{Theme.RED}code stop / vnc stop{Theme.RESET}", "payload": ["stopall"]})
            items.append({"kind": "x11_cmd", "hotkey": "f", "title": "Sua loi X11 (xoa lock, reset)",
                          "meta": f"{Theme.AMBER}man hinh den / khong len{Theme.RESET}", "payload": ["fix"]})
            items.append({"kind": "x11_exec", "hotkey": "a", "title": "Cai them app (mousepad, chromium...)",
                          "meta": f"{Theme.GRAY}chay trong terminal{Theme.RESET}", "payload": ["apps"]})
            items.append({"kind": "x11_exec", "hotkey": "n", "title": "Cai extension VS Code (Open VSX)",
                          "meta": f"{Theme.GRAY}hoac file .vsix{Theme.RESET}", "payload": ["ext", "recommended"]})
            items.append({"kind": "x11_exec", "hotkey": "h", "title": "Doctor - kiem tra toan bo",
                          "meta": f"{Theme.GRAY}vx doctor{Theme.RESET}", "payload": ["doctor"]})

        return items

    def render(self) -> None:
        cols, _ = SystemTelemetry.get_terminal_size()
        box = BoxRenderer(cols)
        items = self._get_tab_items()
        if items:
            self.cursor = max(0, min(self.cursor, len(items) - 1))
        else:
            self.cursor = 0

        out: List[str] = ["\033[H\033[2J\033[?25l"]
        out.extend(self._render_header(box))

        tab_titles = [
            "CHON AI AGENT HOAC DU AN DE KHOI CHAY",
            "QUAN LY 9ROUTER & DANH SACH MODEL LIVE",
            "TOI UU TOKEN & DONG GOI NGU CANH DU AN",
            "BOOKMARK THU MUC, API KEY & HE THONG",
            "DESKTOP X11, VS CODE, VNC & GPU",
        ]
        out.append(box.row(f"{Theme.BOLD}{Theme.PURPLE_SOFT}▸ {tab_titles[self.active_tab]}{Theme.RESET}", Theme.PURPLE))

        for idx, item in enumerate(items):
            is_sel = idx == self.cursor
            pointer = f"{Theme.CYAN}❯{Theme.RESET}" if is_sel else " "
            hk = f"{Theme.PURPLE}[{item['hotkey']}]{Theme.RESET}"
            title_color = f"{Theme.BOLD}{Theme.CYAN}" if is_sel else Theme.WHITE
            row_text = f"{pointer} {hk} {title_color}{item['title']}{Theme.RESET}  {item['meta']}"
            bg = Theme.BG_SELECT if is_sel else ""
            out.append(box.row(row_text, Theme.PURPLE, bg))

        if self.active_tab == 1:
            out.append(box.divider("9ROUTER LIVE LOGS", Theme.MUTED))
            for log_ln in self.router.capture_logs(lines=6):
                out.append(box.row(f"{Theme.GRAY}{log_ln}{Theme.RESET}", Theme.PURPLE))

        out.append(box.divider("", Theme.CYAN))
        out.append(box.row(f"{self.status_tone}ℹ {self.status_msg}{Theme.RESET}", Theme.CYAN, Theme.BG_CARD))
        out.append(box.bottom("[←→/Tab] Chuyen Tab  [↑↓] Chon  [Enter] Chay  [q] Thoat", Theme.CYAN))

        sys.stdout.write("\n".join(out) + "\n")
        sys.stdout.flush()

    def _vx(self, args: List[str], timeout: int = 60) -> str:
        if not shutil.which("vx"):
            return "Chua co lenh vx - chay setup.sh de cai dat"
        with tempfile.TemporaryFile("w+", encoding="utf-8") as f:
            try:
                subprocess.run(
                    ["vx"] + args,
                    stdout=f,
                    stderr=subprocess.STDOUT,
                    stdin=subprocess.DEVNULL,
                    timeout=timeout,
                )
            except subprocess.TimeoutExpired:
                return "Qua thoi gian cho - thu lai hoac chay 'vx doctor'"
            f.seek(0)
            text = f.read()
        rows = [ln.strip() for ln in Theme.strip_ansi(text).splitlines() if ln.strip()]
        return rows[-1] if rows else "Xong."

    def _execute_x11(self, kind: str, payload: Any) -> None:
        if kind == "x11_exec":
            self.emit_action_and_exit(target_dir=str(self.current_dir), exec_cmd="vx", args=list(payload))
        if kind == "x11_gpu":
            order = ["off", "virgl", "zink"]
            nxt = order[(order.index(payload) + 1) % 3] if payload in order else "virgl"
            self.set_status(self._vx(["gpu", nxt]), Theme.GREEN)
        else:
            self.set_status("Dang chay... (cho vai giay)", Theme.AMBER)
            self.render()
            if payload and payload[0] == "stopall":
                self._vx(["code", "stop"])
                msg = self._vx(["vnc", "stop"])
            else:
                msg = self._vx(list(payload))
            self.set_status(msg, Theme.GREEN)
        self.x11 = SystemTelemetry.x11_status()

    def execute_item(self, item: Dict[str, Any]) -> None:
        kind = item["kind"]
        payload = item["payload"]

        if kind in ("x11_cmd", "x11_exec", "x11_gpu"):
            self._execute_x11(kind, payload)
            return

        if kind == "run_test":
            self.emit_action_and_exit(
                target_dir=str(self.current_dir),
                exec_cmd=sys.executable,
                args=[str(Path(__file__).resolve()), "--test"],
            )

        if kind == "launch_cli":
            cmd = payload["cmd"]
            if not payload["installed"]:
                self.set_status(f"Chua cai '{cmd}' ({payload.get('runtime', 'Termux')}).", Theme.RED)
                return
            if not self.config.has_key():
                self.set_status("Chua co ROUTER_KEY -> bam [k] de dan key (de trong = tu do tim).", Theme.RED)
                return
            if self.api_health.get("status") == "KEY ERROR":
                self.set_status("9Router bao KEY SAI -> bam [k] de nhap lai key.", Theme.RED)
                return
            ok, msg = self.router.ensure_running()
            if not ok:
                self.set_status(f"Canh bao 9Router: {msg}", Theme.AMBER)
            args: List[str] = []
            if self.selected_prompt:
                prompt_instruction = (
                    f"Read @{self.selected_prompt} carefully and execute the upgrade plan "
                    "on this project step by step."
                )
                if cmd in ("claude", "gemini", "qwen", "codex"):
                    args = [prompt_instruction]
                elif cmd == "opencode":
                    args = ["--prompt", prompt_instruction]
            self.emit_action_and_exit(target_dir=str(self.current_dir), exec_cmd=cmd, args=args)

        elif kind == "cd_project":
            resolved = WorkspaceEngine.resolve_best_dir(payload) or Path(payload)
            if not resolved.exists():
                self.set_status(f"Thu muc khong ton tai: {payload}", Theme.RED)
                return
            self.current_dir = resolved
            self.config.add_recent_dir(str(resolved))
            if not (resolved / ".claudeignore").exists():
                WorkspaceEngine.generate_claudeignore(resolved)
            self.dir_info = WorkspaceEngine.inspect_dir(resolved)
            self.selected_prompt = None
            self.cursor = 0
            self.set_status(f"Da chuyen vao: {resolved}", Theme.GREEN)

        elif kind == "toggle_prompt":
            if self.selected_prompt == payload:
                self.selected_prompt = None
                self.set_status("Da bo chon file prompt kem theo.", Theme.GRAY)
            else:
                self.selected_prompt = payload
                self.set_status(f"Se tu dong nap @{payload} khi mo AI!", Theme.GREEN)

        elif kind == "router_restart":
            self.set_status("Dang khoi dong lai 9Router...", Theme.AMBER)
            self.render()
            ok, msg = self.router.ensure_running()
            self.api_health = self.router.probe_api()
            self.set_status(msg, Theme.GREEN if ok else Theme.RED)

        elif kind == "router_stop":
            msg = self.router.stop()
            self.api_health = self.router.probe_api()
            self.set_status(msg, Theme.AMBER)

        elif kind == "set_model":
            self.config.state["default_model"] = payload
            self.config.save()
            self.set_status(f"Da doi model mac dinh -> {payload}", Theme.GREEN)

        elif kind == "add_custom_model":
            new_m = self.prompt_text("Nhap ten model/combo (vd: apihub/claude-sonnet-4-6):")
            if new_m:
                models = list(dict.fromkeys([new_m] + self.config.state.get("custom_models", [])))
                self.config.state["custom_models"] = models
                self.config.state["default_model"] = new_m
                self.config.save()
                self.set_status(f"Da them & chon model: {new_m}", Theme.GREEN)

        elif kind == "set_profile":
            self.config.state["token_profile"] = payload
            self.config.save()
            self.set_status(f"Da ap dung che do: {self.config.TOKEN_PROFILES[payload]['label']}", Theme.GREEN)

        elif kind == "gen_ignore":
            ig = WorkspaceEngine.generate_claudeignore(self.current_dir)
            self.dir_info = WorkspaceEngine.inspect_dir(self.current_dir)
            self.set_status(f"Da ghi {ig} (chan build/apk/node_modules).", Theme.GREEN)

        elif kind == "pack_context":
            out_path = self.config.export_dir / f"{self.current_dir.name}_pack.txt"
            count, est_tok = WorkspaceEngine.pack_project_context(self.current_dir, out_path)
            self.set_status(f"Da dong goi {count} file (~{est_tok:,} tok) -> {out_path}", Theme.GREEN)

        elif kind == "edit_key":
            nk = self.prompt_text("Dan API Key noi bo tu 9Router (de trong = tu do tim):")
            if not nk:
                nk = self.config.detect_router_key()
            if nk:
                self.config.set_key(nk)
                self.api_health = self.router.probe_api()
                st = self.api_health.get("status")
                if st == "AUTHENTICATED":
                    self.set_status("Key OK - 9Router xac thuc thanh cong.", Theme.GREEN)
                elif st == "KEY ERROR":
                    self.set_status("Da luu nhung 9Router bao KEY SAI. Kiem tra lai key.", Theme.RED)
                else:
                    self.set_status("Da luu key (9Router dang OFF, bam [r] de bat roi kiem tra).", Theme.AMBER)
            else:
                self.set_status("Khong tu tim duoc. Mo http://127.0.0.1:20128 > API Keys > tao key.", Theme.AMBER)

        elif kind == "add_bookmark":
            bname = self.prompt_text("Ten hien thi cho thu muc nay:", self.current_dir.name)
            if bname:
                bms = self.config.state.get("bookmarks", [])
                bms.append({"name": bname, "path": str(self.current_dir)})
                self.config.state["bookmarks"] = bms
                self.config.save()
                self.projects = WorkspaceEngine.discover_projects(bms)
                self.set_status(f"Da ghim '{bname}' vao danh sach nhanh.", Theme.GREEN)

        elif kind == "cd_custom":
            raw = self.prompt_text("Nhap duong dan thu muc:", "/sdcard/")
            if raw:
                target = Path(raw).expanduser()
                if target.exists() and target.is_dir():
                    self.current_dir = target
                    self.dir_info = WorkspaceEngine.inspect_dir(target)
                    self.set_status(f"Da chuyen toi: {target}", Theme.GREEN)
                else:
                    self.set_status(f"Khong tim thay duong dan: {raw}", Theme.RED)

    def handle_hotkey(self, key: str) -> bool:
        if key in ("1", "2", "3", "4", "5", "6") and self.active_tab == 0:
            idx = int(key) - 1
            items = self._get_tab_items()
            if idx < len(items):
                self.cursor = idx
                self.execute_item(items[idx])
                return True
        if key == "z":
            self.execute_item({"kind": "run_test", "payload": None})
            return True
        if key == "+":
            self.execute_item({"kind": "add_custom_model", "payload": None})
            return True
        if key == "g":
            self.execute_item({"kind": "cd_custom", "payload": None})
            return True
        if key == "b":
            self.execute_item({"kind": "add_bookmark", "payload": None})
            return True
        if key == "x" and self.active_tab != 4:
            self.active_tab = 4
            self.cursor = 0
            return True
        if self.active_tab == 4 and key in ("s", "d", "w", "e", "u", "v", "x", "o", "f", "a", "n", "h"):
            for it in self._get_tab_items():
                if it["hotkey"] == key:
                    self.execute_item(it)
                    return True
        if key == "0":
            msg = self.router.stop()
            self.api_health = self.router.probe_api()
            self.set_status(msg, Theme.AMBER)
            return True
        if key == "r":
            ok, msg = self.router.ensure_running()
            self.api_health = self.router.probe_api()
            self.set_status(msg, Theme.GREEN if ok else Theme.RED)
            return True
        if key == "p":
            prompts = self.dir_info.get("prompts", [])
            if prompts:
                self.execute_item({"kind": "toggle_prompt", "payload": prompts[0]["name"]})
            else:
                self.set_status("Khong tim thay file .md nao trong thu muc nay.", Theme.AMBER)
            return True
        if key == "k":
            self.execute_item({"kind": "edit_key", "payload": None})
            return True
        if key == "i":
            self.execute_item({"kind": "gen_ignore", "payload": None})
            return True
        if key == "c":
            self.execute_item({"kind": "pack_context", "payload": None})
            return True
        return False

    def run(self) -> None:
        self.refresh_all(auto_start_router=True)
        if not self.config.has_key():
            found = self.config.detect_router_key()
            if found:
                self.config.set_key(found)
                self.api_health = self.router.probe_api()
                self.set_status("Da tu do key tu 9Router.", Theme.GREEN)
            else:
                self.set_status("Chua co ROUTER_KEY -> bam [k] de dan key 9Router.", Theme.RED)
        try:
            while True:
                self.render()
                key = RawKeyboard.read_key()
                if not key:
                    continue
                if key in ("q", "Q", "CTRL_C", "ESC"):
                    self.emit_action_and_exit(target_dir=str(self.current_dir))
                elif key == "UP":
                    items = self._get_tab_items()
                    if items:
                        self.cursor = (self.cursor - 1) % len(items)
                elif key == "DOWN":
                    items = self._get_tab_items()
                    if items:
                        self.cursor = (self.cursor + 1) % len(items)
                elif key in ("RIGHT", "TAB"):
                    self.active_tab = (self.active_tab + 1) % len(self.TABS)
                    self.cursor = 0
                elif key == "LEFT":
                    self.active_tab = (self.active_tab - 1) % len(self.TABS)
                    self.cursor = 0
                elif key == "ENTER":
                    items = self._get_tab_items()
                    if items and 0 <= self.cursor < len(items):
                        self.execute_item(items[self.cursor])
                else:
                    self.handle_hotkey(key)
        finally:
            sys.stdout.write(Theme.RESET + "\033[?25h")
            sys.stdout.flush()


def collect_kit_status(config: Optional[ConfigStore] = None) -> Dict[str, Any]:
    cfg = config or ConfigStore()
    sup = RouterSupervisor(cfg)
    probe = sup.probe_api()
    return {
        "ok": True,
        "kit_version": KIT_VERSION,
        "router_url": sup.base_url,
        "router_open": sup.is_port_open(),
        "router_probe": probe,
        "default_model": cfg.state.get("default_model", "auto-code"),
        "token_profile": cfg.state.get("token_profile", "ultra-save"),
        "router_key_configured": cfg.has_key(),
        "x11": SystemTelemetry.x11_status(),
        "clis": SystemTelemetry.audit_clis(),
        "ram": SystemTelemetry.get_ram_summary(),
        "battery": SystemTelemetry.get_battery_pct(),
    }


def run_test(cfg: ConfigStore, as_json: bool = False) -> int:
    report = RouterSupervisor(cfg).probe_all_endpoints()
    if as_json:
        print(json.dumps(report, indent=2, ensure_ascii=False))
        return 0 if report.get("ok") else 1

    key = str(cfg.state.get("router_key", "")).strip()
    model = cfg.state.get("default_model", "auto-code")
    print(f"{Theme.CYAN}== VUZ TEST 9Router (v{KIT_VERSION}) =={Theme.RESET}")
    print(f"  URL   : {RouterSupervisor(cfg).base_url}")
    print(f"  Model : {model}")
    print(f"  Key   : {(key[:8] + '...') if key else 'RONG'}")
    if not report["endpoints"]:
        print(f"{Theme.RED}  ✖ {report['diagnosis']}{Theme.RESET}")
        return 1
    for ep in report["endpoints"]:
        code = ep["status_code"]
        mark = f"{Theme.GREEN}✔ {code}{Theme.RESET}" if ep["ok"] else f"{Theme.RED}✖ {code}{Theme.RESET}"
        print(f"  {mark} {ep['label']} ({ep['latency_ms']}ms)")
        if not ep["ok"] and ep["detail"]:
            print(f"      {Theme.GRAY}{ep['detail']}{Theme.RESET}")
    print()
    tone = Theme.GREEN if report["ok"] else Theme.AMBER
    print(f"{tone}→ {report['diagnosis']}{Theme.RESET}")
    return 0 if report["ok"] else 1


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=f"Vuz AI Kit Pro v{KIT_VERSION} TUI & CLI")
    parser.add_argument("--json", action="store_true", help="Machine-readable JSON output")
    parser.add_argument("--action-file", default="", help="JSON action bridge for parent shell")
    parser.add_argument("--headless-start", action="store_true", help="Start 9Router silently")
    parser.add_argument("--headless-stop", action="store_true", help="Stop 9Router silently")
    parser.add_argument("--status", action="store_true", help="Print JSON status of 9Router & CLIs")
    parser.add_argument("--profile", choices=list(ConfigStore.TOKEN_PROFILES.keys()), help="Set Token Profile")
    parser.add_argument("--gen-ignore", metavar="DIR", nargs="?", const=".", help="Generate .claudeignore in DIR")
    parser.add_argument("--pack", metavar="DIR", nargs="?", const=".", help="Pack clean workspace into context_pack.txt")
    parser.add_argument("--set-key", default=None, help="Set ROUTER_KEY and re-sync env/opencode")
    parser.add_argument("--detect-key", action="store_true", help="Auto-detect key from 9Router db")
    parser.add_argument("--has-key", action="store_true", help="Exit 0 if a usable key is set")
    parser.add_argument("--check", action="store_true", help="Print key + 9Router status")
    parser.add_argument("--test", action="store_true", help="Probe 9Router 4 endpoints (OpenAI/Claude/Gemini)")
    args = parser.parse_args(argv)

    cfg = ConfigStore()
    sup = RouterSupervisor(cfg)

    if args.set_key is not None:
        cfg.set_key(args.set_key)
        if args.json:
            print(json.dumps({"ok": cfg.has_key(), "kit_version": KIT_VERSION}, ensure_ascii=False))
        else:
            print(f"[Vuz AI Kit] Da luu key ({args.set_key[:8]}...)")
        return 0

    if args.detect_key:
        if cfg.has_key():
            if args.json:
                print(json.dumps({"ok": True, "already_configured": True}, ensure_ascii=False))
            else:
                print("[Vuz AI Kit] Da co key.")
            return 0
        found = cfg.detect_router_key()
        if found:
            cfg.set_key(found)
            if args.json:
                print(json.dumps({"ok": True, "detected": True}, ensure_ascii=False))
            else:
                print(f"[Vuz AI Kit] Tu do key tu 9Router ({found[:8]}...)")
            return 0
        if args.json:
            print(json.dumps({"ok": False, "detected": False}, ensure_ascii=False))
        else:
            print("[Vuz AI Kit] Chua tim thay key.")
        return 1

    if args.has_key:
        return 0 if cfg.has_key() else 1

    if args.test:
        return run_test(cfg, as_json=args.json)

    if args.check:
        h = sup.probe_api()
        if args.json:
            print(json.dumps({"ok": bool(h["ok"]), "has_key": cfg.has_key(), "probe": h}, ensure_ascii=False))
        else:
            print(f"[Vuz AI Kit] key: {'co' if cfg.has_key() else 'CHUA CO'} | 9Router: {h['status']} {h['error']}")
        return 0 if h["ok"] else 1

    if args.status:
        print(json.dumps(collect_kit_status(cfg), indent=2, ensure_ascii=False))
        return 0

    if args.profile:
        cfg.state["token_profile"] = args.profile
        cfg.save()
        print(json.dumps({"ok": True, "token_profile": args.profile, "env_file": str(cfg.env_file)}, ensure_ascii=False))
        return 0

    if args.gen_ignore:
        target = Path(args.gen_ignore).expanduser().resolve()
        ig = WorkspaceEngine.generate_claudeignore(target)
        print(json.dumps({"ok": True, "claudeignore": str(ig)}, ensure_ascii=False))
        return 0

    if args.pack:
        target = Path(args.pack).expanduser().resolve()
        out_path = cfg.export_dir / f"{target.name}_pack.txt"
        count, est_tok = WorkspaceEngine.pack_project_context(target, out_path)
        print(json.dumps({"ok": True, "files": count, "est_tokens": est_tok, "output": str(out_path)}, ensure_ascii=False))
        return 0

    if args.headless_start:
        ok, msg = sup.ensure_running()
        if args.json:
            print(json.dumps({"ok": ok, "message": msg, "router_url": sup.base_url}, ensure_ascii=False))
        else:
            print(f"[Vuz AI Kit] {msg}")
        return 0 if ok else 1

    if args.headless_stop:
        msg = sup.stop()
        if args.json:
            print(json.dumps({"ok": True, "message": msg}, ensure_ascii=False))
        else:
            print(f"[Vuz AI Kit] {msg}")
        return 0

    app = NeonDashboardApp(action_file=args.action_file or None, config=cfg)
    app.run()
    return 0


if __name__ == "__main__":
    sys.exit(main())
