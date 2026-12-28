import uuid
from datetime import UTC, datetime, timedelta
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Header, Query
from pydantic import BaseModel, ConfigDict, Field, TypeAdapter, ValidationError
from sqlalchemy import select

from . import households, operations
from .db import Epoch, Item, Operation, ShoppingList, User
from .deps import CurrentUser, Db
from .errors import ApiError

router = APIRouter()
PAGE = 500
TOLERANCE = timedelta(seconds=10)
ACTION = TypeAdapter(operations.AnyAction)


class Clock:
    """Corrige l'horloge du téléphone, qui envoie sa propre heure avec chaque demande. Un petit écart
    n'est que le temps du trajet. Une date n'est jamais dans le futur."""

    def __init__(self, x_client_time: Annotated[int | None, Header()] = None) -> None:
        self.now, self.gap = datetime.now(UTC), timedelta()
        if x_client_time is not None:
            try:
                gap = self.now - datetime.fromtimestamp(x_client_time / 1000, UTC)
            except (OverflowError, OSError, ValueError) as e:
                raise ApiError(422, "INVALID_REQUEST") from e
            self.gap = gap if abs(gap) > TOLERANCE else timedelta()

    def __call__(self, when: datetime) -> datetime:
        try:
            return min(when + self.gap, self.now)
        except OverflowError:
            return self.now


class OperationsIn(BaseModel):
    #: lues une par une : une opération mal formée ne doit pas bloquer celles qui la suivent
    operations: list[dict[str, Any]] = Field(max_length=100)


class ResultOut(BaseModel):
    id: uuid.UUID
    code: str | None


class ResultsOut(BaseModel):
    results: list[ResultOut]


class ListOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)
    id: uuid.UUID
    name: str
    created_at: datetime
    archived_at: datetime | None
    archived_auto: bool
    deleted_at: datetime | None


class ItemOut(BaseModel):
    id: uuid.UUID
    list_id: uuid.UUID
    name: str
    quantity: str | None
    note: str | None
    created_at: datetime
    deleted_at: datetime | None
    purchase_id: uuid.UUID | None
    bought_at: datetime | None
    buyer_id: uuid.UUID | None
    #: absent quand l'acheteur a supprimé son compte
    buyer_name: str | None
    store: operations.Shop | None
    store_manual: bool


class ChangesOut(BaseModel):
    epoch: uuid.UUID
    #: le téléphone doit tout reprendre depuis zéro
    reset: bool = False
    lists: list[ListOut] = []
    items: list[ItemOut] = []
    revision: int
    more: bool = False


@router.post("/operations")
def post_operations(body: OperationsIn, db: Db, user: CurrentUser, clock: Clock = Depends()) -> ResultsOut:
    household = households.required(households.lock(db, user))
    results = []
    for raw in body.operations:
        try:
            id = uuid.UUID(str(raw.get("id")))
        except ValueError as e:
            raise ApiError(422, "INVALID_REQUEST") from e
        done = db.get(Operation, id)
        if done is None:
            try:
                action = ACTION.validate_python(raw)
                code = operations.apply(db, household, user, action, clock(action.at))
            except ValidationError:
                code = "INVALID"
            done = Operation(id=id, household_id=household.id, code=code)
            db.add(done)
            db.flush()
        results.append(ResultOut(id=id, code=done.code))
    return ResultsOut(results=results)


@router.get("/changes")
def get_changes(
    db: Db, user: CurrentUser, since: Annotated[int, Query(ge=0)] = 0, epoch: uuid.UUID | None = None
) -> ChangesOut:
    """Tout ce qui a changé après `since`, du plus ancien changement au plus récent."""
    household = households.required(households.of(db, user))
    current = db.scalars(select(Epoch.id)).one()
    # Lue avant le reste : ce qui change pendant la lecture sera pour la fois suivante
    upto = household.revision
    if since and (epoch != current or since > upto):
        return ChangesOut(epoch=current, reset=True, revision=0)

    def rows(table):
        query = select(table).where(
            table.household_id == household.id, table.revision > since, table.revision <= upto
        )
        return db.scalars(query.order_by(table.revision).limit(PAGE + 1)).all()

    found = sorted([*rows(ShoppingList), *rows(Item)], key=lambda row: row.revision)
    page, more = found[:PAGE], len(found) > PAGE
    buyers = {row.buyer_id for row in page if isinstance(row, Item) and row.buyer_id}
    names = dict(db.execute(select(User.id, User.first_name).where(User.id.in_(buyers))).all())
    return ChangesOut(
        epoch=current,
        lists=[ListOut.model_validate(row) for row in page if isinstance(row, ShoppingList)],
        items=[
            ItemOut(
                **{n: getattr(row, n) for n in ItemOut.model_fields if n not in ("buyer_name", "store")},
                buyer_name=names.get(row.buyer_id),
                store=operations.shop_of(row),
            )
            for row in page
            if isinstance(row, Item)
        ],
        revision=page[-1].revision if more else upto,
        more=more,
    )
