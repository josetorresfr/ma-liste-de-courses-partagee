"""Notifications des téléphones et des navigateurs (NOT-1 à NOT-6).

L'opération acceptée remplit une ligne de `notices`, dans la même transaction. Le worker compose le texte au
moment de l'envoi, d'après l'état réel : un achat annulé entre-temps n'est pas annoncé.
"""

import base64
import json
import logging
import time
import uuid
from dataclasses import dataclass
from datetime import timedelta
from functools import lru_cache
from typing import Literal
from urllib.parse import urlsplit

import httpx
import jwt
import psycopg
from cryptography.hazmat.primitives.serialization import load_pem_private_key
from sqlalchemy import delete, func, select, update
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.orm import Session

from .db import Device, Item, Member, Notice, ShoppingList, User, session_factory
from .households import now
from .settings import get_settings
from .web_push import WebPush

log = logging.getLogger("notices")
Kind = Literal["list", "item", "purchase"]
CHANNEL = "notices"
#: deux actions plus proches que cela partagent une notification (NOT-4)
TOGETHER = timedelta(minutes=2)
#: au-delà, une notification qui n'a pas pu partir n'intéresse plus personne
TOO_LATE = timedelta(hours=1)
KEEP = timedelta(days=1)
RETRY_SECONDS = 30
CHECK_SECONDS = 3600

GOOGLE = "https://oauth2.googleapis.com/token"
SCOPE = "https://www.googleapis.com/auth/firebase.messaging"


def record(db: Session, user: User, list: ShoppingList, kind: Kind, item: uuid.UUID | None = None) -> None:
    """À appeler avec le foyer verrouillé. L'heure est celle de la réception, même après une panne (HLG-3)."""
    notice = db.scalar(
        select(Notice)
        .where(Notice.author_id == user.id, Notice.list_id == list.id, Notice.kind == kind)
        .where(Notice.changed_at > now() - TOGETHER)
        .order_by(Notice.changed_at.desc())
        .limit(1)
    )
    if notice is None:
        notice = Notice(
            id=uuid.uuid4(), household_id=list.household_id, author_id=user.id, list_id=list.id, kind=kind
        )
        notice.items, notice.version = [], 0
        db.add(notice)
    if item and item not in notice.items:
        notice.items = [*notice.items, item]
    notice.version += 1
    notice.changed_at = now()
    db.flush()
    db.execute(select(func.pg_notify(CHANNEL, "")))


def texts(db: Session, notice: Notice) -> dict[str, str] | None:
    """Le texte affiché, par langue, ou None s'il n'y a plus rien à annoncer."""
    list = db.get_one(ShoppingList, notice.list_id)
    if list.deleted_at:
        return None
    who = db.get_one(User, notice.author_id).first_name
    if notice.kind == "list":
        return {
            "fr": f"{who} a créé la liste « {list.name} »",
            "en": f"{who} created the list “{list.name}”",
        }
    live = db.scalars(select(Item).where(Item.list_id == list.id, Item.deleted_at.is_(None))).all()
    concerned = [item for item in live if item.id in notice.items]
    if notice.kind == "purchase":
        concerned = [item for item in concerned if item.purchase_id and item.buyer_id == notice.author_id]
    if not concerned:
        return None
    one = concerned[0].name if len(concerned) == 1 else None
    fr, en = one or f"{len(concerned)} articles", one or f"{len(concerned)} items"
    if notice.kind == "item":
        return {"fr": f"{who} a ajouté {fr} à « {list.name} »", "en": f"{who} added {en} to “{list.name}”"}
    bought = sum(item.purchase_id is not None for item in live)
    return {
        "fr": f"{who} a acheté {fr} (« {list.name} », {bought} sur {len(live)})",
        "en": f"{who} bought {en} (“{list.name}”, {bought} of {len(live)})",
    }


@dataclass
class Target:
    """Un téléphone, ou un navigateur s'il a des clés, et la donnée qu'il reçoit."""

    token: str
    p256dh: str | None
    auth: str | None
    data: dict[str, str]


@dataclass
class Message:
    notice: uuid.UUID
    version: int
    targets: list[Target]


def pending(db: Session) -> list[Message]:
    db.execute(delete(Notice).where(Notice.changed_at < now() - KEEP))
    waiting = select(Notice).where(Notice.version > Notice.sent, Notice.changed_at > now() - TOO_LATE)
    messages = []
    for notice in db.scalars(waiting.order_by(Notice.changed_at)).all():
        words = texts(db, notice)
        wanted = {"list": User.notify_lists, "item": User.notify_items, "purchase": User.notify_purchases}
        devices = (
            select(Device, func.coalesce(User.language, Device.language, "fr"))
            .join(User, User.id == Device.user_id)
            .join(Member, Member.user_id == User.id)
            .where(Member.household_id == notice.household_id, User.id != notice.author_id)
            .where(wanted[notice.kind])
        )
        data = {
            "id": str(notice.id),
            "version": str(notice.version),
            "kind": notice.kind,
            "list": str(notice.list_id),
        }
        targets = [
            Target(
                d.token,
                d.p256dh,
                d.auth,
                data | {"user": str(d.user_id), "language": language, "text": words[language]},
            )
            for d, language in (db.execute(devices) if words else [])
        ]
        messages.append(Message(notice.id, notice.version, targets))
    return messages


class Unreachable(Exception):
    """Le service n'a pas pris le message : un nouvel essai aura lieu."""


class Firebase:
    """Envoie par l'API HTTP v1 de Firebase Cloud Messaging, avec la clé d'un compte de service."""

    def __init__(self, key: str, transport: httpx.BaseTransport | None = None) -> None:
        account = json.loads(base64.b64decode(key, validate=True))
        self._email = account["client_email"]
        self._key = load_pem_private_key(account["private_key"].encode(), None)
        self._url = f"https://fcm.googleapis.com/v1/projects/{account['project_id']}/messages:send"
        self._http = httpx.Client(transport=transport, timeout=20)
        self._token, self._until = "", 0.0

    def _access(self) -> str:
        if time.time() > self._until:
            at = int(time.time())
            claims = {"iss": self._email, "scope": SCOPE, "aud": GOOGLE, "iat": at, "exp": at + 3600}
            assertion = jwt.encode(claims, self._key, algorithm="RS256")
            grant = "urn:ietf:params:oauth:grant-type:jwt-bearer"
            answer = self._http.post(GOOGLE, data={"grant_type": grant, "assertion": assertion})
            if answer.status_code != 200:
                raise Unreachable(f"clé refusée par Google ({answer.status_code})")
            self._token, self._until = answer.json()["access_token"], at + 3000
        return self._token

    def send(self, token: str, data: dict[str, str]) -> bool:
        """Faux si ce téléphone n'existe plus."""
        # Une donnée, pas une notification toute faite : le téléphone sait ce qu'il a à l'écran (NOT-7)
        android = {"priority": "HIGH", "ttl": f"{int(KEEP.total_seconds())}s"}
        body = {"message": {"token": token, "data": data, "android": android}}
        try:
            headers = {"Authorization": f"Bearer {self._access()}"}
            answer = self._http.post(self._url, json=body, headers=headers)
        except httpx.HTTPError as e:
            raise Unreachable(type(e).__name__) from e
        if answer.status_code == 200:
            return True
        try:
            details = answer.json()["error"].get("details", [])
            codes = {detail.get("errorCode") for detail in details}
        except ValueError, KeyError, AttributeError, TypeError:
            codes = set()
        if codes & {"UNREGISTERED", "SENDER_ID_MISMATCH"}:
            return False
        if answer.status_code == 401:
            self._until = 0.0
        raise Unreachable(f"{answer.status_code} {' '.join(sorted(filter(None, codes)))}".strip())


def firebase() -> Firebase | None:
    key = get_settings().firebase_key.get_secret_value()
    try:
        return Firebase(key) if key else None
    except ValueError, KeyError, TypeError:
        # Sans le détail : il pourrait contenir un morceau de la clé
        raise SystemExit("FIREBASE_KEY n'est pas une clé de compte de service encodée en base64") from None


@lru_cache
def browsers() -> WebPush | None:
    settings = get_settings()
    key, site = settings.web_push_key.get_secret_value(), urlsplit(settings.oidc_issuer)
    try:
        return WebPush(key, f"https://{site.netloc}") if key else None
    except ValueError:
        raise SystemExit("WEB_PUSH_KEY doit contenir 32 octets en hexadécimal") from None


def _send(target: Target, firebase: Firebase | None, browsers: WebPush | None) -> bool:
    """Faux si ce téléphone ou ce navigateur n'existe plus. Un type d'envoi coupé est passé."""
    if target.p256dh is None or target.auth is None:
        return firebase is None or firebase.send(target.token, target.data)
    if browsers is None:
        return True
    try:
        ttl = int(KEEP.total_seconds())
        status = browsers.post(target.token, target.p256dh, target.auth, target.data, ttl)
    except httpx.HTTPError as e:
        raise Unreachable(type(e).__name__) from e
    if status in (404, 410):
        return False
    if status >= 300:
        raise Unreachable(f"navigateur, {status}")
    return True


def deliver(firebase: Firebase | None, browsers: WebPush | None = None) -> bool:
    """Envoie ce qui attend. Faux s'il faut réessayer. Aucun verrou n'est gardé pendant les envois."""
    with session_factory().begin() as db:
        messages = pending(db)
    complete = True
    for message in messages:
        gone, failed = [], None
        for target in message.targets:
            try:
                if not _send(target, firebase, browsers):
                    gone.append(target.token)
            except Unreachable as e:
                failed = e
        with session_factory().begin() as db:
            db.execute(delete(Device).where(Device.token.in_(gone)))
            if failed is None:
                # Une action arrivée pendant l'envoi a augmenté `version` : elle repart au tour suivant
                sent = update(Notice).where(Notice.id == message.notice).values(sent=message.version)
                db.execute(sent)
        if failed:
            # Un nouvel essai remplace la même notification sur les appareils déjà servis, sans sonner
            log.warning("notification non envoyée : %s", failed)
            complete = False
    return complete


def run() -> None:
    phones, web = firebase(), browsers()
    if phones is None and web is None:
        log.info("notifications coupées : FIREBASE_KEY et WEB_PUSH_KEY sont vides")
        while True:
            time.sleep(CHECK_SECONDS)
            with session_factory().begin() as db:
                pending(db)  # efface les plus anciennes
    address = get_settings().database_url.replace("postgresql+psycopg://", "postgresql://")
    while True:
        try:
            with psycopg.connect(address, autocommit=True) as connection:
                connection.execute(f"LISTEN {CHANNEL}")
                served = [name for name, sender in (("téléphones", phones), ("navigateurs", web)) if sender]
                log.info("notifications prêtes : %s", ", ".join(served))
                while True:
                    wait = CHECK_SECONDS if deliver(phones, web) else RETRY_SECONDS
                    for _ in connection.notifies(timeout=wait, stop_after=1):
                        pass
        except (psycopg.Error, SQLAlchemyError) as e:
            log.warning("écoute de la base interrompue : %s", type(e).__name__)
            time.sleep(5)
