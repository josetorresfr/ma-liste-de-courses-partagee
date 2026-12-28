import gzip
import json
import math
from dataclasses import replace

import pytest
from test_lists import milk, phones  # noqa: F401

from listecourses import worker
from listecourses.db import Directory, Store, session_factory
from listecourses.directory import DEGREE, Place, read
from listecourses.stores import meters

LIDL = {"id": "w1", "brand": "Q151954", "name": "Lidl", "commune": "Livry-Gargan", "address": None}
FRESH = {"id": "w2", "brand": "Q3114675", "name": "Grand Frais", "commune": "Livry-Gargan", "address": None}
LAT, LON = 48.92, 2.54


@pytest.fixture(autouse=True)
def empty(client):
    with session_factory().begin() as db:
        db.query(Store).delete()
        db.query(Directory).delete()


def test_the_store_of_a_purchase(phones, milk):  # noqa: F811
    marie, paul, zoe = phones
    _, item = milk
    purchase, _ = paul.buy(item, 1)
    assert paul("item.store", item, 1, purchase=purchase, store=LIDL, manual=False) is None
    seen = marie.item(item)
    assert (seen["store"], seen["store_manual"]) == (LIDL, False)
    assert zoe("item.store", item, 1, purchase=purchase, store=FRESH, manual=True) == "NOT_FOUND"
    # Annuler l'achat efface le magasin (ART-5)
    assert marie("item.unbuy", item, 2, purchase=purchase) is None
    assert marie.item(item)["store"] is None
    assert paul("item.store", item, 3, purchase=purchase, store=LIDL, manual=True) == "OTHER_PURCHASE"


def test_a_choice_by_hand_wins(phones, milk):  # noqa: F811
    marie, paul, _ = phones
    _, item = milk
    purchase, _ = paul.buy(item, 1)

    def store(who, at, shop, manual):
        return who("item.store", item, at, purchase=purchase, store=shop, manual=manual)

    assert store(marie, 5, FRESH, True) is None
    assert store(paul, 9, LIDL, False) == "OLDER", "la reconnaissance automatique ne passe jamais devant"
    assert store(paul, 4, LIDL, True) == "OLDER"
    assert marie.item(item)["store"] == FRESH
    typed = {"id": None, "brand": None, "name": "Marché", "commune": "Bondy", "address": None}
    assert store(paul, 6, {"name": " Marché ", "commune": "Bondy"}, True) is None
    assert marie.item(item)["store"] == typed
    assert store(paul, 7, None, True) is None
    assert marie.item(item)["store"] is None and marie.item(item)["store_manual"]


def test_the_first_purchase_brings_its_own_store(phones, milk):  # noqa: F811
    marie, paul, _ = phones
    _, item = milk
    late, _ = paul.buy(item, 10)
    paul("item.store", item, 10, purchase=late, store=LIDL, manual=True)
    marie.buy(item, 5)
    assert paul.item(item)["store"] is None and not paul.item(item)["store_manual"]


def test_malformed_store(phones, milk):  # noqa: F811
    _, paul, _ = phones
    _, item = milk
    purchase, _ = paul.buy(item)
    for wrong in ({"name": ""}, {"name": "Lidl", "brand": "../Q1"}, {}):
        assert paul("item.store", item, purchase=purchase, store=wrong, manual=True) == "INVALID"


def places(count=3):
    lidl = Place("n0", "Q151954", "Lidl", "Livry-Gargan", None, LAT, LON, 0)
    return [replace(lidl, id=f"n{i}", lat=LAT + i / 100) for i in range(count)]


def test_directory(client, people):
    marie, *_ = people
    assert client.get("/api/v1/stores/directory").status_code == 401
    assert marie("GET", "/stores/directory", 404)["code"] == "NO_DIRECTORY"
    worker.save(places(), [], "ile-de-france|", False)
    answer = client.get("/api/v1/stores/directory", headers=marie.headers)
    content = answer.json()
    assert (content["format"], content["online"], len(content["stores"])) == (1, False, 3)
    assert content["stores"][0] == ["n0", "Q151954", "Lidl", "Livry-Gargan", None, LAT, LON, 0]
    again = client.get(
        "/api/v1/stores/directory", headers=marie.headers | {"If-None-Match": answer.headers["ETag"]}
    )
    assert again.status_code == 304 and not again.content


def test_a_damaged_import_is_refused():
    worker.save(places(10), [], "a|", False)
    with pytest.raises(ValueError, match="3 magasins au lieu de 10"):
        worker.save(places(3), [], "a|", False)
    with pytest.raises(ValueError, match="aucun"):
        worker.save([], [], "b|", False)
    with session_factory().begin() as db:
        assert db.query(Store).count() == 10
    assert worker.save(places(3), [], "b|", False) == 3, "moins de régions demandées"


def test_online_regions_are_not_copied(people):
    marie, *_ = people
    far = Place("n9", None, "Épicerie", "Brest", None, 48.39, -4.49, 0)
    worker.save(places(), [far], "a|b", True)
    with session_factory().begin() as db:
        content = json.loads(gzip.decompress(db.query(Directory).one().content))
    assert content["online"] and len(content["stores"]) == 3
    near = marie("POST", "/stores/nearby", lat=48.3901, lon=-4.49)["stores"]
    assert [s["name"] for s in near] == ["Épicerie"]


def test_nearby_counts_from_the_walls(people):
    marie, *_ = people
    step = 1 / DEGREE
    big = Place("w1", "Q217599", "Carrefour", "Bondy", None, LAT + 200 * step, LON, 60)
    small = Place("n1", None, "Épicerie", "Bondy", None, LAT - 160 * step, LON, 0)
    worker.save([big, small], [], "a|", False)
    assert [s["name"] for s in marie("POST", "/stores/nearby", lat=LAT, lon=LON)["stores"]] == ["Carrefour"]
    assert marie("POST", "/stores/nearby", 422, lat=91, lon=LON)["code"] == "INVALID_REQUEST"


def test_due(monkeypatch):
    settings = worker.get_settings()
    monkeypatch.setattr(settings, "store_regions", "ile-de-france")
    assert worker.due()
    worker.save(places(), [], "ile-de-france|", False)
    assert not worker.due()
    monkeypatch.setattr(settings, "store_regions_online", "bretagne, ile-de-france")
    assert worker.due()
    monkeypatch.setattr(settings, "store_regions", "")
    monkeypatch.setattr(settings, "store_regions_online", "")
    assert not worker.due(), "sans région, aucun import"
    with pytest.raises(ValueError, match="région"):
        worker.regions("../planet")


OSM = """<osm version="0.6">
  <node id="1" version="1" lat="48.90" lon="2.50"/><node id="2" version="1" lat="48.90" lon="2.60"/>
  <node id="3" version="1" lat="48.95" lon="2.60"/><node id="4" version="1" lat="48.95" lon="2.50"/>
  <node id="11" version="1" lat="48.9200" lon="2.5400"/><node id="12" version="1" lat="48.9200" lon="2.5410"/>
  <node id="13" version="1" lat="48.9205" lon="2.5410"/><node id="14" version="1" lat="48.9205" lon="2.5400"/>
  <node id="20" version="1" lat="48.9202" lon="2.5405">
    <tag k="shop" v="supermarket"/><tag k="brand" v="LIDL"/><tag k="brand:wikidata" v="Q151954"/></node>
  <node id="21" version="1" lat="48.93" lon="2.55">
    <tag k="shop" v="supermarket"/><tag k="brand" v="Lidl"/><tag k="brand:wikidata" v="Q151954"/>
    <tag k="addr:housenumber" v="3"/><tag k="addr:street" v="Rue Haute"/></node>
  <node id="22" version="1" lat="48.80" lon="2.55">
    <tag k="shop" v="convenience"/><tag k="name" v="Chez Ali"/><tag k="addr:city" v="Bondy"/></node>
  <node id="23" version="1" lat="48.93" lon="2.55"><tag k="shop" v="bakery"/><tag k="name" v="Pain"/></node>
  <node id="24" version="1" lat="48.93" lon="2.55"><tag k="shop" v="convenience"/></node>
  <way id="1" version="1"><nd ref="1"/><nd ref="2"/><nd ref="3"/><nd ref="4"/><nd ref="1"/></way>
  <way id="2" version="1"><nd ref="11"/><nd ref="12"/><nd ref="13"/><nd ref="14"/><nd ref="11"/>
    <tag k="shop" v="supermarket"/><tag k="brand" v="Lidl"/><tag k="brand:wikidata" v="Q151954"/></way>
  <relation id="1" version="1"><member type="way" ref="1" role="outer"/><tag k="type" v="boundary"/>
    <tag k="boundary" v="administrative"/><tag k="admin_level" v="8"/>
    <tag k="name" v="Livry-Gargan"/></relation>
</osm>"""


def test_reading_openstreetmap(tmp_path):
    source = tmp_path / "region.osm"
    source.write_text(OSM, encoding="utf-8")
    found = {p.id: p for p in read(source, tmp_path)}
    assert found.keys() == {"w2", "n21", "n22"}, "ni doublon ni boulangerie"
    assert {(p.name, p.commune) for p in found.values()} == {("Lidl", "Livry-Gargan"), ("Chez Ali", "Bondy")}
    assert found["n21"].address == "3 Rue Haute"
    side = meters(48.92, 2.54, 48.92, 2.541) * meters(48.92, 2.54, 48.9205, 2.54)
    assert found["w2"].radius == pytest.approx(math.sqrt(side / math.pi), abs=1)
