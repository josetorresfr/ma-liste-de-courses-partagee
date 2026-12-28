#!/bin/sh
# Style et tests du serveur dans Docker, sur un PostgreSQL jetable :  sh application/server/check.sh
set -eu
cd "$(dirname "$0")"
here=$(pwd -W 2>/dev/null || pwd)
export MSYS_NO_PATHCONV=1
name=lc-test-$$
docker network create "$name" >/dev/null
trap 'docker stop "$name" >/dev/null 2>&1; docker network rm "$name" >/dev/null 2>&1' EXIT
docker run -d --rm --name "$name" --network "$name" -e POSTGRES_PASSWORD=test postgres:18.7-alpine >/dev/null
docker run --rm --network "$name" -v "$here:/w" -w /w -e UV_LINK_MODE=copy -e UV_PROJECT_ENVIRONMENT=/tmp/venv \
  -e PYTHONDONTWRITEBYTECODE=1 -e "DATABASE_URL=postgresql+psycopg://postgres:test@$name/postgres" \
  ghcr.io/astral-sh/uv:python3.14-trixie-slim sh -ec '
    { apt-get -qq update && apt-get -qq install -y libexpat1; } >/dev/null 2>&1
    uv sync --frozen -q
    uv run --frozen ruff format ${FIX:---check} . ; uv run --frozen ruff check --no-cache .
    for i in $(seq 30); do
      uv run --frozen python -c "import os, psycopg; psycopg.connect(os.environ[\"DATABASE_URL\"].replace(\"+psycopg\", \"\"))" 2>/dev/null && break
      sleep 1
    done
    uv run --frozen pytest -q -p no:cacheprovider '"$*"
