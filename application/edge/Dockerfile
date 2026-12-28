# Contexte de construction : racine du dépôt
FROM nginxinc/nginx-unprivileged:1.30-alpine
ENV NGINX_ENVSUBST_FILTER=^LC_
COPY application/edge/security-headers.conf /etc/nginx/security-headers.conf
COPY application/edge/default.conf.template /etc/nginx/templates/default.conf.template
COPY application/edge/site /usr/share/nginx/html
HEALTHCHECK --interval=15s --timeout=3s CMD wget -q -O /dev/null http://127.0.0.1:8080/ || exit 1
