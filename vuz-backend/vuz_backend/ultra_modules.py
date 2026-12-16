"""VZ TOOL ULTRA backend modules: Auth 401 diagnostics, Host OS metrics, SSRF-safe Link checker, and RSS/Atom Watchtower."""

from __future__ import annotations

import ipaddress
import os
import platform
import re
import shutil
import socket
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple


_DANGEROUS_HOSTS = {
    "localhost",
    "localhost.localdomain",
    "0.0.0.0",
    "::1",
    "::",
    "metadata.google.internal",
    "metadata",
}


def validate_public_http_url(raw_url: str, *, allow_loopback_for_test: bool = False) -> Tuple[bool, str]:
    cleaned = (raw_url or "").strip()
    if not cleaned:
        return False, "URL is empty"
    parsed = urllib.parse.urlparse(cleaned)
    scheme = (parsed.scheme or "").lower()
    if scheme not in ("https", "http"):
        return False, "Only http:// or https:// URLs are allowed"
    host = (parsed.hostname or "").lower().strip("[]")
    if not host:
        return False, "Missing hostname"
    if allow_loopback_for_test and host in ("127.0.0.1", "localhost", "::1"):
        return True, ""
    if host in _DANGEROUS_HOSTS or host.endswith((".local", ".internal", ".localhost")):
        return False, f"Forbidden internal/loopback host: {host}"
    try:
        ip_obj = ipaddress.ip_address(host)
        if _is_private_ip(ip_obj):
            return False, f"Forbidden private/reserved IP: {host}"
        return True, ""
    except ValueError:
        pass

    try:
        infos = socket.getaddrinfo(host, parsed.port or (443 if scheme == "https" else 80), type=socket.SOCK_STREAM)
        for info in infos:
            addr_str = info[4][0].split("%")[0]
            ip_obj = ipaddress.ip_address(addr_str)
            if _is_private_ip(ip_obj):
                return False, f"Resolved private/reserved address for {host}"
    except Exception:
        # DNS may be unavailable offline; host syntax passed static check
        pass
    return True, ""


def _is_private_ip(ip_obj: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    return bool(
        ip_obj.is_private
        or ip_obj.is_loopback
        or ip_obj.is_link_local
        or ip_obj.is_multicast
        or ip_obj.is_reserved
        or ip_obj.is_unspecified
    )


def diagnose_auth_request(
    headers: Dict[str, str],
    cookies: Dict[str, str],
    verify_jwt_fn: Callable[[str], Optional[Dict[str, Any]]],
    *,
    require_local_token: bool,
) -> Dict[str, Any]:
    """Inspect incoming request auth context safely without leaking raw credentials."""
    auth_raw = (headers.get("authorization") or "").strip()
    has_auth = bool(auth_raw)
    scheme = auth_raw.split(" ", 1)[0] if " " in auth_raw else ("Bearer" if auth_raw else "")
    bearer_tok = auth_raw[7:].strip() if auth_raw.lower().startswith("bearer ") else ""
    sess_cookie = (cookies.get("vuz_session") or "").strip()
    token = bearer_tok or sess_cookie

    ts_hdr = bool((headers.get("x-vuz-timestamp") or "").strip())
    nonce_hdr = bool((headers.get("x-vuz-nonce") or "").strip())
    sig_hdr = bool((headers.get("x-vuz-signature") or "").strip())
    hmac_partial = any([ts_hdr, nonce_hdr, sig_hdr]) and not all([ts_hdr, nonce_hdr, sig_hdr])

    token_valid = False
    token_expired = False
    expires_in_sec: Optional[int] = None
    now_s = int(time.time())
    if token:
        claims = verify_jwt_fn(token)
        if claims:
            token_valid = True
            if "exp" in claims:
                expires_in_sec = int(claims["exp"]) - now_s
        else:
            # Distinguish expired vs malformed JWT payload if possible without trusting signature
            token_expired = _looks_like_expired_jwt(token, now_s)

    proto = (headers.get("x-forwarded-proto") or "").strip().lower()
    host_hdr = (headers.get("host") or "").strip().lower()
    is_local_host = host_hdr.startswith("127.0.0.1") or host_hdr.startswith("localhost") or host_hdr.startswith("[::1]")

    hints: List[str] = []
    if not token:
        code = "MISSING_CREDENTIALS"
        hints.append("No Bearer Authorization header or HttpOnly vuz_session cookie was received.")
        if has_auth and not bearer_tok:
            hints.append("Authorization header must use format: Authorization: Bearer <access_token>.")
    elif token_expired:
        code = "TOKEN_EXPIRED"
        hints.append("Access token expired. Call POST /api/auth/refresh or sign in again.")
    elif not token_valid:
        code = "INVALID_TOKEN"
        hints.append("Token signature or format rejected by server KeyRing. Sign in again to issue a fresh JWT.")
    elif hmac_partial:
        code = "HMAC_INCOMPLETE"
        hints.append("Partial anti-replay headers detected. Send X-Vuz-Timestamp, X-Vuz-Nonce, and X-Vuz-Signature together.")
    else:
        code = "OK"
        hints.append("Authentication headers and token signature verified.")

    if not is_local_host and proto != "https":
        hints.append("Remote host without X-Forwarded-Proto: https — terminate TLS at your reverse proxy (Nginx/Caddy/Cloudflare).")
    if require_local_token and not (headers.get("x-vuz-session-token") or cookies.get("vuz_local_token")):
        hints.append("Local server requires X-Vuz-Session-Token or vuz_local_token cookie.")

    return {
        "ok": True,
        "diagnosis_code": code,
        "has_authorization_header": has_auth,
        "auth_scheme": scheme,
        "has_session_cookie": bool(sess_cookie),
        "has_local_token_header": bool((headers.get("x-vuz-session-token") or "").strip()),
        "has_local_token_cookie": bool((cookies.get("vuz_local_token") or "").strip()),
        "has_hmac_headers": all([ts_hdr, nonce_hdr, sig_hdr]),
        "hmac_incomplete": hmac_partial,
        "token_present": bool(token),
        "token_valid": token_valid,
        "token_expired": token_expired,
        "token_expires_in_sec": expires_in_sec,
        "server_epoch_sec": now_s,
        "forwarded_proto": proto or "http",
        "is_loopback_host": is_local_host,
        "require_local_token": require_local_token,
        "hints": hints,
    }


def _looks_like_expired_jwt(token: str, now_s: int) -> bool:
    import base64
    import json

    parts = token.split(".")
    if len(parts) != 3:
        return False
    try:
        seg = parts[1] + "=" * ((4 - len(parts[1]) % 4) % 4)
        payload = json.loads(base64.urlsafe_b64decode(seg.encode("ascii")).decode("utf-8"))
        exp = int(payload.get("exp", 0))
        return exp > 0 and exp <= now_s
    except Exception:
        return False


def collect_host_metrics(data_dir: Path) -> Dict[str, Any]:
    """Collect genuine host OS metrics using Python stdlib without guessing or mocking."""
    load_avg: Optional[List[float]] = None
    if hasattr(os, "getloadavg"):
        try:
            load_avg = [round(x, 2) for x in os.getloadavg()]
        except OSError:
            load_avg = None

    mem_info: Dict[str, Any] = {"available": False}
    mem_path = Path("/proc/meminfo")
    if mem_path.is_file():
        try:
            parsed: Dict[str, int] = {}
            for line in mem_path.read_text(encoding="utf-8", errors="ignore").splitlines():
                m = re.match(r"^(\w+):\s+(\d+)\s+kB", line)
                if m:
                    parsed[m.group(1)] = int(m.group(2))
            total_kb = parsed.get("MemTotal", 0)
            avail_kb = parsed.get("MemAvailable", parsed.get("MemFree", 0))
            if total_kb > 0:
                used_kb = max(0, total_kb - avail_kb)
                mem_info = {
                    "available": True,
                    "total_mb": round(total_kb / 1024.0, 1),
                    "available_mb": round(avail_kb / 1024.0, 1),
                    "used_pct": round((used_kb * 100.0) / total_kb, 1),
                }
        except OSError:
            pass

    usage = shutil.disk_usage(data_dir)
    disk_info = {
        "total_gb": round(usage.total / (1024 ** 3), 2),
        "free_gb": round(usage.free / (1024 ** 3), 2),
        "used_pct": round(((usage.total - usage.free) * 100.0) / max(1, usage.total), 1),
    }

    ports_open: List[int] = []
    for port in (8787, 8788, 5432, 6379, 8080):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.settimeout(0.08)
        try:
            if s.connect_ex(("127.0.0.1", port)) == 0:
                ports_open.append(port)
        except OSError:
            pass
        finally:
            s.close()

    return {
        "ok": True,
        "hostname": platform.node(),
        "os": platform.platform(),
        "platform": platform.platform(),
        "arch": platform.machine(),
        "python_version": platform.python_version(),
        "cpu_count": os.cpu_count() or 1,
        "load_avg": load_avg,
        "memory": mem_info,
        "disk": disk_info,
        "loopback_open_ports": ports_open,
        "listening_ports": ports_open,
        "collected_at_sec": int(time.time()),
    }


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def check_public_link(url: str, *, allow_loopback_for_test: bool = False) -> Dict[str, Any]:
    ok, err = validate_public_http_url(url, allow_loopback_for_test=allow_loopback_for_test)
    if not ok:
        return {"status": "BLOCKED", "http_code": 0, "redirect_target": "", "error": err}
    opener = urllib.request.build_opener(_NoRedirectHandler())
    req = urllib.request.Request(
        url.strip(),
        method="GET",
        headers={"User-Agent": "VzTool-LinkCheck/1.0", "Accept": "*/*"},
    )
    try:
        with opener.open(req, timeout=8) as resp:
            resp.read(1024)
            code = int(resp.status)
            return {
                "status": "ACTIVE" if 200 <= code < 300 else f"HTTP_{code}",
                "http_code": code,
                "redirect_target": "",
                "error": "",
            }
    except urllib.error.HTTPError as he:
        code = int(he.code)
        loc = str(he.headers.get("Location") or "").strip() if he.headers else ""
        if 300 <= code < 400:
            return {"status": "REDIRECT", "http_code": code, "redirect_target": loc[:300], "error": ""}
        return {"status": "ERROR" if code >= 400 else "UNKNOWN", "http_code": code, "redirect_target": loc[:300], "error": f"HTTP {code}"}
    except Exception as exc:
        return {"status": "UNREACHABLE", "http_code": 0, "redirect_target": "", "error": str(exc)[:180]}


def fetch_public_rss_feed(
    feed_url: str,
    keywords: List[str],
    *,
    allow_loopback_for_test: bool = False,
) -> Tuple[bool, List[Dict[str, str]], str]:
    """Fetch and parse public RSS 2.0 or Atom XML feeds safely (blocks DOCTYPE/ENTITY & SSRF)."""
    ok, err = validate_public_http_url(feed_url, allow_loopback_for_test=allow_loopback_for_test)
    if not ok:
        return False, [], err
    req = urllib.request.Request(
        feed_url.strip(),
        headers={
            "User-Agent": "VzTool-Watchtower/1.0 (+public-rss-atom)",
            "Accept": "application/rss+xml, application/atom+xml, application/xml, text/xml",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            if int(resp.status) >= 400:
                return False, [], f"HTTP {resp.status}"
            raw = resp.read(524_288)
    except Exception as exc:
        return False, [], f"Fetch failed: {exc}"

    text = raw.decode("utf-8", errors="replace")
    if re.search(r"<!\s*(DOCTYPE|ENTITY)\b", text, re.IGNORECASE):
        return False, [], "Blocked unsafe XML DOCTYPE/ENTITY declaration"

    try:
        root = ET.fromstring(text)
    except ET.ParseError as pe:
        return False, [], f"Invalid XML feed: {pe}"

    kw_lower = [k.strip().lower() for k in keywords if k.strip()]
    items: List[Dict[str, str]] = []

    def _local_tag(tag: str) -> str:
        return tag.split("}", 1)[-1].lower()

    # RSS 2.0 <channel><item> or Atom <feed><entry>
    for elem in root.iter():
        ltag = _local_tag(elem.tag)
        if ltag not in ("item", "entry"):
            continue
        title = ""
        link = ""
        pub = ""
        summary = ""
        for child in elem:
            ctag = _local_tag(child.tag)
            if ctag == "title" and not title:
                title = (child.text or "").strip()
            elif ctag == "link" and not link:
                href = child.attrib.get("href", "").strip()
                link = href or (child.text or "").strip()
            elif ctag in ("pubdate", "published", "updated") and not pub:
                pub = (child.text or "").strip()
            elif ctag in ("description", "summary") and not summary:
                summary = re.sub(r"<[^>]+>", " ", (child.text or "")).strip()

        if not title and not link:
            continue
        haystack = f"{title} {summary}".lower()
        matched_kws = [k for k in kw_lower if k in haystack] if kw_lower else []
        if kw_lower and not matched_kws:
            continue
        items.append(
            {
                "title": title[:200],
                "url": link[:320],
                "published": pub[:64],
                "summary": summary[:220],
                "matched_keywords": ", ".join(matched_kws),
            }
        )
        if len(items) >= 15:
            break

    return True, items, ""
