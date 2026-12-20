"""Publish only a bounded, read-only summary. No HTTP listener or application credentials."""
import datetime as dt
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import urllib.error
import urllib.request

ROOT = Path("/srv/campus/current")
OUT = Path("/var/lib/campus-proof")
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def probe(path, expected=200):
    url = "http://localhost:9000" + path
    try:
        with HTTP.open(url, timeout=2) as response:
            if response.geturl() == url and response.status == expected:
                return json.loads(response.read(2048))
    except urllib.error.HTTPError as exc:
        if exc.code == expected and exc.geturl() == url:
            return {"status": "AUTH_REQUIRED"}
    except (OSError, ValueError):
        pass
    return {}


def migrations():
    query = """
    SELECT coalesce(json_agg(r),'[]') FROM (
        SELECT installed_rank AS rank, version, left(description, 120) AS description,
               to_char(installed_on, 'YYYY-MM-DD HH24:MI:SS') AS applied, success
        FROM public.flyway_schema_history
        ORDER BY installed_rank DESC LIMIT 200
    ) r;
    """
    result = subprocess.check_output(
        ["/usr/lib/postgresql/18/bin/psql", "-XAtq", "-w", "-v", "ON_ERROR_STOP=1", "-h",
         "/var/run/postgresql", "-d", "campus", "-c", query],
        timeout=4, text=True, env={"PGOPTIONS": "-c default_transaction_read_only=on -c statement_timeout=2500",
                          "LANG": "C.UTF-8"})
    return json.loads(result)


def snapshot():
    checks = {}
    for name, path in (("identity", "system/health"), ("m3", "m3/health")):
        checks[name] = probe("/api/v1/" + path).get("status") == "UP"
    checks["m1"] = probe("/api/v1/m1/me", 401).get("status") == "AUTH_REQUIRED"
    version = probe("/api/v1/system/version")
    release = {}
    try:
        folder = ROOT.resolve(strict=True)
        record = folder / "release.json"
        data = json.loads(record.read_text())
        rev = data["sha"]
        if (re.fullmatch("[0-9a-f]{40}", rev) and isinstance(data["run"], int)
                and re.fullmatch("[0-9a-f]{64}", data["sha256"])):
            release = {"id": data["run"], "build": rev, "digest": data["sha256"],
                       "time": dt.datetime.fromtimestamp(record.stat().st_mtime, dt.timezone.utc).isoformat()}
            checks["version"] = ((folder / "web/revision.txt").read_text().strip()
                                 == version.get("revision") == rev)
    except (OSError, ValueError, KeyError, TypeError):
        pass
    try:
        history = migrations()
    except (OSError, subprocess.SubprocessError, ValueError):
        history = None
    checks["database"] = bool(history) and all(item["success"] for item in history)
    semver = version.get("version", "")
    return {"generated": dt.datetime.now(dt.timezone.utc).isoformat(),
            "release": release, "checks": checks, "migrations": history,
            "version": semver if re.fullmatch(r"[0-9a-zA-Z._-]{1,48}", semver) else ""}


if __name__ == "__main__":
    data = snapshot()
    with tempfile.NamedTemporaryFile(mode="w", dir=OUT, delete=False) as tmp:
        json.dump(data, tmp, ensure_ascii=False)
    os.chmod(tmp.name, 0o644)
    os.replace(tmp.name, OUT / "status.json")
