"""Les actions sur les listes et les articles, et les règles qui départagent deux téléphones (CNF-1 à CNF-6).

Le foyer est verrouillé pendant toute la demande : les opérations passent l'une après l'autre. Tout objet
visé par une opération, même refusée, reçoit une nouvelle révision : le téléphone reçoit ainsi l'état réel
en retour, et corrige ce qu'il avait affiché d'avance.
"""

import uuid
from datetime import datetime
from typing import Annotated, Literal

from pydantic import AfterValidator, AwareDatetime, BaseModel, ConfigDict, Field, StringConstraints
from sqlalchemy import exists, select
from sqlalchemy.orm import Session

from .db import Household, Item, ShoppingList, User
from .households import next_revision


def _text(size: int):
    return Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=size)]


def _optional(size: int):
    text = Annotated[str, StringConstraints(strip_whitespace=True, max_length=size)]
    return Annotated[text | None, AfterValidator(lambda value: value or None)]


class Action(BaseModel):
    model_config = ConfigDict(extra="ignore")
    id: uuid.UUID
    at: AwareDatetime
    #: la liste ou l'article visé
    target: uuid.UUID


class NameList(Action):
    kind: Literal["list.create", "list.rename"]
    name: _text(50)


class ChangeList(Action):
    kind: Literal["list.archive", "list.reopen"]


class DeleteList(Action):
    kind: Literal["list.delete"]
    #: dernière révision reçue par le téléphone : dit ce que la personne voyait
    base: int


class AddItem(Action):
    kind: Literal["item.add"]
    list_id: uuid.UUID
    name: _text(100)
    quantity: _optional(20) = None
    note: _optional(200) = None


class EditItem(Action):
    kind: Literal["item.edit"]
    name: _text(100)
    quantity: _optional(20) = None
    note: _optional(200) = None


class ChangeItem(Action):
    kind: Literal["item.buy", "item.restore"]


class SeenItem(Action):
    kind: Literal["item.unbuy", "item.delete"]
    #: l'achat que la personne voyait
    purchase: uuid.UUID | None = None


AnyAction = Annotated[
    NameList | ChangeList | DeleteList | AddItem | EditItem | ChangeItem | SeenItem,
    Field(discriminator="kind"),
]


def apply(db: Session, household: Household, user: User, action: AnyAction, at: datetime) -> str | None:
    """Renvoie la raison pour laquelle l'opération n'a pas été appliquée, ou None."""
    if isinstance(action, NameList | ChangeList | DeleteList):
        return _on_list(db, household, user, action, at)
    return _on_item(db, household, user, action, at)


def _on_list(db: Session, household: Household, user: User, action, at: datetime) -> str | None:
    found = db.get(ShoppingList, action.target)
    if action.kind == "list.create" and found is None:
        new = ShoppingList(id=action.target, household_id=household.id, name=action.name, author_id=user.id)
        new.created_at = new.changed_at = at
        new.revision = next_revision(db, household)
        db.add(new)
        db.flush()
        return None
    if found is None or found.household_id != household.id:
        return "NOT_FOUND"
    found.revision = next_revision(db, household)
    match action.kind:
        case "list.rename":
            if at < found.changed_at:
                return "OLDER"
            found.name, found.changed_at = action.name, at
        case "list.archive":
            found.archived_at = found.archived_at or at
        case "list.reopen":
            found.archived_at = None
        case "list.delete":
            live = [Item.list_id == found.id, Item.deleted_at.is_(None)]
            if db.scalar(select(exists().where(*live, Item.purchase_id.is_not(None)))):
                return "LIST_HAS_PURCHASES"
            # Un article ajouté par quelqu'un d'autre, et que la personne n'avait pas encore reçu (CNF-5)
            unseen = [Item.revision > action.base, Item.author_id.is_distinct_from(user.id)]
            if db.scalar(select(exists().where(*live, *unseen))):
                return "LIST_CHANGED"
            found.deleted_at = at
    return None


def _revive(db: Session, household: Household, id: uuid.UUID) -> None:
    """Une liste supprimée revient avec l'article qu'on y ajoute ou qu'on y achète (CNF-5)."""
    parent = db.get_one(ShoppingList, id)
    if parent.deleted_at:
        parent.deleted_at, parent.revision = None, next_revision(db, household)


def _on_item(db: Session, household: Household, user: User, action, at: datetime) -> str | None:
    item = db.get(Item, action.target)
    if action.kind == "item.add" and item is None:
        parent = db.get(ShoppingList, action.list_id)
        if parent is None or parent.household_id != household.id:
            return "NOT_FOUND"
        _revive(db, household, parent.id)
        item = Item(id=action.target, household_id=household.id, list_id=parent.id, author_id=user.id)
        item.name, item.quantity, item.note = action.name, action.quantity, action.note
        item.created_at = item.changed_at = at
        item.revision = next_revision(db, household)
        db.add(item)
        db.flush()
        return None
    if item is None or item.household_id != household.id:
        return "NOT_FOUND"
    item.revision = next_revision(db, household)
    match action.kind:
        case "item.edit":
            if at < item.changed_at:
                return "OLDER"
            item.name, item.quantity, item.note = action.name, action.quantity, action.note
            item.changed_at = at
        case "item.buy":
            # Le premier achat est conservé, même s'il arrive en second (CNF-1)
            if item.purchase_id and item.bought_at <= at:
                return "ALREADY_BOUGHT"
            _revive(db, household, item.list_id)
            item.purchase_id, item.buyer_id, item.bought_at = action.id, user.id, at
            item.deleted_at = None  # l'achat l'emporte sur la suppression (CNF-2)
        case "item.unbuy":
            if item.purchase_id != action.purchase:
                return "OTHER_PURCHASE"
            item.purchase_id = item.buyer_id = item.bought_at = None
        case "item.delete":
            if item.purchase_id != action.purchase and item.purchase_id:
                return "ALREADY_BOUGHT"
            item.deleted_at = at
        case "item.restore":
            item.deleted_at = None
            _revive(db, household, item.list_id)
    return None
