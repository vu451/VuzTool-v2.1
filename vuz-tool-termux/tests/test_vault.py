"""Unit tests for SecretVault (scrypt KDF, AES-GCM/stdlib Encrypt-then-MAC, CLI)."""
from __future__ import annotations

import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TERMUX_ROOT = Path(__file__).resolve().parent.parent
if str(TERMUX_ROOT) not in sys.path:
    sys.path.insert(0, str(TERMUX_ROOT))

from vuzbot.security.vault import SecretVault, VaultAuthError  # noqa: E402
from vuzbot.utils.config import resolve_secret  # noqa: E402


class SecretVaultTests(unittest.TestCase):
    def test_roundtrip_stdlib_fallback_and_permissions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            vpath = os.path.join(tmp, "vault.enc")
            vault = SecretVault(path=vpath, passphrase="strong-passphrase-1", prefer_aesgcm=False)
            meta = vault.set("openai_key", "sk-demo-value-1234567890")
            self.assertEqual(meta["alg"], "hmac-sha256-ctr")
            self.assertEqual(vault.get("openai_key"), "sk-demo-value-1234567890")
            self.assertIsNone(vault.get("missing"))

            mode = stat.S_IMODE(os.stat(vpath).st_mode)
            self.assertEqual(mode, 0o600)

            listing = vault.list()
            self.assertEqual(len(listing), 1)
            self.assertEqual(listing[0]["name"], "openai_key")
            self.assertNotIn("sk-demo-value", json.dumps(listing))

            # Plaintext must never appear in raw vault file.
            raw = Path(vpath).read_text(encoding="utf-8")
            self.assertNotIn("sk-demo-value", raw)

    def test_wrong_passphrase_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            vpath = os.path.join(tmp, "vault.enc")
            vault = SecretVault(path=vpath, passphrase="correct-pass", prefer_aesgcm=False)
            vault.set("tg_token", "123456:ABCDEF")
            other = SecretVault(path=vpath, passphrase="wrong-pass", prefer_aesgcm=False)
            with self.assertRaises(VaultAuthError):
                other.get("tg_token")
            with self.assertRaises(VaultAuthError):
                other.set("another", "val")

    def test_tamper_ciphertext_and_name_swap_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            vpath = os.path.join(tmp, "vault.enc")
            vault = SecretVault(path=vpath, passphrase="pw-tamper", prefer_aesgcm=False)
            vault.set("alpha", "secret-alpha")
            vault.set("beta", "secret-beta")

            data = json.loads(Path(vpath).read_text(encoding="utf-8"))
            # Swapping entry alpha's encrypted blob into beta must fail AAD/MAC check.
            data["entries"]["beta"]["ciphertext"] = data["entries"]["alpha"]["ciphertext"]
            data["entries"]["beta"]["nonce"] = data["entries"]["alpha"]["nonce"]
            data["entries"]["beta"]["tag"] = data["entries"]["alpha"]["tag"]
            Path(vpath).write_text(json.dumps(data), encoding="utf-8")

            reloaded = SecretVault(path=vpath, passphrase="pw-tamper", prefer_aesgcm=False)
            with self.assertRaises(VaultAuthError):
                reloaded.get("beta")

    def test_delete_and_resolve_secret_vault_ref(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            vpath = os.path.join(tmp, "vault.enc")
            vault = SecretVault(path=vpath, passphrase="pw-resolve", prefer_aesgcm=False)
            vault.set("gemini_key", "AIza-fake-key-for-unit-test")
            resolved = resolve_secret("@vault:gemini_key", vault_getter=vault.get)
            self.assertEqual(resolved, "AIza-fake-key-for-unit-test")
            self.assertEqual(resolve_secret("@vault:not_found", vault_getter=vault.get), "")
            self.assertTrue(vault.delete("gemini_key"))
            self.assertFalse(vault.delete("gemini_key"))
            self.assertIsNone(vault.get("gemini_key"))

    def test_aesgcm_roundtrip_if_available(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            vpath = os.path.join(tmp, "vault.enc")
            vault = SecretVault(path=vpath, passphrase="pw-aes", prefer_aesgcm=True)
            meta = vault.set("k1", "v1-unicode-tiếng-việt")
            self.assertIn(meta["alg"], ("aes-256-gcm", "hmac-sha256-ctr"))
            self.assertEqual(vault.get("k1"), "v1-unicode-tiếng-việt")

    def test_cli_vault_set_list_get_delete(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            env = {**os.environ, "VUZBOT_HOME": tmp, "VUZBOT_VAULT_PASSPHRASE": "cli-pass-123"}
            launcher = str(TERMUX_ROOT / "vuzbot.py")
            p_set = subprocess.run(
                [sys.executable, launcher, "vault", "set", "api_x", "val_secret_x", "--json"],
                env=env,
                capture_output=True,
                text=True,
                timeout=15,
                check=True,
            )
            self.assertTrue(json.loads(p_set.stdout)["ok"])

            p_list = subprocess.run(
                [sys.executable, launcher, "vault", "list", "--json"],
                env=env,
                capture_output=True,
                text=True,
                timeout=15,
                check=True,
            )
            entries = json.loads(p_list.stdout)["entries"]
            self.assertEqual([e["name"] for e in entries], ["api_x"])

            p_get = subprocess.run(
                [sys.executable, launcher, "vault", "get", "api_x"],
                env=env,
                capture_output=True,
                text=True,
                timeout=15,
                check=True,
            )
            self.assertEqual(p_get.stdout.strip(), "val_secret_x")

            subprocess.run(
                [sys.executable, launcher, "vault", "delete", "api_x"],
                env=env,
                capture_output=True,
                text=True,
                timeout=15,
                check=True,
            )
            p_miss = subprocess.run(
                [sys.executable, launcher, "vault", "get", "api_x"],
                env=env,
                capture_output=True,
                text=True,
                timeout=15,
            )
            self.assertEqual(p_miss.returncode, 1)


if __name__ == "__main__":
    unittest.main()
