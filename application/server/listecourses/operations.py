"""Les actions sur les listes et les articles, et les règles qui départagent deux téléphones (CNF-1 à CNF-7).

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

from . import notices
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


class Shop(BaseModel):
    """Un magasin : une enseigne ou un nom, et une commune (MAG-8)."""

    model_config = ConfigDict(extra="ignore", from_attributes=True)
    #: absent s'il a été saisi à la main
    id: _optional(40) = None
    brand: Annotated[str, StringConstraints(pattern=r"^Q\d{1,12}$")] | None = None
    name: _text(80)
    commune: _optional(80) = None
    address: _optional(200) = None


class PlaceItem(Action):
    kind: Literal["item.store"]
    #: l'achat concerné
    purchase: uuid.UUID
    #: absent : « Magasin non précisé »
    store: Shop | None
    manual: bool


AnyAction = Annotated[
    NameList | ChangeList | DeleteList | AddItem | EditItem | ChangeItem | SeenItem | PlaceItem,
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
        notices.record(db, user, new, "list")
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
            found.archived_at, found.archived_auto = found.archived_at or at, False
        case "list.reopen":
            found.archived_at, found.archived_auto = None, False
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


def _settle(db: Session, household: Household, item: Item, finishing: bool, at: datetime) -> None:
    """Classe la liste dont tout est acheté (LIS-4), la rouvre si un article est à acheter (LIS-8).

    `finishing` : l'article était à acheter et ne l'est plus. Une liste réactivée à la main reste ouverte.
    """
    parent = db.get_one(ShoppingList, item.list_id)
    if item.purchase_id is None and item.deleted_at is None:
        if not parent.archived_auto:
            return
        parent.archived_at, parent.archived_auto = None, False
    else:
        if not finishing or parent.archived_at or parent.deleted_at:
            return
        db.flush()
        live = [Item.list_id == parent.id, Item.deleted_at.is_(None)]
        if db.scalar(select(exists().where(*live, Item.purchase_id.is_(None)))):
            return
        if not db.scalar(select(exists().where(*live))):
            return  # Une liste vide n'est jamais classée
        parent.archived_at, parent.archived_auto = at, True
    parent.revision = next_revision(db, household)


def _place(item: Item, shop: Shop | None, manual: bool, at: datetime | None) -> None:
    for name in Shop.model_fields:
        setattr(item, f"store_{name}", getattr(shop, name, None))
    item.store_manual, item.store_at = manual, at


def shop_of(item: Item) -> Shop | None:
    if item.store_name is None:
        return None
    return Shop(**{name: getattr(item, f"store_{name}") for name in Shop.model_fields})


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
        _settle(db, household, item, False, at)
        notices.record(db, user, parent, "item", item.id)
        return None
    if item is None or item.household_id != household.id:
        return "NOT_FOUND"
    item.revision = next_revision(db, household)
    finishing = False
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
            finishing = item.purchase_id is None
            item.purchase_id, item.buyer_id, item.bought_at = action.id, user.id, at
            _place(item, None, False, None)  # le magasin était celui de l'autre achat
            item.deleted_at = None  # l'achat l'emporte sur la suppression (CNF-2)
            notices.record(db, user, db.get_one(ShoppingList, item.list_id), "purchase", item.id)
        case "item.unbuy":
            if item.purchase_id != action.purchase:
                return "OTHER_PURCHASE"
            item.purchase_id = item.buyer_id = item.bought_at = None
            _place(item, None, False, None)
        case "item.store":
            if item.purchase_id != action.purchase:
                return "OTHER_PURCHASE"
            # Un choix à la main l'emporte toujours ; entre deux choix, le plus récent (CNF-7)
            if item.store_manual and (not action.manual or at < item.store_at):
                return "OLDER"
            _place(item, action.store, action.manual, at)
        case "item.delete":
            if item.purchase_id != action.purchase and item.purchase_id:
                return "ALREADY_BOUGHT"
            finishing = item.purchase_id is None and item.deleted_at is None
            item.deleted_at = at
        case "item.restore":
            item.deleted_at = None
            _revive(db, household, item.list_id)
    _settle(db, household, item, finishing, at)
    return None
