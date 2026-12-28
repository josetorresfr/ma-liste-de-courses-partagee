from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta

import pytest
from alembic.autogenerate import compare_metadata
from alembic.migration import MigrationContext
from conftest import OTHER_KEY, token

from listecourses.db import Base, Invitation, session_factory
from listecourses.households import now
from listecourses.settings import get_settings


def home(marie, *others):
    marie("POST", "/household", 201, name="Maison")
    for person in others:
        person("POST", "/household/join", code=marie("POST", "/household/invitations", 201)["code"])


def test_migrations_match_the_models(client):
    with session_factory()() as db:
        assert compare_metadata(MigrationContext.configure(db.connection()), Base.metadata) == []


@pytest.mark.parametrize(
    "bad",
    [
        {"key": OTHER_KEY},
        {"aud": "autre"},
        {"iss": "http://ailleurs"},
        {"exp": 1},
        {"without": ("sub",)},
        {"without": ("aud",)},
    ],
)
def test_refused_tokens(client, bad):
    r = client.get("/api/v1/me", headers={"Authorization": f"Bearer {token(**bad)}"})
    assert (r.status_code, r.json()["code"]) == (401, "UNAUTHENTICATED")


def test_everything_but_the_server_page_needs_a_token(client):
    assert client.get("/api/v1/server").json()["android_client_id"] == "listecourses-android"
    for method, path in [
        ("GET", "/me"),
        ("DELETE", "/me"),
        ("POST", "/household"),
        ("PATCH", "/household"),
        ("POST", "/household/invitations"),
        ("POST", "/household/join"),
        ("PUT", "/household/administrator"),
    ]:
        assert client.request(method, f"/api/v1{path}").status_code == 401, path


def test_invited_person_joins(people):
    marie, paul, _ = people
    assert marie("GET", "/me")["household"] is None
    home(marie, paul)
    household = paul("GET", "/me")["household"]
    assert household["name"] == "Maison"
    assert [(m["first_name"], m["administrator"]) for m in household["members"]] == [
        ("Marie", True),
        ("Paul", False),
    ]


def test_code_works_once_and_forgives_its_typing(people):
    marie, paul, zoe = people
    home(marie)
    code = marie("POST", "/household/invitations", 201)["code"]
    paul("POST", "/household/join", code=f" {code[:5].lower()}-{code[5:]} ")
    assert zoe("POST", "/household/join", 404, code=code)["code"] == "INVITATION_INVALID"


def test_expired_code(people):
    marie, paul, _ = people
    home(marie)
    code = marie("POST", "/household/invitations", 201)["code"]
    with session_factory().begin() as db:
        db.query(Invitation).update({"expires_at": now() - timedelta(seconds=1)})
    paul("POST", "/household/join", 404, code=code)


def test_one_code_two_people_at_once(people):
    marie, paul, zoe = people
    home(marie)
    code = marie("POST", "/household/invitations", 201)["code"]

    def attempt(person):
        body = {"code": code}
        return person.client.post("/api/v1/household/join", headers=person.headers, json=body).status_code

    with ThreadPoolExecutor() as pool:
        assert sorted(pool.map(attempt, (paul, zoe))) == [200, 404]


def test_one_household_at_a_time(people):
    marie, paul, _ = people
    home(marie, paul)
    assert paul("POST", "/household", 409, name="Autre")["code"] == "ALREADY_IN_HOUSEHOLD"


def test_administrator_only(people):
    marie, paul, zoe = people
    home(marie, paul, zoe)
    paul("POST", "/household/invitations", 403)
    paul("PATCH", "/household", 403, name="Chez Paul")
    paul("DELETE", f"/household/members/{zoe.id}", 403)
    paul("PUT", "/household/administrator", 403, member_id=paul.id)
    assert marie("PATCH", "/household", name="Chez nous")["name"] == "Chez nous"


def test_leaving_and_removing(people):
    marie, paul, zoe = people
    home(marie, paul, zoe)
    marie("DELETE", f"/household/members/{paul.id}", 204)
    assert paul("GET", "/me")["household"] is None
    zoe("DELETE", f"/household/members/{zoe.id}", 204)
    assert marie("DELETE", f"/household/members/{marie.id}", 409)["code"] == "ADMINISTRATOR_MUST_STAY"


def test_administrator_leaves_after_appointing_someone(people):
    marie, paul, _ = people
    home(marie, paul)
    marie("PUT", "/household/administrator", member_id=paul.id)
    marie("DELETE", f"/household/members/{marie.id}", 204)
    assert [m["administrator"] for m in paul("GET", "/me")["household"]["members"]] == [True]


def test_another_household_is_out_of_reach(people):
    marie, paul, zoe = people
    home(marie, paul)
    zoe("POST", "/household", 201, name="Voisins")
    zoe("DELETE", f"/household/members/{paul.id}", 404)
    zoe("PUT", "/household/administrator", 404, member_id=paul.id)


def test_new_households_can_be_closed(people, monkeypatch):
    marie, paul, zoe = people
    home(marie)
    monkeypatch.setattr(get_settings(), "allow_new_households", False)
    assert zoe("POST", "/household", 403, name="Intrus")["code"] == "HOUSEHOLDS_CLOSED"
    paul("POST", "/household/join", code=marie("POST", "/household/invitations", 201)["code"])


def test_delete_account(people, keycloak):
    marie, paul, _ = people
    home(marie, paul)
    marie("DELETE", "/me", 409)
    assert keycloak.deleted == []
    paul("DELETE", "/me", 204)
    marie("DELETE", "/me", 204)
    assert keycloak.deleted == ["paul", "marie"]


def test_keycloak_down_keeps_everything(people, keycloak):
    marie, *_ = people
    home(marie)
    keycloak.down = True
    marie("DELETE", "/me", 503)
    assert marie("GET", "/me")["household"]["name"] == "Maison"
