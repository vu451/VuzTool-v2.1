"""Unit & integration tests for VuzBot runtime, `vuz --bot-*`, `--py-tools`, py_tools, and Android assets."""

from __future__ import annotations

import hashlib
import json
import os
import py_compile
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REPO_ROOT = ROOT.parent
VUZBOT_SCRIPT = ROOT / "vuz_termux" / "vuzbot.py"
E2E_SCRIPT = ROOT / "tests" / "e2e_vuzbot.py"
PY_TOOLS_DIR = ROOT / "vuz_termux" / "py_tools"

ASSET_VUZ = REPO_ROOT / "app" / "src" / "main" / "assets" / "vuz"
ASSET_VUZ_META = REPO_ROOT / "app" / "src" / "main" / "assets" / "vuz_meta.json"
ASSET_BOT = REPO_ROOT / "app" / "src" / "main" / "assets" / "vuzbot.py"
ASSET_BOT_META = REPO_ROOT / "app" / "src" / "main" / "assets" / "vuzbot_meta.json"
ASSET_PY_MANIFEST = REPO_ROOT / "app" / "src" / "main" / "assets" / "py_tools_manifest.json"
ASSET_PY_DIR = REPO_ROOT / "app" / "src" / "main" / "assets" / "py_tools"


class VuzBotIntegrationTests(unittest.TestCase):
    def test_vuzbot_e2e_suite_passes(self) -> None:
        self.assertTrue(VUZBOT_SCRIPT.is_file())
        self.assertTrue(E2E_SCRIPT.is_file())
        proc = subprocess.run(
            [sys.executable, str(E2E_SCRIPT), str(VUZBOT_SCRIPT)],
            cwd=str(ROOT),
            capture_output=True,
            text=True,
            timeout=30,
        )
        self.assertEqual(proc.returncode, 0, f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        self.assertIn("'hook_bad': 403", proc.stdout)
        self.assertIn("'hook_stale': 403", proc.stdout)
        self.assertIn("'hook_ok': 200", proc.stdout)
        self.assertIn("'zalo_ok': 200", proc.stdout)
        self.assertIn("'zalo_bad': 403", proc.stdout)
        self.assertIn("notify 200", proc.stdout)
        self.assertIn("notify_bad 403", proc.stdout)
        self.assertIn("cli 0", proc.stdout)

    def test_vuz_cli_bot_and_py_tools_flags(self) -> None:
        h = subprocess.run(
            [sys.executable, "-m", "vuz_termux", "help", "--json"],
            cwd=str(ROOT),
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        cmds = json.loads(h.stdout)["commands"]
        for expected in (
            "--bot-version",
            "--bot-init",
            "--bot-start",
            "--bot-stop",
            "--bot-status",
            "--bot-doctor",
            "--bot-notify",
            "--py-tools",
        ):
            self.assertIn(expected, cmds)

        with tempfile.TemporaryDirectory() as tmp:
            env = {**os.environ, "HOME": tmp, "VUZBOT_HOME": str(Path(tmp) / "bot")}

            v = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--bot-version", "--json"],
                cwd=str(ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            v_json = json.loads(v.stdout)
            self.assertTrue(v_json["ok"])
            self.assertEqual(v_json["version"], "1.2.0")

            init_p = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--bot-init", "--json"],
                cwd=str(ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            self.assertTrue(json.loads(init_p.stdout)["ok"])
            self.assertTrue((Path(tmp) / "bot" / "config.json").is_file())

            st_p = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--bot-status", "--json"],
                cwd=str(ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            st_json = json.loads(st_p.stdout)
            self.assertTrue(st_json["ok"])
            self.assertFalse(st_json["running"])
            self.assertEqual(st_json["version"], "1.2.0")

            pt_p = subprocess.run(
                [sys.executable, "-m", "vuz_termux", "--py-tools", "--json"],
                cwd=str(ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            pt_json = json.loads(pt_p.stdout)
            self.assertTrue(pt_json["ok"])
            names = {t["name"] for t in pt_json["tools"]}
            self.assertTrue({"lt_ultra.py", "net_probe.py", "sys_watchdog.py", "hash_vault.py"}.issubset(names))

    def test_bundled_android_vuz_vuzbot_and_py_tools_manifests_match(self) -> None:
        self.assertTrue(ASSET_VUZ.is_file())
        self.assertTrue(ASSET_VUZ_META.is_file())
        vuz_meta = json.loads(ASSET_VUZ_META.read_text(encoding="utf-8"))
        self.assertEqual(vuz_meta["sha256"], hashlib.sha256(ASSET_VUZ.read_bytes()).hexdigest())

        self.assertTrue(ASSET_BOT.is_file())
        self.assertTrue(ASSET_BOT_META.is_file())
        meta = json.loads(ASSET_BOT_META.read_text(encoding="utf-8"))
        actual_sha = hashlib.sha256(ASSET_BOT.read_bytes()).hexdigest()
        self.assertEqual(meta["sha256"], actual_sha)
        self.assertEqual(meta["version"], "1.2.0")
        self.assertEqual(meta["target_path"], "/data/data/com.termux/files/usr/bin/vuzbot")
        self.assertEqual(ASSET_BOT.read_bytes(), VUZBOT_SCRIPT.read_bytes())

        self.assertTrue(ASSET_PY_MANIFEST.is_file())
        py_manifest = json.loads(ASSET_PY_MANIFEST.read_text(encoding="utf-8"))
        tools = py_manifest["tools"]
        self.assertEqual(len(tools), 4)
        for entry in tools:
            fn = entry["filename"]
            asset_fp = ASSET_PY_DIR / fn
            pkg_fp = PY_TOOLS_DIR / fn
            self.assertTrue(asset_fp.is_file(), f"Missing asset {fn}")
            self.assertTrue(pkg_fp.is_file(), f"Missing pkg {fn}")
            self.assertEqual(asset_fp.read_bytes(), pkg_fp.read_bytes())
            self.assertEqual(entry["sha256"], hashlib.sha256(asset_fp.read_bytes()).hexdigest())
            py_compile.compile(str(asset_fp), doraise=True)

        with tempfile.TemporaryDirectory() as tmp:
            env = {**os.environ, "HOME": tmp, "VUZBOT_HOME": str(Path(tmp) / "bot")}
            ver = subprocess.run(
                [sys.executable, str(ASSET_VUZ), "--bot-version", "--json"],
                cwd=tmp,
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            ver_j = json.loads(ver.stdout)
            self.assertTrue(ver_j["ok"])
            self.assertEqual(ver_j["version"], "1.2.0")

            st = subprocess.run(
                [sys.executable, str(ASSET_VUZ), "--bot-status", "--json"],
                cwd=tmp,
                env=env,
                capture_output=True,
                text=True,
                timeout=10,
                check=True,
            )
            st_j = json.loads(st.stdout)
            self.assertTrue(st_j["ok"])
            self.assertEqual(st_j["version"], "1.2.0")

    def test_py_tools_cli_execution(self) -> None:
        lt_ver = subprocess.run(
            [sys.executable, str(ASSET_PY_DIR / "lt_ultra.py"), "--version", "--json"],
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        self.assertEqual(json.loads(lt_ver.stdout)["version"], "4.0.0")

        lt_help = subprocess.run(
            [sys.executable, str(ASSET_PY_DIR / "lt_ultra.py"), "--help"],
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        self.assertIn("--pattern", lt_help.stdout)

        np_out = subprocess.run(
            [sys.executable, str(ASSET_PY_DIR / "net_probe.py"), "--host", "127.0.0.1", "--ports", "80", "--json"],
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        self.assertTrue(json.loads(np_out.stdout)["ok"])

        sw_out = subprocess.run(
            [sys.executable, str(ASSET_PY_DIR / "sys_watchdog.py"), "--json"],
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        sw_j = json.loads(sw_out.stdout)
        self.assertTrue(sw_j["ok"])
        self.assertIn("ram_used_pct", sw_j)

        hv_out = subprocess.run(
            [sys.executable, str(ASSET_PY_DIR / "hash_vault.py"), "--path", str(ASSET_PY_DIR), "--json"],
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        hv_j = json.loads(hv_out.stdout)
        self.assertTrue(hv_j["ok"])
        self.assertEqual(hv_j["files_scanned"], 4)


if __name__ == "__main__":
    unittest.main()
