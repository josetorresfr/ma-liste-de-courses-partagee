import uuid
from collections.abc import Iterator
from datetime import datetime
from functools import lru_cache

from sqlalchemy import (
    BigInteger,
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    String,
    Uuid,
    create_engine,
    func,
)
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.orm import DeclarativeBase, Mapped, Session, mapped_column, sessionmaker

from .settings import get_settings


class Base(DeclarativeBase):
    type_annotation_map = {datetime: DateTime(timezone=True)}


class User(Base):
    """Lien avec un compte Keycloak. Ni e-mail ni mot de passe ici."""

    __tablename__ = "users"
    __table_args__ = (CheckConstraint("language IN ('fr', 'en')", name="users_language_check"),)

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True, server_default=func.gen_random_uuid())
    sub: Mapped[str] = mapped_column(String(255), unique=True)
    #: visible par les autres membres du foyer
    first_name: Mapped[str]
    #: vide : celle de chaque appareil
    language: Mapped[str | None] = mapped_column(String(2))
    #: notifications voulues, par type (NOT-6)
    notify_lists: Mapped[bool] = mapped_column(server_default="true")
    notify_items: Mapped[bool] = mapped_column(server_default="true")
    notify_purchases: Mapped[bool] = mapped_column(server_default="true")
    #: codes d'invitation refusés depuis `join_failed_at`, le premier de l'heure en cours
    join_failures: Mapped[int] = mapped_column(server_default="0")
    join_failed_at: Mapped[datetime | None]
    created_at: Mapped[datetime] = mapped_column(server_default=func.now())


class Household(Base):
    __tablename__ = "households"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True, server_default=func.gen_random_uuid())
    name: Mapped[str]
    administrator_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"))
    #: numéro du dernier changement, pour la synchronisation
    revision: Mapped[int] = mapped_column(BigInteger, server_default="0")
    created_at: Mapped[datetime] = mapped_column(server_default=func.now())


class Member(Base):
    """La clé est la personne : elle n'appartient qu'à un foyer (FOY-3)."""

    __tablename__ = "members"

    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    household_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("households.id", ondelete="CASCADE"), index=True
    )
    joined_at: Mapped[datetime] = mapped_column(server_default=func.now())


class Invitation(Base):
    """Un code utilisé garde sa ligne jusqu'à son expiration : il n'est pas redonné pendant ce temps."""

    __tablename__ = "invitations"

    code: Mapped[str] = mapped_column(String(4), primary_key=True)
    household_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("households.id", ondelete="CASCADE"), index=True
    )
    expires_at: Mapped[datetime]
    used_at: Mapped[datetime | None]


class ShoppingList(Base):
    """Une liste supprimée garde sa ligne : un téléphone resté hors ligne peut encore la rétablir (CNF-5)."""

    __tablename__ = "lists"
    __table_args__ = (Index("lists_revision", "household_id", "revision"),)

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    household_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("households.id", ondelete="CASCADE"))
    name: Mapped[str]
    author_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("users.id", ondelete="SET NULL"))
    created_at: Mapped[datetime]
    #: date du dernier changement de nom
    changed_at: Mapped[datetime]
    archived_at: Mapped[datetime | None]
    #: classée parce que tout était acheté, et non par une personne (LIS-8)
    archived_auto: Mapped[bool] = mapped_column(server_default="false")
    deleted_at: Mapped[datetime | None]
    revision: Mapped[int] = mapped_column(BigInteger)


class Item(Base):
    __tablename__ = "items"
    __table_args__ = (Index("items_revision", "household_id", "revision"),)

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    household_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("households.id", ondelete="CASCADE"))
    list_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("lists.id", ondelete="CASCADE"), index=True)
    name: Mapped[str]
    quantity: Mapped[str | None]
    note: Mapped[str | None]
    author_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("users.id", ondelete="SET NULL"))
    created_at: Mapped[datetime]
    #: date du dernier changement du nom, de la quantité ou de la note
    changed_at: Mapped[datetime]
    deleted_at: Mapped[datetime | None]
    #: l'opération d'achat : acheté si elle est présente. Une annulation la nomme
    purchase_id: Mapped[uuid.UUID | None]
    buyer_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("users.id", ondelete="SET NULL"))
    bought_at: Mapped[datetime | None]
    #: le magasin de cet achat, recopié ici : l'historique reste exact s'il ferme (MAG-8)
    store_id: Mapped[str | None]
    store_brand: Mapped[str | None]
    store_name: Mapped[str | None]
    store_commune: Mapped[str | None]
    store_address: Mapped[str | None]
    #: choisi par une personne, et non reconnu par le téléphone (CNF-7)
    store_manual: Mapped[bool] = mapped_column(server_default="false")
    store_at: Mapped[datetime | None]
    revision: Mapped[int] = mapped_column(BigInteger)


class Operation(Base):
    """Les opérations déjà traitées : reçue deux fois, une opération n'est appliquée qu'une fois."""

    __tablename__ = "operations"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    household_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("households.id", ondelete="CASCADE"), index=True
    )
    #: vide si elle a été appliquée, sinon la raison
    code: Mapped[str | None]
    received_at: Mapped[datetime] = mapped_column(server_default=func.now())


class Device(Base):
    """Un téléphone ou un navigateur qui accepte les notifications. Il choisit son identifiant."""

    __tablename__ = "devices"
    __table_args__ = (CheckConstraint("language IN ('fr', 'en')", name="devices_language_check"),)

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    #: donné par Firebase ; pour un navigateur, l'adresse où lui écrire
    token: Mapped[str] = mapped_column(unique=True)
    #: les clés d'un navigateur, absentes pour un téléphone
    p256dh: Mapped[str | None]
    auth: Mapped[str | None]
    #: celle de ses notifications, si la personne n'en a pas choisi
    language: Mapped[str | None] = mapped_column(String(2))
    updated_at: Mapped[datetime] = mapped_column(server_default=func.now())


class Notice(Base):
    """Une notification, et les actions rapprochées qu'elle réunit (NOT-4). Effacée après un jour."""

    __tablename__ = "notices"
    __table_args__ = (Index("notices_group", "author_id", "list_id", "kind"),)

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    household_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("households.id", ondelete="CASCADE"))
    author_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    list_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("lists.id", ondelete="CASCADE"))
    #: « list », « item » ou « purchase »
    kind: Mapped[str]
    items: Mapped[list[uuid.UUID]] = mapped_column(ARRAY(Uuid))
    #: augmente à chaque action ; à envoyer tant que `sent` est en retard
    version: Mapped[int]
    sent: Mapped[int] = mapped_column(server_default="0")
    changed_at: Mapped[datetime]


class Store(Base):
    """Un magasin du répertoire, tiré d'OpenStreetMap. Remplacé en entier à chaque import."""

    __tablename__ = "stores"
    __table_args__ = (Index("stores_position", "lat", "lon"),)

    #: « n123 » pour un point d'OpenStreetMap, « w123 » pour un bâtiment
    id: Mapped[str] = mapped_column(primary_key=True)
    brand: Mapped[str | None]
    name: Mapped[str]
    commune: Mapped[str | None]
    address: Mapped[str | None]
    lat: Mapped[float]
    lon: Mapped[float]
    radius: Mapped[int]


class Directory(Base):
    """Une ligne au plus : le dernier import, et le fichier préparé pour les téléphones."""

    __tablename__ = "directory"

    one: Mapped[bool] = mapped_column(primary_key=True, server_default="true")
    #: réglages qui ont servi : un changement relance l'import
    regions: Mapped[str]
    #: empreinte du contenu : un répertoire inchangé n'est pas téléchargé à nouveau
    version: Mapped[str]
    count: Mapped[int]
    content: Mapped[bytes]
    imported_at: Mapped[datetime]


class Epoch(Base):
    """Une ligne. Elle change quand une sauvegarde est restaurée : les téléphones repartent alors de zéro."""

    __tablename__ = "epoch"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)


@lru_cache
def session_factory() -> sessionmaker[Session]:
    return sessionmaker(
        create_engine(get_settings().database_url, pool_pre_ping=True), expire_on_commit=False
    )


def get_session() -> Iterator[Session]:
    with session_factory().begin() as session:
        yield session
