# Installer le serveur

Il faut Docker avec Compose, et Python 3. Pour télécharger les images au lieu de les construire, ajoutez `--docker-hub` à `init_env.py` et retirez `--build` : voir [la notice complète](../README.md#déployer-votre-serveur-depuis-docker-hub).

## Sur un PC de développement

```bash
cd deploy
python init_env.py
docker compose up -d --build
python ../application/tests/e2e.py
```

Le site répond sur http://localhost:8096, la console Keycloak sur http://127.0.0.1:8196/auth/admin.

## Sur un serveur

`python3 init_env.py https://courses.example.org` crée `.env`, puis `docker compose up -d --build`. Caddy obtient le certificat HTTPS. Si le serveur a déjà un proxy, ajoutez `--existing-proxy` et envoyez le domaine vers `127.0.0.1:8096` en transmettant `Host` et `X-Forwarded-Proto`.

La console Keycloak n'écoute que sur le serveur : ouvrez un tunnel SSH vers le port 8196. `ADMIN_URL=https://courses.example.org/auth` dans `.env` l'ouvre à tout Internet, sur `/auth/admin/` : ajoutez alors un code à usage unique au compte administrateur.

## Créer un compte

L'inscription est fermée. Dans la console, realm `listecourses`, **Users** puis **Add user** : un identifiant et un prénom (l'e-mail est facultatif). Dans l'onglet **Credentials**, donnez un mot de passe d'au moins 8 caractères en laissant **Temporary** activé : la personne choisit le sien à la première connexion. Un mot de passe oublié se remplace de la même façon.

## Réglages de `.env`

| Réglage | Effet |
| --- | --- |
| `ALLOW_NEW_HOUSEHOLDS` | `false` une fois le foyer créé : seules les personnes invitées entrent |
| `STORE_REGIONS` | Régions dont les magasins sont copiés sur les téléphones, séparées par des virgules : `ile-de-france` par défaut. Noms de [Geofabrik](https://download.geofabrik.de/europe/france.html). Vide : aucun import |
| `STORE_REGIONS_ONLINE` | Autres régions, cherchées sur le serveur quand un téléphone s'y trouve. Aucune par défaut |
| `KEYCLOAK_ADMIN_PASSWORD` | Administrateur temporaire. À vider une fois votre propre administrateur créé ; à remettre le temps d'une mise à jour qui change les réglages de Keycloak |

## Site et téléchargement de l'application

Le site donne les mêmes listes que l'application, avec le même compte. Sa page `/application/`, elle aussi réservée aux comptes, propose de télécharger `ma-liste-de-courses.apk`, lu dans `APK_DIR` (`deploy/apk` par défaut). Git ignore ce fichier, car il contient l'adresse du serveur. Pour publier une version :

```bash
mkdir -p deploy/apk
cp application/android/app/build/outputs/apk/release/app-release.apk deploy/apk/ma-liste-de-courses.apk
```

Un `.env` créé avant le site doit recevoir `WEB_CLIENT_SECRET` (`openssl rand -hex 24`) et `COOKIE_SECRET` (`openssl rand -hex 16`, soit 32 caractères). La mise à jour demande aussi `KEYCLOAK_ADMIN_PASSWORD`, pour créer le client `listecourses-web`.

## Notifications

Sans clé, tout le reste fonctionne.

### Navigateurs

Il suffit de `WEB_PUSH_KEY`, que `init_env.py` crée. Un `.env` plus ancien doit la recevoir (`openssl rand -hex 32`). Ne la changez plus ensuite : chacun devrait rouvrir le site pour être de nouveau prévenu. Sur iPhone, le site doit d'abord être ajouté à l'écran d'accueil.

### Téléphones Android

Elles passent par Firebase Cloud Messaging, gratuit.

1. Sur [console.firebase.google.com](https://console.firebase.google.com), créez un projet, sans Google Analytics.
2. Ajoutez-y deux applications Android : `fr.josetorres.listecourses` et `fr.josetorres.listecourses.trial`. Téléchargez `google-services.json` **après la seconde**, pour qu'il contienne les deux, et posez-le dans `application/android/app/`.
3. Dans **Paramètres du projet**, **Comptes de service**, générez une clé privée. C'est un secret : elle permet d'envoyer des messages à vos téléphones.
4. Écrivez-la dans `.env`, sur une ligne : `FIREBASE_KEY=` suivi du résultat de `base64 -w0 cle.json`. Supprimez ensuite le fichier.
5. Relancez `docker compose up -d` : le journal du `worker` dit « notifications prêtes : téléphones ».
6. Reconstruisez l'application et installez-la sur les téléphones.

Une notification qui n'a pas pu partir est retentée toutes les 30 secondes, pendant une heure.

## Magasins

Le conteneur `worker` importe les magasins d'OpenStreetMap au premier démarrage, puis tous les 30 jours. Pour l'Île-de-France, il télécharge 342 Mo et prend 2 Go de mémoire pendant une demi-minute. Si l'import échoue, l'ancien répertoire reste en service et un nouvel essai a lieu 6 heures plus tard.

```bash
docker compose logs worker
docker compose exec worker python -m listecourses.worker import   # tout de suite
```

`.env` contient tous les secrets et n'est jamais commité. `docker compose down -v` efface toutes les données.
