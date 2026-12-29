<div align="center">

<img src="docs/images/icone.png" alt="Icône de l'application : une liste dont deux lignes sont cochées" width="128">

# Ma liste de courses partagée

**Une seule liste pour tout le foyer, à jour dans toutes les poches.**

[![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)](application/android/README.md)
[![Site web](https://img.shields.io/badge/site-React%2019-087EA4?logo=react&logoColor=white)](application/web/README.md)
[![Images Docker Hub](https://img.shields.io/badge/images-Docker%20Hub-2496ED?logo=docker&logoColor=white)](https://hub.docker.com/u/josetorrescourriel)
[![Dernier commit](https://img.shields.io/github/last-commit/josetorresfr/ma-liste-de-courses-partagee?label=dernier%20commit)](https://github.com/josetorresfr/ma-liste-de-courses-partagee/commits/main)

[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](application/android/README.md)
[![FastAPI](https://img.shields.io/badge/API-FastAPI-009688?logo=fastapi&logoColor=white)](application/server)
[![PostgreSQL](https://img.shields.io/badge/base-PostgreSQL%2018-4169E1?logo=postgresql&logoColor=white)](deploy/compose.yaml)
[![Keycloak](https://img.shields.io/badge/comptes-Keycloak-4D4D4D?logo=keycloak&logoColor=white)](application/keycloak)
[![OpenStreetMap](https://img.shields.io/badge/magasins-OpenStreetMap-6A9A3B?logo=openstreetmap&logoColor=white)](https://www.openstreetmap.org/copyright)

[L'histoire](#lhistoire) · [Fonctions](#ce-que-fait-lapplication) · [Démarrer](#démarrer) · [Documentation](#documentation) · [Images Docker](#images-docker-hub)

<img src="docs/images/rayon.jpg" alt="Rayon frais d'un supermarché" width="100%">

</div>

## L'histoire

Au départ, il y a les listes de courses que nous composons à deux, ma femme et moi.

Ensuite, il fallait y aller. Qui s'en charge, et de quoi ? Chacun se voyait attribuer les courses un peu au hasard, puis partait de son côté.

Le résultat était souvent le même : du temps perdu, des articles achetés en double et, une fois rentrés, toujours quelque chose qui manquait.

<div align="center">
<img src="docs/images/liste-papier.jpg" alt="Liste de courses écrite sur un papier" width="49%">
<img src="docs/images/caddies.jpg" alt="Caddies rangés devant un supermarché" width="49%">
</div>

J'ai donc créé cette application. Nous remplissons la même liste, chacun depuis son téléphone, et chacun voit ce que l'autre a déjà mis dans son caddie.

| Avant | Avec l'application |
| --- | --- |
| 🎲 Des courses attribuées au hasard | Chacun prend ce qu'il veut dans la liste commune, ensemble ou séparément |
| ⏳ Du temps perdu | Un achat coché apparaît chez l'autre en moins de 3 secondes, avec du réseau |
| 👯 Des doublons | Ce qui est acheté quitte la liste à acheter, et un article ajouté deux fois est signalé |
| 🤦 Toujours un oubli | Un article s'ajoute à tout moment, même quand l'autre est déjà en magasin |

## Ce que fait l'application

<img src="docs/images/caddie.jpg" alt="Caddie vert contenant quelques courses" width="340" align="right">

- 📝 **Listes partagées** : tout le foyer ajoute, modifie et coche en même temps
- 🎤 **Dictée** : dites « lait demi-écrémé », l'article est dans la liste
- 📴 **Hors ligne** : tout fonctionne sans réseau, puis se synchronise
- 🏪 **Magasin reconnu** : le logo de l'enseigne s'affiche sur chaque article acheté
- 🗂️ **Historique** : une liste terminée se classe toute seule
- 🔔 **Notifications** : nouvelle liste, article ajouté, achat fait
- 🌍 **Français et anglais**, en thème clair ou sombre
- 🔒 **Chez vous** : les données restent sur votre propre serveur

L'application Android et le site offrent les mêmes fonctions. Sur iPhone, le site s'utilise dans le navigateur.

Les notifications sur Android demandent de [régler Firebase](deploy/README.md#notifications).

<br clear="right">

## Démarrer

Il faut Docker avec Compose, et Python 3.

```bash
cd deploy
python init_env.py
docker compose up -d --build
```

Le site répond sur <http://localhost:8096>. L'inscription est fermée : [créez d'abord un compte](deploy/README.md#créer-un-compte). Le même guide explique l'installation sur un serveur, en HTTPS.

## Documentation

| Guide | Pour |
| --- | --- |
| [Installer le serveur](deploy/README.md) | Mettre en service, créer les comptes, régler les notifications |
| [Construire l'application Android](application/android/README.md) | Compiler, signer et installer l'application |
| [Développer le site](application/web/README.md) | Travailler sur le site React |
| [Spécifications fonctionnelles](spécifications/specifications-fonctionnelles.md) | Connaître toutes les règles |
| [Architecture technique](spécifications/architecture-technique.md) | Comprendre les choix techniques |

<details>
<summary><b>Organisation du dépôt</b></summary>

| Dossier | Contenu |
| --- | --- |
| `application/android` | Application Kotlin et Compose |
| `application/web` | Site React : les mêmes fonctions que l'application Android |
| `application/server` | API en Python, import des magasins, migrations et tests |
| `application/edge` | nginx : entrée unique, sert le site |
| `application/keycloak` | Comptes : realm, réglages et thème de connexion |
| `application/tests` | Essai de bout en bout sur une pile de développement |
| `deploy` | Composition Docker et réglages |

</details>

## Images Docker Hub

| Image | Contenu |
| --- | --- |
| [`josetorrescourriel/listecourses-api`](https://hub.docker.com/r/josetorrescourriel/listecourses-api) | API et import des magasins |
| [`josetorrescourriel/listecourses-web`](https://hub.docker.com/r/josetorrescourriel/listecourses-web) | nginx et le site |

`deploy/compose.yaml` construit toujours les images sur place et n'utilise pas celles de Docker Hub.

<details>
<summary><b>Publier une nouvelle version</b></summary>

`publier-images.ps1` teste, construit puis publie les deux images. Il demande Docker Desktop, Node.js 24 et Git pour Windows, tous les changements enregistrés dans Git, et `docker login` fait une fois.

Le numéro de version est dans le fichier `VERSION`. Une version publiée ne change plus : pour en publier une nouvelle, changez ce numéro, faites un commit, puis lancez le script.

```powershell
.\publier-images.ps1 -Essai   # teste et construit, ne publie rien
.\publier-images.ps1
```

Docker Hub rend un nouveau dépôt **public** par défaut. Les images contiennent les logos des enseignes, qui sont des marques déposées : pour un usage privé, créez d'abord les deux dépôts en privé.

</details>

## Crédits

- **Magasins** : © les contributeurs d'[OpenStreetMap](https://www.openstreetmap.org/copyright)
- **Logos des enseignes** : marques déposées de leurs propriétaires, images issues de Wikimedia Commons
- **Photos** : libres de droit, sous licence [CC0](https://creativecommons.org/publicdomain/zero/1.0/deed.fr), recadrées : [rayon](https://wordpress.org/photos/photo/259678bae9/) (Nilo Velez), [liste sur papier](https://www.rawpixel.com/image/4021576/photo-image-background-paper-note) (rawpixel), [caddies](https://www.rawpixel.com/image/432253/free-photo-image-supermarket-retail-shopping-carts) (Markus Spiske), [caddie vert](https://commons.wikimedia.org/w/index.php?curid=115816705) (safaritravelplus)
