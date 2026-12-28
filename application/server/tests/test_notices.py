import base64
import json
import uuid
from datetime import timedelta

import httpx
import jwt
import pytest
from conftest import KEY
from cryptography.hazmat.primitives import serialization
from test_lists import milk, phones  # noqa: F401

from listecourses import notices
from listecourses.db import Device, Notice, session_factory

PRIVATE = KEY.private_bytes(
    serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()
).decode()
ACCOUNT = {"client_email": "worker@example.org", "private_key": PRIVATE, "project_id": "courses"}


class Google:
    """Google simulé : garde les messages reçus, et refuse les jetons choisis."""

    def __init__(self) -> None:
        self.received, self.refused, self.down, self.logins = [], {}, False, 0
        key = base64.b64encode(json.dumps(ACCOUNT).encode()).decode()
        self.firebase = notices.Firebase(key, httpx.MockTransport(self))

    def __call__(self, request: httpx.Request) -> httpx.Response:
        if self.down:
            raise httpx.ConnectError("down")
        if str(request.url) == notices.GOOGLE:
            assertion = httpx.QueryParams(request.content.decode())["assertion"]
            claims = jwt.decode(assertion, KEY.public_key(), ["RS256"], audience=notices.GOOGLE)
            assert claims["iss"] == "worker@example.org" and claims["scope"] == notices.SCOPE
            self.logins += 1
            return httpx.Response(200, json={"access_token": "google"})
        assert str(request.url) == "https://fcm.googleapis.com/v1/projects/courses/messages:send"
        assert request.headers["Authorization"] == "Bearer google"
        message = json.loads(request.content)["message"]
        assert message["android"]["priority"] == "HIGH" and "notification" not in message
        if message["token"] in self.refused:
            status, code = self.refused[message["token"]]
            return httpx.Response(status, json={"error": {"details": [{"errorCode": code}]}})
        self.received.append((message["token"], message["data"]))
        return httpx.Response(200, json={"name": "x"})

    def texts(self) -> list[tuple[str, str]]:
        """Envoie ce qui attend ; renvoie le jeton et le texte de chaque message."""
        self.received.clear()
        assert notices.deliver(self.firebase)
        return sorted((token, data["text"]) for token, data in self.received)


@pytest.fixture
def google(phones):  # noqa: F811
    marie, paul, zoe = phones
    for name, phone in (("marie", marie), ("paul", paul), ("zoe", zoe)):
        phone.person("PUT", f"/devices/{uuid.uuid4()}", 204, token=name)
    return Google()


def later(**gap) -> None:
    """Vieillit les notifications."""
    with session_factory().begin() as db:
        for notice in db.query(Notice):
            notice.changed_at -= timedelta(**gap)


def add(phone, shop: str, name: str) -> str:
    id = str(uuid.uuid4())
    assert phone("item.add", id, list_id=shop, name=name) is None
    return id


def test_the_others_are_told_never_the_author_nor_the_neighbours(google, phones, milk):  # noqa: F811
    marie, paul, _ = phones
    shop, item = milk
    assert google.texts() == [
        ("paul", "Marie a ajouté Lait à « Supermarché »"),
        ("paul", "Marie a créé la liste « Supermarché »"),
    ]
    data = google.received[0][1]
    assert data["list"] == shop and data["user"] == paul.person.id
    assert google.texts() == [], "rien ne part deux fois"
    add(marie, shop, "Pain")
    google.texts()
    paul.buy(item)
    assert google.texts() == [("marie", "Paul a acheté Lait (« Supermarché », 1 sur 2)")]
    assert google.logins == 1


def test_close_actions_share_one_notification(google, phones, milk):  # noqa: F811
    marie, paul, _ = phones
    shop, first = milk
    others = [add(marie, shop, f"Article {n}") for n in range(5)]
    google.texts()
    paul.buy(first)
    google.texts()
    one = google.received[0][1]
    for item in others:
        paul.buy(item)
    assert google.texts() == [("marie", "Paul a acheté 6 articles (« Supermarché », 6 sur 6)")]
    six = google.received[0][1]
    assert six["id"] == one["id"] and int(six["version"]) > int(one["version"])
    later(minutes=3)
    add(paul, shop, "Sel")
    add(marie, shop, "Riz")
    assert google.texts() == [
        ("marie", "Paul a ajouté Sel à « Supermarché »"),
        ("paul", "Marie a ajouté Riz à « Supermarché »"),
    ]
    assert six["id"] not in {data["id"] for _, data in google.received}


def test_what_was_undone_is_not_told(google, phones, milk):  # noqa: F811
    marie, paul, _ = phones
    shop, item = milk
    google.texts()
    purchase, _ = paul.buy(item)
    assert paul("item.unbuy", item, purchase=purchase) is None
    assert google.texts() == []
    gone = add(marie, shop, "Erreur")
    add(marie, shop, "Riz")
    assert marie("item.delete", gone) is None
    # Lait date du même moment : la notification les compte ensemble
    assert google.texts() == [("paul", "Marie a ajouté 2 articles à « Supermarché »")]


def test_a_refused_or_repeated_purchase_is_not_told(google, phones, milk):  # noqa: F811
    marie, paul, _ = phones
    _, item = milk
    id, _ = paul.buy(item, 1)
    google.texts()
    assert marie.buy(item, 2)[1] == "ALREADY_BOUGHT"
    assert paul("item.buy", item, 1, id=id) is None
    assert google.texts() == []


def test_each_type_can_be_cut(google, phones, milk):  # noqa: F811
    marie, paul, _ = phones
    shop, item = milk
    everything = {"lists": True, "items": True, "purchases": True}
    assert paul.person("GET", "/me")["notifications"] == everything
    changed = paul.person("PATCH", "/me/notifications", items=False)
    assert changed["notifications"] == everything | {"items": False}
    assert google.texts() == [("paul", "Marie a créé la liste « Supermarché »")]
    marie.buy(item)
    assert google.texts() == [("paul", "Marie a acheté Lait (« Supermarché », 1 sur 1)")]


def test_a_phone_belongs_to_the_last_person_connected(google, phones, milk):  # noqa: F811
    marie, paul, zoe = phones
    device = str(uuid.uuid4())
    zoe.person("PUT", f"/devices/{device}", 204, token="paul")
    assert google.texts() == [], "le téléphone de Paul est passé à Zoé"
    paul.person("PUT", f"/devices/{device}", 204, token="nouveau")
    marie.person("DELETE", f"/devices/{device}", 204)
    add(marie, milk[0], "Riz")
    assert [token for token, _ in google.texts()] == ["nouveau"], "Marie ne retire pas le téléphone de Paul"
    paul.person("DELETE", f"/devices/{device}", 204)
    add(marie, milk[0], "Sel")
    assert google.texts() == []


def test_who_left_the_household_is_no_longer_told(google, phones, milk):  # noqa: F811
    marie, paul, _ = phones
    marie.person("DELETE", f"/household/members/{paul.person.id}", 204)
    assert google.texts() == []


def test_a_failure_is_tried_again_but_not_for_ever(google, phones, milk):  # noqa: F811
    google.down = True
    assert not notices.deliver(google.firebase)
    google.down = False
    assert len(google.texts()) == 2
    add(phones[0], milk[0], "Riz")
    google.refused["paul"] = (503, "UNAVAILABLE")
    assert not notices.deliver(google.firebase)
    google.refused.clear()
    later(hours=2)
    assert google.texts() == []
    later(days=1)
    google.texts()
    with session_factory().begin() as db:
        assert db.query(Notice).count() == 0


def test_a_phone_without_the_application_is_forgotten(google, phones, milk):  # noqa: F811
    google.refused["paul"] = (404, "UNREGISTERED")
    assert google.texts() == []
    with session_factory().begin() as db:
        assert sorted(token for (token,) in db.query(Device.token)) == ["marie", "zoe"]


def test_a_damaged_key_does_not_show_itself(monkeypatch):
    class Settings:
        class firebase_key:  # noqa: N801
            get_secret_value = staticmethod(lambda: base64.b64encode(b'{"private_key": "SECRET"}').decode())

    monkeypatch.setattr(notices, "get_settings", lambda: Settings)
    with pytest.raises(SystemExit) as stop:
        notices.firebase()
    assert "SECRET" not in str(stop.value)
