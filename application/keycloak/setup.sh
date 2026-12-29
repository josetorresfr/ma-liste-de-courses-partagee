#!/bin/bash
# Aligne un realm existant sur .env. S'exécute à chaque `docker compose up` et peut se répéter sans risque :
# le fichier du realm n'est importé qu'au tout premier démarrage.
# Demande le mot de passe de l'administrateur ; sans lui, rien n'est changé.
set -euo pipefail

REALM=listecourses
CFG=/tmp/kcadm.config
ERR=/tmp/kcadm.err

sign_in() {
  /opt/keycloak/bin/kcadm.sh config credentials --config "$CFG" --server http://keycloak:8080/auth --realm master \
    --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD"
}

# Sur un serveur chargé, un appel peut arriver juste après l'expiration du jeton (60 s) et recevoir « HTTP 401 » :
# on se reconnecte et on répète cet appel, une fois. Refusé, il n'avait rien changé.
kcadm() {
  if /opt/keycloak/bin/kcadm.sh "$@" --config "$CFG" 2>"$ERR"; then return 0; fi
  if grep -q 'HTTP 401' "$ERR"; then
    sign_in >/dev/null 2>"$ERR" && /opt/keycloak/bin/kcadm.sh "$@" --config "$CFG" 2>"$ERR" && return 0
  fi
  cat "$ERR" >&2
  return 1
}

if [ -z "${KC_BOOTSTRAP_ADMIN_PASSWORD:-}" ]; then
  echo "[setup] KEYCLOAK_ADMIN_PASSWORD est vide : realm inchangé"
  exit 0
fi
if ! answer=$(sign_in 2>&1); then
  echo "[setup] connexion refusée : $(echo "$answer" | tail -n 1)" >&2
  echo "[setup] si l'administrateur temporaire est supprimé, videz KEYCLOAK_ADMIN_PASSWORD dans .env" >&2
  exit 1
fi

# Identifiant et prénom ; e-mail facultatif, sans nom de famille (CPT-1)
kcadm update users/profile -r "$REALM" -f /opt/user-profile.json
kcadm update "realms/$REALM" -s loginTheme=listecourses -s 'passwordPolicy=length(8)' \
  -s internationalizationEnabled=true -s 'supportedLocales=["fr","en"]' -s defaultLocale=fr
echo "[setup] profil, thème, langues et mot de passe alignés"

# Les comptes se créent dans la console : ni inscription, ni e-mail (CPT-1, CPT-3).
# Un ancien réglage d'envoi est effacé, mot de passe compris.
kcadm update "realms/$REALM" -m -b '{"registrationAllowed":false,"registrationEmailAsUsername":false,"resetPasswordAllowed":false,"verifyEmail":false,"smtpServer":{}}'
echo "[setup] inscription fermée, comptes créés dans la console"

# Client de l'API, pour supprimer un compte (CPT-5). « manage-users » est le plus petit rôle qui le permet.
id=$(kcadm get clients -r "$REALM" -q clientId=listecourses-account --fields id --format csv --noquotes | head -n 1)
if [ -z "$id" ]; then
  id=$(kcadm create clients -r "$REALM" -i -s clientId=listecourses-account -s publicClient=false \
    -s 'defaultClientScopes=["basic","kc-admin-api"]' -s 'optionalClientScopes=[]')
fi
kcadm update "clients/$id" -r "$REALM" -s "secret=$LC_ACCOUNT_CLIENT_SECRET" \
  -s fullScopeAllowed=false -s standardFlowEnabled=false -s implicitFlowEnabled=false \
  -s directAccessGrantsEnabled=false -s serviceAccountsEnabled=true
kcadm add-roles -r "$REALM" --uusername service-account-listecourses-account \
  --cclientid realm-management --rolename manage-users
management=$(kcadm get clients -r "$REALM" -q clientId=realm-management --fields id --format csv --noquotes | head -n 1)
role=$(kcadm get "clients/$management/roles/manage-users" -r "$REALM" --fields id,name)
kcadm create "clients/$id/scope-mappings/clients/$management" -r "$REALM" -b "[$role]"
echo "[setup] client des comptes aligné"

# Client du site, pour oauth2-proxy : ses jetons ouvrent l'API, comme ceux du téléphone
id=$(kcadm get clients -r "$REALM" -q clientId=listecourses-web --fields id --format csv --noquotes | head -n 1)
if [ -z "$id" ]; then
  id=$(kcadm create clients -r "$REALM" -i -s clientId=listecourses-web -s publicClient=false \
    -s 'defaultClientScopes=["basic","profile"]' -s 'optionalClientScopes=[]')
fi
kcadm update "clients/$id" -r "$REALM" -s "secret=$LC_WEB_CLIENT_SECRET" \
  -s "redirectUris=[\"$LC_PUBLIC_URL/oauth2/callback\"]" -s 'webOrigins=[]' \
  -s fullScopeAllowed=false -s standardFlowEnabled=true -s implicitFlowEnabled=false \
  -s directAccessGrantsEnabled=false -s serviceAccountsEnabled=false \
  -s 'attributes."pkce.code.challenge.method"=S256'
if ! kcadm get "clients/$id/protocol-mappers/models" -r "$REALM" --fields name | grep -q 'audience listecourses-api'; then
  kcadm create "clients/$id/protocol-mappers/models" -r "$REALM" -b '{"name": "audience listecourses-api",
    "protocol": "openid-connect", "protocolMapper": "oidc-audience-mapper", "config": {
    "included.custom.audience": "listecourses-api", "access.token.claim": "true", "id.token.claim": "false"}}'
fi
echo "[setup] client du site aligné"

# L'administrateur aussi est bloqué un moment après 5 mots de passe ratés, de 1 à 15 minutes
kcadm update realms/master -s bruteForceProtected=true -s permanentLockout=false -s failureFactor=5 \
  -s waitIncrementSeconds=60 -s maxFailureWaitSeconds=900 -s maxDeltaTimeSeconds=43200
echo "[setup] administrateur protégé contre les essais de mots de passe"

# En dernier : cela change l'émetteur du realm master, la session ci-dessus cesse de fonctionner.
kcadm update realms/master -s "attributes.frontendUrl=$KC_HOSTNAME_ADMIN"
echo "[setup] administration gardée sur $KC_HOSTNAME_ADMIN"
