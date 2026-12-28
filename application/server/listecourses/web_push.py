"""Notifications des navigateurs, par le standard Web Push.

Le texte est chiffré pour le navigateur (RFC 8291) : le service qui le transporte ne peut pas le lire. Le
serveur se présente avec sa propre clé (VAPID, RFC 8292).
"""

import base64
import json
import os
import time
from functools import cached_property
from urllib.parse import urlsplit

import httpx
import jwt
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

CURVE = ec.SECP256R1()
#: les services de Chrome, Firefox, Safari et Edge. Toute autre adresse ferait écrire le serveur n'importe où
SERVICES = ("fcm.googleapis.com", ".push.services.mozilla.com", ".push.apple.com", ".notify.windows.com")


def encode(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode()


def decode(text: str) -> bytes:
    return base64.b64decode(text + "=" * (-len(text) % 4), altchars=b"-_", validate=True)


def known(endpoint: str) -> bool:
    try:
        url = urlsplit(endpoint)
        host, plain = url.hostname or "", url.port is None and url.username is None
    except ValueError:
        return False
    named = any(host.endswith(s) if s.startswith(".") else host == s for s in SERVICES)
    return url.scheme == "https" and plain and named


def check(p256dh: str, auth: str) -> None:
    """Lève ValueError si ce ne sont pas les clés d'un navigateur."""
    ec.EllipticCurvePublicKey.from_encoded_point(CURVE, decode(p256dh))
    if len(decode(auth)) != 16:
        raise ValueError("auth")


def _point(key: ec.EllipticCurvePublicKey) -> bytes:
    return key.public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)


def _derive(salt: bytes, secret: bytes, info: bytes, size: int) -> bytes:
    return HKDF(hashes.SHA256(), size, salt, info).derive(secret)


def encrypt(message: bytes, p256dh: str, auth: str) -> bytes:
    theirs = decode(p256dh)
    mine = ec.generate_private_key(CURVE)
    point, salt = _point(mine.public_key()), os.urandom(16)
    shared = mine.exchange(ec.ECDH(), ec.EllipticCurvePublicKey.from_encoded_point(CURVE, theirs))
    secret = _derive(decode(auth), shared, b"WebPush: info\0" + theirs + point, 32)
    key = _derive(salt, secret, b"Content-Encoding: aes128gcm\0", 16)
    nonce = _derive(salt, secret, b"Content-Encoding: nonce\0", 12)
    header = salt + (4096).to_bytes(4) + bytes([len(point)]) + point
    return header + AESGCM(key).encrypt(nonce, message + b"\2", None)


class WebPush:
    """`key` : 32 octets en hexadécimal. `contact` : l'adresse du site, demandée par les services."""

    def __init__(self, key: str, contact: str, transport: httpx.BaseTransport | None = None) -> None:
        self._key = ec.derive_private_key(int(key, 16), CURVE)
        self._contact = contact
        self._http = httpx.Client(transport=transport, timeout=20)

    @cached_property
    def public_key(self) -> str:
        return encode(_point(self._key.public_key()))

    def post(self, endpoint: str, p256dh: str, auth: str, data: dict[str, str], ttl: int) -> int:
        """Renvoie le code de la réponse. Lève httpx.HTTPError sans réseau."""
        url = urlsplit(endpoint)
        claims = {
            "aud": f"{url.scheme}://{url.netloc}",
            "exp": int(time.time()) + 3600,
            "sub": self._contact,
        }
        headers = {
            "Authorization": f"vapid t={jwt.encode(claims, self._key, 'ES256')}, k={self.public_key}",
            "Content-Encoding": "aes128gcm",
            "TTL": str(ttl),
            "Urgency": "high",
        }
        body = encrypt(json.dumps(data).encode(), p256dh, auth)
        return self._http.post(endpoint, content=body, headers=headers).status_code
