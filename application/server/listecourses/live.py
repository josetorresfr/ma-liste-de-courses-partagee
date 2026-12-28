"""Mise à jour en direct (GEN-1). Le flux dit seulement « il y a du nouveau » : le téléphone passe ensuite par
/changes. Une coupure ne fait donc rien perdre."""

import asyncio
import contextlib
import logging
import time
import uuid
from collections.abc import AsyncIterator

import psycopg
from fastapi import APIRouter
from fastapi.responses import StreamingResponse

from . import households
from .deps import Claims, CurrentUser, Db
from .settings import get_settings

log = logging.getLogger(__name__)
router = APIRouter()
#: en deçà des délais des proxys, et assez pour remarquer un téléphone parti
PING_SECONDS = 25


class Broker:
    """Une seule connexion à PostgreSQL écoute pour tous les téléphones."""

    def __init__(self) -> None:
        self._waiting: dict[uuid.UUID, set[asyncio.Event]] = {}

    @contextlib.asynccontextmanager
    async def listening(self) -> AsyncIterator[None]:
        task = asyncio.create_task(self._listen())
        try:
            yield
        finally:
            task.cancel()
            with contextlib.suppress(asyncio.CancelledError):
                await task

    async def _listen(self) -> None:
        address = get_settings().database_url.replace("postgresql+psycopg://", "postgresql://")
        while True:
            try:
                async with await psycopg.AsyncConnection.connect(address, autocommit=True) as connection:
                    await connection.execute(f"LISTEN {households.CHANNEL}")
                    # Des annonces ont pu être manquées pendant la coupure
                    for household in list(self._waiting):
                        self._wake(household)
                    async for notice in connection.notifies():
                        self._wake(uuid.UUID(notice.payload))
            except psycopg.Error as e:
                log.warning("écoute de la base interrompue : %s", type(e).__name__)
            await asyncio.sleep(2)

    def _wake(self, household: uuid.UUID) -> None:
        for event in self._waiting.get(household, ()):
            event.set()

    async def stream(self, household: uuid.UUID, until: float) -> AsyncIterator[str]:
        event = asyncio.Event()
        event.set()  # une première annonce : le téléphone se met à jour en arrivant
        self._waiting.setdefault(household, set()).add(event)
        try:
            while (left := until - time.time()) > 0:
                try:
                    await asyncio.wait_for(event.wait(), min(PING_SECONDS, left))
                    event.clear()
                    yield "data: changed\n\n"
                except TimeoutError:
                    yield ": ping\n\n"
        finally:
            self._waiting[household].discard(event)
            if not self._waiting[household]:
                del self._waiting[household]


broker = Broker()


@router.get("/events")
def events(db: Db, user: CurrentUser, claims: Claims) -> StreamingResponse:
    household = households.required(households.of(db, user))
    # Le flux finit avec le jeton : le téléphone revient avec un nouveau, et ses droits sont revérifiés
    return StreamingResponse(
        broker.stream(household.id, claims["exp"]),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-store", "X-Accel-Buffering": "no"},
    )
