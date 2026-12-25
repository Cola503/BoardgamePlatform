"""Run the release guard locally with generated records, without Docker or cloud access."""
import importlib.util
import sqlite3
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("release", ROOT / "deploy/tencent/app_release.py")
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)


class ReleaseTest(unittest.TestCase):
    def test_mixed_snapshots_need_a_compatible_jar(self):
        candidate = ROOT / "platform-server/target/boardgame-platform.jar"
        with tempfile.TemporaryDirectory(dir=candidate.parent) as name:
            directory = Path(name)
            old = directory / "old.jar"
            with zipfile.ZipFile(old, "w") as package:
                package.writestr("BOOT-INF/lib/game-avalon-0.1.0-SNAPSHOT.jar", b"")
            db = sqlite3.connect(directory / "platform.sqlite")
            try:
                db.execute("CREATE TABLE platform_rooms(game TEXT, version INTEGER)")
                db.execute("INSERT INTO platform_rooms VALUES ('avalon',1)")
                db.commit()
                release.check_database(directory)
                release.check_compatibility(directory, old)
                db.execute("INSERT INTO platform_rooms VALUES ('uno',1)")
                db.commit()
                release.check_compatibility(directory, candidate)
                with self.assertRaisesRegex(RuntimeError, "uno v1"):
                    release.check_compatibility(directory, old)
                db.execute("INSERT INTO platform_rooms VALUES ('uno',99)")
                db.commit()
                with self.assertRaisesRegex(RuntimeError, "uno v99"):
                    release.check_compatibility(directory, candidate)
            finally:
                db.close()

    def test_legacy_default_and_explicit_settings(self):
        for env, expected in [([], False), (["UNO_CREATE_ENABLED=false"], False),
                              (["UNO_CREATE_ENABLED=true"], True)]:
            self.assertEqual(expected, release.uno_enabled({"Config": {"Env": env}}))


if __name__ == "__main__":
    unittest.main()
