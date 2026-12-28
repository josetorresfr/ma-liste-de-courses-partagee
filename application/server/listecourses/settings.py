from functools import lru_cache

from pydantic import SecretStr
from pydantic_settings import BaseSettings


class Settings(BaseSettings):
    """Lus dans l'environnement ; une valeur absente arrête le démarrage en donnant son nom."""

    database_url: str
    #: adresse publique du realm, telle qu'écrite dans les jetons (`iss`)
    oidc_issuer: str
    #: clés de signature, lues à l'intérieur du réseau Docker
    oidc_jwks_url: str
    oidc_audience: str = "listecourses-api"
    oidc_android_client_id: str = "listecourses-android"
    #: Keycloak à l'intérieur du réseau Docker, et le client qui supprime les comptes
    keycloak_url: str
    account_client_id: str = "listecourses-account"
    account_client_secret: SecretStr
    #: à couper une fois le foyer créé : seules les personnes invitées peuvent alors entrer
    allow_new_households: bool = True
    #: régions de Geofabrik, séparées par des virgules : leurs magasins sont copiés sur les téléphones (REC-2)
    store_regions: str = "ile-de-france"
    #: régions cherchées seulement sur ce serveur, quand un téléphone est ailleurs (REC-3)
    store_regions_online: str = ""
    #: clé du compte de service Firebase, en base64. Vide : aucune notification. Seul le worker la reçoit
    firebase_key: SecretStr = SecretStr("")
    #: clé des notifications des navigateurs : 32 octets en hexadécimal. Vide : aucune
    web_push_key: SecretStr = SecretStr("")


@lru_cache
def get_settings() -> Settings:
    return Settings()
