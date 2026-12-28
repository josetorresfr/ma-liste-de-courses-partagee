# Contexte de construction : racine du dépôt
FROM node:24-alpine AS build
WORKDIR /src/application/web
COPY application/web/package.json application/web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY application/web ./
# Logos, police et licences : un seul exemplaire, celui de l'application Android
COPY application/android/app/src/main/assets /src/application/android/app/src/main/assets
COPY application/android/app/src/main/res/font /src/application/android/app/src/main/res/font
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.30-alpine
ENV NGINX_ENVSUBST_FILTER=^LC_
COPY application/edge/security-headers.conf application/edge/web-session.conf /etc/nginx/
COPY application/edge/default.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /src/application/web/dist /usr/share/nginx/html
HEALTHCHECK --interval=15s --timeout=3s CMD wget -q -O /dev/null http://127.0.0.1:8080/ || exit 1
