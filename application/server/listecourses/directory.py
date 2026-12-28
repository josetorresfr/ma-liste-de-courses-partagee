"""Prépare le répertoire des magasins à partir d'un extrait OpenStreetMap (REC-1, REC-5).

L'extrait est d'abord réduit aux commerces et aux communes : la mémoire nécessaire ne dépend alors plus
de sa taille.
"""

import json
import math
from collections import Counter, defaultdict
from collections.abc import Iterator
from dataclasses import dataclass, replace
from pathlib import Path

import osmium
import shapely
from osmium.filter import KeyFilter

from .stores import DEGREE, meters

#: Les commerces où l'on fait ses courses. Boulangeries et boucheries se saisissent à la main : il y en a
#: à côté de presque chaque supermarché, et l'application demanderait le magasin à chaque fois (MAG-4)
KINDS = ("supermarket", "convenience", "greengrocer", "frozen_food", "health_food", "wholesale", "general")
#: Le même magasin est parfois dessiné deux fois, comme un point et comme un bâtiment
SAME_PLACE = 80


@dataclass(frozen=True)
class Place:
    id: str
    #: identifiant commun de l'enseigne (`brand:wikidata`)
    brand: str | None
    name: str
    commune: str | None
    address: str | None
    lat: float
    lon: float
    #: rayon du bâtiment en mètres, 0 pour un point : le centre d'un hypermarché est loin de ses caisses
    radius: int


def _reduce(source: Path, small: Path) -> None:
    with osmium.BackReferenceWriter(str(small), ref_src=str(source), overwrite=True) as out:
        for o in osmium.FileProcessor(str(source)).with_filter(KeyFilter("shop", "boundary")):
            if (
                o.tags.get("shop") in KINDS
                and not o.is_relation()
                or o.is_relation()
                and (
                    o.tags.get("shop") in KINDS
                    or (o.tags.get("boundary") == "administrative" and o.tags.get("admin_level") == "8")
                )
            ):
                out.add(o)


def _address(tags) -> str | None:
    street = tags.get("addr:street") or tags.get("contact:street")
    number = tags.get("addr:housenumber") or tags.get("contact:housenumber")
    return f"{number} {street}" if street and number else street


def read(source: Path, work: Path) -> list[Place]:
    small = work / "small.osm.pbf"
    _reduce(source, small)
    wkb = osmium.geom.WKBFactory()
    names: list[str] = []
    shapes = []
    found: list[tuple[Place, str | None]] = []
    labels: dict[str, Counter] = defaultdict(Counter)

    def shop(id: str, tags, lat: float, lon: float, radius: int = 0) -> None:
        brand = tags.get("brand:wikidata")
        brand = brand if brand and brand[0] == "Q" and brand[1:].isdigit() else None
        name = tags.get("brand") or tags.get("name")
        if not name:
            return
        if brand:
            labels[brand][name] += 1
        place = Place(id, brand, name[:80], None, (_address(tags) or "")[:200] or None, lat, lon, radius)
        found.append((place, tags.get("addr:city") or tags.get("contact:city")))

    for o in osmium.FileProcessor(str(small)).with_areas().with_filter(KeyFilter("shop", "boundary")):
        if o.is_node():
            if o.tags.get("shop") in KINDS:
                shop(f"n{o.id}", o.tags, o.lat, o.lon)
        elif o.is_area():
            is_shop = o.tags.get("shop") in KINDS
            if not is_shop and o.tags.get("admin_level") != "8":
                continue
            try:
                shape = shapely.from_wkb(bytes.fromhex(wkb.create_multipolygon(o)))
            except RuntimeError, shapely.errors.GEOSException:
                continue
            if is_shop:
                middle = shape.centroid
                square = shape.area * DEGREE**2 * math.cos(math.radians(middle.y))
                id = ("w" if o.from_way() else "r") + str(o.orig_id())
                shop(id, o.tags, middle.y, middle.x, round(math.sqrt(square / math.pi)))
            elif o.tags.get("name"):
                names.append(o.tags["name"])
                shapes.append(shape)
    return list(_finish(found, labels, names, shapely.STRtree(shapes)))


def _finish(found, labels, names, communes) -> Iterator[Place]:
    points = shapely.points([(p.lon, p.lat) for p, _ in found]) if found else []
    inside = dict(zip(*communes.query(points, predicate="within").tolist(), strict=True)) if found else {}
    kept: dict[str, list[Place]] = defaultdict(list)
    # Les bâtiments d'abord : à choisir entre deux dessins du même magasin, le plus précis
    for index, (place, city) in sorted(enumerate(found), key=lambda x: -x[1][0].radius):
        # Une seule écriture par enseigne : la plus courante (« naturéO », et non « Naturéo »)
        name = labels[place.brand].most_common(1)[0][0] if place.brand else place.name
        commune = names[inside[index]] if index in inside else city
        same = kept[place.brand or name.casefold()]
        if any(meters(place.lat, place.lon, x.lat, x.lon) < SAME_PLACE for x in same):
            continue
        same.append(place)
        spot = {"lat": round(place.lat, 5), "lon": round(place.lon, 5)}
        yield replace(place, name=name[:80], commune=commune, **spot)


def packed(places: list[Place], online: bool) -> bytes:
    """Le fichier des téléphones. `online` : d'autres régions se cherchent sur le serveur (REC-3)."""
    rows = [[p.id, p.brand, p.name, p.commune, p.address, p.lat, p.lon, p.radius] for p in places]
    content = {"format": 1, "online": online, "stores": sorted(rows, key=lambda row: row[0])}
    return json.dumps(content, ensure_ascii=False, separators=(",", ":")).encode()
