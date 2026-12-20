import hashlib
import io
import os
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import configure
import package
import receive


SHA = "a" * 40


class Deployment(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for name in ["frontend/dist/index.html", "frontend/dist/assets/main.js",
                     "frontend/dist/m3/index.html", ".env", "database/migrations/V001__initial.sql",
                     "scripts/m3/grant-application.sql", "deploy/ecs/target/Migrate.class",
                     "deploy/ecs/target/lib/flyway-core-11.jar"] + [
                         f"backend/{mod}/target/{mod}-1.jar"
                         for mod in ("m1-reservation", "m2-approval", "m3-maintenance")]:
            p = self.root / name
            p.parent.mkdir(exist_ok=True, parents=True)
            p.write_bytes(b"test")
        self.file = self.root / "out.zip"
        package.package(self.root, SHA, self.file)

    def test_package(self):
        receive.extract(self.file, self.root / "dist", SHA)
        with zipfile.ZipFile(self.file) as archive:
            names = archive.namelist()
        self.assertIn("web/assets/main.js", names)
        self.assertNotIn("web/m3/index.html", names)
        self.assertNotIn(".env", names)
        self.assertEqual((self.root / "dist/web/revision.txt").read_text(), SHA)

    def test_wrong_commit_or_path(self):
        with self.assertRaises(RuntimeError):
            receive.extract(self.file, self.root / "bad", "b" * 40)
        with zipfile.ZipFile(self.file, "a") as z:
            z.writestr("web/../../escape", "bad")
        with self.assertRaises(RuntimeError):
            receive.extract(self.file, self.root / "bad", SHA)
        self.assertFalse((self.root / "escape").exists())

    def test_bad_transport(self):
        payload = self.file.read_bytes()
        digest = hashlib.sha256(payload).hexdigest()
        command = f"deploy {SHA} {digest} 100"
        self.assertEqual(receive.parse(command), (SHA, digest, 100))
        for invalid in ["sh", command + " extra", command + "\n", "deploy main", command + "; id"]:
            with self.assertRaises(RuntimeError):
                receive.parse(invalid)
        with self.assertRaises(RuntimeError):
            receive.receive(io.BytesIO(payload[:-1]), self.root / "copy", digest)

    def test_tokens_and_db_roles(self):
        settings = configure.files()
        a, b, c = (settings[n] for n in ("m1", "m2", "m3"))
        self.assertEqual(a["M1_M2_RISK_TOKEN"], b["M2_M1_RISK_TOKEN"])
        self.assertEqual(a["M1_M2_TOKEN"], b["M1_M2_TOKEN"])
        self.assertEqual(b["D_NOTIFICATION_M3_TOKEN"], c["M3_D_NOTIFICATION_TOKEN"])
        self.assertEqual(a["M1_PUBLIC_ORIGIN"], c["M3_PUBLIC_ORIGIN"])
        self.assertEqual(len({a["M1_DB_PASSWORD"], b["DB_PASSWORD"], c["M3_DB_PASSWORD"],
                              settings["deploy"]["DB_MIGRATION_PASSWORD"]}), 4)
        for svc in (a, b, c):
            self.assertNotIn("DB_MIGRATION_PASSWORD", svc)

    def test_failed_health_check_restores_previous_app(self):
        old = self.root / "previous"
        (old / "web").mkdir(parents=True)
        (old / "web/revision.txt").write_text("b" * 40)
        steps = []
        def record(action):
            steps.append(action)
        with patch.object(receive, "services", record), \
                patch.object(receive, "backup", lambda *_: record("backup")), \
                patch.object(receive, "migrate", lambda *_: record("migrate")), \
                patch.object(receive, "switch", lambda dest: record(dest.name)), \
                patch.object(receive, "smoke", side_effect=[ValueError("bad"), None]) as check:
            with self.assertRaises(ValueError):
                receive.activate(self.root / "next", old, SHA, {"APP_DEMO_PASSWORD": "sample"}, 4)
            self.assertEqual(steps, ["stop", "backup", "migrate", "next", "start",
                                     "stop", "previous", "start"])
            self.assertEqual(check.call_args.args[0], "b" * 40)

    def test_backup_failure_does_not_migrate(self):
        with patch.object(receive, "services"), patch.object(receive, "BASE", self.root), \
                patch.object(receive, "backup", side_effect=OSError("disk full")), \
                patch.object(receive, "migrate") as migration:
            with self.assertRaises(OSError):
                receive.activate(self.root / "next", None, SHA, {}, 10)
            migration.assert_not_called()

    @unittest.skipIf(os.name != "posix", "requires flock")
    def test_stale_and_repeated_jobs(self):
        with patch.object(receive, "BASE", self.root), patch.object(receive, "CONF", self.root), \
                patch.object(receive, "smoke") as smoke, patch.object(receive, "activate") as activate:
            (self.root / "releases").mkdir()
            (self.root / "backups").mkdir()
            (self.root / "deploy.env").write_text("APP_DEMO_PASSWORD=a\nDB_MIGRATION_PASSWORD=b\n")
            payload = self.file.read_bytes()
            cmd = f"deploy {SHA} {hashlib.sha256(payload).hexdigest()} "
            receive.deploy(io.BytesIO(payload), cmd + "99")
            target = activate.call_args.args[0]
            self.assertEqual((target / "revision.env").read_text(), "APP_REVISION=" + SHA + "\n")
            receive.switch(target)
            receive.deploy(io.BytesIO(payload), cmd + "99")
            with self.assertRaises(RuntimeError):
                receive.deploy(io.BytesIO(payload), cmd + "98")
            activate.assert_called_once()
            smoke.assert_called_once()
