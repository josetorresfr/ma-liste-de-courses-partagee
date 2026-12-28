"""Tâches de fond : les notifications, et l'import mensuel des magasins.

python -m listecourses.worker                démarre et reste en marche
python -m listecourses.worker import         un import tout de suite, puis s'arrête
"""

import gzip
import hashlib
import logging
import re
import subprocess  # noqa: S404
import sys
import tempfile
import threading
import time
from datetime import UTC, datetime, timedelta
from pathlib import Path

import httpx
from sqlalchemy import delete, insert, select
from sqlalchemy.exc import SQLAlchemyError

from . import notices
from .db import Directory, Store, session_factory
from .settings import get_settings

log = logging.getLogger("worker")
SOURCE = "https://download.geofabrik.de/europe/france/{}-latest.osm.pbf"
EVERY = timedelta(days=30)
CHECK_SECONDS = 3600
#: attente après un échec, pour ne pas insister auprès de Geofabrik
RETRY_SECONDS = 6 * 3600
#: Un répertoire qui perd autant de magasins d'un coup est un extrait abîmé
SMALLEST = 0.7


def regions(text: str) -> list[str]:
    names = [name.strip() for name in text.split(",") if name.strip()]
    for name in names:
        if not re.fullmatch(r"[a-z-]+", name):
            raise ValueError(f"région inconnue : {name!r}")
    return names


def wanted() -> tuple[list[str], list[str]]:
    settings = get_settings()
    copied = regions(settings.store_regions)
    return copied, [name for name in regions(settings.store_regions_online) if name not in copied]


def key(copied: list[str], online: list[str]) -> str:
    return ",".join(sorted(copied)) + "|" + ",".join(sorted(online))


def due() -> bool:
    copied, online = wanted()
    if not copied and not online:
        return False
    with session_factory().begin() as db:
        last = db.execute(select(Directory.regions, Directory.imported_at)).one_or_none()
    return last is None or last.regions != key(copied, online) or datetime.now(UTC) - last.imported_at > EVERY


def _download(region: str, to: Path) -> None:
    with httpx.stream("GET", SOURCE.format(region), follow_redirects=True, timeout=60) as answer:
        answer.raise_for_status()
        with to.open("wb") as file:
            for part in answer.iter_bytes(1 << 20):
                file.write(part)


def save(copied: list, online: list, settings: str, more: bool) -> int:
    """Remplace tout en une fois : pendant l'import, l'ancien répertoire reste en service."""
    from .directory import packed

    places = {p.id: p for p in [*online, *copied]}  # un magasin en bordure est dans deux régions
    content = packed(copied, more)
    with session_factory().begin() as db:
        last = db.execute(select(Directory.regions, Directory.count)).one_or_none()
        if not places:
            raise ValueError("aucun magasin")
        if last and last.regions == settings and len(places) < last.count * SMALLEST:
            raise ValueError(f"{len(places)} magasins au lieu de {last.count}")
        db.execute(delete(Store))
        db.execute(insert(Store), [vars(p) for p in places.values()])
        db.execute(delete(Directory))
        db.add(
            Directory(
                regions=settings,
                version=hashlib.sha256(content).hexdigest()[:16],
                count=len(places),
                content=gzip.compress(content, mtime=0),
                imported_at=datetime.now(UTC),
            )
        )
    return len(places)


def import_stores() -> None:
    from .directory import read

    copied, online = wanted()
    found = {}
    # Une région à la fois : la place et la mémoire nécessaires sont celles de la plus grande
    for region in copied + online:
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / "region.osm.pbf"
            log.info("téléchargement de %s", region)
            _download(region, source)
            found[region] = read(source, Path(folder))
            log.info("%s : %d magasins", region, len(found[region]))
    copies, others = ([p for name in names for p in found[name]] for names in (copied, online))
    copies = list({p.id: p for p in copies}.values())
    log.info("répertoire enregistré : %d magasins", save(copies, others, key(copied, online), bool(online)))


def keep_stores() -> None:
    while True:
        wait = CHECK_SECONDS
        try:
            # Dans un autre processus : la mémoire de l'import, 2 Go, est rendue à la fin
            if due() and subprocess.run([sys.executable, "-m", __spec__.name, "import"]).returncode:  # noqa: S603
                log.error("import des magasins manqué : l'ancien répertoire reste en service")
                wait = RETRY_SECONDS
        except (SQLAlchemyError, ValueError) as e:
            log.error("import des magasins manqué : %s", e if isinstance(e, ValueError) else type(e).__name__)
        time.sleep(wait)


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s %(message)s")
    logging.getLogger("httpx").setLevel(logging.WARNING)
    if sys.argv[1:] == ["import"]:
        return import_stores()
    notices.firebase()  # une clé abîmée arrête le démarrage, avec un message clair
    tasks = [threading.Thread(target=task, daemon=True) for task in (keep_stores, notices.run)]
    for task in tasks:
        task.start()
    while all(task.is_alive() for task in tasks):
        time.sleep(5)
    sys.exit("une tâche de fond s'est arrêtée")  # Docker relance tout


if __name__ == "__main__":
    main()
