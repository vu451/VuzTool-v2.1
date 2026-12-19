"""Manifest-verified plugin manager with SHA-256, Ed25519 signature & permission sandbox."""
from __future__ import annotations

import hashlib
import importlib.util
import json
import os
from dataclasses import dataclass, field
from typing import Any, Callable, Dict, List, Optional, Set, Tuple

from ..utils.config import get_home

VALID_PERMISSIONS = frozenset({"net", "fs", "exec", "rag", "notify"})


@dataclass
class PluginManifest:
    """Validated metadata declared in ``plugin.json``."""

    id: str
    name: str
    version: str
    entry: str
    sha256: str
    permissions: List[str] = field(default_factory=list)
    signature: str = ""
    description: str = ""


@dataclass
class LoadedPlugin:
    manifest: PluginManifest
    trusted: bool
    handler: Optional[Callable[[str, Dict[str, Any]], str]] = None


def verify_plugin_file(
    manifest: PluginManifest,
    plugin_dir: str,
    trusted_pubkeys: Optional[Set[str]] = None,
) -> Tuple[bool, str, bool]:
    """Validate path confinement, SHA-256 digest, declared permissions, and optional Ed25519 sig.

    Returns ``(ok, reason, ed25519_verified)``.
    """
    if not manifest.id or not manifest.entry or not manifest.sha256:
        return False, "Thiếu id/entry/sha256 trong manifest", False

    bad_perms = [p for p in manifest.permissions if p not in VALID_PERMISSIONS]
    if bad_perms:
        return False, f"Quyền không hợp lệ: {', '.join(bad_perms)}", False

    base_real = os.path.realpath(plugin_dir)
    entry_real = os.path.realpath(os.path.join(plugin_dir, manifest.entry))
    if not entry_real.startswith(base_real + os.sep) or not os.path.isfile(entry_real):
        return False, "Đường dẫn entry plugin vượt khỏi thư mục cho phép hoặc không tồn tại", False

    with open(entry_real, "rb") as fh:
        raw = fh.read()
    actual_sha = hashlib.sha256(raw).hexdigest().lower()
    if actual_sha != manifest.sha256.strip().lower():
        return False, f"SHA-256 không khớp (kỳ vọng {manifest.sha256[:12]}..., thực tế {actual_sha[:12]}...)", False

    ed_verified = False
    if manifest.signature and trusted_pubkeys:
        try:
            from vuz_termux.ed25519_verify import verify_signature  # type: ignore

            for pub in trusted_pubkeys:
                if verify_signature(pub, actual_sha.encode("utf-8"), manifest.signature):
                    ed_verified = True
                    break
        except Exception:
            ed_verified = False
        if not ed_verified:
            return False, "Chữ ký Ed25519 không hợp lệ hoặc không thuộc khóa tin cậy", False

    return True, "OK", ed_verified


class PluginManager:
    """Discovers, verifies, loads, and hot-reloads VuzBot plugins."""

    def __init__(
        self,
        plugins_dir: Optional[str] = None,
        trusted_pubkeys: Optional[Set[str]] = None,
        allowed_permissions: Optional[Set[str]] = None,
    ) -> None:
        self.plugins_dir = plugins_dir or os.path.join(get_home(), "plugins")
        self.trusted_pubkeys: Set[str] = set(trusted_pubkeys or ())
        self.allowed_permissions: Set[str] = (
            set(allowed_permissions) if allowed_permissions is not None else {"rag", "notify"}
        )
        self.plugins: Dict[str, LoadedPlugin] = {}

    def discover_and_load(self) -> List[Dict[str, Any]]:
        """Scan ``plugins_dir`` for subdirectories containing ``plugin.json``."""
        self.plugins.clear()
        report: List[Dict[str, Any]] = []
        if not os.path.isdir(self.plugins_dir):
            return report

        for entry_name in sorted(os.listdir(self.plugins_dir)):
            pdir = os.path.join(self.plugins_dir, entry_name)
            mpath = os.path.join(pdir, "plugin.json")
            if not (os.path.isdir(pdir) and os.path.isfile(mpath)):
                continue
            try:
                with open(mpath, encoding="utf-8") as fh:
                    raw_m = json.load(fh)
                manifest = PluginManifest(
                    id=str(raw_m["id"]),
                    name=str(raw_m.get("name") or raw_m["id"]),
                    version=str(raw_m.get("version") or "0.1.0"),
                    entry=str(raw_m["entry"]),
                    sha256=str(raw_m["sha256"]),
                    permissions=[str(p) for p in (raw_m.get("permissions") or [])],
                    signature=str(raw_m.get("signature") or ""),
                    description=str(raw_m.get("description") or ""),
                )
            except Exception as exc:
                report.append({"dir": entry_name, "ok": False, "reason": f"Manifest lỗi: {exc}"})
                continue

            denied = [p for p in manifest.permissions if p not in self.allowed_permissions]
            if denied:
                report.append({"id": manifest.id, "ok": False, "reason": f"Thiếu quyền sandbox: {', '.join(denied)}"})
                continue

            ok, reason, ed_ok = verify_plugin_file(manifest, pdir, self.trusted_pubkeys)
            if not ok:
                report.append({"id": manifest.id, "ok": False, "reason": reason})
                continue

            entry_path = os.path.realpath(os.path.join(pdir, manifest.entry))
            try:
                spec = importlib.util.spec_from_file_location(f"vuzbot_plugin_{manifest.id}", entry_path)
                if spec is None or spec.loader is None:
                    raise ImportError("Không tạo được spec plugin")
                mod = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(mod)
                handler = getattr(mod, "run", None)
                if not callable(handler):
                    raise AttributeError("Plugin phải định nghĩa hàm run(arg, ctx) -> str")
                self.plugins[manifest.id] = LoadedPlugin(manifest=manifest, trusted=ed_ok, handler=handler)
                report.append({"id": manifest.id, "version": manifest.version, "ok": True, "signed": ed_ok})
            except Exception as exc:
                report.append({"id": manifest.id, "ok": False, "reason": f"Lỗi nạp module: {exc}"})
        return report

    def invoke(self, plugin_id: str, arg: str, ctx: Optional[Dict[str, Any]] = None) -> str:
        lp = self.plugins.get(plugin_id)
        if lp is None or lp.handler is None:
            return f"❓ Không tìm thấy plugin '{plugin_id}'."
        safe_ctx = dict(ctx or {})
        safe_ctx["permissions"] = list(lp.manifest.permissions)
        return str(lp.handler(arg, safe_ctx))

    def list_plugins(self) -> List[Dict[str, Any]]:
        return [
            {
                "id": lp.manifest.id,
                "name": lp.manifest.name,
                "version": lp.manifest.version,
                "permissions": lp.manifest.permissions,
                "signed": lp.trusted,
                "description": lp.manifest.description,
            }
            for lp in sorted(self.plugins.values(), key=lambda x: x.manifest.id)
        ]
