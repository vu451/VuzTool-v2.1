#!/usr/bin/env python3
"""Vuz NetProbe v1.0.0 — Pure Python stdlib DNS, TCP port, TLS cert & HTTP TTFB inspector."""

from __future__ import annotations

import argparse
import datetime
import json
import socket
import ssl
import sys
import time
import urllib.error
import urllib.request
from typing import Any, Dict, List

VERSION = "1.0.0"
DEFAULT_PORTS = [22, 80, 443, 8080, 8443, 8787, 8790, 20128]


def probe_host(host: str, ports: List[int], timeout: float = 2.0, http_url: str = "") -> Dict[str, Any]:
    clean_host = host.strip().split("://")[-1].split("/")[0].split(":")[0]
    t0 = time.perf_counter()
    ips: List[str] = []
    dns_error = ""
    try:
        infos = socket.getaddrinfo(clean_host, None)
        ips = sorted({info[4][0] for info in infos if info and info[4]})
    except OSError as exc:
        dns_error = str(exc)
    dns_ms = round((time.perf_counter() - t0) * 1000.0, 2)

    open_ports: List[int] = []
    port_latencies: Dict[str, float] = {}
    for port in ports:
        p0 = time.perf_counter()
        try:
            with socket.create_connection((clean_host, port), timeout=min(timeout, 1.5)):
                open_ports.append(port)
                port_latencies[str(port)] = round((time.perf_counter() - p0) * 1000.0, 2)
        except OSError:
            pass

    tls_info: Dict[str, Any] = {"ok": False}
    if 443 in open_ports or http_url.startswith("https://"):
        try:
            ctx = ssl.create_default_context()
            with socket.create_connection((clean_host, 443), timeout=timeout) as sock:
                with ctx.wrap_socket(sock, server_hostname=clean_host) as ssock:
                    cert = ssock.getpeercert() or {}
                    not_after = cert.get("notAfter", "")
                    days_left = None
                    if not_after:
                        exp = datetime.datetime.strptime(not_after, "%b %d %H:%M:%S %Y %Z")
                        days_left = (exp - datetime.datetime.utcnow()).days
                    issuer = dict(x[0] for x in cert.get("issuer", [])) if cert.get("issuer") else {}
                    subject = dict(x[0] for x in cert.get("subject", [])) if cert.get("subject") else {}
                    tls_info = {
                        "ok": True,
                        "protocol": ssock.version(),
                        "cipher": ssock.cipher()[0] if ssock.cipher() else "",
                        "subject_cn": subject.get("commonName", clean_host),
                        "issuer_o": issuer.get("organizationName", issuer.get("commonName", "")),
                        "not_after": not_after,
                        "days_remaining": days_left,
                    }
        except Exception as exc:
            tls_info = {"ok": False, "error": str(exc)}

    http_info: Dict[str, Any] = {"checked": False}
    target_url = http_url.strip()
    if not target_url and (443 in open_ports or 80 in open_ports):
        target_url = f"{'https' if 443 in open_ports else 'http'}://{clean_host}/"
    if target_url:
        h0 = time.perf_counter()
        try:
            req = urllib.request.Request(target_url, method="HEAD", headers={"User-Agent": f"VuzNetProbe/{VERSION}"})
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                http_info = {
                    "checked": True,
                    "url": target_url,
                    "status": resp.status,
                    "ttfb_ms": round((time.perf_counter() - h0) * 1000.0, 2),
                    "server": resp.headers.get("Server", ""),
                }
        except urllib.error.HTTPError as exc:
            http_info = {
                "checked": True,
                "url": target_url,
                "status": exc.code,
                "ttfb_ms": round((time.perf_counter() - h0) * 1000.0, 2),
            }
        except Exception as exc:
            http_info = {"checked": True, "url": target_url, "status": 0, "error": str(exc)}

    return {
        "ok": not dns_error,
        "tool": "net_probe",
        "version": VERSION,
        "host": clean_host,
        "ips": ips,
        "dns_ms": dns_ms,
        "dns_error": dns_error,
        "open_ports": open_ports,
        "port_latencies_ms": port_latencies,
        "tls": tls_info,
        "http": http_info,
    }


def main(argv: List[str] | None = None) -> int:
    p = argparse.ArgumentParser(prog="net_probe.py", description="DNS, TCP port, TLS & HTTP probe (stdlib)")
    p.add_argument("--host", default="127.0.0.1", help="Target hostname or IP")
    p.add_argument("--ports", default=",".join(str(x) for x in DEFAULT_PORTS), help="Comma-separated TCP ports")
    p.add_argument("--url", default="", help="Optional HTTP/HTTPS URL for HEAD TTFB probe")
    p.add_argument("--timeout", type=float, default=2.0, help="Socket timeout seconds")
    p.add_argument("--json", action="store_true", help="Output JSON")
    p.add_argument("--version", action="store_true", help="Show version")
    args = p.parse_args(argv)
    if args.version:
        if args.json:
            print(json.dumps({"ok": True, "tool": "net_probe", "version": VERSION}))
        else:
            print(f"net_probe {VERSION}")
        return 0
    ports = [int(x.strip()) for x in args.ports.split(",") if x.strip().isdigit()]
    res = probe_host(args.host, ports or DEFAULT_PORTS, timeout=max(0.2, min(args.timeout, 15.0)), http_url=args.url)
    if args.json:
        print(json.dumps(res, indent=2, ensure_ascii=False))
    else:
        print(f"NetProbe v{VERSION} -> {res['host']}")
        print(f"  DNS ({res['dns_ms']} ms): {', '.join(res['ips']) or res['dns_error']}")
        print(f"  Open ports: {res['open_ports']}")
        print(f"  TLS: {res['tls']}")
        print(f"  HTTP: {res['http']}")
    return 0 if res["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
