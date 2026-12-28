"""Un vrai PostgreSQL, et un Keycloak simulé."""

import os
import time

import httpx
import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa

ISSUER = "http://localhost/auth/realms/listecourses"
os.environ.setdefault("OIDC_ISSUER", ISSUER)
os.environ.setdefault("OIDC_JWKS_URL", "http://127.0.0.1:9/unused")
os.environ.setdefault("KEYCLOAK_URL", "http://keycloak/auth")
os.environ.setdefault("ACCOUNT_CLIENT_SECRET", "client-secret")

from alembic import command  # noqa: E402
from alembic.config import Config  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from listecourses import auth  # noqa: E402
from listecourses.accounts import Accounts, get_accounts  # noqa: E402
from listecourses.db import Household, User, session_factory  # noqa: E402
from listecourses.main import create_app  # noqa: E402
from listecourses.settings import get_settings  # noqa: E402

KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
OTHER_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)


def token(key=KEY, without=(), **changes) -> str:
    now = int(time.time())
    claims = {
        "iss": ISSUER,
        "aud": "listecourses-api",
        "sub": "marie",
        "iat": now,
        "exp": now + 300,
    } | changes
    return jwt.encode({k: v for k, v in claims.items() if k not in without}, key, algorithm="RS256")


class FakeKeycloak:
    def __init__(self) -> None:
        self.down, self.deleted = False, []

    def __call__(self, request: httpx.Request) -> httpx.Response:
        if self.down:
            raise httpx.ConnectError("down")
        if request.url.path.endswith("/token"):
            return httpx.Response(200, json={"access_token": "admin"})
        assert request.method == "DELETE" and request.headers["Authorization"] == "Bearer admin"
        self.deleted.append(request.url.path.rsplit("/", 1)[1])
        return httpx.Response(204)


class Person:
    """Une personne connectée."""

    def __init__(self, client: TestClient, sub: str) -> None:
        self.client = client
        self.headers = {"Authorization": f"Bearer {token(sub=sub, given_name=sub.capitalize())}"}

    def __call__(self, method: str, path: str, status: int = 200, **body):
        r = self.client.request(method, f"/api/v1{path}", headers=self.headers, json=body or None)
        assert r.status_code == status, r.text
        return r.json() if r.content else None

    @property
    def id(self) -> str:
        return self("GET", "/me")["id"]


@pytest.fixture(scope="session", autouse=True)
def schema():
    command.upgrade(Config("alembic.ini"), "head")


@pytest.fixture
def keycloak():
    return FakeKeycloak()


@pytest.fixture
def client(monkeypatch, keycloak):
    with session_factory().begin() as db:
        db.query(Household).delete()
        db.query(User).delete()
    monkeypatch.setattr(auth, "signing_key", lambda token, settings: KEY.public_key())
    app = create_app()
    accounts = Accounts(get_settings(), httpx.MockTransport(keycloak))
    app.dependency_overrides[get_accounts] = lambda: accounts
    return TestClient(app)


@pytest.fixture
def people(client):
    return [Person(client, name) for name in ("marie", "paul", "zoe")]
