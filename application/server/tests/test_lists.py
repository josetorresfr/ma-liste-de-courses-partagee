import asyncio
import time
import uuid
from datetime import UTC, datetime, timedelta

import pytest
from test_households import home

from listecourses import live

T0 = datetime.now(UTC) - timedelta(hours=1)


class Phone:
    """Une personne et l'horloge de son téléphone. `at` : minutes après T0."""

    def __init__(self, person) -> None:
        self.person = person

    def __call__(self, kind: str, target: str, at: int = 0, **more):
        id = more.pop("id", None) or str(uuid.uuid4())
        when = (T0 + timedelta(minutes=at)).isoformat()
        body = {"id": id, "kind": kind, "target": target, "at": when} | more
        result = self.person("POST", "/operations", operations=[body])["results"][0]
        assert result["id"] == id
        return result["code"]

    def buy(self, item: str, at: int = 0) -> tuple[str, str | None]:
        id = str(uuid.uuid4())
        return id, self("item.buy", item, at, id=id)

    def all(self, since: int = 0, epoch: str = "") -> dict:
        return self.person("GET", f"/changes?since={since}" + (f"&epoch={epoch}" if epoch else ""))

    def item(self, id: str) -> dict:
        return next(i for i in self.all()["items"] if i["id"] == id)

    def list(self, id: str) -> dict:
        return next(i for i in self.all()["lists"] if i["id"] == id)


@pytest.fixture
def phones(people):
    marie, paul, zoe = people
    home(marie, paul)
    zoe("POST", "/household", 201, name="Voisins")
    return Phone(marie), Phone(paul), Phone(zoe)


@pytest.fixture
def milk(phones):
    marie, *_ = phones
    shop, item = str(uuid.uuid4()), str(uuid.uuid4())
    assert marie("list.create", shop, name=" Supermarché ") is None
    assert marie("item.add", item, list_id=shop, name="Lait", quantity="2", note="") is None
    return shop, item


def test_a_list_reaches_the_other_members_only(phones, milk):
    _, paul, zoe = phones
    shop, item = milk
    changes = paul.all()
    assert [(x["id"], x["name"]) for x in changes["lists"]] == [(shop, "Supermarché")]
    assert [(i["name"], i["quantity"], i["note"]) for i in changes["items"]] == [("Lait", "2", None)]
    assert zoe.all()["lists"] == []
    for kind in ("item.buy", "item.delete", "item.edit"):
        assert zoe(kind, item, name="X") == "NOT_FOUND"
    assert zoe("list.rename", shop, name="X") == "NOT_FOUND"
    assert zoe("item.add", str(uuid.uuid4()), list_id=shop, name="X") == "NOT_FOUND"


def test_an_operation_received_twice_counts_once(phones, milk):
    marie, paul, _ = phones
    _, item = milk
    id, _ = paul.buy(item)
    assert marie("item.unbuy", item, purchase=id) is None
    assert paul("item.buy", item, id=id) is None
    assert marie.item(item)["purchase_id"] is None, "le deuxième envoi ne rachète pas"


def test_first_purchase_wins_whatever_the_order(phones, milk):
    marie, paul, _ = phones
    _, item = milk
    assert paul.buy(item, 10)[1] is None
    assert marie.buy(item, 12)[1] == "ALREADY_BOUGHT"
    assert marie.item(item)["buyer_name"] == "Paul"
    assert marie.buy(item, 5)[1] is None  # reçu en dernier, fait en premier
    assert paul.item(item)["buyer_name"] == "Marie"


def test_purchase_wins_over_deletion(phones, milk):
    marie, paul, _ = phones
    _, item = milk
    marie("item.delete", item)
    assert paul.buy(item)[1] is None
    assert marie.item(item)["deleted_at"] is None
    assert marie("item.delete", item) == "ALREADY_BOUGHT", "elle ne voyait pas l'achat"
    purchase = marie.item(item)["purchase_id"]
    assert marie("item.delete", item, purchase=purchase) is None
    assert marie("item.restore", item) is None
    assert paul.item(item)["buyer_name"] == "Paul"


def test_late_cancellation_keeps_another_purchase(phones, milk):
    marie, paul, _ = phones
    _, item = milk
    first, _ = marie.buy(item, 1)
    assert marie("item.unbuy", item, 2, purchase=first) is None
    paul.buy(item, 3)
    assert marie("item.unbuy", item, 4, purchase=first) == "OTHER_PURCHASE"
    assert marie.item(item)["buyer_name"] == "Paul"


def test_latest_edit_wins(phones, milk):
    marie, paul, _ = phones
    shop, item = milk
    assert marie("item.edit", item, 10, name="Lait entier") is None
    assert paul("item.edit", item, 5, name="Lait de chèvre") == "OLDER"
    assert paul.item(item)["name"] == "Lait entier"
    assert paul("list.rename", shop, 10, name="Marché") is None
    assert marie("list.rename", shop, 5, name="Drive") == "OLDER"


def test_wrong_clock_is_corrected(phones, milk):
    marie, paul, _ = phones
    _, item = milk
    ahead = datetime.now(UTC) + timedelta(days=1)  # le téléphone de Marie avance d'un jour
    marie.person.headers["X-Client-Time"] = str(int(ahead.timestamp() * 1000))
    body = {"id": str(uuid.uuid4()), "kind": "item.buy", "target": item, "at": ahead.isoformat()}
    marie.person("POST", "/operations", operations=[body])
    bought = datetime.fromisoformat(paul.item(item)["bought_at"])
    assert abs(bought - datetime.now(UTC)) < timedelta(seconds=15)


def test_deleted_list_comes_back_with_a_new_item(phones, milk):
    marie, paul, _ = phones
    shop, _ = milk
    base = marie.all()["revision"]
    assert marie("list.delete", shop, base=base) is None
    assert paul("item.add", str(uuid.uuid4()), list_id=shop, name="Pain") is None
    assert marie.list(shop)["deleted_at"] is None
    assert marie("list.delete", shop, base=base) == "LIST_CHANGED", "elle n'a pas vu le pain"
    assert marie("list.delete", shop, base=marie.all()["revision"]) is None


def test_list_with_a_purchase_cannot_be_deleted(phones, milk):
    marie, paul, _ = phones
    shop, item = milk
    id, _ = paul.buy(item)
    assert marie("list.delete", shop, base=99) == "LIST_HAS_PURCHASES"
    paul("item.unbuy", item, purchase=id)
    assert marie("list.delete", shop, base=99) is None


def test_purchase_in_an_archived_list(phones, milk):
    marie, paul, _ = phones
    shop, item = milk
    marie("list.archive", shop)
    assert paul.buy(item)[1] is None
    assert marie.list(shop)["archived_at"]
    marie("list.reopen", shop)
    assert paul.list(shop)["archived_at"] is None


def test_finished_list_is_filed_then_reopened(phones, milk):
    """LIS-4, LIS-8, recettes 15 et 16"""
    marie, paul, _ = phones
    shop, item = milk
    bread = str(uuid.uuid4())
    paul("item.add", bread, 1, list_id=shop, name="Pain")
    marie.buy(item, 2)
    assert marie.list(shop)["archived_at"] is None
    seen = marie.all()
    purchase, _ = paul.buy(bread, 3)
    (filed,) = marie.all(seen["revision"], seen["epoch"])["lists"]
    assert filed["archived_auto"]
    assert datetime.fromisoformat(filed["archived_at"]) == T0 + timedelta(minutes=3)
    paul("item.unbuy", bread, 4, purchase=purchase)
    assert marie.list(shop)["archived_at"] is None
    paul.buy(bread, 5)
    marie("item.add", str(uuid.uuid4()), 1, list_id=shop, name="Riz")  # ajouté hors ligne, reçu après
    assert paul.list(shop)["archived_at"] is None


def test_filing_leaves_people_in_charge(phones, milk):
    marie, paul, _ = phones
    shop, item = milk
    paul.buy(item, 5)
    marie("list.reopen", shop, 6)
    assert marie.buy(item, 4)[1] is None  # achat plus ancien, reçu après la réouverture
    assert marie.list(shop)["archived_at"] is None
    rice = str(uuid.uuid4())
    marie("item.add", rice, 7, list_id=shop, name="Riz")
    marie("list.archive", shop, 8)
    paul("item.add", str(uuid.uuid4()), 7, list_id=shop, name="Sel")
    assert marie.list(shop)["archived_at"], "archivée à la main : seule une personne la rouvre"


def test_deleting_the_last_item_to_buy(phones, milk):
    marie, *_ = phones
    shop, item = milk
    marie("item.delete", item, 1)
    assert marie.list(shop)["archived_at"] is None, "une liste vide n'est jamais classée"
    marie("item.restore", item, 2)
    rice = str(uuid.uuid4())
    marie("item.add", rice, 3, list_id=shop, name="Riz")
    marie.buy(item, 4)
    marie("item.delete", rice, 5)
    assert marie.list(shop)["archived_auto"]
    marie("item.restore", rice, 6)
    assert marie.list(shop)["archived_at"] is None


def test_a_refused_operation_sends_the_truth_back(phones, milk):
    marie, paul, _ = phones
    _, item = milk
    paul.buy(item, 1)
    seen = marie.all()
    marie.buy(item, 2)
    again = marie.all(seen["revision"], seen["epoch"])
    assert [(i["id"], i["buyer_name"]) for i in again["items"]] == [(item, "Paul")]


def test_malformed_operation_does_not_block_the_next(phones, milk):
    marie, *_ = phones
    shop, item = milk
    now = T0.isoformat()
    sent = [
        {"id": str(uuid.uuid4()), "kind": "item.paint", "target": item, "at": now},
        {"id": str(uuid.uuid4()), "kind": "item.edit", "target": item, "at": now, "name": "x" * 101},
        {"id": str(uuid.uuid4()), "kind": "list.rename", "target": shop, "at": now, "name": "Marché"},
    ]
    results = marie.person("POST", "/operations", operations=sent)["results"]
    assert [r["code"] for r in results] == ["INVALID", "INVALID", None]


def test_changes_by_page_and_reset(phones, milk, monkeypatch):
    marie, *_ = phones
    shop, _ = milk
    monkeypatch.setattr("listecourses.lists_api.PAGE", 2)
    for n in range(4):
        marie("item.add", str(uuid.uuid4()), list_id=shop, name=f"Article {n}")
    seen, position, epoch, more = [], 0, "", True
    while more:
        page = marie.all(position, epoch)
        epoch = page["epoch"]
        seen += [i["name"] for i in page["items"]]
        position, more = page["revision"], page["more"]
    assert seen == ["Lait", "Article 0", "Article 1", "Article 2", "Article 3"]
    assert marie.all(position, str(uuid.uuid4()))["reset"]
    assert marie.all(position + 100, epoch)["reset"]


def test_a_departed_account_keeps_its_purchases(phones, milk):
    marie, paul, _ = phones
    _, item = milk
    paul.buy(item)
    seen = marie.all()
    paul.person("DELETE", "/me", 204)
    (again,) = marie.all(seen["revision"], seen["epoch"])["items"]
    assert again["purchase_id"] and again["buyer_name"] is None


def test_removed_member_sees_nothing(phones, milk):
    marie, paul, _ = phones
    marie.person("DELETE", f"/household/members/{paul.person.id}", 204)
    assert paul.person("GET", "/changes", 409)["code"] == "NO_HOUSEHOLD"
    assert paul.person("POST", "/operations", 409, operations=[])["code"] == "NO_HOUSEHOLD"
    assert paul.person("GET", "/events", 409)["code"] == "NO_HOUSEHOLD"


def test_live_announcement(phones, milk):
    marie, paul, zoe = phones
    _, item = milk
    ours = uuid.UUID(marie.person("GET", "/me")["household"]["id"])
    theirs = uuid.UUID(zoe.person("GET", "/me")["household"]["id"])

    async def scenario():
        broker = live.Broker()
        async with broker.listening():
            await asyncio.sleep(0.5)
            here, elsewhere = (broker.stream(h, time.time() + 3) for h in (ours, theirs))
            assert [await anext(here), await anext(elsewhere)] == ["data: changed\n\n"] * 2
            start = time.monotonic()
            await asyncio.to_thread(paul.buy, item)
            assert await anext(here) == "data: changed\n\n"
            assert time.monotonic() - start < 2
            assert [x async for x in elsewhere] == [": ping\n\n"], "rien pour les voisins"
            await here.aclose()
            assert broker._waiting == {}

    asyncio.run(scenario())
