#!/usr/bin/env python3
"""Creates deploy/.env with random secrets. Never overwrites an existing file.

python3 init_env.py                                    development, http://localhost:8096
python3 init_env.py https://courses.example.org  server, HTTPS by Caddy
python3 init_env.py https://... --existing-proxy       server that already has a reverse proxy
python3 init_env.py https://... --docker-hub           images of Docker Hub instead of a local build
"""

import argparse
import os
import secrets
import sys
from pathlib import Path
from urllib.parse import urlsplit

SECRETS = (
    "KEYCLOAK_ADMIN_PASSWORD",
    "POSTGRES_PASSWORD",
    "APP_DB_PASSWORD",
    "KEYCLOAK_DB_PASSWORD",
    "ACCOUNT_CLIENT_SECRET",
    "WEB_CLIENT_SECRET",
)

parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("public_url", nargs="?", default="http://localhost:8096")
parser.add_argument("--existing-proxy", action="store_true")
parser.add_argument("--docker-hub", action="store_true")
args = parser.parse_args()

url = urlsplit(args.public_url)
local = url.hostname in ("localhost", "127.0.0.1")
if not url.hostname or url.path or url.query or url.scheme not in ("http", "https"):
    sys.exit("The address must look like https://courses.example.org, without a final slash.")
if url.scheme == "http" and not local:
    sys.exit("Plain http is only accepted for localhost.")

values = {name: secrets.token_hex(24) for name in SECRETS}
values["COOKIE_SECRET"] = secrets.token_hex(16)  # 32 characters: the size oauth2-proxy requires
values["WEB_PUSH_KEY"] = secrets.token_hex(32)
values["PUBLIC_URL"] = args.public_url
values["COMPOSE_PROFILES"] = "" if local or args.existing_proxy else "https"
if local and url.port:
    values["EDGE_PORT"] = str(url.port)

here = Path(__file__).parent
lines = []
for line in (here / ".env.example").read_text(encoding="utf-8").splitlines()[2:]:
    name = line.partition("=")[0]
    lines.append(f"{name}={values[name]}" if name in values else line)
if url.scheme == "http":
    lines += ["", "# Développement seulement : cookies sans HTTPS", "COOKIE_SECURE=false"]
if args.docker_hub:
    version = (here.parent / "VERSION").read_text(encoding="utf-8").strip()
    lines += [
        "",
        "# Images de Docker Hub, à cette version",
        f"LC_VERSION={version}",
        "COMPOSE_PATH_SEPARATOR=:",
        "COMPOSE_FILE=compose.yaml:compose.hub.yaml",
    ]

try:
    fd = os.open(here / ".env", os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
except FileExistsError:
    sys.exit("deploy/.env already exists: nothing was changed.")
with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as f:
    f.write("\n".join(lines) + "\n")
print(f"deploy/.env created for {args.public_url}")
