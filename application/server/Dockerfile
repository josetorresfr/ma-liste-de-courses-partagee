# Contexte de construction : racine du dépôt
FROM python:3.14.9-slim AS deps
ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy
RUN pip install --no-cache-dir uv
WORKDIR /app
COPY application/server/pyproject.toml application/server/uv.lock ./
RUN uv sync --frozen --no-dev

FROM python:3.14.9-slim
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 PATH="/app/.venv/bin:$PATH"
WORKDIR /app
COPY --from=deps /app/.venv ./.venv
COPY application/server/alembic.ini ./
COPY application/server/migrations ./migrations
COPY application/server/listecourses ./listecourses
# osmium lit les extraits OpenStreetMap avec cette bibliothèque
RUN apt-get update && apt-get install -y --no-install-recommends libexpat1 && rm -rf /var/lib/apt/lists/*
RUN useradd --uid 10001 --no-create-home --shell /usr/sbin/nologin app
USER app
EXPOSE 8000
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD python -c "import urllib.request as u; u.urlopen('http://127.0.0.1:8000/api/v1/health', timeout=4)"
CMD ["sh", "-c", "alembic upgrade head && exec uvicorn --factory listecourses.main:create_app --host 0.0.0.0 --port 8000 --no-server-header --no-access-log"]
