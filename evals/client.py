"""A small client for the running service: tokens for machines, and a real browser-style login for people."""
import html
import os
import re
import time
from pathlib import Path

import httpx

BASE = os.environ.get("APP_BASE_URL", "http://localhost:8080")
ISSUER = os.environ.get("OIDC_ISSUER", "http://localhost:8180/realms/submissions")


def secret(name):
    if name in os.environ:
        return os.environ[name]
    env = Path(__file__).resolve().parent.parent / ".env"
    for line in env.read_text().splitlines() if env.exists() else []:
        if line.startswith(name + "="):
            return line.split("=", 1)[1]
    raise SystemExit(f"{name} is not set. Run scripts/init-secrets.sh first.")


def token(client_id, secret_name, scope=None):
    r = httpx.post(f"{ISSUER}/protocol/openid-connect/token", timeout=30, data={"grant_type": "client_credentials", "client_id": client_id,
                   "client_secret": secret(secret_name), **({"scope": scope} if scope else {})})
    r.raise_for_status()
    return r.json()["access_token"]


def gateway():
    return httpx.Client(base_url=BASE, timeout=60, headers={"Authorization": "Bearer " + token("mail-gateway", "GATEWAY_CLIENT_SECRET")})


def person(user):
    """Logs in through Keycloak's login page, as a browser does. There is no password grant in the realm."""
    c = httpx.Client(base_url=BASE, timeout=60, follow_redirects=True)

    def like_a_browser(_response):   # a browser sends Secure cookies to http://localhost; httpx does not
        for cookie in c.cookies.jar:
            cookie.secure = cookie.secure and "localhost" not in cookie.domain
    c.event_hooks = {"response": [like_a_browser]}
    page = c.get("/oauth2/authorization/keycloak")
    form = re.search(r'<form[^>]*action="([^"]+)"', page.text)
    if not form:
        raise RuntimeError("there is no login form")
    r = c.post(html.unescape(form.group(1)), data={"username": user, "password": secret(user.upper() + "_PASSWORD")})
    if c.get("/api/me").status_code != 200:
        raise RuntimeError(f"login failed for {user}: {r.status_code} {r.url.path}")
    c.headers["X-XSRF-TOKEN"] = c.cookies["XSRF-TOKEN"]
    return c


def submit(c, raw):
    r = c.post("/api/inbound", content=raw, headers={"content-type": "message/rfc822"})
    r.raise_for_status()
    return r.json()


def wait(c, ref, statuses, timeout=60):
    end = time.time() + timeout
    while time.time() < end:
        d = c.get(f"/api/submissions/{ref}")
        d.raise_for_status()
        d = d.json()
        if d["submission"]["status"] in statuses and (d["pending"] or not d["submission"]["status"].startswith("AWAITING")):
            return d
        time.sleep(0.2)
    raise TimeoutError(f"{ref} is {d['submission']['status']}, expected one of {statuses}")


def decide(c, d, action="APPROVE", reason=None):
    p = d["pending"]
    return c.post(f"/api/submissions/{d['submission']['reference']}/decision", json={"draftId": p["id"], "sha256": p["sha256"], "action": action, "reason": reason})
