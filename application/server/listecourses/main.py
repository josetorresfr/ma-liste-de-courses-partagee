import logging
import uuid
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import datetime
from typing import Annotated, Literal

from fastapi import APIRouter, Depends, FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, StringConstraints, model_validator
from sqlalchemy import delete, text

from . import households, lists_api, live, notices, stores, web_push
from .accounts import Accounts, get_accounts
from .db import Device, Household, User
from .deps import Claims, CurrentUser, Db
from .errors import ApiError
from .settings import Settings, get_settings

logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s %(message)s")
logging.getLogger("httpx").setLevel(logging.WARNING)

router = APIRouter()
Name = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=50)]
Language = Literal["fr", "en"]


class ServerInfo(BaseModel):
    product: Literal["listecourses"] = "listecourses"
    issuer: str
    android_client_id: str
    #: à donner au navigateur qui accepte les notifications ; absente si elles sont coupées
    web_push_key: str | None


class MemberOut(BaseModel):
    id: uuid.UUID
    first_name: str
    administrator: bool


class HouseholdOut(BaseModel):
    id: uuid.UUID
    name: str
    members: list[MemberOut]


class Notifications(BaseModel):
    lists: bool
    items: bool
    purchases: bool


class Me(BaseModel):
    id: uuid.UUID
    first_name: str
    #: absente tant que la personne n'a pas choisi : chaque appareil garde la sienne
    language: Language | None
    notifications: Notifications
    household: HouseholdOut | None


class Input(BaseModel):
    model_config = ConfigDict(extra="forbid")


class HouseholdIn(Input):
    name: Name


class JoinIn(Input):
    code: Annotated[str, StringConstraints(max_length=40)]


class AdministratorIn(Input):
    member_id: uuid.UUID


class LanguageIn(Input):
    language: Language


class PreferencesIn(Input):
    """Un réglage absent ne change pas."""

    lists: bool | None = None
    items: bool | None = None
    purchases: bool | None = None


class DeviceIn(Input):
    """Un téléphone donne son jeton Firebase ; un navigateur, son adresse et ses deux clés."""

    token: Annotated[str, StringConstraints(min_length=1, max_length=4096)]
    p256dh: Annotated[str, StringConstraints(max_length=100)] | None = None
    auth: Annotated[str, StringConstraints(max_length=40)] | None = None
    language: Language | None = None

    @model_validator(mode="after")
    def _browser(self) -> DeviceIn:
        if self.p256dh is None and self.auth is None:
            return self
        if not web_push.known(self.token):
            raise ValueError("service inconnu")
        web_push.check(self.p256dh or "", self.auth or "")
        return self


class InvitationOut(BaseModel):
    code: str
    expires_at: datetime


def _household(db: Db, household: Household) -> HouseholdOut:
    people = [
        MemberOut(id=u.id, first_name=u.first_name, administrator=u.id == household.administrator_id)
        for u in households.members(db, household)
    ]
    return HouseholdOut(id=household.id, name=household.name, members=people)


def _me(db: Db, user: User) -> Me:
    household = households.of(db, user)
    wanted = Notifications(lists=user.notify_lists, items=user.notify_items, purchases=user.notify_purchases)
    home = household and _household(db, household)
    return Me(
        id=user.id,
        first_name=user.first_name,
        language=user.language,
        notifications=wanted,
        household=home,
    )


@router.get("/health", include_in_schema=False)
def health(db: Db) -> dict[str, str]:
    db.execute(text("SELECT 1"))
    return {"status": "ok"}


@router.get("/server")
def server(settings: Settings = Depends(get_settings)) -> ServerInfo:
    """Publique : dit à l'application où se connecter."""
    browsers = notices.browsers()
    return ServerInfo(
        issuer=settings.oidc_issuer,
        android_client_id=settings.oidc_android_client_id,
        web_push_key=browsers and browsers.public_key,
    )


@router.get("/me")
def get_me(db: Db, user: CurrentUser) -> Me:
    return _me(db, user)


@router.patch("/me")
def set_language(body: LanguageIn, db: Db, user: CurrentUser) -> Me:
    user.language = body.language
    db.flush()
    return _me(db, user)


@router.patch("/me/notifications")
def set_preferences(body: PreferencesIn, db: Db, user: CurrentUser) -> Me:
    for name, value in body.model_dump(exclude_none=True).items():
        setattr(user, f"notify_{name}", value)
    db.flush()
    return _me(db, user)


@router.put("/devices/{id}", status_code=204)
def put_device(id: uuid.UUID, body: DeviceIn, db: Db, user: CurrentUser) -> None:
    """L'appareil accepte les notifications. Il n'appartient qu'à la dernière personne connectée."""
    db.execute(delete(Device).where((Device.id == id) | (Device.token == body.token)))
    db.add(Device(id=id, user_id=user.id, **body.model_dump()))


@router.delete("/devices/{id}", status_code=204)
def delete_device(id: uuid.UUID, db: Db, user: CurrentUser) -> None:
    db.execute(delete(Device).where(Device.id == id, Device.user_id == user.id))


@router.delete("/me", status_code=204)
def delete_me(db: Db, user: CurrentUser, claims: Claims, accounts: Accounts = Depends(get_accounts)) -> None:
    households.forget(db, user)
    # En dernier : si Keycloak refuse, rien n'est effacé ici non plus
    accounts.delete(claims["sub"])


@router.post("/household", status_code=201)
def create_household(
    body: HouseholdIn, db: Db, user: CurrentUser, settings: Settings = Depends(get_settings)
) -> HouseholdOut:
    return _household(db, households.create(db, user, body.name, settings.allow_new_households))


@router.patch("/household")
def rename_household(body: HouseholdIn, db: Db, user: CurrentUser) -> HouseholdOut:
    household = households.administered(db, user)
    household.name = body.name
    households.next_revision(db, household)
    return _household(db, household)


@router.post("/household/invitations", status_code=201)
def invite(db: Db, user: CurrentUser) -> InvitationOut:
    code, expires_at = households.invite(db, user)
    return InvitationOut(code=code, expires_at=expires_at)


@router.post("/household/join")
def join(body: JoinIn, db: Db, user: CurrentUser) -> HouseholdOut:
    return _household(db, households.join(db, user, body.code))


@router.delete("/household/members/{id}", status_code=204)
def remove_member(id: uuid.UUID, db: Db, user: CurrentUser) -> None:
    households.remove(db, user, id)


@router.put("/household/administrator")
def appoint(body: AdministratorIn, db: Db, user: CurrentUser) -> HouseholdOut:
    return _household(db, households.appoint(db, user, body.member_id))


def _api_error(_: Request, e: ApiError) -> JSONResponse:
    return JSONResponse({"code": e.code}, e.status, e.headers)


def _invalid_request(_: Request, e: RequestValidationError) -> JSONResponse:
    fields = [".".join(map(str, x["loc"])) for x in e.errors()]
    return JSONResponse({"code": "INVALID_REQUEST", "fields": fields}, 422)


def create_app() -> FastAPI:
    get_settings()  # échouer maintenant, pas à la première demande

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        async with live.broker.listening():
            yield

    app = FastAPI(
        title="Ma liste de courses", lifespan=lifespan, openapi_url=None, docs_url=None, redoc_url=None
    )
    app.add_exception_handler(ApiError, _api_error)
    app.add_exception_handler(RequestValidationError, _invalid_request)
    app.include_router(router, prefix="/api/v1")
    app.include_router(lists_api.router, prefix="/api/v1")
    app.include_router(live.router, prefix="/api/v1")
    app.include_router(stores.router, prefix="/api/v1")
    return app
