import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from vuz_backend.cli import backup_sqlite_db, main as cli_main, restore_sqlite_db
from vuz_backend.db import Database


class CliBackupRestoreTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.db_path = self.root / "live" / "vuz.db"
        self.db = Database(self.db_path)
        self.db.bootstrap_super_admin("rootowner", "VuzRoot#2026!Secure")

    def tearDown(self):
        self.tmp.cleanup()

    def test_backup_and_restore_lossless_with_sha256_verification(self):
        bak_path = self.root / "backups" / "snap.db"
        res = backup_sqlite_db(self.db_path, bak_path)
        self.assertTrue(res["ok"])
        self.assertTrue(bak_path.exists())
        self.assertTrue(Path(f"{bak_path}.sha256").exists())

        # Mutate live DB (add user) then restore snapshot
        with self.db.connect() as conn:
            conn.execute(
                "INSERT INTO users(username, pw_hash, role, permissions_json, recovery_hashes_json, created_at) "
                "VALUES ('tempuser', 'h', 'user', '[]', '[]', 1000)"
            )
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM users").fetchone()[0], 2)

        restore_res = restore_sqlite_db(self.db_path, bak_path)
        self.assertTrue(restore_res["ok"])
        self.assertTrue(Path(restore_res["pre_restore_backup"]).exists())

        # After restore, count returns to 1 (tempuser rolled back cleanly)
        with self.db.connect() as conn:
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM users").fetchone()[0], 1)
            row = conn.execute("SELECT username FROM users").fetchone()
            self.assertEqual(row["username"], "rootowner")

    def test_restore_rejects_sha256_tampering(self):
        bak_path = self.root / "backups" / "snap.db"
        backup_sqlite_db(self.db_path, bak_path)
        # Tamper sidecar expected hash
        Path(f"{bak_path}.sha256").write_text("0" * 64 + "  snap.db\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            restore_sqlite_db(self.db_path, bak_path)

        exit_code = cli_main(["--db", str(self.db_path), "restore-db", "--input", str(bak_path)])
        self.assertEqual(exit_code, 2)


if __name__ == "__main__":
    unittest.main()
