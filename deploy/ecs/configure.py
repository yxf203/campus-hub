"""Once on a dedicated Ubuntu server. Secrets stay on the host."""
import os
import secrets
import subprocess
from pathlib import Path

CONFIG = Path("/etc/campus")
DB = "jdbc:postgresql://127.0.0.1:5432/campus"
M1 = "http://127.0.0.1:8081"
M2 = "http://127.0.0.1:8080"
M3 = "http://127.0.0.1:8083"
ORIGIN = "http://localhost:9000"
FAULTS = M3 + "/api/v1/m3/internal/fault-report-events"


def files():
    def secret():
        return secrets.token_hex(32)
    risk, occupancy, maintenance, bell1, bell3, fault1, fault2 = [secret() for _ in range(7)]
    return {
        "deploy": dict(DB_URL=DB, DB_MIGRATION_PASSWORD=secret(), APP_DEMO_PASSWORD=secret()),
        "m2": dict(DB_URL=DB, DB_USER="campus_identity", DB_PASSWORD=secret(),
                   M2_OCCUPANCY_MODE="SUBMISSION_SNAPSHOT",
                   M2_OCCUPANCY_URL=M1 + "/api/v1/m1/internal/occupancy-blocks/M2/{applicationId}",
                   M1_M2_TOKEN=occupancy, M2_M1_RISK_TOKEN=risk, M2_M3_FAULT_EVENTS_URL=FAULTS,
                   M3_NOTIFY_M2_TOKEN=fault2, D_NOTIFICATION_M1_TOKEN=bell1, D_NOTIFICATION_M3_TOKEN=bell3),
        "m1": dict(M1_DB_URL=DB, M1_DB_USER="campus_m1", M1_DB_PASSWORD=secret(),
                   M1_PUBLIC_ORIGIN=ORIGIN, M1_CSRF_SECRET=secret(), M1_CHECKIN_HMAC_SECRET=secret(),
                   IDENTITY_API_URL=M2, M1_M2_TOKEN=occupancy, M1_M3_TOKEN=maintenance,
                   M1_M2_RISK_URL=M2 + "/api/v1/internal/m2/booking-risks", M1_M2_RISK_TOKEN=risk,
                   M1_D_NOTIFICATION_URL=M2 + "/api/v1/internal/notifications/M1",
                   D_NOTIFICATION_M1_TOKEN=bell1, M1_M3_FAULT_EVENTS_URL=FAULTS, M3_NOTIFY_M1_TOKEN=fault1),
        "m3": dict(M3_DB_URL=DB, M3_DB_USER="campus_m3", M3_DB_PASSWORD=secret(),
                   M3_CSRF_SECRET=secret(), M3_PUBLIC_ORIGIN=ORIGIN, IDENTITY_API_URL=M2,
                   M3_M1_URL=M1, M1_M3_TOKEN=maintenance, M3_NOTIFY_M1_TOKEN=fault1,
                   M3_NOTIFY_M2_TOKEN=fault2, M3_D_URL=M2, M3_D_NOTIFICATION_TOKEN=bell3)
    }


def bootstrap():
    os.umask(0o077)
    CONFIG.mkdir(exist_ok=True, mode=0o755)
    config = files()
    paths = {key: CONFIG / (key + ".env") for key in config}
    if any(p.exists() for p in paths.values()):
        if not all(p.is_file() for p in paths.values()):
            raise RuntimeError("Partial configuration, inspect /etc/campus before continuing")
        config = {k: dict(line.split("=", 1) for line in p.read_text().splitlines()) for k, p in paths.items()}
    else:
        for key, path in paths.items():
            with path.open("x") as out:
                out.writelines(f"{k}={v}\n" for k, v in config[key].items())
    # systemd reads the root-only service environments before dropping privileges.
    import grp
    os.chown(paths["deploy"], 0, grp.getgrnam("campus-deploy").gr_gid)
    paths["deploy"].chmod(0o640)
    secrets_by_role = {"campus_migrator": config["deploy"]["DB_MIGRATION_PASSWORD"],
                       "campus_identity": config["m2"]["DB_PASSWORD"],
                       "campus_m1": config["m1"]["M1_DB_PASSWORD"],
                       "campus_m3": config["m3"]["M3_DB_PASSWORD"]}
    cmd = ["runuser", "-u", "postgres", "--", "/usr/lib/postgresql/18/bin/psql",
           "-X", "-qAt", "-v", "ON_ERROR_STOP=1", "-d", "postgres"]
    # Existing roles and passwords are never reset.
    for role, password in secrets_by_role.items():
        subprocess.run(cmd, input=(
            "\\getenv pw CAMPUS_ROLE_PASSWORD\n"
            f"SELECT format('CREATE ROLE %I LOGIN PASSWORD %L','{role}', :'pw') "
            f"WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='{role}') \\gexec\n"),
            text=True, check=True, env={**os.environ, "CAMPUS_ROLE_PASSWORD": password})
    subprocess.run(cmd, input=r"""
SELECT 'CREATE DATABASE campus OWNER campus_migrator'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='campus') \gexec
REVOKE ALL ON DATABASE campus FROM PUBLIC;
GRANT CONNECT ON DATABASE campus TO campus_identity,campus_m1,campus_m3;
""", text=True, check=True)
    for role, password in secrets_by_role.items():
        subprocess.run(["/usr/lib/postgresql/18/bin/psql", "-X", "-qAt", "-U", role, "-h", "127.0.0.1",
                        "-d", "campus", "-c", "SELECT 1"], env={**os.environ, "PGPASSWORD": password},
                       stdout=subprocess.DEVNULL, check=True)


if __name__ == "__main__":
    bootstrap()
