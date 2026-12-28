"""Suppression, dans Keycloak, du compte de la personne connectée (CPT-5).

Le compte est toujours celui du jeton vérifié, jamais un compte nommé par l'appelant.
"""

import logging
from functools import lru_cache

import httpx

from .errors import ApiError
from .settings import Settings, get_settings

log = logging.getLogger(__name__)


class Accounts:
    def __init__(self, settings: Settings, transport: httpx.BaseTransport | None = None) -> None:
        realm = settings.oidc_issuer.rsplit("/", 1)[1]
        self._token_path = f"/realms/{realm}/protocol/openid-connect/token"
        self._users = f"/admin/realms/{realm}/users"
        self._form = {
            "grant_type": "client_credentials",
            "client_id": settings.account_client_id,
            "client_secret": settings.account_client_secret.get_secret_value(),
        }
        self._http = httpx.Client(base_url=settings.keycloak_url, timeout=10, transport=transport)

    def delete(self, sub: str) -> None:
        try:
            answer = self._http.post(self._token_path, data=self._form)
            answer.raise_for_status()
            headers = {"Authorization": f"Bearer {answer.json()['access_token']}"}
            answer = self._http.delete(f"{self._users}/{sub}", headers=headers)
            if answer.status_code != 404:  # déjà supprimé : rien à faire
                answer.raise_for_status()
        except httpx.HTTPError as e:
            log.error("suppression refusée par Keycloak : %s", type(e).__name__)
            raise ApiError(503, "IDENTITY_UNAVAILABLE") from e


@lru_cache
def get_accounts() -> Accounts:
    return Accounts(get_settings())
