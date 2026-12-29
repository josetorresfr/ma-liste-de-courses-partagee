"""Les règles du foyer. Un changement verrouille d'abord la personne, puis le foyer : deux demandes
simultanées passent l'une après l'autre."""

import secrets
import uuid
from datetime import UTC, datetime, timedelta

from sqlalchemy import func, select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.orm import Session

from .db import Household, Invitation, Item, Member, User
from .errors import ApiError

INVITATION_LIFE = timedelta(hours=1)
CODE_LENGTH = 4
#: un code court se devine : peu de codes à la fois, et peu d'essais par personne et par heure
MAX_INVITATIONS = 10
MAX_FAILURES = 5
#: canal PostgreSQL des changements, écouté par live.py
CHANNEL = "households"


def now() -> datetime:
    return datetime.now(UTC)


def next_revision(db: Session, household: Household) -> int:
    """Numérote un changement. Les téléphones à l'écoute sont prévenus à la fin de la transaction."""
    household.revision += 1
    db.execute(select(func.pg_notify(CHANNEL, str(household.id))))
    return household.revision


def lock(db: Session, user: User) -> Household | None:
    """Le foyer de la personne, verrouillé jusqu'à la fin de la demande."""
    db.refresh(user, with_for_update=True)
    mine = select(Member.household_id).where(Member.user_id == user.id).scalar_subquery()
    household = db.scalar(select(Household).where(Household.id == mine).with_for_update())
    # Relu après le verrou : la personne a pu être retirée pendant l'attente
    if household and db.scalar(select(Member.household_id).where(Member.user_id == user.id)) is None:
        return None
    return household


def of(db: Session, user: User) -> Household | None:
    return db.scalar(select(Household).join(Member).where(Member.user_id == user.id))


def members(db: Session, household: Household) -> list[User]:
    query = select(User).join(Member).where(Member.household_id == household.id)
    return list(db.scalars(query.order_by(Member.joined_at, User.id)))


def required(household: Household | None) -> Household:
    if household is None:
        raise ApiError(409, "NO_HOUSEHOLD")
    return household


def administered(db: Session, user: User) -> Household:
    household = required(lock(db, user))
    if household.administrator_id != user.id:
        raise ApiError(403, "ADMINISTRATOR_ONLY")
    return household


def create(db: Session, user: User, name: str, allowed: bool) -> Household:
    if lock(db, user):
        raise ApiError(409, "ALREADY_IN_HOUSEHOLD")
    if not allowed:
        raise ApiError(403, "HOUSEHOLDS_CLOSED")
    household = Household(name=name, administrator_id=user.id)
    db.add(household)
    db.flush()
    db.add(Member(user_id=user.id, household_id=household.id))
    db.flush()
    return household


def invite(db: Session, user: User) -> tuple[str, datetime]:
    household = administered(db, user)
    at = now()
    recent = select(func.count()).where(Invitation.household_id == household.id, Invitation.expires_at > at)
    if db.scalar(recent) >= MAX_INVITATIONS:
        raise ApiError(403, "TOO_MANY_ATTEMPTS")
    values = {"household_id": household.id, "expires_at": at + INVITATION_LIFE, "used_at": None}
    while True:
        code = f"{secrets.randbelow(10**CODE_LENGTH):0{CODE_LENGTH}}"
        # Un code encore valable, même utilisé, n'est pas redonné : on en tire un autre
        given = insert(Invitation).values(code=code, **values)
        given = given.on_conflict_do_update(
            index_elements=[Invitation.code], set_=values, where=Invitation.expires_at <= at
        )
        if db.scalar(given.returning(Invitation.code)):
            return code, at + INVITATION_LIFE


def join(db: Session, user: User, code: str) -> Household:
    if lock(db, user):
        raise ApiError(409, "ALREADY_IN_HOUSEHOLD")
    if user.join_failed_at is None or user.join_failed_at <= now() - INVITATION_LIFE:
        user.join_failures, user.join_failed_at = 0, None
    if user.join_failures >= MAX_FAILURES:
        raise ApiError(403, "TOO_MANY_ATTEMPTS")
    # Les espaces et les tirets saisis par la personne sont sans importance
    digits = "".join(c for c in code if c.isalnum())
    invitation = db.scalar(select(Invitation).where(Invitation.code == digits).with_for_update())
    # La même réponse dans tous les cas : elle ne dit pas si un code a existé
    if invitation is None or invitation.used_at or invitation.expires_at <= now():
        user.join_failures += 1
        user.join_failed_at = user.join_failed_at or now()
        db.commit()  # l'erreur annulerait le compte des essais
        raise ApiError(404, "INVITATION_INVALID")
    invitation.used_at = now()
    db.add(Member(user_id=user.id, household_id=invitation.household_id))
    db.flush()
    household = db.get_one(Household, invitation.household_id, with_for_update=True)
    next_revision(db, household)
    return household


def _member(db: Session, household: Household, id: uuid.UUID) -> Member:
    member = db.scalar(select(Member).where(Member.user_id == id, Member.household_id == household.id))
    if member is None:
        raise ApiError(404, "NOT_FOUND")
    return member


def remove(db: Session, user: User, id: uuid.UUID) -> None:
    """Quitter le foyer, ou en retirer quelqu'un d'autre pour l'administrateur."""
    household = required(lock(db, user)) if id == user.id else administered(db, user)
    if id == household.administrator_id:
        raise ApiError(409, "ADMINISTRATOR_MUST_STAY")
    db.delete(_member(db, household, id))
    next_revision(db, household)


def appoint(db: Session, user: User, id: uuid.UUID) -> Household:
    household = administered(db, user)
    household.administrator_id = _member(db, household, id).user_id
    next_revision(db, household)
    return household


def forget(db: Session, user: User) -> None:
    """Suppression du compte. Un administrateur seul emporte son foyer ; sinon, il désigne quelqu'un avant."""
    household = lock(db, user)
    if household and household.administrator_id == user.id:
        count = select(func.count()).select_from(Member).where(Member.household_id == household.id)
        if db.scalar(count) > 1:
            raise ApiError(409, "ADMINISTRATOR_MUST_STAY")
        db.delete(household)
        db.flush()
    elif household:
        # Ses achats deviennent ceux d'un « Ancien membre » : les téléphones doivent les recevoir à nouveau
        for item in db.scalars(
            select(Item).where(Item.household_id == household.id, Item.buyer_id == user.id)
        ):
            item.revision = next_revision(db, household)
        next_revision(db, household)
        db.flush()
    db.delete(user)
    db.flush()
