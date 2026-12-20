"""Run through the same origin as the browser. Never log session data."""
import http.cookiejar
import json
import time
import urllib.error
import urllib.parse
import urllib.request


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def smoke(sha, password, seconds=140):
    origin = "http://localhost:9000"
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}),
        urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def call(path, form=None, headers=None, expected=200):
        req = urllib.request.Request(origin + path, form, {"Origin": origin, **(headers or {})})
        try:
            with client.open(req, timeout=6) as res:
                require(res.status == expected and res.url == origin + path, "Unexpected response " + path)
                return res.read()
        except urllib.error.HTTPError as exc:
            if exc.code != expected:
                raise

    def get(path):
        return json.loads(call("/api/v1/" + path))

    def post(path, body, code):
        token = get("auth/csrf")
        return call("/api/v1/auth/" + path, urllib.parse.urlencode(body).encode(),
                    {token["headerName"]: token["token"]}, code)

    deadline = time.monotonic() + seconds
    while True:
        try:
            require(call("/revision.txt").decode() == sha, "Wrong frontend revision")
            require(get("system/version")["revision"] == sha, "Wrong Identity/M2 revision")
            require(get("system/health")["status"] == get("m3/health")["status"] == "UP", "Not ready")
            call("/api/v1/m1/me", expected=401)
            break
        except (OSError, ValueError, RuntimeError):
            if time.monotonic() >= deadline:
                raise
            time.sleep(2)
    require(b'id="app"' in call("/app/m2/classrooms"), "Missing SPA fallback")
    for prefix in ("", "m1/", "m3/"):
        call("/api/v1/" + prefix + "internal/private", expected=404)
    post("login", {"username": "member", "password": password}, 200)
    try:
        require(get("auth/me")["username"] == get("m1/me")["username"] == "member", "M1 identity")
        require(isinstance(get("m2/access")["permissions"], list), "M2 permissions")
        require(get("m3/me")["identity"]["username"] == "member", "M3 identity")
        require(get("m3/version")["revision"] == sha, "M3 revision")
        get("notifications/summary")
    finally:
        post("logout", {}, 204)
    print("PASS web, version, real session, M1, M2, M3, notifications and logout", flush=True)
