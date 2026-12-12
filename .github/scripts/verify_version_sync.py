#!/usr/bin/env python3
"""Verify VuzTool release version is synchronized across Android, Backend, Termux, Changelog & CI."""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "vuz-backend"))
sys.path.insert(0, str(ROOT / "vuz-tool-termux"))


def read_gradle_version() -> tuple[str, int]:
    props = (ROOT / "gradle.properties").read_text(encoding="utf-8")
    m_ver = re.search(r"^\s*VUZ_VERSION_NAME\s*=\s*([^\s#]+)", props, re.MULTILINE)
    m_code = re.search(r"^\s*VUZ_VERSION_CODE\s*=\s*(\d+)", props, re.MULTILINE)
    if not m_ver or not m_code:
        raise AssertionError("gradle.properties missing VUZ_VERSION_NAME or VUZ_VERSION_CODE")
    return m_ver.group(1).strip(), int(m_code.group(1))


def main() -> int:
    expected_ver, expected_code = read_gradle_version()
    if expected_code < 5:
        raise AssertionError(f"Expected monotonic VUZ_VERSION_CODE >= 5, got {expected_code}")

    build_kts = (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")
    if "VUZ_VERSION_NAME" not in build_kts or "VUZ_VERSION_CODE" not in build_kts:
        raise AssertionError("app/build.gradle.kts must read VUZ_VERSION_NAME and VUZ_VERSION_CODE")

    import vuz_backend
    import vuz_termux

    if vuz_backend.__version__ != expected_ver:
        raise AssertionError(f"vuz_backend.__version__={vuz_backend.__version__} != {expected_ver}")
    if vuz_termux.__version__ != expected_ver:
        raise AssertionError(f"vuz_termux.__version__={vuz_termux.__version__} != {expected_ver}")

    pyproject = (ROOT / "vuz-tool-termux" / "pyproject.toml").read_text(encoding="utf-8")
    m_py = re.search(r'^\s*version\s*=\s*"([^"]+)"', pyproject, re.MULTILINE)
    if not m_py or m_py.group(1) != expected_ver:
        raise AssertionError(f"vuz-tool-termux/pyproject.toml version mismatch: {m_py.group(1) if m_py else None} != {expected_ver}")

    changelog = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
    if f"v{expected_ver}" not in changelog:
        raise AssertionError(f"CHANGELOG.md missing section for v{expected_ver}")

    workflow = (ROOT / ".github" / "workflows" / "build-apk.yml").read_text(encoding="utf-8")
    if "VUZ_VERSION_NAME" not in workflow:
        raise AssertionError(".github/workflows/build-apk.yml must read VUZ_VERSION_NAME from gradle.properties")

    print(f"VERSION_SYNC_OK: {expected_ver} (versionCode={expected_code})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
