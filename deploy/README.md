# Installer le serveur

Il faut Docker avec Compose, et Python 3.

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

La console Keycloak n'écoute que sur le serveur : ouvrez un tunnel SSH vers le port 8196.

## Créer un compte

L'inscription est fermée. Dans la console, realm `listecourses`, **Users** puis **Add user** : un identifiant et un prénom (l'e-mail est facultatif). Dans l'onglet **Credentials**, donnez un mot de passe d'au moins 8 caractères en laissant **Temporary** activé : la personne choisit le sien à la première connexion. Un mot de passe oublié se remplace de la même façon.

## Réglages de `.env`

| Réglage | Effet |
| --- | --- |
| `ALLOW_NEW_HOUSEHOLDS` | `false` une fois le foyer créé : seules les personnes invitées entrent |
| `KEYCLOAK_ADMIN_PASSWORD` | Administrateur temporaire. À vider une fois votre propre administrateur créé ; à remettre le temps d'une mise à jour qui change les réglages de Keycloak |

`.env` contient tous les secrets et n'est jamais commité. `docker compose down -v` efface toutes les données.
