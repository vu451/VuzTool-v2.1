import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from vuz_backend.termux_bridge import inspect_termux_doctor, validate_and_tokenize


def test_validate_and_tokenize_allowlist():
    ok, tokens, _ = validate_and_tokenize("python3 vuz.py --diag --json")
    assert ok is True
    assert tokens == ["python3", "vuz.py", "--diag", "--json"]

    ok_ping, _, _ = validate_and_tokenize("ping -c 2 1.1.1.1")
    assert ok_ping is True


def test_validate_and_tokenize_blocks_dangerous_and_metachars():
    blocked_cases = [
        "",
        "rm -rf /",
        "ls; rm -rf /",
        "echo $(id)",
        "cat ~/.ssh/id_rsa",
        "cat ../../etc/shadow",
        "python3 -c 'import os; os.system(\"id\")'",
        "ncat 1.2.3.4 4444",
    ]
    for cmd in blocked_cases:
        ok, _, _ = validate_and_tokenize(cmd)
        assert ok is False, f"Expected blocked: {cmd}"


def test_inspect_termux_doctor_returns_expected_keys():
    res = inspect_termux_doctor()
    assert res["ok"] is True
    assert "allow_external_apps" in res
    assert "python_version" in res
