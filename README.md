# Ma liste de courses partagée

Des listes de courses communes à un foyer, sur téléphone Android.

**État :** les comptes, le foyer, les listes partagées, la dictée d'un article, le mode hors ligne, la reconnaissance du magasin et l'historique, avec classement automatique des listes terminées, fonctionnent. Les notifications aussi, une fois [Firebase réglé](deploy/README.md#notifications).

- [Spécifications fonctionnelles](spécifications/specifications-fonctionnelles.md)
- [Architecture technique](spécifications/architecture-technique.md)
- [Installer le serveur](deploy/README.md)
- [Construire l'application Android](application/android/README.md)

| Dossier | Contenu |
| --- | --- |
| `application/android` | Application Kotlin et Compose |
| `application/server` | API en Python, import des magasins, migrations et tests |
| `application/edge` | nginx : entrée unique et page d'accueil |
| `application/keycloak` | Comptes : realm, réglages et thème de connexion |
| `application/tests` | Essai de bout en bout sur une pile de développement |
| `deploy` | Composition Docker et réglages |
