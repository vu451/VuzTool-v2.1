"""Pure-stdlib HTTP helpers with URL validation and redacted error messages."""
from __future__ import annotations

import ipaddress
import json
import socket
import urllib.error
import urllib.parse
import urllib.request
from typing import Any, Dict, Mapping, Optional, Tuple

from .. import VERSION
from .redact import redact

_DEFAULT_USER_AGENT = f"VuzBot/{VERSION}"


def validate_outbound_url(
    url: str,
    allow_loopback: bool = False,
    resolve_dns: bool = True,
) -> Tuple[bool, str]:
    """Validate an outbound HTTP(S) URL against non-HTTP schemes and private IPs.

    Returns ``(True, clean_url)`` when allowed, or ``(False, reason_vi)``.
    """
    raw = (url or "").strip()
    if not raw:
        return False, "URL không được để trống"
    try:
        parsed = urllib.parse.urlparse(raw)
    except ValueError:
        return False, "URL không hợp lệ"

    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        return False, "Chỉ hỗ trợ http:// hoặc https://"

    host = parsed.hostname.lower().strip("[]")
    if host in ("127.0.0.1", "localhost", "::1"):
        if allow_loopback:
            return True, raw
        return False, f"Đã chặn địa chỉ loopback ({host})"

    # Direct IP literal check works even when DNS resolution is disabled.
    try:
        ip_lit = ipaddress.ip_address(host)
    except ValueError:
        ip_lit = None

    if ip_lit is not None:
        if ip_lit.is_loopback and allow_loopback:
            return True, raw
        if (
            ip_lit.is_private
            or ip_lit.is_loopback
            or ip_lit.is_link_local
            or ip_lit.is_multicast
            or ip_lit.is_reserved
            or ip_lit.is_unspecified
        ):
            return False, f"Đã chặn địa chỉ IP nội bộ ({host})"
        return True, raw

    if resolve_dns:
        port = parsed.port or (443 if parsed.scheme == "https" else 80)
        try:
            infos = socket.getaddrinfo(host, port, type=socket.SOCK_STREAM)
            for info in infos:
                ip = ipaddress.ip_address(info[4][0])
                if ip.is_loopback and allow_loopback:
                    continue
                if (
                    ip.is_private
                    or ip.is_loopback
                    or ip.is_link_local
                    or ip.is_multicast
                    or ip.is_reserved
                    or ip.is_unspecified
                ):
                    return False, f"Đã chặn địa chỉ nội bộ ({host})"
        except OSError:
            # Allow offline callers to fail later with normal network error handling.
            pass

    return True, raw


def is_safe_url(url: str, allow_loopback: bool = True) -> Tuple[bool, str]:
    """Compatibility helper for web task URL checks."""
    return validate_outbound_url(url, allow_loopback=allow_loopback, resolve_dns=True)


def http_json(
    url: str,
    payload: Optional[Any] = None,
    headers: Optional[Mapping[str, str]] = None,
    timeout: float = 30.0,
    method: Optional[str] = None,
) -> Any:
    """Send an HTTP JSON request using stdlib ``urllib`` and parse JSON response."""
    hdrs: Dict[str, str] = {
        "Content-Type": "application/json",
        "User-Agent": _DEFAULT_USER_AGENT,
    }
    if headers:
        hdrs.update(headers)
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8") if payload is not None else None
    req_method = method or ("POST" if data is not None else "GET")
    req = urllib.request.Request(url, data=data, headers=hdrs, method=req_method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace") or "{}"
    except urllib.error.HTTPError:
        raise
    except urllib.error.URLError as exc:
        raise urllib.error.URLError(redact(str(exc.reason))) from exc
    return json.loads(raw)


def http_form(
    url: str,
    form: Mapping[str, Any],
    headers: Optional[Mapping[str, str]] = None,
    timeout: float = 30.0,
) -> Any:
    """Send an ``application/x-www-form-urlencoded`` POST request and parse JSON."""
    hdrs: Dict[str, str] = {
        "Content-Type": "application/x-www-form-urlencoded",
        "User-Agent": _DEFAULT_USER_AGENT,
    }
    if headers:
        hdrs.update(headers)
    data = urllib.parse.urlencode(form).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=hdrs, method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8", errors="replace") or "{}"
    return json.loads(raw)


def reachable(url: str, timeout: float = 3.0) -> bool:
    """Return True if ``url`` responds with any HTTP status (including 401/404)."""
    req = urllib.request.Request(url, headers={"User-Agent": _DEFAULT_USER_AGENT})
    try:
        with urllib.request.urlopen(req, timeout=timeout):
            return True
    except urllib.error.HTTPError:
        return True
    except OSError:
        return False
    except urllib.error.URLError:
        return False
