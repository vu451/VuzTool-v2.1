"""Authorized uptime, SSL expiry, DNS, TCP port, and page-diff checks (stdlib only)."""
from __future__ import annotations

import datetime
import hashlib
import socket
import ssl
import time
import urllib.error
import urllib.parse
import urllib.request
from typing import Any, Dict, List, Optional

from .. import VERSION
from ..utils.http import validate_outbound_url


def check_http_uptime(url: str, timeout: float = 10.0, allow_loopback: bool = False) -> Dict[str, Any]:
    """Perform a single SSRF-guarded HTTP GET probe and return latency + status."""
    ok_url, clean_or_reason = validate_outbound_url(url, allow_loopback=allow_loopback, resolve_dns=True)
    if not ok_url:
        return {"ok": False, "url": url, "status": 0, "latency_ms": 0, "error": clean_or_reason}

    start = time.monotonic()
    req = urllib.request.Request(clean_or_reason, headers={"User-Agent": f"VuzBot-Monitor/{VERSION}"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            status = int(resp.getcode() or 200)
            elapsed = int((time.monotonic() - start) * 1000)
            return {"ok": 200 <= status < 400, "url": clean_or_reason, "status": status, "latency_ms": elapsed, "error": ""}
    except urllib.error.HTTPError as exc:
        elapsed = int((time.monotonic() - start) * 1000)
        return {"ok": False, "url": clean_or_reason, "status": int(exc.code), "latency_ms": elapsed, "error": f"HTTP {exc.code}"}
    except Exception as exc:
        elapsed = int((time.monotonic() - start) * 1000)
        return {"ok": False, "url": clean_or_reason, "status": 0, "latency_ms": elapsed, "error": str(exc)[:140]}


def check_ssl_expiry(host: str, port: int = 443, timeout: float = 8.0) -> Dict[str, Any]:
    """Inspect a TLS certificate expiration date and remaining days."""
    clean_host = (host or "").strip()
    if not clean_host:
        return {"ok": False, "host": host, "days_left": -1, "error": "Thiếu hostname"}
    ctx = ssl.create_default_context()
    try:
        with socket.create_connection((clean_host, int(port)), timeout=timeout) as sock:
            with ctx.wrap_socket(sock, server_hostname=clean_host) as ssock:
                cert = ssock.getpeercert()
        not_after = cert.get("notAfter") if cert else None
        if not not_after:
            return {"ok": False, "host": clean_host, "days_left": -1, "error": "Không đọc được notAfter"}
        exp = datetime.datetime.strptime(not_after, "%b %d %H:%M:%S %Y %Z").replace(tzinfo=datetime.timezone.utc)
        days_left = (exp - datetime.datetime.now(datetime.timezone.utc)).days
        return {"ok": days_left > 0, "host": clean_host, "expires_at": exp.isoformat(), "days_left": days_left, "error": ""}
    except Exception as exc:
        return {"ok": False, "host": clean_host, "days_left": -1, "error": str(exc)[:140]}


def check_dns(host: str) -> Dict[str, Any]:
    """Resolve IPv4/IPv6 addresses for ``host`` using the system resolver."""
    clean = (host or "").strip()
    try:
        infos = socket.getaddrinfo(clean, None)
        ips: List[str] = sorted({str(info[4][0]) for info in infos})
        return {"ok": bool(ips), "host": clean, "ips": ips, "error": ""}
    except OSError as exc:
        return {"ok": False, "host": clean, "ips": [], "error": str(exc)[:140]}


def check_tcp_port(host: str, port: int, timeout: float = 4.0) -> Dict[str, Any]:
    """Test whether a single authorized TCP port accepts connections."""
    start = time.monotonic()
    try:
        with socket.create_connection((str(host).strip(), int(port)), timeout=timeout):
            return {"ok": True, "host": host, "port": int(port), "latency_ms": int((time.monotonic() - start) * 1000), "error": ""}
    except OSError as exc:
        return {"ok": False, "host": host, "port": int(port), "latency_ms": int((time.monotonic() - start) * 1000), "error": str(exc)[:140]}


def check_website_diff(
    url: str,
    prev_sha256: Optional[str] = None,
    timeout: float = 10.0,
    allow_loopback: bool = False,
) -> Dict[str, Any]:
    """Fetch page bytes and report SHA-256 hash change vs ``prev_sha256``."""
    ok_url, clean_or_reason = validate_outbound_url(url, allow_loopback=allow_loopback, resolve_dns=True)
    if not ok_url:
        return {"ok": False, "changed": False, "sha256": "", "error": clean_or_reason}
    req = urllib.request.Request(clean_or_reason, headers={"User-Agent": f"VuzBot-Monitor/{VERSION}"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = resp.read(262144)
        digest = hashlib.sha256(body).hexdigest()
        changed = prev_sha256 is not None and digest != prev_sha256
        return {"ok": True, "url": clean_or_reason, "sha256": digest, "bytes": len(body), "changed": changed, "error": ""}
    except Exception as exc:
        return {"ok": False, "url": clean_or_reason, "changed": False, "sha256": "", "error": str(exc)[:140]}
