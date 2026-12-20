"""Package verified artifacts from this workflow run. No credentials or repository snapshot."""
import re
import sys
import zipfile
from pathlib import Path


def package(root, revision, output):
    if not re.fullmatch("[0-9a-f]{40}", revision):
        raise ValueError("Invalid revision")
    runtime = root / "deploy/ecs/target"
    web = root / "frontend/dist"
    sql = root / "database/migrations"
    if not (web / "index.html").is_file() or not list(sql.glob("V*.sql")):
        raise ValueError("Missing web or SQL")
    with zipfile.ZipFile(output, "x", zipfile.ZIP_DEFLATED, compresslevel=2) as out:
        for module in ("m1-reservation", "m2-approval", "m3-maintenance"):
            jar, = (root / "backend" / module / "target").glob(module + "-*.jar")
            out.write(jar, module[:2] + ".jar", compress_type=zipfile.ZIP_STORED)
        out.write(runtime / "Migrate.class", "Migrate.class")
        for lib in sorted((runtime / "lib").glob("*.jar")):
            out.write(lib, "lib/" + lib.name, compress_type=zipfile.ZIP_STORED)
        out.write(root / "scripts/m3/grant-application.sql", "grant.sql")
        for path in sorted(sql.glob("V*.sql")):
            out.write(path, "sql/" + path.name)
        for path in sorted(web.rglob("*")):
            rel = path.relative_to(web)
            if rel.parts[0] != "m3" and path.is_file() and not path.is_symlink():
                out.write(path, "web/" + rel.as_posix())
        out.writestr("web/revision.txt", revision)


if __name__ == "__main__":
    package(Path.cwd(), sys.argv[1], "campus.zip")
