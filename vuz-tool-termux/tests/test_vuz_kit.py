"""Unit tests for VUZ AI KIT PRO v2.0 (zero hardcoded secrets, atomic config, context packing, headless CLI)."""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from vuz_termux import vuz_kit


class VuzKitProTests(unittest.TestCase):
    def test_zero_hardcoded_router_key_in_termux_package(self) -> None:
        forbidden_marker = "sk-c81f29ae9995fc44"
        targets = [
            ROOT / "vuz_termux" / "vuz_kit.py",
            ROOT / "vuz_termux" / "ai_terminal.py",
            ROOT / "vuz_termux" / "cli.py",
            ROOT / "setup.sh",
        ]
        for path in targets:
            content = path.read_text(encoding="utf-8")
            self.assertNotIn(forbidden_marker, content, f"Hardcoded key leaked in {path}")

    def test_config_store_atomic_sync_env_and_opencode(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            kit_dir = tmp_path / ".ai-kit"
            oc_path = tmp_path / ".config" / "opencode" / "opencode.json"

            cfg = vuz_kit.ConfigStore(kit_dir=kit_dir, opencode_config=oc_path)
            self.assertTrue(cfg.state_file.exists())
            self.assertTrue(cfg.env_file.exists())
            self.assertTrue(oc_path.exists())

            cfg.state["router_key"] = "test-runtime-key-123"
            cfg.state["token_profile"] = "balanced"
            cfg.save()

            env_txt = cfg.env_file.read_text(encoding="utf-8")
            self.assertIn("export ROUTER_KEY='test-runtime-key-123'", env_txt)
            self.assertIn("export MAX_THINKING_TOKENS='2048'", env_txt)
            self.assertIn("http://127.0.0.1:20128/v1", env_txt)

            oc_data = json.loads(oc_path.read_text(encoding="utf-8"))
            self.assertEqual(oc_data["provider"]["9router"]["options"]["baseURL"], "http://127.0.0.1:20128/v1")
            self.assertEqual(oc_data["provider"]["9router"]["options"]["apiKey"], "{env:ROUTER_KEY}")

            self.assertEqual(vuz_kit.ConfigStore._sanitize_router_key("sk-key-9router-cua-ban"), "")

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

    def test_headless_cli_status_and_profile(self) -> None:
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
            self.assertEqual(status["kit_version"], "2.0.0")
            self.assertEqual(status["router_url"], "http://127.0.0.1:20128")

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
