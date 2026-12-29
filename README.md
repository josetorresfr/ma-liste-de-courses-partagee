# Ma liste de courses partagée

Des listes de courses communes à un foyer, sur téléphone Android et dans un navigateur.

**État :** les comptes, le foyer, les listes partagées, la dictée d'un article, le mode hors ligne, la reconnaissance du magasin et l'historique, avec classement automatique des listes terminées, fonctionnent. Les notifications aussi, une fois [Firebase réglé](deploy/README.md#notifications).

- [Spécifications fonctionnelles](spécifications/specifications-fonctionnelles.md)
- [Architecture technique](spécifications/architecture-technique.md)
- [Installer le serveur](deploy/README.md)
- [Construire l'application Android](application/android/README.md)
- [Développer le site](application/web/README.md)

| Dossier | Contenu |
| --- | --- |
| `application/android` | Application Kotlin et Compose |
| `application/web` | Site React : les mêmes fonctions que l'application Android |
| `application/server` | API en Python, import des magasins, migrations et tests |
| `application/edge` | nginx : entrée unique, sert le site |
| `application/keycloak` | Comptes : realm, réglages et thème de connexion |
| `application/tests` | Essai de bout en bout sur une pile de développement |
| `deploy` | Composition Docker et réglages |

## Publier les images sur Docker Hub

`publier-images.ps1` teste, construit puis publie `listecourses-api` et `listecourses-web`. Il demande Docker Desktop, Node.js 24 et Git pour Windows, tous les changements enregistrés dans Git, et `docker login` fait une fois.

Le numéro de version est dans le fichier `VERSION`. Une version publiée ne change plus : pour en publier une nouvelle, changez ce numéro, faites un commit, puis lancez le script.

```powershell
.\publier-images.ps1 -Essai   # teste et construit, ne publie rien
.\publier-images.ps1
```

Docker Hub rend un nouveau dépôt **public** par défaut. Les images contiennent les logos des enseignes, qui sont des marques déposées : pour un usage privé, créez d'abord les deux dépôts en privé. `deploy/compose.yaml` construit toujours les images sur place et n'utilise pas celles de Docker Hub.
