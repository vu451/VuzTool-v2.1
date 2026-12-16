"""Unit tests for VUZ AI KIT PRO v3.1 (zero hardcoded secrets, atomic config, key auto-detect, 4-endpoint matrix, X11 status)."""

from __future__ import annotations

import http.server
import json
import os
import sqlite3
import stat
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from vuz_termux import vuz_kit


class _MockNineRouterHandler(http.server.BaseHTTPRequestHandler):
    def log_message(self, format: str, *args) -> None:
        return

    def do_GET(self) -> None:
        if self.path == "/v1/models":
            auth = self.headers.get("Authorization", "")
            if auth == "Bearer sk-valid-9router-key":
                payload = json.dumps({"data": [{"id": "auto-code"}]}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(payload)
                return
            self.send_response(401)
            self.end_headers()
            self.wfile.write(b'{"error":{"message":"Invalid key"}}')
            return
        self.send_response(404)
        self.end_headers()

    def do_POST(self) -> None:
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length > 0:
            self.rfile.read(length)
        if self.path == "/v1/chat/completions" and self.headers.get("Authorization") == "Bearer sk-valid-9router-key":
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(b'{"id":"chat-ok","choices":[{"message":{"content":"hi"}}]}')
            return
        if self.path == "/v1/messages" and self.headers.get("x-api-key") == "sk-valid-9router-key":
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(b'{"id":"msg-ok","content":[{"type":"text","text":"hi"}]}')
            return
        if self.path.startswith("/v1beta/models/") and self.headers.get("x-goog-api-key") == "sk-valid-9router-key":
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(b'{"candidates":[]}')
            return
        self.send_response(401)
        self.end_headers()
        self.wfile.write(b'{"error":"Unauthorized"}')


class VuzKitProTests(unittest.TestCase):
    def test_zero_hardcoded_router_key_in_termux_package(self) -> None:
        forbidden_marker = "sk-c81f29ae9995fc44"
        targets = [
            ROOT / "vuz_termux" / "vuz_kit.py",
            ROOT / "vuz_termux" / "ai_terminal.py",
            ROOT / "vuz_termux" / "cli.py",
            ROOT / "vuz_termux" / "vx.sh",
            ROOT / "setup.sh",
        ]
        for path in targets:
            content = path.read_text(encoding="utf-8")
            self.assertNotIn(forbidden_marker, content, f"Hardcoded key leaked in {path}")

    def test_config_store_atomic_sync_env_and_opencode_permissions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            kit_dir = tmp_path / ".ai-kit"
            oc_path = tmp_path / ".config" / "opencode" / "opencode.json"

            cfg = vuz_kit.ConfigStore(kit_dir=kit_dir, opencode_config=oc_path)
            self.assertTrue(cfg.state_file.exists())
            self.assertTrue(cfg.env_file.exists())
            self.assertTrue(oc_path.exists())

            cfg.set_key("test-runtime-key-123")
            cfg.state["token_profile"] = "balanced"
            cfg.save()
            self.assertTrue(cfg.has_key())

            if os.name == "posix":
                self.assertEqual(stat.S_IMODE(cfg.state_file.stat().st_mode), 0o600)
                self.assertEqual(stat.S_IMODE(cfg.env_file.stat().st_mode), 0o600)

            env_txt = cfg.env_file.read_text(encoding="utf-8")
            self.assertIn("export USE_BUILTIN_RIPGREP=0", env_txt)
            self.assertIn("export ROUTER_KEY='test-runtime-key-123'", env_txt)
            self.assertIn("export MAX_THINKING_TOKENS='2048'", env_txt)
            self.assertIn("http://127.0.0.1:20128/v1", env_txt)

            oc_data = json.loads(oc_path.read_text(encoding="utf-8"))
            self.assertEqual(oc_data["provider"]["9router"]["options"]["baseURL"], "http://127.0.0.1:20128/v1")
            self.assertEqual(oc_data["provider"]["9router"]["options"]["apiKey"], "{env:ROUTER_KEY}")

            self.assertEqual(vuz_kit.ConfigStore._sanitize_router_key("sk-key-9router-cua-ban"), "")

    def test_detect_router_key_json_and_sqlite(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            nr_dir = home / ".9router"
            nr_dir.mkdir(parents=True)

            # 1. JSON db detection
            json_db = nr_dir / "db.json"
            json_db.write_text(
                json.dumps({"apiKeys": [{"key": "sk-json-detected-999", "isActive": True}]}),
                encoding="utf-8",
            )
            self.assertEqual(vuz_kit.ConfigStore.detect_router_key(home), "sk-json-detected-999")
            json_db.unlink()

            # 2. Read-only SQLite db detection
            sq_db = nr_dir / "storage.sqlite3"
            con = sqlite3.connect(sq_db)
            con.execute("CREATE TABLE api_keys (id INTEGER PRIMARY KEY, key TEXT)")
            con.execute("INSERT INTO api_keys (key) VALUES (?)", ("sk-sqlite-detected-777",))
            con.commit()
            con.close()
            self.assertEqual(vuz_kit.ConfigStore.detect_router_key(home), "sk-sqlite-detected-777")

    def test_workspace_engine_inspect_ignore_and_pack(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            proj = Path(tmp) / "sample-project"
            proj.mkdir()
            (proj / "build.gradle.kts").write_text("plugins {}", encoding="utf-8")
            (proj / "PROMPT.md").write_text("# Task\nUpgrade UI", encoding="utf-8")
            src = proj / "src"
            src.mkdir()
            (src / "main.kt").write_text("fun main() { println(\"hello\") }\n", encoding="utf-8")
            ignored = proj / "build"
            ignored.mkdir()
            (ignored / "noise.kt").write_text("// should be skipped", encoding="utf-8")

            info = vuz_kit.WorkspaceEngine.inspect_dir(proj)
            self.assertEqual(info["stack"], "Android / Gradle")
            self.assertGreaterEqual(info["file_count"], 2)
            self.assertEqual(info["prompts"][0]["name"], "PROMPT.md")

            ig = vuz_kit.WorkspaceEngine.generate_claudeignore(proj)
            self.assertTrue(ig.exists())
            self.assertIn("build/", ig.read_text(encoding="utf-8"))

            out_pack = Path(tmp) / "exports" / "pack.txt"
            count, est_tok = vuz_kit.WorkspaceEngine.pack_project_context(proj, out_pack)
            self.assertGreaterEqual(count, 2)
            self.assertGreater(est_tok, 0)
            packed_txt = out_pack.read_text(encoding="utf-8")
            self.assertIn("FILE: src/main.kt", packed_txt.replace("\\", "/"))
            self.assertNotIn("noise.kt", packed_txt)

    def test_probe_all_endpoints_against_local_mock_server(self) -> None:
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _MockNineRouterHandler)
        port = server.server_address[1]
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                cfg = vuz_kit.ConfigStore(
                    kit_dir=tmp_path / ".ai-kit",
                    opencode_config=tmp_path / ".config" / "opencode" / "opencode.json",
                )
                cfg.state["router_host"] = "127.0.0.1"
                cfg.state["router_port"] = port
                cfg.set_key("sk-valid-9router-key")

                sup = vuz_kit.RouterSupervisor(cfg)
                rep = sup.probe_all_endpoints()
                self.assertTrue(rep["ok"])
                self.assertEqual(len(rep["endpoints"]), 4)
                self.assertTrue(all(ep["ok"] and ep["status_code"] == 200 for ep in rep["endpoints"]))
        finally:
            server.shutdown()
            server.server_close()

    def test_headless_cli_v31_flags(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            env = dict(os.environ)
            env["HOME"] = tmp
            proc = subprocess.run(
                [sys.executable, "-m", "vuz_termux.vuz_kit", "--status"],
                cwd=str(ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            status = json.loads(proc.stdout)
            self.assertTrue(status["ok"])
            self.assertEqual(status["kit_version"], "3.1.0")
            self.assertEqual(status["router_url"], "http://127.0.0.1:20128")
            self.assertIn("x11", status)
            self.assertEqual(set(status["x11"].keys()), {"x11", "code", "vnc"})

            proc_key = subprocess.run(
                [sys.executable, "-m", "vuz_termux.vuz_kit", "--set-key", "sk-cli-saved-999", "--json"],
                cwd=str(ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            self.assertTrue(json.loads(proc_key.stdout)["ok"])

            has_key_res = subprocess.run(
                [sys.executable, "-m", "vuz_termux.vuz_kit", "--has-key"],
                cwd=str(ROOT),
                env=env,
                timeout=10,
            )
            self.assertEqual(has_key_res.returncode, 0)

            proc_prof = subprocess.run(
                [sys.executable, "-m", "vuz_termux.vuz_kit", "--profile", "deep-think"],
                cwd=str(ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            prof_res = json.loads(proc_prof.stdout)
            self.assertEqual(prof_res["token_profile"], "deep-think")


if __name__ == "__main__":
    unittest.main()
