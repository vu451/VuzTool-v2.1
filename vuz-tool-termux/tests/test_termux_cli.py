"""Unit and integration tests for Vuz Tool Termux Edition."""

from __future__ import annotations

import base64
import hashlib
import json
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parent.parent
BACKEND_ROOT = ROOT.parent / "vuz-backend"
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(BACKEND_ROOT))

from vuz_server import build_http_server
from vuz_termux.ai_terminal import RiskLevel, ask_ai, assess_command_risk
from vuz_termux.backend_client import TermuxBackendClient
from vuz_termux.tools import (
    collect_system_diagnostics,
    decode_jwt_unverified,
    emit_android_bridge_payload,
    score_password_strength,
    strip_jpeg_exif_bytes,
    verify_and_run_plugin,
)


class TermuxEditionTests(unittest.TestCase):
    def test_diagnostics_and_security_helpers(self) -> None:
        diag = collect_system_diagnostics()
        self.assertGreaterEqual(diag["cpu_cores"], 1)
        self.assertGreater(diag["ram_total_mb"], 100)

        weak = score_password_strength("1234")
        strong = score_password_strength("Vuz#Cyber2026!Secure")
        self.assertEqual(weak["rating"], "CRITICAL")
        self.assertEqual(strong["rating"], "STRONG")

    def test_jpeg_exif_binary_stripper(self) -> None:
        # Build synthetic minimal JPEG with SOI + APP1(EXIF GPS fake) + APP0(JFIF) + SOS + EOI
        app0 = b"\xff\xe0\x00\x08JFIF\x00\x01"
        app1 = b"\xff\xe1\x00\x0aExif\x00\x00GPS!"
        sos = b"\xff\xda\x00\x04\x01\x00\xaa\xbb\xff\xd9"
        raw_jpeg = b"\xff\xd8" + app0 + app1 + sos
        clean, removed = strip_jpeg_exif_bytes(raw_jpeg)
        self.assertEqual(removed, 1)
        self.assertNotIn(b"Exif", clean)
        self.assertIn(b"JFIF", clean)
        self.assertTrue(clean.startswith(b"\xff\xd8"))
        self.assertTrue(clean.endswith(b"\xff\xd9"))

    def test_ai_five_level_risk_guard(self) -> None:
        self.assertEqual(assess_command_risk("Explain DNS over HTTPS")[0], RiskLevel.SAFE)
        self.assertEqual(assess_command_risk("ping -c 2 1.1.1.1")[0], RiskLevel.LOW)
        self.assertEqual(assess_command_risk("pkg install nmap")[0], RiskLevel.MEDIUM)
        self.assertEqual(assess_command_risk("rm -rf ~/tmp_cache")[0], RiskLevel.HIGH)
        self.assertEqual(assess_command_risk("rm -rf /")[0], RiskLevel.CRITICAL)

        res_crit = ask_ai("rm -rf /")
        self.assertTrue(res_crit["blocked"])
        res_med = ask_ai("pkg install git", confirm_risk=False)
        self.assertTrue(res_med["requires_confirmation"])

    def test_plugin_integrity_guard(self) -> None:
        manifest = json.dumps({"action": "text_hash_sha256", "name": "Hash"})
        good_plugin = {
            "manifest_json": manifest,
            "sha256": hashlib.sha256(manifest.encode("utf-8")).hexdigest(),
            "is_trusted": 1,
        }
        r1 = verify_and_run_plugin(good_plugin, "vuz")
        self.assertTrue(r1["ok"])
        tampered = dict(good_plugin, sha256="0" * 64)
        r2 = verify_and_run_plugin(tampered, "vuz")
        self.assertFalse(r2["ok"])

    def test_end_to_end_sync_with_unified_backend(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            server = build_http_server("127.0.0.1", 0, tmp_path / "srv")
            port = server.server_address[1]
            t = threading.Thread(target=server.serve_forever, daemon=True)
            t.start()
            try:
                client = TermuxBackendClient(state_dir=tmp_path / "cli", base_url=f"http://127.0.0.1:{port}")
                st, h = client.health()
                self.assertEqual(st, 200)
                self.assertTrue(h["ok"])

                st, reg = client.register("termux_user", "Termux#2026")
                self.assertEqual(st, 201)
                self.assertIn("payload", decode_jwt_unverified(reg["access_token"]))

                ok_off, msg_off, payload = client.verify_cached_license_offline()
                self.assertTrue(ok_off, msg_off)
                self.assertEqual(payload["plan_code"], "FREE")

                st, v_on = client.verify_license_online()
                self.assertEqual(st, 200)
                self.assertTrue(v_on["ok"])

                st, hb = client.send_heartbeat(12.3, 45.6, 33.1)
                self.assertEqual(st, 200)
                self.assertTrue(hb["ok"])

                st, ota = client.ota_latest("Stable")
                self.assertEqual(st, 200)
                self.assertEqual(ota["release"]["version"], "1.1.1")
            finally:
                server.shutdown()
                server.server_close()

    def test_cli_flags_execution(self) -> None:
        proc = subprocess.run(
            [sys.executable, "-m", "vuz_termux", "--diag", "--json"],
            cwd=str(ROOT),
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        parsed = json.loads(proc.stdout)
        self.assertIn("cpu_cores", parsed)

    def test_doctor_command_and_auth_diagnostics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            server = build_http_server("127.0.0.1", 0, tmp_path / "srv")
            port = server.server_address[1]
            t = threading.Thread(target=server.serve_forever, daemon=True)
            t.start()
            try:
                proc = subprocess.run(
                    [sys.executable, "-m", "vuz_termux", "doctor", "--url", f"http://127.0.0.1:{port}", "--json"],
                    cwd=str(ROOT),
                    capture_output=True,
                    text=True,
                    timeout=10,
                    check=True,
                )
                doc = json.loads(proc.stdout)
                self.assertTrue(doc["ok"])
                self.assertEqual(doc["backend_health"]["http_status"], 200)
                self.assertIn("auth_diagnostics", doc)
                self.assertEqual(doc["auth_diagnostics"]["http_status"], 200)
                self.assertIn("termux_x11", doc)
                self.assertIn("ai_kit", doc)
            finally:
                server.shutdown()
                server.server_close()

    def test_emit_android_bridge_payload_unpadded_base64url(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fake_home = Path(tmp)
            with patch.object(Path, "home", return_value=fake_home):
                res = emit_android_bridge_payload(
                    "open_ultra_hub",
                    {"target": "dns_lookup", "python": "3.12", "ram_used_pct": 42, "cpu_cores": 8},
                )
            uri = res["deep_link"]
            self.assertTrue(uri.startswith("vuztool://bridge?payload="))
            b64_part = uri.split("payload=", 1)[1]
            self.assertNotIn("=", b64_part)
            padded = b64_part + "=" * ((4 - len(b64_part) % 4) % 4)
            decoded = json.loads(base64.urlsafe_b64decode(padded).decode("utf-8"))
            self.assertEqual(decoded["action"], "open_ultra_hub")
            self.assertEqual(decoded["target"], "dns_lookup")
            self.assertIn("Py 3.12", decoded["summary"])
            self.assertTrue(Path(res["bridge_file"]).is_file())

    def test_version_help_bridge_ping_and_invalid_flag(self) -> None:
        v_txt = subprocess.run(
            [sys.executable, "-m", "vuz_termux", "--version"],
            cwd=str(ROOT), capture_output=True, text=True, timeout=10, check=True,
        )
        self.assertIn("vuz-tool-termux 1.1.1", v_txt.stdout)

        v_json = subprocess.run(
            [sys.executable, "-m", "vuz_termux", "--version", "--json"],
            cwd=str(ROOT), capture_output=True, text=True, timeout=10, check=True,
        )
        v_parsed = json.loads(v_json.stdout)
        self.assertTrue(v_parsed["ok"])
        self.assertEqual(v_parsed["version"], "1.1.1")

        h_txt = subprocess.run(
            [sys.executable, "-m", "vuz_termux", "help"],
            cwd=str(ROOT), capture_output=True, text=True, timeout=10, check=True,
        )
        self.assertIn("--x11-stop", h_txt.stdout)
        self.assertIn("--bridge-ping", h_txt.stdout)

        h_json = subprocess.run(
            [sys.executable, "-m", "vuz_termux", "help", "--json"],
            cwd=str(ROOT), capture_output=True, text=True, timeout=10, check=True,
        )
        h_parsed = json.loads(h_json.stdout)
        self.assertTrue(h_parsed["ok"])
        self.assertIn("--x11-stop", h_parsed["commands"])

        with tempfile.TemporaryDirectory() as tmp:
            env = {**dict(__import__("os").environ), "HOME": tmp}
            ping = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--bridge-ping", "--json"],
                cwd=str(ROOT), env=env, capture_output=True, text=True, timeout=10, check=True,
            )
            ping_json = json.loads(ping.stdout)
            self.assertTrue(ping_json["ok"])
            self.assertEqual(ping_json["ping"], "pong")
            self.assertTrue(ping_json["deep_link"].startswith("vuztool://bridge?payload="))

        bad = subprocess.run(
            [sys.executable, "-m", "vuz_termux", "--invalid-x11-unknown"],
            cwd=str(ROOT), capture_output=True, text=True, timeout=10,
        )
        self.assertEqual(bad.returncode, 2)

    def test_all_x11_commands_json_and_exit_codes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            env = {**dict(__import__("os").environ), "HOME": tmp}

            # 1. --x11-status --json (before enabling external apps)
            st0 = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--x11-status", "--json"],
                cwd=str(ROOT), env=env, capture_output=True, text=True, timeout=10, check=True,
            )
            d0 = json.loads(st0.stdout)
            self.assertTrue(d0["ok"])
            self.assertFalse(d0["allow_external_apps"])
            self.assertIn("binaries", d0)

            # 2. --x11-enable-external --json
            en = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--x11-enable-external", "--json"],
                cwd=str(ROOT), env=env, capture_output=True, text=True, timeout=10, check=True,
            )
            d_en = json.loads(en.stdout)
            self.assertTrue(d_en["ok"])
            self.assertTrue(d_en["allow_external_apps"])
            props = Path(tmp) / ".termux" / "termux.properties"
            self.assertTrue(props.is_file())
            self.assertIn("allow-external-apps=true", props.read_text(encoding="utf-8"))

            # 3. --x11-status --json reflects allow_external_apps=True now
            st1 = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--x11-status", "--json"],
                cwd=str(ROOT), env=env, capture_output=True, text=True, timeout=10, check=True,
            )
            self.assertTrue(json.loads(st1.stdout)["allow_external_apps"])

            # 4. --x11-stop --json returns valid JSON & exit 0
            stop = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--x11-stop", "--json"],
                cwd=str(ROOT), env=env, capture_output=True, text=True, timeout=10, check=True,
            )
            d_stop = json.loads(stop.stdout)
            self.assertTrue(d_stop["ok"])
            self.assertIsInstance(d_stop["stopped_processes"], list)

    def test_bundled_android_asset_vuz_sha256_and_commands(self) -> None:
        asset_vuz = ROOT.parent / "app" / "src" / "main" / "assets" / "vuz"
        asset_meta = ROOT.parent / "app" / "src" / "main" / "assets" / "vuz_meta.json"
        self.assertTrue(asset_vuz.is_file())
        self.assertTrue(asset_meta.is_file())
        meta = json.loads(asset_meta.read_text(encoding="utf-8"))
        actual_sha = hashlib.sha256(asset_vuz.read_bytes()).hexdigest()
        self.assertEqual(meta["sha256"], actual_sha)
        self.assertEqual(meta["version"], "1.1.1")
        self.assertEqual(meta["target_path"], "/data/data/com.termux/files/usr/bin/vuz")

        with tempfile.TemporaryDirectory() as tmp:
            env = {**dict(__import__("os").environ), "HOME": tmp}
            for cmd_args in (
                ["--version", "--json"],
                ["help", "--json"],
                ["--x11-status", "--json"],
                ["--x11-enable-external", "--json"],
                ["--x11-stop", "--json"],
                ["--kit-status", "--json"],
                ["--bridge-ping", "--json"],
            ):
                p = subprocess.run(
                    [sys.executable, str(asset_vuz), *cmd_args],
                    cwd=tmp, env=env, capture_output=True, text=True, timeout=10, check=True,
                )
                parsed = json.loads(p.stdout)
                self.assertTrue(parsed["ok"], f"Failed ok check for {cmd_args}: {p.stdout}")

            bad = subprocess.run(
                [sys.executable, str(asset_vuz), "--x11-nonexistent"],
                cwd=tmp, env=env, capture_output=True, text=True, timeout=10,
            )
            self.assertEqual(bad.returncode, 2)


if __name__ == "__main__":
    unittest.main()
