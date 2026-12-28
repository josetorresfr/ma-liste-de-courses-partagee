"""Ce dont presque toutes les routes ont besoin : la base, et qui demande."""

from typing import Annotated

from fastapi import Depends
from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.orm import Session

from .auth import current_claims
from .db import User, get_session

Db = Annotated[Session, Depends(get_session, scope="function")]
Claims = Annotated[dict, Depends(current_claims)]


def current_user(db: Db, claims: Claims) -> User:
    """La personne connectée. Sa ligne est créée à sa première visite ; son prénom suit celui de Keycloak."""
    name = claims.get("given_name") or claims.get("preferred_username") or "?"
    query = select(User).where(User.sub == claims["sub"])
    user = db.scalar(query)
    if user is None:
        new = insert(User).values(sub=claims["sub"], first_name=name)
        db.execute(new.on_conflict_do_nothing(index_elements=["sub"]))
        user = db.scalars(query).one()
    if user.first_name != name:
        user.first_name = name
    return user


CurrentUser = Annotated[User, Depends(current_user)]
