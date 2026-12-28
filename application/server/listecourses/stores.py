"""Le répertoire des magasins, tel que les téléphones le demandent (REC-2, REC-3)."""

import math
from typing import Annotated

from fastapi import APIRouter, Header, Response
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy import select

from . import operations
from .db import Directory, Store
from .deps import CurrentUser, Db
from .errors import ApiError

router = APIRouter()
#: Mètres par degré de latitude
DEGREE = 111_195
#: Rayon de recherche (MAG-3), et la place d'un très grand bâtiment autour de son centre
NEAR, LARGEST = 150, 250


def meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Assez exact pour quelques kilomètres."""
    x = (lon2 - lon1) * math.cos(math.radians((lat1 + lat2) / 2))
    return math.hypot(x, lat2 - lat1) * DEGREE


class Position(BaseModel):
    model_config = ConfigDict(extra="forbid")
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)


class NearOut(BaseModel):
    stores: list[operations.Shop]


@router.get("/stores/directory")
def directory(_: CurrentUser, db: Db, if_none_match: Annotated[str | None, Header()] = None) -> Response:
    """Déjà compressé. Le téléphone donne la version qu'il a : le plus souvent, il n'y a rien à renvoyer."""
    version = db.scalar(select(Directory.version))
    if version is None:
        raise ApiError(404, "NO_DIRECTORY")
    headers = {"ETag": f'"{version}"', "Cache-Control": "private, no-cache"}
    if if_none_match and version in if_none_match:
        return Response(status_code=304, headers=headers)
    content = db.scalars(select(Directory.content)).one()
    return Response(content, headers=headers | {"Content-Encoding": "gzip"}, media_type="application/json")


@router.post("/stores/nearby")
def nearby(body: Position, _: CurrentUser, db: Db) -> NearOut:
    """Hors des régions copiées sur les téléphones. La position n'est ni conservée ni journalisée (GEN-7)."""
    up = (NEAR + LARGEST) / DEGREE
    aside = up / max(math.cos(math.radians(body.lat)), 0.01)
    around = select(Store).where(
        Store.lat.between(body.lat - up, body.lat + up), Store.lon.between(body.lon - aside, body.lon + aside)
    )
    found = [(meters(body.lat, body.lon, s.lat, s.lon) - s.radius, s) for s in db.scalars(around)]
    near = sorted((x for x in found if x[0] <= NEAR), key=lambda x: x[0])[:10]
    return NearOut(stores=[operations.Shop.model_validate(s) for _, s in near])
