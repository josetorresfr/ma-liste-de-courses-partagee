import logging
import uuid
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import datetime
from typing import Annotated, Literal

from fastapi import APIRouter, Depends, FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, StringConstraints
from sqlalchemy import text

from . import households, lists_api, live, stores
from .accounts import Accounts, get_accounts
from .db import Household, User
from .deps import Claims, CurrentUser, Db
from .errors import ApiError
from .settings import Settings, get_settings

logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s %(message)s")
logging.getLogger("httpx").setLevel(logging.WARNING)

router = APIRouter()
Name = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=50)]


class ServerInfo(BaseModel):
    product: Literal["listecourses"] = "listecourses"
    issuer: str
    android_client_id: str


class MemberOut(BaseModel):
    id: uuid.UUID
    first_name: str
    administrator: bool


class HouseholdOut(BaseModel):
    id: uuid.UUID
    name: str
    members: list[MemberOut]


class Me(BaseModel):
    id: uuid.UUID
    first_name: str
    household: HouseholdOut | None


class Input(BaseModel):
    model_config = ConfigDict(extra="forbid")


class HouseholdIn(Input):
    name: Name


class JoinIn(Input):
    code: Annotated[str, StringConstraints(max_length=40)]


class AdministratorIn(Input):
    member_id: uuid.UUID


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
    return Me(id=user.id, first_name=user.first_name, household=household and _household(db, household))


@router.get("/health", include_in_schema=False)
def health(db: Db) -> dict[str, str]:
    db.execute(text("SELECT 1"))
    return {"status": "ok"}


@router.get("/server")
def server(settings: Settings = Depends(get_settings)) -> ServerInfo:
    """Publique : dit à l'application où se connecter."""
    return ServerInfo(issuer=settings.oidc_issuer, android_client_id=settings.oidc_android_client_id)


@router.get("/me")
def get_me(db: Db, user: CurrentUser) -> Me:
    return _me(db, user)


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
