"""Essai de bout en bout sur une pile de développement démarrée, sans dépendance :

    python application/tests/e2e.py

Se connecte comme le téléphone (code d'autorisation et PKCE), avec deux comptes créés puis supprimés.
"""

import base64
import contextlib
import gzip
import hashlib
import html
import json
import re
import secrets
import socket
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import UTC, datetime
from http.cookiejar import CookieJar, DefaultCookiePolicy
from pathlib import Path

ENV = dict(
    line.split("=", 1)
    for line in (Path(__file__).parents[2] / "deploy/.env").read_text(encoding="utf-8").splitlines()
    if "=" in line and not line.startswith("#")
)
PUBLIC, REALM = ENV["PUBLIC_URL"], "listecourses"
if "localhost" not in PUBLIC:
    raise SystemExit("Seulement sur une pile de développement.")
ADMIN = f"http://127.0.0.1:{ENV['KEYCLOAK_ADMIN_PORT']}/auth"
RETURN = "fr.josetorres.listecourses:/oauth2redirect"

# Docker n'écoute pas en IPv6 : sous Windows, chaque connexion à « localhost » y perdrait plusieurs secondes
_connect = socket.create_connection
socket.create_connection = lambda address, *more, **options: _connect(
    ("127.0.0.1" if address[0] == "localhost" else address[0], address[1]), *more, **options
)


class LocalCookies(DefaultCookiePolicy):
    def return_ok_secure(self, cookie, request):  # comme un navigateur sur localhost
        return True


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None


def call(method, url, body=None, token=None, form=None, opener=None, origin=None):
    """Renvoie le code, le contenu et les en-têtes, erreurs comprises."""
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    if origin:
        headers["Origin"] = origin
    data = None
    if form is not None:
        data = urllib.parse.urlencode(form).encode()
    elif body is not None:
        data, headers["Content-Type"] = json.dumps(body).encode(), "application/json"
    request = urllib.request.Request(url, data, headers, method=method)
    try:
        r = (opener or urllib.request.build_opener(NoRedirect)).open(request, timeout=30)
    except urllib.error.HTTPError as e:
        r = e
    raw = r.read()
    text = (gzip.decompress(raw) if r.headers.get("Content-Encoding") == "gzip" else raw).decode()
    is_json = "json" in (r.headers.get("Content-Type") or "")
    return r.status, json.loads(text) if is_json and text else text, r.headers


def sign_in(username, password, new=None):
    """Avec `new`, remplace le mot de passe temporaire comme à la première connexion (CPT-2)."""
    opener = urllib.request.build_opener(NoRedirect, urllib.request.HTTPCookieProcessor(CookieJar(LocalCookies())))
    issuer = call("GET", f"{PUBLIC}/api/v1/server")[1]["issuer"]
    verifier = secrets.token_urlsafe(48)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    query = {
        "client_id": "listecourses-android",
        "response_type": "code",
        "redirect_uri": RETURN,
        "scope": "openid offline_access",
        "code_challenge": challenge,
        "code_challenge_method": "S256",
    }
    page = call("GET", f"{issuer}/protocol/openid-connect/auth?{urllib.parse.urlencode(query)}", opener=opener)
    assert page[0] == 200, page
    action = html.unescape(re.search(r'<form[^>]*action="([^"]+)"', page[1])[1])
    status, _, headers = call("POST", action, form={"username": username, "password": password}, opener=opener)
    if status != 302:
        return None
    if new:
        page = call("GET", headers["Location"], opener=opener)[1]
        action = html.unescape(re.search(r'<form[^>]*action="([^"]+)"', page)[1])
        form = {"password-new": new, "password-confirm": new}
        status, page, headers = call("POST", action, form=form, opener=opener)
        assert status == 302, "mot de passe refusé"
    code = urllib.parse.parse_qs(urllib.parse.urlsplit(headers["Location"]).query)["code"][0]
    form = {
        "grant_type": "authorization_code",
        "client_id": "listecourses-android",
        "redirect_uri": RETURN,
        "code": code,
        "code_verifier": verifier,
    }
    status, tokens, _ = call("POST", f"{issuer}/protocol/openid-connect/token", form=form)
    assert status == 200 and tokens["refresh_token"], tokens
    return tokens["access_token"]


def website(username, password):
    """Le site : ses listes passent par le cookie, et l'application ne se télécharge qu'avec un compte."""
    cookies = CookieJar(LocalCookies())
    opener = urllib.request.build_opener(NoRedirect, urllib.request.HTTPCookieProcessor(cookies))

    def follow(url):
        for _ in range(6):
            status, page, headers = call("GET", urllib.parse.urljoin(PUBLIC, url), opener=opener)
            if status != 302:
                return status, page
            url = headers["Location"]
        raise AssertionError("trop de redirections")

    apk = f"{PUBLIC}/application/ma-liste-de-courses.apk"
    for closed in (apk, f"{PUBLIC}/application/", f"{PUBLIC}/application/index.html"):
        status, _, headers = call("GET", closed)
        assert status == 302 and headers["Location"] == "/oauth2/start?rd=/application/", closed
    page = follow("/application/")[1]
    form = html.unescape(re.search(r'<form[^>]*action="([^"]+)"', page)[1])
    status, _, headers = call("POST", form, form={"username": username, "password": password}, opener=opener)
    assert status == 302
    status, page = follow(headers["Location"])
    assert status == 200 and "Télécharger l’application" in page and "Download the application" in page, page
    assert call("GET", f"{PUBLIC}/application/language.js", opener=opener)[0] == 200
    # 404 tant qu'aucune application n'est déposée dans APK_DIR
    with contextlib.suppress(urllib.error.HTTPError), opener.open(apk, timeout=30) as r:
        assert r.headers["Content-Type"] == "application/vnd.android.package-archive"
        assert r.read(2) == b"PK"
    api = f"{PUBLIC}/webapi/v1"
    status, me, headers = call("GET", f"{api}/me", opener=opener)
    assert status == 200 and me["notifications"]["lists"], me
    assert "Content-Security-Policy" in headers
    choice = {"lists": True}
    for origin in (None, "https://example.org", f"{PUBLIC}.example.org"):
        status = call("PATCH", f"{api}/me/notifications", choice, opener=opener, origin=origin)[0]
        assert status == 403, f"une page étrangère écrit avec le cookie ({origin})"
    assert call("PATCH", f"{api}/me/notifications", choice, opener=opener, origin=PUBLIC)[0] == 200
    status, me, _ = call("PATCH", f"{api}/me", {"language": "en"}, opener=opener, origin=PUBLIC)
    assert status == 200 and me["language"] == "en", me
    assert call("GET", f"{api}/me", token="faux")[0] == 401
    follow("/oauth2/sign_out?rd=/")
    assert call("GET", f"{api}/me", opener=opener)[0] == 401
    assert "<form" in follow("/application/")[1], "la déconnexion ferme aussi la session de Keycloak"


def admin(method, path, body=None):
    form = {
        "grant_type": "password",
        "client_id": "admin-cli",
        "username": ENV["KEYCLOAK_ADMIN"],
        "password": ENV["KEYCLOAK_ADMIN_PASSWORD"],
    }
    token = call("POST", f"{ADMIN}/realms/master/protocol/openid-connect/token", form=form)[1]["access_token"]
    return call(method, f"{ADMIN}/admin/realms/{REALM}{path}", body, token)


def lists(marie, paul, live):
    """Paul écoute ; Marie crée une liste ; tous deux achètent le même article (CNF-1)."""

    def act(who, kind, target, **more):
        now = datetime.now(UTC).isoformat()
        operation = {"id": str(uuid.uuid4()), "kind": kind, "target": target, "at": now} | more
        status, answer = who("POST", "/operations", {"operations": [operation]})
        assert status == 200, answer
        return answer["results"][0]["code"]

    shop, milk = str(uuid.uuid4()), str(uuid.uuid4())
    with live() as stream:
        assert stream.readline() == b"data: changed\n"  # la première annonce, à l'arrivée
        stream.readline()
        start = time.monotonic()
        assert act(marie, "list.create", shop, name="Marché") is None
        assert stream.readline() == b"data: changed\n"
        assert time.monotonic() - start < 3, "GEN-1"
    assert act(marie, "item.add", milk, list_id=shop, name="Lait") is None
    assert act(marie, "item.buy", milk) is None
    purchase = marie("GET", "/changes")[1]["items"][0]["purchase_id"]
    lidl = {"id": "w1", "brand": "Q151954", "name": "Lidl", "commune": "Livry-Gargan"}
    assert act(marie, "item.store", milk, purchase=purchase, store=lidl, manual=False) is None
    assert act(paul, "item.buy", milk) == "ALREADY_BOUGHT"
    changes = paul("GET", "/changes")[1]
    assert changes["lists"][0]["name"] == "Marché" and changes["items"][0]["buyer_name"] == "Marie", changes
    assert changes["items"][0]["store"] == lidl | {"address": None}, changes
    assert changes["lists"][0]["archived_auto"], "tout est acheté : la liste est classée (LIS-4)"
    assert act(paul, "item.add", str(uuid.uuid4()), list_id=shop, name="Pain") is None
    assert marie("GET", "/changes")[1]["lists"][0]["archived_at"] is None, "LIS-8"
    # 404 tant que le worker n'a pas fini son premier import
    status, answer = paul("GET", "/stores/directory")
    assert status in (200, 404), answer


def person(name):
    """Un compte créé comme dans la console : identifiant, prénom et mot de passe temporaire, sans e-mail."""
    username, temporary, password = (secrets.token_hex(8) for _ in range(3))
    credentials = [{"type": "password", "value": temporary, "temporary": True}]
    account = {"username": username, "firstName": name, "enabled": True, "credentials": credentials}
    status, answer, _ = admin("POST", "/users", account)
    assert status == 201, answer
    assert sign_in(username, "mauvais mot de passe") is None
    sign_in(username, temporary, new=password)
    token = sign_in(username, password)

    def live():
        headers = {"Authorization": f"Bearer {token}"}
        return urllib.request.urlopen(urllib.request.Request(f"{PUBLIC}/api/v1/events", headers=headers), timeout=30)

    website(username, password)
    return username, lambda method, path, body=None: call(method, f"{PUBLIC}/api/v1{path}", body, token)[:2], live


def main():
    for page in ("", "/liste/x", "/sw.js", "/manifest.webmanifest"):
        status, _, headers = call("GET", PUBLIC + page)
        assert status == 200 and headers["Cache-Control"] == "no-cache", page
    assert call("GET", f"{PUBLIC}/assets/absent.js")[0] == 404
    assert call("GET", f"{PUBLIC}/webapi/v1/me")[0] == 401
    assert call("GET", f"{PUBLIC}/api/v1/me")[0] == 401
    for closed in ("/auth/admin/", "/auth/realms/master/", "/auth/metrics"):
        assert call("GET", PUBLIC + closed)[0] == 404, closed
    signup = f"{PUBLIC}/auth/realms/{REALM}/protocol/openid-connect/registrations?client_id=listecourses-android"
    assert call("GET", f"{signup}&response_type=code&redirect_uri={RETURN}")[0] == 400, "inscription ouverte"
    page = f"{PUBLIC}/auth/realms/{REALM}/protocol/openid-connect/auth?client_id=listecourses-android"
    page += f"&response_type=code&redirect_uri={RETURN}&scope=openid&code_challenge={'a' * 43}&code_challenge_method=S256"
    for language, words in (("fr", "Mot de passe"), ("en", "My shopping list")):
        assert words in call("GET", f"{page}&ui_locales={language}")[1], f"page de connexion : {language}"
    print("  façade, API fermée sans jeton, console invisible : ok")

    accounts = []
    try:
        for name in ("Marie", "Paul"):
            accounts.append(person(name))
        (_, marie, _), (_, paul, live) = accounts
        assert marie("GET", "/me")[1]["first_name"] == "Marie"
        assert marie("POST", "/household", {"name": "Maison"})[0] == 201
        code = marie("POST", "/household/invitations")[1]["code"]
        status, household = paul("POST", "/household/join", {"code": code})
        assert status == 200 and [m["first_name"] for m in household["members"]] == ["Marie", "Paul"], household
        print("  connexion PKCE, site et téléchargement réservés aux comptes, foyer et invitation : ok")
        lists(marie, paul, live)
        print("  liste partagée, flux en direct à travers nginx, un seul achat retenu, avec son magasin, liste classée : ok")
        assert paul("DELETE", "/me")[0] == 204
        assert marie("DELETE", "/me")[0] == 204
        for username, *_ in accounts:
            assert admin("GET", f"/users?username={username}&exact=true")[1] == []
        accounts.clear()
        print("  suppression des comptes, Keycloak compris : ok")
    finally:
        for username, *_ in accounts:
            for user in admin("GET", f"/users?username={username}&exact=true")[1]:
                admin("DELETE", f"/users/{user['id']}")
    print("OK")


if __name__ == "__main__":
    main()
