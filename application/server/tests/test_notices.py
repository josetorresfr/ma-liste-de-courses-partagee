import base64
import json
import uuid
from datetime import timedelta

import httpx
import jwt
import pytest
from conftest import KEY
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat
from test_lists import milk, phones  # noqa: F401

from listecourses import notices, web_push
from listecourses.db import Device, Notice, session_factory
from listecourses.web_push import CURVE, encode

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


def test_each_person_reads_their_language(google, phones, milk):  # noqa: F811
    marie, paul, _ = phones
    shop, item = milk
    paul.person("PUT", f"/devices/{uuid.uuid4()}", 204, token="anglais", language="en")
    assert google.texts() == [
        ("anglais", "Marie added Lait to “Supermarché”"),
        ("anglais", "Marie created the list “Supermarché”"),
        ("paul", "Marie a ajouté Lait à « Supermarché »"),
        ("paul", "Marie a créé la liste « Supermarché »"),
    ]
    assert paul.person("GET", "/me")["language"] is None
    assert paul.person("PATCH", "/me", language="en")["language"] == "en"
    marie.buy(item)
    bought = "Marie bought Lait (“Supermarché”, 1 of 1)"
    assert google.texts() == [("anglais", bought), ("paul", bought)], "le choix passe avant l'appareil"
    assert {data["language"] for _, data in google.received} == {"en"}
    add(marie, shop, "Riz")
    add(marie, shop, "Sel")
    paul.person("PATCH", "/me", language="fr")
    assert {text for _, text in google.texts()} == {"Marie a ajouté 3 articles à « Supermarché »"}


def test_only_known_languages(phones):  # noqa: F811
    paul = phones[1].person
    paul("PATCH", "/me", 422, language="de")
    paul("PATCH", "/me", 422, first_name="x")
    paul("PUT", f"/devices/{uuid.uuid4()}", 422, token="x", language="de")
    assert paul("GET", "/me")["language"] is None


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


def decrypt(body: bytes, key: ec.EllipticCurvePrivateKey, auth: bytes) -> bytes:
    """Ce que fait le navigateur (RFC 8291)."""
    salt, size, point = body[:16], body[20], body[21:86]
    assert size == 65
    mine = key.public_key().public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)
    shared = key.exchange(ec.ECDH(), ec.EllipticCurvePublicKey.from_encoded_point(CURVE, point))

    def derive(salt: bytes, secret: bytes, info: bytes, size: int) -> bytes:
        return HKDF(hashes.SHA256(), size, salt, info).derive(secret)

    secret = derive(auth, shared, b"WebPush: info\0" + mine + point, 32)
    aes = AESGCM(derive(salt, secret, b"Content-Encoding: aes128gcm\0", 16))
    text = aes.decrypt(derive(salt, secret, b"Content-Encoding: nonce\0", 12), body[86:], None)
    assert text[-1:] == b"\2"
    return text[:-1]


def test_the_example_of_the_standard():
    """RFC 8291, section 5 : prouve que decrypt(), et donc encrypt(), suivent le standard."""
    key = int.from_bytes(web_push.decode("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94"))
    body = (
        "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6Tlz"
        "AC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN"
    )
    auth = web_push.decode("BTBZMqHH6r4Tts7J_aSIgg")
    text = decrypt(web_push.decode(body), ec.derive_private_key(key, CURVE), auth)
    assert text == b"When I grow up, I want to be a watermelon"


class Browser:
    """Un navigateur simulé."""

    def __init__(self) -> None:
        self.key, self.auth, self.received, self.status = ec.generate_private_key(CURVE), b"a" * 16, [], 201
        self.address = "https://updates.push.services.mozilla.com/wpush/v2/x"
        self.server = web_push.WebPush("1f" * 32, "https://courses.example.org", httpx.MockTransport(self))

    def subscription(self) -> dict[str, str]:
        point = self.key.public_key().public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)
        return {"token": self.address, "p256dh": encode(point), "auth": encode(self.auth)}

    def __call__(self, request: httpx.Request) -> httpx.Response:
        token, key = request.headers["Authorization"].removeprefix("vapid t=").split(", k=")
        public = ec.EllipticCurvePublicKey.from_encoded_point(CURVE, web_push.decode(key))
        claims = jwt.decode(token, public, ["ES256"], audience="https://updates.push.services.mozilla.com")
        assert claims["sub"] == "https://courses.example.org" and request.headers["TTL"] == "86400"
        assert request.headers["Content-Encoding"] == "aes128gcm"
        self.received.append(json.loads(decrypt(request.content, self.key, self.auth)))
        return httpx.Response(self.status)


def test_a_browser_is_told_too(google, phones, milk):  # noqa: F811
    paul, browser = phones[1], Browser()
    paul.person("PUT", f"/devices/{uuid.uuid4()}", 204, **browser.subscription())
    assert notices.deliver(google.firebase, browser.server)
    assert {data["text"] for data in browser.received} == {
        "Marie a ajouté Lait à « Supermarché »",
        "Marie a créé la liste « Supermarché »",
    }
    assert {data["user"] for data in browser.received} == {paul.person.id}
    assert {token for token, _ in google.received} == {"paul"}, "Firebase ne reçoit pas les navigateurs"


def test_a_browser_that_left_is_forgotten(google, phones, milk):  # noqa: F811
    browser = Browser()
    phones[1].person("PUT", f"/devices/{uuid.uuid4()}", 204, **browser.subscription())
    browser.status = 503
    assert not notices.deliver(google.firebase, browser.server)
    browser.status = 410
    assert notices.deliver(google.firebase, browser.server)
    with session_factory().begin() as db:
        assert sorted(token for (token,) in db.query(Device.token)) == ["marie", "paul", "zoe"]


def test_the_server_only_writes_to_known_services(phones):  # noqa: F811
    paul, good = phones[1], Browser().subscription()
    for address in (
        "http://fcm.googleapis.com/x",
        "https://postgres:5432/x",
        "https://fcm.googleapis.com.example.org/x",
        "https://example.org/fcm.googleapis.com",
        "https://a@fcm.googleapis.com/x",
        "https://[fcm.googleapis.com/x",
    ):
        paul.person("PUT", f"/devices/{uuid.uuid4()}", 422, **good | {"token": address})
    for wrong in ({"auth": "YQ"}, {"p256dh": "YQ"}, {"p256dh": None}):
        paul.person("PUT", f"/devices/{uuid.uuid4()}", 422, **good | wrong)
