"""Interactive Cyber TUI and Flag CLI for Vuz Tool Termux Edition."""

from __future__ import annotations

import argparse
import getpass
import hashlib
import json
import sys
from pathlib import Path
from typing import Any, List, Optional

from . import __version__
from .ai_terminal import RiskLevel, ask_ai, assess_command_risk
from .backend_client import TermuxBackendClient
from .brand import AMBER, CYAN, DIM, GREEN, RED, RESET, VIOLET, print_banner, status_line
from .tools import (
    collect_doctor_report,
    collect_system_diagnostics,
    decode_jwt_unverified,
    emit_android_bridge_payload,
    enable_allow_external_apps,
    inspect_network_target,
    inspect_x11_desktop_status,
    score_password_strength,
    stop_x11_desktop,
    strip_jpeg_exif_bytes,
)
from . import vuzbot
from .vuz_kit import collect_kit_status, main as kit_main


def _out(obj: Any, as_json: bool = False) -> None:
    if as_json:
        print(json.dumps(obj, indent=2, ensure_ascii=False))
    elif isinstance(obj, dict):
        for k, v in obj.items():
            print(status_line(str(k), json.dumps(v, ensure_ascii=False) if isinstance(v, (dict, list)) else str(v)))
    else:
        print(obj)


def _interactive_tui(client: TermuxBackendClient) -> int:
    print_banner()
    while True:
        diag = collect_system_diagnostics()
        ok_lic, msg_lic, _ = client.verify_cached_license_offline()
        print(f"{VIOLET}============================================================{RESET}")
        print(status_line("Backend URL", client.base_url))
        print(status_line("Device ID", client.state.get("device_id", "TERMUX")))
        print(status_line("License Status", msg_lic, GREEN if ok_lic else AMBER))
        print(status_line("RAM / CPU Est", f"{diag['ram_used_pct']}% ({diag['ram_avail_mb']} MB free) | CPU ~{diag['cpu_pct_est']}%"))
        print(f"{VIOLET}------------------------------------------------------------{RESET}")
        print(f"  {CYAN}[1]{RESET} System Diagnostics & Android Props")
        print(f"  {CYAN}[2]{RESET} Network & TLS + Async Port Scanner")
        print(f"  {CYAN}[3]{RESET} Security & EXIF JPEG Privacy Stripper")
        print(f"  {CYAN}[4]{RESET} AI Terminal Assistant (5-Level Risk Guard)")
        print(f"  {CYAN}[5]{RESET} Sync Backend / Login / Ed25519 License & OTA")
        print(f"  {CYAN}[6]{RESET} Android Termux Bridge (2-Way Handoff)")
        print(f"  {CYAN}[0]{RESET} Exit")
        choice = input(f"\n{CYAN}vuz>{RESET} ").strip()
        if choice == "0":
            return 0
        if choice == "1":
            _out(collect_system_diagnostics())
        elif choice == "2":
            host = input("Host (e.g. google.com): ").strip() or "example.com"
            _out(inspect_network_target(host))
        elif choice == "3":
            sub = input("  (a) Password Score  (b) SHA-256  (c) JWT Decode  (d) Strip JPEG EXIF: ").strip().lower()
            if sub == "a":
                pw = getpass.getpass("Password: ")
                _out(score_password_strength(pw))
            elif sub == "b":
                txt = input("Input text: ")
                print("  SHA-256:", hashlib.sha256(txt.encode("utf-8")).hexdigest())
            elif sub == "c":
                tok = input("JWT token: ").strip()
                try:
                    _out(decode_jwt_unverified(tok))
                except Exception as exc:
                    print(f"{RED}Error:{RESET} {exc}")
            elif sub == "d":
                src = Path(input("JPEG path: ").strip())
                if not src.exists():
                    print(f"{RED}File not found{RESET}")
                else:
                    clean, removed = strip_jpeg_exif_bytes(src.read_bytes())
                    dst = src.with_name(f"{src.stem}_clean{src.suffix}")
                    dst.write_bytes(clean)
                    print(f"{GREEN}Stripped {removed} metadata segments -> {dst}{RESET}")
        elif choice == "4":
            prompt = input("AI Prompt / Command check: ").strip()
            risk, reason = assess_command_risk(prompt)
            print(status_line("Risk Level", f"{risk.value} ({reason})", RED if risk == RiskLevel.CRITICAL else AMBER))
            if risk == RiskLevel.CRITICAL:
                print(f"{RED}Blocked by Vuz AI 5-Level Risk Guard.{RESET}")
                continue
            confirmed = True
            if risk in (RiskLevel.MEDIUM, RiskLevel.HIGH):
                ans = input(f"{AMBER}Confirm {risk.value} action? [y/N]: {RESET}").strip().lower()
                confirmed = ans == "y"
            _out(ask_ai(prompt, confirm_risk=confirmed))
        elif choice == "5":
            act = input("  (1) Health  (2) Login  (3) Verify Ed25519  (4) Redeem Code  (5) Check OTA  (6) Set URL: ").strip()
            if act == "1":
                _, res = client.health()
                _out(res)
            elif act == "2":
                u = input("Username: ").strip()
                p = getpass.getpass("Password: ")
                _, res = client.login(u, p)
                _out(res)
            elif act == "3":
                _, res = client.verify_license_online()
                _out(res)
                ok, msg, _ = client.verify_cached_license_offline()
                print(status_line("Offline Ed25519", msg, GREEN if ok else RED))
            elif act == "4":
                code = input("Activation Code (VUZ-...): ").strip()
                _, res = client.redeem_code(code)
                _out(res)
            elif act == "5":
                _, res = client.ota_latest()
                _out(res)
            elif act == "6":
                url = input("Backend URL: ").strip()
                if url:
                    client.set_base_url(url)
        elif choice == "6":
            res = emit_android_bridge_payload("termux_diagnostics", collect_system_diagnostics())
            _out(res)
        input(f"\n{DIM}[Press Enter]{RESET}")


def _help_payload(parser: argparse.ArgumentParser) -> dict[str, Any]:
    return {
        "ok": True,
        "package": "vuz-tool-termux",
        "version": __version__,
        "usage": parser.format_usage().strip(),
        "commands": [
            "--version",
            "help",
            "--diag",
            "doctor",
            "--auth-diag",
            "--bridge",
            "--bridge-ping",
            "--x11-status",
            "--x11-stop",
            "--x11-enable-external",
            "--enable-external-apps",
            "--kit",
            "--kit-status",
            "--kit-check",
            "--kit-test",
            "--kit-detect-key",
            "--kit-set-key",
            "--kit-start",
            "--kit-stop",
            "--kit-profile",
            "--kit-pack",
            "--bot-version",
            "--bot-init",
            "--bot-start",
            "--bot-stop",
            "--bot-status",
            "--bot-doctor",
            "--bot-notify",
            "--py-tools",
        ],
    }


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="vuz", description=f"Vuz Tool Termux Edition v{__version__}")
    p.add_argument("--version", action="store_true", help="Print version")
    p.add_argument("--json", action="store_true", help="Machine-readable JSON output")
    p.add_argument("--url", help="Unified Backend URL override")
    p.add_argument("--diag", action="store_true", help="System diagnostics")
    p.add_argument("--doctor", action="store_true", help="Run full backend, 401 auth, Ed25519, X11, and AI Kit doctor")
    p.add_argument("--auth-diag", action="store_true", help="Inspect HTTP 401 / auth root cause on backend")
    p.add_argument("--net", metavar="HOST", help="DNS, TLS & async port scan for HOST")
    p.add_argument("--sec", metavar="TEXT", help="Hash SHA-256 & password score preview")
    p.add_argument("--strip-exif", metavar="JPEG_FILE", help="Losslessly strip EXIF/APP metadata from JPEG")
    p.add_argument("--dev", metavar="JSON_FILE", help="Validate & pretty-print JSON + SHA-256")
    p.add_argument("--ai", metavar="PROMPT", help="Query AI terminal with 5-level Risk Guard")
    p.add_argument("--confirm-risk", action="store_true", help="Confirm MEDIUM/HIGH AI operations")
    p.add_argument("--sync", action="store_true", help="Check backend health, license & heartbeat")
    p.add_argument("--ota", action="store_true", help="Check latest OTA release")
    p.add_argument("--bridge", action="store_true", help="Send diagnostics to Android APK bridge")
    p.add_argument("--bridge-ping", action="store_true", help="Send lightweight ping payload to Android APK bridge")
    p.add_argument("--x11-status", action="store_true", help="Inspect Termux:X11 & desktop toolchain status")
    p.add_argument("--x11-enable-external", "--enable-external-apps", dest="x11_enable_external", action="store_true", help="Safely enable allow-external-apps=true")
    p.add_argument("--x11-stop", action="store_true", help="Stop active X11/DE/VNC/code-server desktop processes")
    p.add_argument("--kit", action="store_true", help="Launch Vuz AI Kit Pro 24-bit Neon TUI")
    p.add_argument("--kit-status", action="store_true", help="Inspect 9Router, X11, Token Profile & installed AI CLIs")
    p.add_argument("--kit-check", action="store_true", help="Check 9Router key and probe API")
    p.add_argument("--kit-test", action="store_true", help="Run 4-endpoint 9Router API diagnostic matrix")
    p.add_argument("--kit-detect-key", action="store_true", help="Auto-detect 9Router key from local store")
    p.add_argument("--kit-set-key", metavar="KEY", help="Save ROUTER_KEY and re-sync env")
    p.add_argument("--kit-start", action="store_true", help="Start 9Router supervisor in tmux (9r)")
    p.add_argument("--kit-stop", action="store_true", help="Stop 9Router supervisor & release wake-lock")
    p.add_argument("--kit-profile", choices=["ultra-save", "balanced", "deep-think"], help="Set AI Kit Token Profile")
    p.add_argument("--kit-pack", metavar="DIR", nargs="?", const=".", help="Pack clean workspace into context_pack.txt")
    p.add_argument("--bot-version", action="store_true", help="Print VuzBot version")
    p.add_argument("--bot-init", action="store_true", help="Initialize VuzBot config at ~/.vuztool/bot/config.json")
    p.add_argument("--bot-start", action="store_true", help="Start VuzBot background daemon")
    p.add_argument("--bot-stop", action="store_true", help="Stop VuzBot background daemon")
    p.add_argument("--bot-status", action="store_true", help="Show VuzBot runtime status")
    p.add_argument("--bot-doctor", action="store_true", help="Run VuzBot health and channel checks")
    p.add_argument("--bot-notify", metavar="TEXT", help="Push notification through VuzBot gateway")
    p.add_argument("--py-tools", action="store_true", help="List Vuz Python tools in ~/.vuztool/py_tools and Termux bin")
    return p


def main(argv: Optional[List[str]] = None) -> int:
    raw_argv = list(sys.argv[1:] if argv is None else argv)
    doctor_mode = False
    help_mode = False
    if raw_argv and raw_argv[0] == "doctor":
        doctor_mode = True
        raw_argv = raw_argv[1:]
    elif raw_argv and raw_argv[0] in ("help", "--help", "-h"):
        help_mode = True
        raw_argv = [tok for tok in raw_argv[1:] if tok in ("--json",)]

    parser = build_parser()
    if help_mode:
        as_json = "--json" in raw_argv
        if as_json:
            _out(_help_payload(parser), as_json=True)
        else:
            parser.print_help()
        return 0

    args = parser.parse_args(raw_argv)
    client = TermuxBackendClient(base_url=args.url)

    if args.version:
        if args.json:
            _out({"ok": True, "package": "vuz-tool-termux", "version": __version__}, as_json=True)
        else:
            print(f"vuz-tool-termux {__version__}")
        return 0
    if doctor_mode or args.doctor:
        report = collect_doctor_report(client, include_auth_diag=True)
        _out(report, args.json)
        return 0
    if args.auth_diag:
        st, body = client.auth_diagnostics()
        _out({"http_status": st, **body}, args.json)
        return 0
    if args.diag:
        _out(collect_system_diagnostics(), args.json)
        return 0
    if args.net:
        _out(inspect_network_target(args.net), args.json)
        return 0
    if args.sec:
        _out({
            "sha256": hashlib.sha256(args.sec.encode("utf-8")).hexdigest(),
            "password_score": score_password_strength(args.sec),
        }, args.json)
        return 0
    if args.strip_exif:
        src = Path(args.strip_exif)
        clean, count = strip_jpeg_exif_bytes(src.read_bytes())
        dst = src.with_name(f"{src.stem}_clean{src.suffix}")
        dst.write_bytes(clean)
        _out({"ok": True, "stripped_segments": count, "output": str(dst)}, args.json)
        return 0
    if args.dev:
        raw = Path(args.dev).read_bytes()
        parsed = json.loads(raw.decode("utf-8"))
        _out({"ok": True, "sha256": hashlib.sha256(raw).hexdigest(), "keys": len(parsed) if isinstance(parsed, dict) else len(parsed)}, args.json)
        return 0
    if args.ai:
        res = ask_ai(args.ai, confirm_risk=args.confirm_risk)
        _out(res, args.json)
        return 0 if res.get("ok") or res.get("requires_confirmation") else 2
    if args.ota:
        _, res = client.ota_latest()
        _out(res, args.json)
        return 0
    if args.sync:
        st, h = client.health()
        ok_off, msg_off, payload = client.verify_cached_license_offline()
        hb_res = None
        if st == 200 and client.state.get("access_token"):
            d = collect_system_diagnostics()
            _, hb_res = client.send_heartbeat(d["cpu_pct_est"], d["ram_used_pct"])
        _out({"health_status": st, "health": h, "offline_license_ok": ok_off, "offline_license_msg": msg_off, "license_payload": payload, "heartbeat": hb_res}, args.json)
        return 0
    if args.bridge:
        _out(emit_android_bridge_payload("termux_diagnostics", collect_system_diagnostics()), args.json)
        return 0
    if args.bridge_ping:
        res = emit_android_bridge_payload(
            "open_termux_doctor",
            {"target": "bridge_ping", "summary": f"Vuz CLI {__version__} ping OK", "version": __version__},
        )
        res["ping"] = "pong"
        res["version"] = __version__
        _out(res, args.json)
        return 0
    if args.x11_status:
        _out(inspect_x11_desktop_status(), args.json)
        return 0
    if args.x11_enable_external:
        res = enable_allow_external_apps()
        _out(res, args.json)
        return 0 if res.get("ok") else 1
    if args.x11_stop:
        res = stop_x11_desktop()
        _out(res, args.json)
        return 0 if res.get("ok") else 1
    if args.kit_status:
        _out(collect_kit_status(), args.json)
        return 0
    if args.kit_check:
        return kit_main(["--check"] + (["--json"] if args.json else []))
    if args.kit_test:
        return kit_main(["--test"] + (["--json"] if args.json else []))
    if args.kit_detect_key:
        return kit_main(["--detect-key"] + (["--json"] if args.json else []))
    if args.kit_set_key is not None:
        return kit_main(["--set-key", args.kit_set_key] + (["--json"] if args.json else []))
    if args.kit_start:
        return kit_main(["--headless-start"] + (["--json"] if args.json else []))
    if args.kit_stop:
        return kit_main(["--headless-stop"] + (["--json"] if args.json else []))
    if args.kit_profile:
        return kit_main(["--profile", args.kit_profile])
    if args.kit_pack:
        return kit_main(["--pack", args.kit_pack])
    if args.kit:
        return kit_main([])

    if args.bot_version:
        if args.json:
            _out({"ok": True, "package": "vuzbot", "version": vuzbot.VERSION}, as_json=True)
        else:
            print(f"vuzbot {vuzbot.VERSION}")
        return 0
    if args.bot_init or args.bot_start or args.bot_stop or args.bot_status or args.bot_doctor or (args.bot_notify is not None):
        import contextlib
        import io

        if args.bot_init:
            sub = ["init"]
        elif args.bot_start:
            sub = ["start"]
        elif args.bot_stop:
            sub = ["stop"]
        elif args.bot_status:
            sub = ["status", "--json"] if args.json else ["status"]
        elif args.bot_doctor:
            sub = ["doctor", "--json"] if args.json else ["doctor"]
        else:
            sub = ["notify", args.bot_notify or ""]

        buf_out, buf_err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(buf_out), contextlib.redirect_stderr(buf_err):
            rc = int(vuzbot.main(sub))
        out_txt = buf_out.getvalue().strip()
        err_txt = buf_err.getvalue().strip()
        if args.json:
            if out_txt.startswith("{"):
                try:
                    parsed = json.loads(out_txt)
                    if isinstance(parsed, dict):
                        parsed.setdefault("ok", rc == 0)
                        _out(parsed, as_json=True)
                        return rc
                except Exception:
                    pass
            _out({"ok": rc == 0, "version": vuzbot.VERSION, "output": out_txt, "error": err_txt}, as_json=True)
        else:
            if out_txt:
                print(out_txt)
            if err_txt:
                print(err_txt, file=sys.stderr)
        return rc

    if args.py_tools:
        tools_list = []
        seen = set()
        search_dirs = [
            Path.home() / ".vuztool" / "py_tools",
            Path(__file__).resolve().with_name("py_tools"),
        ]
        for d in search_dirs:
            if d.is_dir():
                for fp in sorted(d.glob("*.py")):
                    if fp.name not in seen:
                        seen.add(fp.name)
                        tools_list.append({
                            "name": fp.name,
                            "path": str(fp),
                            "size": fp.stat().st_size,
                            "sha256": hashlib.sha256(fp.read_bytes()).hexdigest(),
                        })
        _out({"ok": True, "count": len(tools_list), "tools": tools_list}, args.json)
        return 0

    return _interactive_tui(client)
