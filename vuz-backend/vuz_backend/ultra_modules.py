"""VZ TOOL ULTRA backend modules: Auth 401 diagnostics, Host OS metrics, SSRF-safe Link checker, and RSS/Atom Watchtower."""

from __future__ import annotations

import ipaddress
import os
import platform
import re
import shutil
import socket
import ssl
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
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

    runtimes: Dict[str, Dict[str, Any]] = {}
    for bin_name in ("docker", "tmux", "proot", "qemu-system-x86_64", "termux-x11", "vncserver", "node", "python3"):
        resolved = shutil.which(bin_name)
        runtimes[bin_name] = {"available": bool(resolved), "path": resolved or ""}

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
        "runtimes": runtimes,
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


def _probe_tls_certificate(host: str, port: int = 443) -> Dict[str, Any]:
    out: Dict[str, Any] = {
        "tls_available": False,
        "protocol": "",
        "cipher": "",
        "cert_subject": "",
        "cert_issuer": "",
        "expires_in_days": None,
        "error": "",
    }
    try:
        ctx = ssl.create_default_context()
        with socket.create_connection((host, port), timeout=5) as sock:
            with ctx.wrap_socket(sock, server_hostname=host) as ssock:
                out["tls_available"] = True
                out["protocol"] = ssock.version() or ""
                c_info = ssock.cipher()
                out["cipher"] = c_info[0] if c_info else ""
                cert = ssock.getpeercert() or {}
                subj_parts = [f"{k}={v}" for rdn in cert.get("subject", ()) for k, v in rdn]
                iss_parts = [f"{k}={v}" for rdn in cert.get("issuer", ()) for k, v in rdn]
                out["cert_subject"] = ", ".join(subj_parts)[:180]
                out["cert_issuer"] = ", ".join(iss_parts)[:180]
                not_after = cert.get("notAfter")
                if not_after:
                    dt = datetime.strptime(not_after, "%b %d %H:%M:%S %Y %Z").replace(tzinfo=timezone.utc)
                    delta = dt - datetime.now(timezone.utc)
                    out["expires_in_days"] = int(delta.total_seconds() // 86400)
    except Exception as exc:
        out["error"] = str(exc)[:180]
    return out


def inspect_web_target(raw_url: str, *, allow_loopback_for_test: bool = False) -> Dict[str, Any]:
    """Inspect a public HTTP/HTTPS target for headers, redirects, TLS, cookies, mixed content, and tech hints."""
    ok, err = validate_public_http_url(raw_url, allow_loopback_for_test=allow_loopback_for_test)
    if not ok:
        return {"ok": False, "error": err, "code": "INVALID_URL"}

    opener = urllib.request.build_opener(_NoRedirectHandler())
    current_url = raw_url.strip()
    redirect_chain: List[Dict[str, Any]] = []
    final_headers: Dict[str, str] = {}
    set_cookie_headers: List[str] = []
    final_status = 0
    body_sample = ""
    t0 = time.monotonic()

    for _ in range(6):
        hop_ok, hop_err = validate_public_http_url(current_url, allow_loopback_for_test=allow_loopback_for_test)
        if not hop_ok:
            return {"ok": False, "error": f"Redirect blocked: {hop_err}", "code": "REDIRECT_BLOCKED", "redirect_chain": redirect_chain}
        req = urllib.request.Request(
            current_url,
            method="GET",
            headers={"User-Agent": "VzTool-WebInspector/1.1 (+security-audit)", "Accept": "text/html,application/json,*/*"},
        )
        try:
            with opener.open(req, timeout=8) as resp:
                final_status = int(resp.status)
                for hk, hv in resp.headers.items():
                    if hk.lower() == "set-cookie":
                        set_cookie_headers.append(hv)
                    else:
                        final_headers[hk.lower()] = hv
                body_sample = resp.read(65_536).decode("utf-8", errors="replace")
                break
        except urllib.error.HTTPError as he:
            code = int(he.code)
            loc = str(he.headers.get("Location") or "").strip() if he.headers else ""
            if 300 <= code < 400 and loc:
                next_url = urllib.parse.urljoin(current_url, loc)
                redirect_chain.append({"url": current_url, "status_code": code, "location": next_url[:300]})
                current_url = next_url
                continue
            final_status = code
            if he.headers:
                for hk, hv in he.headers.items():
                    if hk.lower() == "set-cookie":
                        set_cookie_headers.append(hv)
                    else:
                        final_headers[hk.lower()] = hv
            break
        except Exception as exc:
            return {
                "ok": False,
                "error": f"Request failed: {str(exc)[:180]}",
                "code": "FETCH_FAILED",
                "redirect_chain": redirect_chain,
            }

    duration_ms = int((time.monotonic() - t0) * 1000)
    parsed_final = urllib.parse.urlparse(current_url)
    is_https = parsed_final.scheme.lower() == "https"
    tls_info = _probe_tls_certificate(parsed_final.hostname or "", parsed_final.port or 443) if is_https and parsed_final.hostname else {"tls_available": False}

    findings: List[Dict[str, str]] = []
    score = 100

    def _add(header: str, status: str, detail: str, penalty: int = 0) -> None:
        nonlocal score
        score = max(0, score - penalty)
        findings.append({"header": header, "status": status, "detail": detail})

    if not is_https:
        _add("HTTPS/TLS", "FAIL", "Final URL does not use HTTPS transport encryption.", 25)
    elif tls_info.get("tls_available"):
        exp_d = tls_info.get("expires_in_days")
        if exp_d is not None and exp_d < 14:
            _add("HTTPS/TLS", "WARN", f"TLS active ({tls_info.get('protocol')}), certificate expires in {exp_d} days.", 8)
        else:
            _add("HTTPS/TLS", "PASS", f"TLS {tls_info.get('protocol')} ({tls_info.get('cipher')})", 0)
    else:
        _add("HTTPS/TLS", "WARN", f"HTTPS scheme used; certificate probe note: {tls_info.get('error') or 'unavailable'}", 5)

    hsts = final_headers.get("strict-transport-security", "")
    if hsts:
        _add("Strict-Transport-Security", "PASS", hsts[:160], 0)
    else:
        _add("Strict-Transport-Security", "FAIL" if is_https else "WARN", "Missing HSTS header.", 12 if is_https else 5)

    csp = final_headers.get("content-security-policy", "")
    if csp:
        if "'unsafe-inline'" in csp or "'unsafe-eval'" in csp:
            _add("Content-Security-Policy", "WARN", "CSP present but permits unsafe-inline or unsafe-eval.", 8)
        else:
            _add("Content-Security-Policy", "PASS", csp[:180], 0)
    else:
        _add("Content-Security-Policy", "FAIL", "Missing Content-Security-Policy header.", 15)

    xfo = final_headers.get("x-frame-options", "")
    if xfo or ("frame-ancestors" in csp.lower()):
        _add("Framing Protection", "PASS", xfo or "Protected by CSP frame-ancestors", 0)
    else:
        _add("Framing Protection", "WARN", "Missing X-Frame-Options or CSP frame-ancestors.", 8)

    xcto = final_headers.get("x-content-type-options", "")
    if xcto.lower() == "nosniff":
        _add("X-Content-Type-Options", "PASS", "nosniff", 0)
    else:
        _add("X-Content-Type-Options", "WARN", "Missing X-Content-Type-Options: nosniff.", 7)

    ref_pol = final_headers.get("referrer-policy", "")
    if ref_pol:
        _add("Referrer-Policy", "PASS", ref_pol[:80], 0)
    else:
        _add("Referrer-Policy", "WARN", "Missing Referrer-Policy header.", 5)

    acao = final_headers.get("access-control-allow-origin", "")
    if acao == "*":
        _add("CORS", "WARN", "Wildcard Access-Control-Allow-Origin: * exposed.", 8)
    elif acao:
        _add("CORS", "PASS", f"Restricted ACAO: {acao[:100]}", 0)
    else:
        _add("CORS", "PASS", "Cross-origin header not exposed.", 0)

    if set_cookie_headers:
        bad_cookies = [
            c.split(";", 1)[0]
            for c in set_cookie_headers
            if ("httponly" not in c.lower()) or (is_https and "secure" not in c.lower()) or ("samesite" not in c.lower())
        ]
        if bad_cookies:
            _add("Set-Cookie", "WARN", f"Cookies missing HttpOnly/Secure/SameSite: {', '.join(bad_cookies[:3])}", 8)
        else:
            _add("Set-Cookie", "PASS", f"{len(set_cookie_headers)} cookie(s) enforce HttpOnly/Secure/SameSite.", 0)

    mixed_hits = re.findall(r"""(?:src|href)\s*=\s*["'](http://[^"']+)["']""", body_sample, re.IGNORECASE) if is_https else []
    if mixed_hits:
        _add("Mixed Content", "WARN", f"Detected {len(mixed_hits)} HTTP subresource reference(s) on HTTPS page.", 10)

    tech_hints: List[str] = []
    if final_headers.get("server"):
        tech_hints.append(f"Server: {final_headers['server'][:80]}")
    if final_headers.get("x-powered-by"):
        tech_hints.append(f"X-Powered-By: {final_headers['x-powered-by'][:80]}")
    gen_m = re.search(r"""<meta[^>]+name=["']generator["'][^>]+content=["']([^"']+)["']""", body_sample, re.IGNORECASE)
    if gen_m:
        tech_hints.append(f"Generator: {gen_m.group(1)[:80]}")

    grade = "A" if score >= 90 else "B" if score >= 75 else "C" if score >= 60 else "D" if score >= 40 else "F"
    return {
        "ok": True,
        "final_url": current_url,
        "final_status": final_status,
        "duration_ms": duration_ms,
        "redirect_chain": redirect_chain,
        "tls": tls_info,
        "score": score,
        "grade": grade,
        "findings": findings,
        "tech_hints": tech_hints,
        "headers_count": len(final_headers),
    }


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


_HOSTNAME_RE = re.compile(r"^(?=.{1,253}$)(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,63}$")


def dns_lookup_public(host: str) -> Dict[str, Any]:
    """Perform SSRF-safe DNS resolution (A/AAAA + PTR) for public hostnames only."""
    cleaned = (host or "").strip().lower().rstrip(".")
    if cleaned.startswith(("http://", "https://")):
        cleaned = (urllib.parse.urlparse(cleaned).hostname or "").lower()
    if not cleaned:
        return {"ok": False, "error": "Hostname is required", "code": "INVALID_HOST"}
    if cleaned in _DANGEROUS_HOSTS or cleaned.endswith((".local", ".internal", ".localhost", ".lan")):
        return {"ok": False, "error": f"Blocked internal hostname: {cleaned}", "code": "FORBIDDEN_HOST"}
    try:
        ipaddress.ip_address(cleaned)
        return {"ok": False, "error": "Provide a domain hostname instead of a raw IP address", "code": "RAW_IP_NOT_ALLOWED"}
    except ValueError:
        pass
    if not _HOSTNAME_RE.match(cleaned):
        return {"ok": False, "error": f"Invalid public hostname format: {cleaned}", "code": "INVALID_HOST"}

    t0 = time.monotonic()
    ipv4: List[str] = []
    ipv6: List[str] = []
    blocked_private: List[str] = []
    try:
        infos = socket.getaddrinfo(cleaned, 443, type=socket.SOCK_STREAM)
        for info in infos:
            addr_str = info[4][0].split("%")[0]
            try:
                ip_obj = ipaddress.ip_address(addr_str)
            except ValueError:
                continue
            if _is_private_ip(ip_obj):
                blocked_private.append(addr_str)
                continue
            if isinstance(ip_obj, ipaddress.IPv4Address):
                if addr_str not in ipv4:
                    ipv4.append(addr_str)
            else:
                if addr_str not in ipv6:
                    ipv6.append(addr_str)
    except Exception as exc:
        return {
            "ok": False,
            "error": f"DNS lookup failed: {str(exc)[:180]}",
            "code": "DNS_FAILED",
            "hostname": cleaned,
        }

    if blocked_private and not ipv4 and not ipv6:
        return {
            "ok": False,
            "error": f"Hostname resolved only to private/reserved IP ({blocked_private[0]})",
            "code": "SSRF_PRIVATE_BLOCKED",
        }

    latency_ms = int((time.monotonic() - t0) * 1000)
    canonical = ""
    if ipv4:
        try:
            canonical = socket.gethostbyaddr(ipv4[0])[0]
        except Exception:
            canonical = ""
    return {
        "ok": True,
        "hostname": cleaned,
        "ipv4": ipv4[:12],
        "ipv6": ipv6[:12],
        "reverse_ptr": canonical,
        "latency_ms": latency_ms,
        "blocked_private_count": len(blocked_private),
    }


def collect_admin_server_diagnostics(
    db: Any,
    termux_jobs: Any,
    data_dir: Path,
    *,
    server_started_at_ms: int = 0,
) -> Dict[str, Any]:
    """Collect detailed local server diagnostics, port status, SQLite table telemetry, and error logs for Admins."""
    host_metrics = collect_host_metrics(data_dir)

    port_targets = [
        (8787, "Vuz Backend HTTP"),
        (8788, "Vuz Aux / Proxy"),
        (5900, "VNC / X11 Display"),
        (11434, "Ollama Local LLM"),
        (20128, "9Router Local Gateway"),
    ]
    port_matrix: List[Dict[str, Any]] = []
    for port, desc in port_targets:
        is_open = False
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.settimeout(0.08)
        try:
            is_open = s.connect_ex(("127.0.0.1", port)) == 0
        except OSError:
            is_open = False
        finally:
            s.close()
        port_matrix.append({"port": port, "service": desc, "listening": is_open})

    db_file = getattr(db, "db_path", data_dir / "vuz.db")
    db_size_kb = 0.0
    try:
        p = Path(db_file)
        if p.is_file():
            db_size_kb = round(p.stat().st_size / 1024.0, 1)
    except OSError:
        db_size_kb = 0.0

    table_counts: Dict[str, int] = {}
    recent_errors: List[Dict[str, Any]] = []
    with db.connect() as conn:
        for tbl in (
            "users",
            "user_licenses",
            "payment_requests",
            "plugins",
            "audit_logs",
            "managed_links",
            "issued_api_keys",
            "social_watch_sources",
        ):
            try:
                table_counts[tbl] = int(conn.execute(f"SELECT COUNT(*) FROM {tbl}").fetchone()[0])
            except Exception:
                table_counts[tbl] = -1
        try:
            recent_errors = [
                dict(r)
                for r in conn.execute(
                    "SELECT id, timestamp, actor, action, target, details, severity FROM audit_logs "
                    "WHERE severity IN ('WARN', 'ALERT') ORDER BY id DESC LIMIT 25"
                ).fetchall()
            ]
        except Exception:
            recent_errors = []

    now_epoch_ms = int(time.time() * 1000)
    uptime_sec = max(0, (now_epoch_ms - server_started_at_ms) // 1000) if server_started_at_ms > 0 else 0
    return {
        "ok": True,
        "uptime_sec": uptime_sec,
        "db_size_kb": db_size_kb,
        "table_counts": table_counts,
        "ports": port_matrix,
        "recent_errors": recent_errors,
        "host": host_metrics,
        "termux_jobs": termux_jobs.metrics_snapshot() if termux_jobs is not None else {},
    }

