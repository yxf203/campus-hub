"""Pinned SSH command, executed as campus-deploy. The SSH input is data, never shell code."""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile
from pathlib import Path

from smoke import require, smoke

BASE = Path("/srv/campus")
CONF = Path("/etc/campus")
UNITS = ["campus@m2.service", "campus@m1.service", "campus@m3.service"]
LIMIT = 230 * 1024 ** 2


def parse(command):
    match = re.fullmatch(r"deploy ([0-9a-f]{40}) ([0-9a-f]{64}) ([1-9][0-9]{0,18})", command)
    require(match, "Expected deploy, commit SHA, package SHA256 and Actions run id")
    sha, digest, run = match.groups()
    return sha, digest, int(run)


def receive(stream, file, digest):
    checksum = hashlib.sha256()
    with file.open("xb") as out:
        while block := stream.read(1024 * 1024):
            require(out.tell() + len(block) <= LIMIT, "Package too large")
            checksum.update(block)
            out.write(block)
    require(checksum.hexdigest() == digest, "Package digest mismatch")


def extract(file, dest, sha):
    required = {"web/index.html", "web/revision.txt", "m1.jar", "m2.jar", "m3.jar",
                "Migrate.class", "grant.sql"}
    allowed = re.compile(r"(?:sql/V[0-9]+__[A-Za-z0-9_-]+\.sql|lib/[\w.+-]+\.jar|web/(?:[\w-]+/)*[\w-][\w.-]*)")
    with zipfile.ZipFile(file) as z:
        names = z.namelist()
        require(len(names) == len(set(names)) <= 5000 and required.issubset(names), "Missing or duplicate entries")
        require(all(name in required or allowed.fullmatch(name) for name in names), "Unexpected path")
        require(sum(i.file_size for i in z.infolist()) <= 2 * LIMIT, "Oversized contents")
        require(any(n.startswith("sql/V") for n in names), "No migrations")
        require(any(n.startswith("lib/flyway-core-") for n in names), "No Flyway runtime")
        require(z.read("web/revision.txt").decode() == sha, "Revision mismatch")
        for entry in z.infolist():
            target = dest / entry.filename
            target.parent.mkdir(parents=True, exist_ok=True)
            with z.open(entry) as src, target.open("xb") as out:
                shutil.copyfileobj(src, out)


def services(action):
    subprocess.run(["sudo", "-n", "/usr/bin/systemctl", action, *UNITS], check=True, timeout=105)


def envfile(path):
    return dict(line.split("=", 1) for line in path.read_text().splitlines() if line)


def backup(env, run):
    folder = BASE / "backups"
    temp = folder / (str(run) + ".partial")
    subprocess.run(["/usr/lib/postgresql/18/bin/pg_dump", "-Fc", "-f", temp, "campus"],
                   env=env, check=True, timeout=240)
    subprocess.run(["/usr/lib/postgresql/18/bin/pg_restore", "--list", temp],
                   stdout=subprocess.DEVNULL, check=True, timeout=45)
    temp.replace(folder / (str(run) + ".dump"))


def migrate(dest, env):
    subprocess.run(["java", "-Xmx256m", "-cp", ".:lib/*", "Migrate"],
                   cwd=dest, env=env, check=True, timeout=240)
    # -X and ON_ERROR_STOP prevent a partial grant from being treated as success.
    subprocess.run(["/usr/lib/postgresql/18/bin/psql", "-X", "-q", "-1", "-v", "ON_ERROR_STOP=1",
                    "-d", "campus", "-f", "grant.sql"], cwd=dest, env=env, check=True, timeout=45)
    if not (BASE / "initialized").exists():
        subprocess.run(["java", "-Xmx256m", "-jar", "m2.jar", "--spring.profiles.active=dev,seed",
                        "--spring.main.web-application-type=none"], cwd=dest, env=env, check=True, timeout=100)
        (BASE / "initialized").touch()


def switch(dest):
    link = BASE / ".switch"
    link.unlink(missing_ok=True)
    link.symlink_to(dest, target_is_directory=True)
    link.replace(BASE / "current")


def activate(dest, previous, sha, env, run):
    try:
        services("stop")
        backup(env, run)
        migrate(dest, env)
        switch(dest)
        services("start")
        smoke(sha, env["APP_DEMO_PASSWORD"])
    except BaseException:
        print("Deployment failed. No database downgrade.", file=sys.stderr, flush=True)
        services("stop")
        if previous:
            switch(previous)
            services("start")
            smoke((previous / "web/revision.txt").read_text(), env["APP_DEMO_PASSWORD"])
            print("Previous application restored and verified.", flush=True)
        else:
            (BASE / "current").unlink(missing_ok=True)
        raise


def deploy(stream, command):
    import fcntl
    sha, digest, run = parse(command)
    os.umask(0o022)
    with (BASE / "deploy.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        current = BASE / "current"
        previous = current.resolve(strict=True) if current.is_symlink() else None
        if previous:
            require(previous.parent == BASE / "releases", "Unexpected current target")
            prior = json.loads((previous / "release.json").read_text())
            require(run >= prior["run"], "Outdated run")
            require(run != prior["run"] or sha == prior["sha"], "Run id reused for different SHA")
        require(shutil.disk_usage(BASE).free > 1024 ** 3, "Less than 1 GiB free")
        cfg = envfile(CONF / "deploy.env")
        env = {"PATH": "/usr/bin:/bin", "LANG": "C.UTF-8", "PGHOST": "127.0.0.1",
               "PGUSER": "campus_migrator", "PGPASSWORD": cfg["DB_MIGRATION_PASSWORD"],
               "DB_PASSWORD": cfg["DB_MIGRATION_PASSWORD"], "DB_USER": "campus_migrator", **cfg}
        with tempfile.TemporaryDirectory(dir=BASE) as temp:
            file = Path(temp) / "package.zip"
            receive(stream, file, digest)
            if previous and run == prior["run"]:
                require(digest == prior["sha256"], "Different package for an existing run. Start a new workflow.")
                smoke(sha, cfg["APP_DEMO_PASSWORD"])
                print("Already deployed and healthy", sha)
                return
            candidate = Path(temp) / "bundle"
            extract(file, candidate, sha)
            dest = BASE / "releases" / f"{run}-{sha[:12]}-{time.time_ns()}"
            (candidate / "release.json").write_text(json.dumps({"run": run, "sha": sha, "sha256": digest}))
            (candidate / "revision.env").write_text("APP_REVISION=" + sha + "\n")
            candidate.rename(dest)
        activate(dest, previous, sha, env, run)
        print("DEPLOYED", sha, "run", run, flush=True)
        # Retain the current and previous successful applications, plus five verified backups.
        for old in (BASE / "releases").iterdir():
            if old not in (dest, previous) and re.fullmatch(r"\d+-[a-f0-9]{12}-\d+", old.name):
                shutil.rmtree(old)
        for old in sorted((BASE / "backups").glob("*.dump"), key=lambda p: p.stat().st_mtime)[:-5]:
            old.unlink()


if __name__ == "__main__":
    deploy(sys.stdin.buffer, os.environ.get("SSH_ORIGINAL_COMMAND", ""))
