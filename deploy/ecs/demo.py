"""Optional, explicit bootstrap of a classroom demo. Never invoked by CD."""
import argparse
import datetime
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
from zoneinfo import ZoneInfo

from smoke import require

ORIGIN = "http://localhost:9000"
CREDENTIALS = Path("/root/campus-install/demo-accounts.json")
ACCOUNTS = {"student": "学生", "m1admin": "教室管理员", "roomadmin": "房间维护员", "reviewer1": "初审人",
            "reviewer2": "终审人", "dispatcher": "派单人", "technician": "维修员", "manager": "物业负责人"}
ROOMS = [building + number for building in ("JA", "JB") for number in ("101", "201", "203")]
PERMISSIONS = ["m1:availability:read", "m1:booking:create", "m1:booking:self:read",
               "m1:booking:self:cancel", "m1:booking:self:check-in"]
ROOM_PERMISSIONS = ["m1:rooms:manage", "m1:seats:manage", "m1:statistics:read"]
STAFF = ("dispatcher", "technician", "manager")


def sql(statement, **variables):
    config = dict(line.split("=", 1) for line in Path("/etc/campus/deploy.env").read_text().splitlines())
    result = subprocess.run(["/usr/lib/postgresql/18/bin/psql", "-XqAt", "-1", "-f", "-",
                             "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1", "-U", "campus_migrator", "-d", "campus"],
                            input=statement, text=True, stdout=subprocess.PIPE, check=True,
                            env={"PGPASSWORD": config["DB_MIGRATION_PASSWORD"], "LANG": "C.UTF-8", **variables})
    return result.stdout.strip()


def accounts(init):
    import bcrypt
    if init:
        CREDENTIALS.parent.mkdir(mode=0o700, exist_ok=True)
    if not CREDENTIALS.exists() and init:
        require(sql("SELECT count(*) FROM iam_user WHERE username NOT IN ('member','disabled');") == "0",
                "Only for a new dedicated demo database")
        with CREDENTIALS.open("x") as file:
            json.dump({name: secrets.token_urlsafe(18) for name in ACCOUNTS}, file, indent=2)
    require(CREDENTIALS.stat().st_uid == 0 and not CREDENTIALS.stat().st_mode & 0o077,
            "Credential file must be private")
    passwords = json.loads(CREDENTIALS.read_text())
    require(passwords.keys() == ACCOUNTS.keys() and len(set(passwords.values())) == len(ACCOUNTS), "Check demo file")
    if init:
        existing = dict(row.split("|", 1) for row in sql(
            "SELECT username,password_hash FROM iam_user WHERE username NOT IN ('member','disabled');"
        ).splitlines())
        require(all(u in passwords and bcrypt.checkpw(passwords[u].encode(), h.encode())
                    for u, h in existing.items()), "Existing unrelated users, stopping")
        if not existing:
            statements = []
            hashes = {}
            for name, label in ACCOUNTS.items():
                hashes[name] = bcrypt.hashpw(passwords[name].encode(), bcrypt.gensalt(12)).decode()
                statements.append(f"\\getenv hash {name}\n"
                                  "INSERT INTO iam_user(username,password_hash,display_name,department_code) "
                                  f"VALUES ('{name}',:'hash','{label}','DEMO');")
            sql("\n".join(statements) + """
INSERT INTO iam_user_role(user_id,role_code)
SELECT id,CASE WHEN username IN ('reviewer1','reviewer2') THEN 'M2_APPROVER'
               WHEN username='roomadmin' THEN 'ROOM_OPERATOR' ELSE 'MEMBER' END
FROM iam_user WHERE username IN ('student','m1admin','roomadmin','reviewer1','reviewer2','dispatcher','technician','manager');
INSERT INTO m2_user_permission(user_id,permission_code,assigned_by)
SELECT id,p.code,'ecs-demo' FROM iam_user CROSS JOIN
(VALUES ('m2:classroom:read'),('m2:application:create'),('m2:application:self:read')) p(code)
WHERE username='student';
""", **hashes)
        else:
            require(existing.keys() == ACCOUNTS.keys(), "Partial seed, inspect manually")
        config = Path("/etc/campus/m1.env")
        setting = "M1_BOOTSTRAP_ADMIN_USERNAME=m1admin"
        if setting not in config.read_text().splitlines():
            require("M1_BOOTSTRAP_ADMIN_USERNAME=" not in config.read_text(), "Existing M1 bootstrap")
            with config.open("a") as file:
                file.write(setting + "\n")
            subprocess.run(["systemctl", "restart", "campus@m1.service"], check=True)
            for _ in range(60):
                try:
                    urllib.request.urlopen(ORIGIN + "/api/v1/m1/me", timeout=3).close()
                except urllib.error.HTTPError as e:
                    if e.code == 401:
                        break
                time.sleep(1)
            else:
                raise RuntimeError("M1 startup timed out")
    return passwords


class Client:
    def __init__(self, name, password):
        self.client = urllib.request.build_opener(urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.call("auth/login", {"username": name, "password": password}, "POST")

    def call(self, path, body=None, method="GET"):
        headers = {"Origin": ORIGIN}
        data = None
        if method != "GET":
            auth = path.startswith("auth/")
            token = self.call("auth/csrf" if auth else "m1/csrf")
            headers[token["headerName"]] = token["token"]
            headers["Content-Type"] = "application/x-www-form-urlencoded" if auth else "application/json"
            data = (urllib.parse.urlencode(body) if auth else json.dumps(body)).encode()
        url = ORIGIN + "/api/v1/" + path
        req = urllib.request.Request(url, data, headers, method=method)
        try:
            with self.client.open(req, timeout=10) as response:
                require(response.url == url, "Unexpected redirect")
                return json.loads(response.read() or "null")
        except urllib.error.HTTPError as error:
            raise RuntimeError(f"{method} {path} failed with {error.code}") from None


def rooms(call):
    base = "m1/admin/"
    roles = {r["code"]: r["permissions"] for r in call(base + "roles")["roles"]}
    if "STUDENT" not in roles:
        call(base + "roles", dict(code="STUDENT", name="学生", permissions=PERMISSIONS), "POST")
    else:
        require(set(roles["STUDENT"]) == set(PERMISSIONS), "Inspect existing student permissions")
    assigned = {r["username"] for r in call(base + "role-assignments")}
    if "student" not in assigned:
        call(base + "role-assignments", dict(username="student", roleCodes=["STUDENT"], roomScopes=[]), "PUT")
    existing = {room["roomCode"] for room in call(base + "rooms")}
    for code in ROOMS:
        if code not in existing:
            call(base + "rooms", dict(buildingCode=code[:2], roomCode=code, name=code, active=True, seatCount=24,
                openingWindows=[dict(dayOfWeek=i, opensAt="07:00", closesAt="22:00") for i in range(1, 8)]), "POST")
    check_seats(call)
    assign_room_operator(call)
    codes = ",".join("'" + code + "'" for code in ROOMS)
    sql(f"""
INSERT INTO m2_room_policy(room_code,enabled,max_attendees,verification_source,verified_by,verified_at)
SELECT room_code,true,24,'ecs-demo','ecs-demo',now() FROM v_m1_m2_room
WHERE room_code IN ({codes}) ON CONFLICT DO NOTHING;
INSERT INTO m2_approval_policy(room_code,initial_approver_id,final_approver_id,enabled)
SELECT room_code,b.id,c.id,true FROM m2_room_policy,iam_user b,iam_user c
WHERE b.username='reviewer1' AND c.username='reviewer2' AND room_code IN ({codes}) ON CONFLICT DO NOTHING;
INSERT INTO m3_staff_scope(username,role,room_code)
SELECT u,r,room_code FROM (VALUES ('dispatcher','DISPATCHER'),('technician','TECHNICIAN'),('manager','MANAGER'))
actors(u,r) CROSS JOIN m2_room_policy WHERE room_code IN ({codes}) ON CONFLICT DO NOTHING;
""")


def assign_room_operator(call):
    base = "m1/admin/"
    code = "ROOM_OPERATOR"
    roles = {r["code"]: r["permissions"] for r in call(base + "roles")["roles"]}
    assignments = {a["username"]: a for a in call(base + "role-assignments")}
    if "roomadmin" in assignments:
        assignment = assignments["roomadmin"]
        require(assignment["roleCodes"] == [code] and set(assignment["roomScopes"]) == set(ROOMS),
                "Inspect existing roomadmin assignment")
    if code not in roles:
        call(base + "roles", dict(code=code, name="房间维护与预约统计", permissions=ROOM_PERMISSIONS), "POST")
    else:
        require(set(roles[code]) == set(ROOM_PERMISSIONS), "Inspect existing operator role")
    if "roomadmin" not in assignments:
        call(base + "role-assignments", dict(username="roomadmin", roleCodes=[code], roomScopes=ROOMS), "PUT")


def check_seats(call):
    for room in ROOMS:
        seats = call("m1/admin/seats?roomCode=" + room)
        require(len(seats) == 24 and all(s["active"] for s in seats), "Check capacity for " + room)


def verify(user, call, init):
    require(call("auth/me")["username"] == user, "Identity mismatch")
    call("notifications/summary")
    if user == "m1admin":
        require("M1_ADMIN" in call("m1/me")["roles"], "Missing admin")
        if init:
            rooms(call)
        else:
            check_seats(call)
        require(set(ROOMS) <= {r["roomCode"] for r in call("m1/admin/rooms") if r["active"]}, "Room list")
    elif user == "roomadmin":
        require(set(call("auth/me")["permissions"]) == {"workspace:read"}, "Workspace permission")
        access = call("m1/me")
        require(set(access["permissions"]) == set(ROOM_PERMISSIONS) and
                set(access["roomScopes"]) == set(ROOMS), "Operator scope")
        require(set(ROOMS) == {r["roomCode"] for r in call("m1/admin/rooms")}, "Operator rooms")
        check_seats(call)
        today = datetime.datetime.now(ZoneInfo("Asia/Shanghai")).date()
        call("m1/admin/statistics/rooms")
        call(f"m1/admin/statistics?from={today}&to={today}")
        require(not call("m2/access")["permissions"], "Unexpected M2 access")
        for path in ("m1/admin/roles", "m1/bookings/mine", "m2/approval/tasks", "m3/me", "m3/work-orders"):
            try:
                call(path)
            except RuntimeError as e:
                if str(e).endswith("failed with 403"):
                    continue
                raise
            raise RuntimeError("Unexpected access to " + path)
    elif user == "student":
        require(set(PERMISSIONS) <= set(call("m1/me")["permissions"]), "Student access")
        tomorrow = datetime.datetime.now(ZoneInfo("Asia/Shanghai")).date() + datetime.timedelta(days=1)
        for building in ("JA", "JB"):
            query = f"?buildingCode={building}&date={tomorrow}"
            expected = {r for r in ROOMS if r.startswith(building)}
            require(expected <= {r["roomCode"] for r in call("m1/availability/hourly" + query)["rooms"]}, "M1")
            require(expected <= {r["roomCode"] for r in call("m2/classrooms/hourly" + query)["items"]
                                 if r["maxAttendees"] == 24 and r["active"]}, "M2")
        call("m2/approval/applications?page=1&pageSize=20")
        require(call("m3/me")["canReport"], "Student reporting")
    elif user in STAFF:
        access = call("m3/me")
        require(not access["canReport"] and set(ROOMS) <= {s["roomCode"] for s in access["scopes"]
                                                          if s["role"] == user.upper()}, "M3 access")
        call("m3/work-orders?limit=50&offset=0&awaitingMyAcceptance=false")
    else:
        require("pendingCount" in call("m2/approval/tasks?page=1&pageSize=20&status=PENDING"), "Task list")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["init", "check"])
    init = parser.parse_args().action == "init"
    os.umask(0o077)
    passwords = accounts(init)
    for name in ("m1admin", "roomadmin", "student", "reviewer1", "reviewer2", *STAFF):
        call = Client(name, passwords[name]).call
        try:
            verify(name, call, init)
        finally:
            call("auth/logout", {}, "POST")
        print("PASS", name, flush=True)
    require(sql("""SELECT count(*) FROM m2_approval_policy p JOIN iam_user i ON p.initial_approver_id=i.id
                  JOIN iam_user f ON p.final_approver_id=f.id WHERE i.username='reviewer1' AND f.username='reviewer2'
                  AND p.enabled;""") == "6", "Missing review routes")
    print("PASS 6 review routes")
