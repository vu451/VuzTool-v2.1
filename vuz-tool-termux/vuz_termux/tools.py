"""Real system, network, security, privacy, plugin & Termux-Android bridge utilities."""

from __future__ import annotations

import asyncio
import base64
import hashlib
import hmac
import json
import os
import platform
import re
import shutil
import socket
import ssl
import subprocess
import time
import urllib.parse
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.request import Request, urlopen


def collect_system_diagnostics() -> Dict[str, Any]:
    mem_total_kb = 0
    mem_avail_kb = 0
    try:
        for line in Path("/proc/meminfo").read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.startswith("MemTotal:"):
                mem_total_kb = int(line.split()[1])
            elif line.startswith("MemAvailable:"):
                mem_avail_kb = int(line.split()[1])
    except OSError:
        pass

    load_avg = (0.0, 0.0, 0.0)
    try:
        load_avg = os.getloadavg()
    except OSError:
        pass

    disk = shutil.disk_usage(str(Path.home()))
    battery: Dict[str, Any] = {"source": "unavailable"}
    if shutil.which("termux-battery-status"):
        try:
            out = subprocess.check_output(["termux-battery-status"], timeout=2, text=True)
            battery = json.loads(out)
            battery["source"] = "termux-api"
        except Exception:
            pass
    else:
        for p in Path("/sys/class/power_supply").glob("*/capacity") if Path("/sys/class/power_supply").exists() else []:
            try:
                battery = {"percentage": int(p.read_text().strip()), "source": str(p.parent.name)}
                break
            except Exception:
                pass

    android_props: Dict[str, str] = {}
    if shutil.which("getprop"):
        for prop in ("ro.product.model", "ro.build.version.release", "ro.build.version.sdk", "ro.hardware"):
            try:
                val = subprocess.check_output(["getprop", prop], timeout=1, text=True).strip()
                if val:
                    android_props[prop] = val
            except Exception:
                pass

    mem_used_pct = round(((mem_total_kb - mem_avail_kb) / mem_total_kb) * 100.0, 1) if mem_total_kb else 0.0
    cpu_pct_est = min(100.0, round((load_avg[0] / max(os.cpu_count() or 1, 1)) * 100.0, 1))
    return {
        "os": platform.platform(),
        "arch": platform.machine(),
        "python": platform.python_version(),
        "cpu_cores": os.cpu_count() or 1,
        "load_1m_5m_15m": [round(x, 2) for x in load_avg],
        "cpu_pct_est": cpu_pct_est,
        "ram_total_mb": round(mem_total_kb / 1024, 1),
        "ram_avail_mb": round(mem_avail_kb / 1024, 1),
        "ram_used_pct": mem_used_pct,
        "disk_free_gb": round(disk.free / (1024**3), 2),
        "disk_total_gb": round(disk.total / (1024**3), 2),
        "termux_version": os.environ.get("TERMUX_VERSION", "native-linux"),
        "battery": battery,
        "android_props": android_props,
    }


async def _probe_port(host: str, port: int, timeout: float = 0.8) -> Optional[int]:
    try:
        conn = asyncio.open_connection(host, port)
        _, writer = await asyncio.wait_for(conn, timeout=timeout)
        writer.close()
        try:
            await writer.wait_closed()
        except Exception:
            pass
        return port
    except Exception:
        return None


def scan_ports_async(host: str, ports: List[int]) -> List[int]:
    async def _run() -> List[int]:
        results = await asyncio.gather(*(_probe_port(host, p) for p in ports))
        return sorted([p for p in results if p is not None])

    return asyncio.run(_run())


def inspect_network_target(host: str, port: int = 443) -> Dict[str, Any]:
    clean_host = host.replace("https://", "").replace("http://", "").split("/")[0].split(":")[0]
    ips: List[str] = []
    dns_ms = 0.0
    t0 = time.perf_counter()
    try:
        infos = socket.getaddrinfo(clean_host, port, type=socket.SOCK_STREAM)
        dns_ms = round((time.perf_counter() - t0) * 1000, 2)
        ips = sorted({str(info[4][0]) for info in infos})
    except Exception as exc:
        return {"ok": False, "host": clean_host, "error": f"DNS lookup failed: {exc}"}

    tls_info: Dict[str, Any] = {}
    try:
        ctx = ssl.create_default_context()
        with socket.create_connection((clean_host, port), timeout=4) as sock:
            with ctx.wrap_socket(sock, server_hostname=clean_host) as ssock:
                cert = ssock.getpeercert()
                tls_info = {
                    "cipher": ssock.cipher()[0] if ssock.cipher() else "unknown",
                    "version": ssock.version(),
                    "notAfter": cert.get("notAfter") if cert else None,
                    "subject": dict(x[0] for x in cert.get("subject", ())) if cert else {},
                }
    except Exception as exc:
        tls_info = {"error": str(exc)}

    common_ports = [21, 22, 53, 80, 443, 3000, 5000, 8080, 8443, 8787]
    open_ports = scan_ports_async(clean_host, common_ports)
    return {
        "ok": True,
        "host": clean_host,
        "dns_ms": dns_ms,
        "resolved_ips": ips,
        "tls": tls_info,
        "open_common_ports": open_ports,
    }


def score_password_strength(pw: str) -> Dict[str, Any]:
    charset = 0
    if any(c.islower() for c in pw):
        charset += 26
    if any(c.isupper() for c in pw):
        charset += 26
    if any(c.isdigit() for c in pw):
        charset += 10
    if any(not c.isalnum() for c in pw):
        charset += 32
    import math
    entropy = round(len(pw) * math.log2(max(charset, 1)), 1) if pw else 0.0
    label = "CRITICAL" if entropy < 35 else ("WEAK" if entropy < 55 else ("GOOD" if entropy < 75 else "STRONG"))
    return {"length": len(pw), "entropy_bits": entropy, "rating": label}


def decode_jwt_unverified(token: str) -> Dict[str, Any]:
    parts = token.strip().split(".")
    if len(parts) < 2:
        raise ValueError("Invalid JWT structure (need header.payload[.sig])")

    def _dec(seg: str) -> Any:
        pad = "=" * ((4 - len(seg) % 4) % 4)
        return json.loads(base64.urlsafe_b64decode(seg + pad).decode("utf-8"))

    return {"header": _dec(parts[0]), "payload": _dec(parts[1]), "has_signature": len(parts) == 3 and bool(parts[2])}


def strip_jpeg_exif_bytes(jpeg_bytes: bytes) -> Tuple[bytes, int]:
    """Pure-binary lossless JPEG metadata (APP1..APP15 / COM) stripper without external Pillow deps."""
    if len(jpeg_bytes) < 4 or jpeg_bytes[:2] != b"\xff\xd8":
        raise ValueError("Input is not a valid JPEG SOI header")
    out = bytearray(b"\xff\xd8")
    idx = 2
    stripped_segments = 0
    n = len(jpeg_bytes)
    while idx < n:
        if jpeg_bytes[idx] != 0xFF:
            out.extend(jpeg_bytes[idx:])
            break
        while idx < n and jpeg_bytes[idx] == 0xFF:
            idx += 1
        if idx >= n:
            break
        marker = jpeg_bytes[idx]
        idx += 1
        if marker == 0xD9:  # EOI
            out.extend(b"\xff\xd9")
            break
        if marker == 0xDA:  # SOS (Start of Scan -> compressed image data follows until EOI)
            out.extend(b"\xff\xda")
            out.extend(jpeg_bytes[idx:])
            break
        if marker == 0x00 or (0xD0 <= marker <= 0xD7) or marker == 0x01:
            out.extend(bytes((0xFF, marker)))
            continue
        if idx + 2 > n:
            break
        seg_len = int.from_bytes(jpeg_bytes[idx:idx + 2], "big")
        seg_end = idx + seg_len
        if seg_end > n or seg_len < 2:
            raise ValueError("Malformed JPEG segment length")
        # Strip APP1 (EXIF/XMP), APP2..APP15 (except APP0 JFIF), and COM (0xFE)
        if (0xE1 <= marker <= 0xEF) or marker == 0xFE:
            stripped_segments += 1
        else:
            out.extend(bytes((0xFF, marker)))
            out.extend(jpeg_bytes[idx:seg_end])
        idx = seg_end
    return bytes(out), stripped_segments


def verify_and_run_plugin(plugin_record: Dict[str, Any], user_input: str) -> Dict[str, Any]:
    manifest_raw = str(plugin_record.get("manifest_json", ""))
    expected_sha = str(plugin_record.get("sha256", "")).lower()
    actual_sha = hashlib.sha256(manifest_raw.encode("utf-8")).hexdigest().lower()
    if not expected_sha or not hmac.compare_digest(expected_sha, actual_sha):
        return {"ok": False, "error": "Plugin SHA-256 integrity mismatch (execution blocked)"}
    if not plugin_record.get("is_trusted"):
        return {"ok": False, "error": "Untrusted plugin blocked by security policy"}
    manifest = json.loads(manifest_raw)
    action = manifest.get("action")
    if action == "text_hash_sha256":
        return {"ok": True, "action": action, "sha256": hashlib.sha256(user_input.encode("utf-8")).hexdigest()}
    if action == "http_get_status":
        target = str(manifest.get("url", "https://{{input}}")).replace("{{input}}", user_input.strip())
        if not target.startswith("https://"):
            return {"ok": False, "error": "Only HTTPS targets permitted"}
        req = Request(target, method="HEAD", headers={"User-Agent": "VuzTool-Termux/2.1"})
        with urlopen(req, timeout=5) as resp:
            return {"ok": True, "action": action, "url": target, "status": resp.status}
    return {"ok": False, "error": f"Unsupported action in Termux safe runner: {action}"}


def emit_android_bridge_payload(action: str, data: Dict[str, Any]) -> Dict[str, Any]:
    """Write bridge exchange payload for 2-way Termux <-> Android APK inspection and emit deep link command."""
    bridge_dir = Path.home() / ".vuztool" / "bridge"
    bridge_dir.mkdir(parents=True, exist_ok=True)
    ts_ms = int(time.time() * 1000)
    payload = {"action": action, "timestamp_ms": ts_ms, "data": data}
    out_file = bridge_dir / "latest_bridge.json"
    out_file.write_text(json.dumps(payload, indent=2), encoding="utf-8")

    raw_target = str(data.get("target") or data.get("platform") or "termux_host").strip()
    safe_target = "".join(ch for ch in raw_target if ch.isalnum() or ch in "._-")[:64] or "termux_host"

    summary_parts: List[str] = []
    if data.get("python"):
        summary_parts.append(f"Py {data.get('python')}")
    if data.get("ram_used_pct") is not None:
        summary_parts.append(f"RAM {data.get('ram_used_pct')}%")
    if data.get("cpu_cores") is not None:
        summary_parts.append(f"CPU {data.get('cpu_cores')}")
    if data.get("summary") and not summary_parts:
        summary_parts.append(str(data.get("summary")))
    safe_summary = " | ".join(summary_parts).replace("\x1b", "")[:180]

    envelope = {
        "action": action,
        "ts": ts_ms,
        "target": safe_target,
        "summary": safe_summary,
    }
    encoded = base64.urlsafe_b64encode(
        json.dumps(envelope, separators=(",", ":")).encode("utf-8")
    ).decode("ascii").rstrip("=")
    deep_link = f"vuztool://bridge?payload={encoded}"
    launched = False
    if shutil.which("am"):
        try:
            subprocess.run(
                ["am", "start", "-a", "android.intent.action.VIEW", "-d", deep_link, "com.aistudio.vuztool.kxmpzq"],
                timeout=2,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                check=False,
            )
            launched = True
        except Exception:
            launched = False
    return {"ok": True, "bridge_file": str(out_file), "deep_link": deep_link, "android_intent_sent": launched}


def inspect_x11_desktop_status() -> Dict[str, Any]:
    props_path = Path.home() / ".termux" / "termux.properties"
    allow_external = False
    if props_path.exists():
        for line in props_path.read_text(encoding="utf-8", errors="ignore").splitlines():
            stripped = line.strip()
            if not stripped.startswith("#") and stripped.replace(" ", "") == "allow-external-apps=true":
                allow_external = True
                break
    disk = shutil.disk_usage(str(Path.home()))
    bins = ("termux-x11", "xfce4-session", "startxfce4", "startlxqt", "vncserver", "code-server", "node", "clang")
    available = {b: (shutil.which(b) is not None) for b in bins}
    return {
        "ok": True,
        "arch": platform.machine(),
        "allow_external_apps": allow_external,
        "disk_free_mb": round(disk.free / (1024 * 1024), 1),
        "binaries": available,
    }


def enable_allow_external_apps() -> Dict[str, Any]:
    termux_dir = Path.home() / ".termux"
    termux_dir.mkdir(parents=True, exist_ok=True)
    props_path = termux_dir / "termux.properties"
    lines: List[str] = []
    if props_path.exists():
        lines = props_path.read_text(encoding="utf-8", errors="ignore").splitlines()
    already = any((not l.strip().startswith("#")) and l.strip().replace(" ", "") == "allow-external-apps=true" for l in lines)
    if not already:
        lines.append("allow-external-apps=true")
        props_path.write_text("\n".join(lines).strip() + "\n", encoding="utf-8")
    reloaded = False
    if shutil.which("termux-reload-settings"):
        try:
            subprocess.run(["termux-reload-settings"], timeout=3, check=False)
            reloaded = True
        except Exception:
            reloaded = False
    return {"ok": True, "allow_external_apps": True, "already_present": already, "reloaded": reloaded}


def stop_x11_desktop() -> Dict[str, Any]:
    """Stops only allowlisted X11/DE/VNC user processes cleanly."""
    targets = ("termux-x11", "xfce4-session", "startxfce4", "startlxqt", "Xtigervnc", "code-server")
    stopped: List[str] = []
    if shutil.which("pkill"):
        for proc_name in targets:
            try:
                res = subprocess.run(["pkill", "-x", proc_name], timeout=2, check=False)
                if res.returncode == 0:
                    stopped.append(proc_name)
            except Exception:
                pass
    return {"ok": True, "stopped_processes": stopped}


def collect_doctor_report(client: Any, *, include_auth_diag: bool = True) -> Dict[str, Any]:
    """Run full Termux + Local Backend + Auth 401 + Ed25519 + X11 + AI Kit readiness check."""
    sys_diag = collect_system_diagnostics()
    x11_diag = inspect_x11_desktop_status()
    off_ok, off_msg, off_payload = client.verify_cached_license_offline()

    kit_diag: Dict[str, Any] = {}
    try:
        from .vuz_kit import collect_kit_status

        kit_diag = collect_kit_status()
    except Exception as exc:
        kit_diag = {"ok": False, "error": str(exc)}

    health_status, health_body = client.health()
    auth_diag: Optional[Dict[str, Any]] = None
    if include_auth_diag:
        ast, abody = client.auth_diagnostics()
        auth_diag = {"http_status": ast, **abody}

    recommendations: List[str] = []
    if health_status == 0:
        recommendations.append(
            f"Backend unreachable at {client.base_url}. Start vuz-backend via: cd vuz-backend && python3 vuz_server.py"
        )
    elif health_status == 401 or (auth_diag and not auth_diag.get("token_valid", True)):
        code = (auth_diag or {}).get("diagnosis_code") or health_body.get("code") or "HTTP_401"
        hint = (auth_diag or {}).get("hint") or "Provide X-Vuz-Session-Token or re-authenticate via login."
        recommendations.append(f"Auth 401 ({code}): {hint}")

    if health_status == 200 and health_body.get("emergency_locked"):
        recommendations.append("Backend Emergency Lock is ACTIVE: non-super-admin logins and mutations return 503.")

    if not off_ok:
        recommendations.append(f"Offline Ed25519 license notice: {off_msg}")

    if not x11_diag.get("allow_external_apps"):
        recommendations.append("Termux:X11: Run `vuz --x11-enable-external` to allow external Termux:X11 app IPC.")

    if not x11_diag.get("binaries", {}).get("termux-x11"):
        recommendations.append("Optional desktop: install `pkg install termux-x11-nightly xfce4` for GUI desktop.")

    router_ready = bool((kit_diag.get("router") or {}).get("running"))
    if not router_ready:
        recommendations.append("9Router daemon offline (optional for AI Kit): run `vuz --kit-start`.")

    overall_ok = health_status == 200 and (
        not include_auth_diag or (auth_diag is not None and auth_diag.get("http_status") == 200)
    )
    return {
        "ok": overall_ok,
        "backend_url": client.base_url,
        "backend_health": {"http_status": health_status, **health_body},
        "auth_diagnostics": auth_diag,
        "license_offline": {
            "ok": off_ok,
            "message": off_msg,
            "plan_code": (off_payload or {}).get("plan_code") if isinstance(off_payload, dict) else None,
        },
        "system": sys_diag,
        "termux_x11": x11_diag,
        "ai_kit": kit_diag,
        "recommendations": recommendations,
    }


