# Ma liste de courses partagée : architecture technique

28 déc. 2026 · José Torres · Proposition à valider

Ce document dit comment construire la version 1 décrite dans les [spécifications fonctionnelles](specifications-fonctionnelles.md). Les codes comme CNF-1 y renvoient. Le socle vient de [SaveForDidine](https://github.com/josetorresfr/SaveForDidine), état du commit `d6916fd`.

## L’essentiel

- **Une application Android native** (Kotlin, Jetpack Compose) qui enregistre d’abord sur le téléphone, puis synchronise.
- **Un site web** (React) avec les mêmes fonctions, pour l’ordinateur et les autres téléphones.
- **Un serveur personnel** (Python, FastAPI, PostgreSQL, Keycloak) déployé avec Docker Compose, comme SaveForDidine.
- **Quatre briques nouvelles**, absentes de SaveForDidine : le partage au sein d’un foyer, les notifications, la mise à jour en direct et la reconnaissance du magasin.
- **La position GPS ne quitte pas l’appareil** dans le cas courant : le répertoire des magasins y est copié.

```mermaid
flowchart LR
  subgraph phone["Téléphone Android"]
    ui["Écrans Compose"] --> room[("Base locale<br/>listes, opérations en attente,<br/>magasins")]
    room --> sync["Synchronisation<br/>WorkManager"]
  end
  subgraph web["Navigateur"]
    site["Site React"] --> idb[("IndexedDB<br/>mêmes données")]
  end
  subgraph server["Serveur, Docker Compose"]
    tls["Proxy HTTPS<br/>Caddy ou existant"] --> edge["edge<br/>nginx"]
    edge --> api["api<br/>FastAPI"]
    edge --> kc["keycloak<br/>comptes"]
    api --> db[("PostgreSQL")]
    kc --> db
    worker["worker<br/>notifications, magasins,<br/>nettoyage"] --> db
  end
  sync -->|HTTPS| tls
  site -->|HTTPS| tls
  worker --> fcm["Firebase Cloud<br/>Messaging"]
  fcm -.->|notification| phone
  worker --> push["Service Web Push<br/>du navigateur"]
  push -.->|notification| web
  osm["Geofabrik<br/>extrait OpenStreetMap"] -->|chaque mois| worker
```

## Choix des solutions

| Besoin | Solution retenue | Pourquoi | Écarté |
| --- | --- | --- | --- |
| Application | Kotlin, Compose, Room, WorkManager | Déjà éprouvé dans SaveForDidine ; accès direct au GPS et au travail hors ligne | Flutter, React Native : rien à réutiliser |
| Site | React, TypeScript, Vite | Déjà employés dans SaveForDidine | Kotlin pour le web : page lourde |
| Service en ligne | Serveur personnel | Socle, déploiement et sauvegarde existent déjà ; les données restent chez vous | Firebase ou Supabase : moins d’exploitation, mais tout le socle serait à réécrire |
| Comptes | Keycloak | Création des comptes, mots de passe temporaires et protection contre les essais répétés sont fournis, comme dans SaveForDidine | Comptes développés à la main : risque de sécurité inutile |
| Notifications | Firebase Cloud Messaging (FCM) | Gratuit, et réveille un téléphone en veille | ntfy ou UnifiedPush : une application de plus sur chaque téléphone |
| Notifications du site | Web Push, avec une clé propre au serveur | Standard, sans compte à créer ; texte chiffré jusqu’au navigateur | FCM pour le web : une bibliothèque Google dans la page |
| Mise à jour en direct | Server-Sent Events (SSE) | Un simple flux HTTP suffit, car seul le serveur a quelque chose à annoncer | WebSocket : double sens inutile ; interrogation répétée : batterie |
| Position | Service de localisation de Google Play | Combine GPS, Wi-Fi et réseau, utile à l’intérieur ; Google Play est déjà requis par FCM | GPS seul : lent et peu fiable en magasin |
| Magasins | Extrait OpenStreetMap de Geofabrik | Conservation et usage hors ligne permis ; les trois enseignes citées y sont | Google Places : conservation interdite ; Overpass : non prévu pour une application |
| Dictée d’un article | Reconnaissance vocale d’Android (`SpeechRecognizer`), sur le téléphone si la langue affichée y est installée | Gratuite ; détecte elle-même la fin de la phrase | Service vocal sur le serveur : coût et complexité inutiles |
| Diffusion | APK signé, hors Play Store | Chaîne de publication existante | Google Play : exclu de la version 1 |

## Ce qui est repris de SaveForDidine

Les éléments sont **copiés puis adaptés**, sans bibliothèque commune : les deux applications évoluent séparément, et une dépendance entre elles compliquerait chaque mise à jour.

### Repris presque tel quel

Seuls les noms, les ports et les identifiants changent.

| Élément | Fichiers d’origine | Usage ici |
| --- | --- | --- |
| Connexion du téléphone | `Account.kt`, `Vault.kt` | OpenID Connect avec PKCE ; jetons chiffrés par l’Android Keystore (CPT-4) |
| Client de l’API | `Api.kt` | Appels HTTPS, renouvellement du jeton, codes d’erreur |
| Vérification des jetons | `auth.py`, `errors.py`, `settings.py` | Signature, émetteur, expiration, audience |
| Correction de l’horloge du téléphone | `Clock` dans `library_api.py` | Dates d’achat fiables pour départager deux téléphones |
| Recherche sans accents ni majuscules | `Texts.kt`, `text.py`, `texts.json` | Doublons (ART-3, CNF-4) et recherche dans l’historique (HIS-4) |
| Configuration Gradle | `libs.versions.toml`, `build.gradle.kts` | Variantes `debug`, `trial`, `release` ; schémas Room conservés |
| Publication de l’APK | `build-apk.ps1`, `publish_apk.py`, `apk.py` | Signature contrôlée, refus d’une version plus ancienne, avis de mise à jour |
| Déploiement | `deploy.ps1`, `init_env.py`, `Caddyfile`, `postgres/init.sh` | Installation et mise à jour par SSH, secrets générés |
| Contrôles automatiques | `ci.yml` | Recherche de secrets, tests, construction de l’APK |

### Repris et adapté

| Élément | Ce qui existe | Ce qui change |
| --- | --- | --- |
| Révisions et `GET /changes` | Un compteur par personne | Un compteur **par foyer** ; mêmes principes de verrou, de pages de 500 et de remise à zéro après restauration |
| `Sync.kt`, `SyncWorker` | Envoie l’état complet de l’élément | Envoie des **opérations** (« acheter », « corriger le magasin »), seules capables d’appliquer les règles CNF |
| `Library.kt` | Base Room d’une bibliothèque | Nouvelles tables ; règle conservée : ce qui attend d’être envoyé n’est jamais écrasé |
| Realm et `setup.sh` | Inscription fermée, aucune règle de mot de passe | Inscription fermée aussi ; 8 caractères au minimum (CPT-2) |
| `accounts.py` | Change le nom et le mot de passe | Ajoute la suppression du compte (CPT-5) |
| `worker.py` | Aperçus de liens, corbeille | Notifications, import des magasins, nettoyage |
| `default.conf.template` | Site, sessions web, API | Garde l’API, Keycloak et la protection de sa console ; ajoute le flux en direct |
| `backup.sh`, `restore.sh` | Bases et images | Bases seules ; le répertoire des magasins se réimporte |
| `Theme.kt` et composants Compose | Trois thèmes clairs | Un thème clair et un thème sombre (GEN-5) |

### Non repris

Les écrans du site React, la recherche par assistant IA, le partage de liens et d’images, les aperçus et les illustrations de Didine.

## Données

| Table du serveur | Contenu principal |
| --- | --- |
| `users` | Identifiant Keycloak (`sub`), prénom, langue choisie, préférences de notification, codes d’invitation refusés |
| `households` | Nom, révision, administrateur |
| `members` | Utilisateur et foyer ; **unicité sur l’utilisateur** (FOY-3) |
| `invitations` | Code de 4 chiffres, expiration à une heure, date d’utilisation |
| `lists` | Nom, auteur, création, archivage (automatique ou non), suppression, révision |
| `items` | Nom, quantité, note, auteur, état, révision ; achat : opération d’origine, acheteur, date, magasin, origine du magasin |
| `operations` | Identifiants déjà traités et leur résultat, pour ne rien appliquer deux fois |
| `epoch` | Un numéro qui change après une restauration, pour que les téléphones repartent de zéro |
| `devices` | Jeton FCM par téléphone, ou adresse Web Push et clés publiques par navigateur ; langue de l’appareil |
| `notices` | Notifications à envoyer et regroupements en cours |
| `stores` | Enseigne (`brand:wikidata`), nom, commune, adresse, position, rayon du bâtiment, identifiant OpenStreetMap |
| `directory` | Dernier import : date, régions, et le fichier compressé des téléphones |

- Le téléphone a les mêmes listes, articles et magasins, plus deux tables locales : les **opérations en attente** et les **positions d’achat**.
- L’article garde une copie de l’enseigne et de la commune (« Lidl », « Livry-Gargan »). L’historique reste donc exact si le magasin ferme ou disparaît d’OpenStreetMap.
- Une liste supprimée est d’abord marquée, puis effacée après 180 jours. C’est ce qui permet de la rétablir (CNF-5).
- Un auteur ou un acheteur dont le compte est supprimé devient une référence vide, affichée « Ancien membre » (CPT-5).
- Tout l’historique est copié sur le téléphone. Ce ne sont que des textes : cela dépasse les 12 mois demandés (HLG-6) et rend la recherche immédiate.

## Synchronisation

```mermaid
sequenceDiagram
  participant A as Téléphone de Paul
  participant S as api
  participant W as worker
  participant B as Téléphone de Marie
  A->>A: Achat enregistré et affiché aussitôt
  A->>S: POST /operations
  S->>S: Règles CNF, nouvelle révision du foyer
  S-->>A: Résultat
  S-->>B: Flux en direct : « révision 128 »
  B->>S: GET /changes?since=127
  S-->>B: Article acheté, magasin, acheteur
  S->>W: Notification à préparer
  W->>B: FCM, si l’application n’est pas ouverte sur la liste
```

1. Chaque action crée une opération avec un identifiant unique, enregistrée dans la même transaction que son effet à l’écran (GEN-2).
2. WorkManager les envoie dans l’ordre dès qu’il y a du réseau, même après un redémarrage (HLG-2). Le nombre d’opérations en attente alimente le bandeau (HLG-1).
3. Le serveur verrouille le foyer, applique la règle, augmente la révision et répond. Une opération reçue deux fois rend le même résultat.
4. Application ouverte, le téléphone écoute `GET /events`. Le flux n’annonce qu’un numéro de révision ; les données passent toujours par `GET /changes`. Une coupure ne fait donc rien perdre.

Le flux se ferme à l’expiration du jeton (5 minutes) et se rouvre avec un nouveau. Les sept règles de conflit sont tranchées **par le serveur** :

| Règle | Application |
| --- | --- |
| CNF-1 | La date d’achat corrigée la plus ancienne l’emporte. L’autre acheteur reçoit un avis de doublon |
| CNF-2 | Un achat rétablit l’article supprimé. Une suppression est ignorée si l’article a été acheté entre-temps |
| CNF-3 | La modification la plus récente l’emporte, à la date corrigée |
| CNF-4 | Les deux lignes sont gardées ; le téléphone compare les noms normalisés et signale le doublon |
| CNF-5 | Une opération sur une liste supprimée la rétablit |
| CNF-6 | Un achat est accepté dans une liste archivée |
| CNF-7 | Un choix manuel l’emporte sur une reconnaissance automatique ; entre deux choix manuels, le plus récent |

Une liste est classée au moment où son dernier article à acheter est acheté ou supprimé, s’il reste au moins un achat (LIS-4). Un article de nouveau à acheter la rouvre, mais seulement si elle a été classée automatiquement (LIS-8). Une liste réactivée à la main reste ouverte jusqu’au prochain achat qui la termine. Le téléphone applique les mêmes règles sans attendre le serveur.

Annuler un achat désigne l’opération d’achat visée. Une annulation envoyée en retard n’efface donc jamais l’achat d’un autre membre. Si le serveur refuse la suppression d’une liste qui contient un achat fait ailleurs (LIS-5), le téléphone la fait réapparaître et l’explique.

## Langues

Les textes sont dans `values/strings.xml` (français) et `values-en` pour Android, et dans `src/locales` pour le site (i18next). Le serveur n’envoie que des codes d’erreur, que chaque client traduit. Seul le texte des notifications vient de lui : il l’écrit dans la langue du compte ou, sans choix, dans celle que l’appareil a donnée en s’inscrivant. Les pages de connexion suivent le téléphone ou le navigateur, et permettent d’en changer.

## Site web

- Il applique les mêmes règles que le téléphone : copie locale, opérations en attente, choix du magasin, flux en direct. Une fois ouvert, il fonctionne sans réseau.
- **La page ne voit aucun jeton.** Un cookie `HttpOnly` porte la session ; pour `/webapi/`, nginx le vérifie auprès d’`oauth2-proxy` et le remplace par le jeton attendu par l’API. Une écriture venue d’un autre site est refusée d’après son en-tête `Origin`.
- La session dure 30 jours sans usage. Le jeton est renouvelé côté serveur.
- Les onglets partagent la copie locale ; un seul synchronise à la fois.
- La déconnexion efface la copie locale et retire le navigateur du serveur.

La position, la dictée et les notifications dépendent du navigateur. Sans reconnaissance vocale, le microphone n’apparaît pas. Selon le navigateur, le son dicté est traité par son éditeur, Google pour Chrome.

## Reconnaissance du magasin

### Préparer le répertoire, chaque mois

1. Le `worker` télécharge l’extrait régional de Geofabrik : 342 Mo pour l’Île-de-France au 28 décembre 2026. La France entière pèse 5,1 Go, d’où le choix d’une ou plusieurs régions par `STORE_REGIONS`.
2. `osmium` garde les commerces utiles aux courses et les limites communales.
3. `shapely` détermine la commune de chaque magasin (REC-5).
4. Les tables sont remplacées en une transaction. Un import vide, ou qui perd plus de 30 % des magasins, est refusé : l’ancien répertoire reste en service.
5. Un fichier compressé et numéroté est préparé pour les téléphones.

Le téléphone télécharge ce fichier en arrière-plan et le remplace quand la version change. La « zone habituelle » de REC-2 est donc la région configurée. `STORE_REGIONS_ONLINE` ajoute des régions cherchées seulement sur le serveur (REC-3).

Mesuré le 28 décembre 2026 pour l’Île-de-France : 8 403 magasins, un fichier de 208 Ko, et un import de 28 secondes qui prend 2 Go de mémoire. Il tourne dans un processus à part, qui rend cette mémoire à la fin, et le conteneur est limité à 3 Go.

Seuls les commerces de courses courantes sont importés : supermarchés, supérettes, primeurs, surgelés, magasins bio. Les boulangeries et les boucheries se saisissent à la main : il y en a près de presque chaque supermarché, et la question « Dans quel magasin êtes-vous ? » reviendrait sans cesse. Avec ce choix, environ un tiers des magasins d’enseigne n’ont aucun voisin à moins de 150 mètres ; ailleurs, la question se pose.

### Au moment de l’achat

```mermaid
flowchart TD
  buy["Article validé"] --> fresh{"Position de moins<br/>de 2 minutes ?"}
  fresh -->|non| fix["Relever la position"]
  fresh -->|oui| near
  fix --> ok{"Position précise ?"}
  ok -->|non| last{"Dernier achat<br/>de moins de 30 min ?"}
  last -->|oui| same["Même magasin"]
  last -->|non| none["Magasin non précisé"]
  ok -->|oui| near["Magasins à moins de 150 m"]
  near -->|un seul| auto["Associé"]
  near -->|plusieurs| ask["Question posée une fois<br/>(réponse valable 2 h)"]
  near -->|aucun| region{"Dans la région<br/>du répertoire ?"}
  region -->|oui| none
  region -->|non| remote["POST /stores/nearby,<br/>avec du réseau"]
```

- L’achat est déjà enregistré quand ce parcours commence. Le magasin part ensuite dans une opération séparée (MAG-2).
- La recherche se fait dans la base du téléphone : un rectangle indexé, puis la distance exacte, comptée depuis les murs du bâtiment.
- Une position dont la marge d’erreur dépasse 100 mètres est traitée comme imprécise. Ce seuil est à régler en magasin.
- **La position reste dans une table locale**, effacée dès que le magasin est connu ou après 30 jours (GEN-7). Le serveur ne la conserve ni ne la journalise. Seul le cas « hors région » la lui transmet, dans le corps de la requête.
- « Hors région » veut dire : aucun magasin du répertoire à moins de 5 km.
- Les logos sont des images de l’application, rangées par identifiant d’enseigne. En ajouter un demande une nouvelle version ; d’ici là, l’initiale s’affiche (MAG-9).

## Notifications

1. L’opération acceptée crée ou complète une ligne de `notices`, dans la même transaction.
2. Le `worker`, réveillé par PostgreSQL (`LISTEN/NOTIFY`), compose le texte d’après l’état du moment, puis envoie un message FCM à chaque téléphone du foyer, sauf à ceux de l’auteur et des membres ayant coupé ce type (NOT-6). Un achat annulé entre-temps n’est pas annoncé.
3. Un envoi manqué est retenté toutes les 30 secondes, pendant une heure. Un numéro de version évite qu’un message en retard remplace un plus récent.
4. Le téléphone affiche la notification dès réception, sans autre appel réseau, puis se synchronise.

| Règle | Solution |
| --- | --- |
| NOT-4, regroupement | Le serveur compte les actions d’une même personne sur une même liste à moins de 2 minutes d’intervalle. Le téléphone remplace la notification précédente et ne sonne qu’à la première |
| NOT-5, ouverture | Le message contient l’identifiant de la liste |
| NOT-7, liste affichée | Le téléphone n’affiche rien si cette liste est à l’écran |
| HLG-3, retour du réseau | La notification part quand le serveur reçoit l’opération |

FCM peut ralentir les messages prioritaires qui n’aboutissent pas à une notification visible. Le serveur n’en envoie donc pas aux téléphones qui ont refusé les notifications.

Sans clé Firebase sur le serveur, ou sans ses réglages dans l’application, les notifications sont coupées et le reste fonctionne. À la déconnexion, le téléphone est retiré du serveur.

Pour un navigateur, le texte est chiffré (RFC 8291) : le service de son éditeur le transporte sans pouvoir le lire. Le serveur n’accepte que les adresses des services connus. Si le navigateur a une page ouverte sur la liste, rien ne s’affiche.

Vers un téléphone Android, le texte (prénom, article, liste) transite par Google. Il ne contient jamais d’e-mail, de position ni de magasin.

## Comptes et foyer

| Sujet | Solution |
| --- | --- |
| Écran de connexion | Pages Keycloak aux couleurs de l’application, ouvertes dans le navigateur du téléphone. L’application ne voit jamais le mot de passe |
| Création d’un compte (CPT-1, CPT-2) | Par l’administrateur, dans la console Keycloak : identifiant, prénom et mot de passe temporaire, à remplacer à la première connexion |
| Mot de passe oublié (CPT-3) | Nouveau mot de passe temporaire donné dans la console. Aucun e-mail n’est envoyé |
| Session (CPT-4) | Jeton hors ligne valable 365 jours sans usage, renouvelé à chaque utilisation |
| Invitation (FOY-2) | Code aléatoire de 4 chiffres, valable une heure pour une seule personne, jamais redonné pendant ce temps. Un code court se devine : 5 erreurs par personne et par heure, 10 invitations par foyer et par heure |
| Retrait (FOY-4) | L’API refuse aussitôt l’accès ; à la reconnexion, le téléphone efface sa copie |
| Adresse du serveur | Inscrite dans l’application, contrairement à SaveForDidine où elle se saisit |

L’inscription est fermée : seules les personnes à qui l’administrateur a créé un compte peuvent se connecter. Le réglage `ALLOW_NEW_HOUSEHOLDS`, coupé une fois votre foyer créé, évite en plus la création d’un second foyer par erreur.

## API

Toutes les routes commencent par `/api/v1` et exigent un jeton, sauf mention contraire. Le site appelle les mêmes sous `/webapi/v1`, avec son cookie.

| Route | Rôle |
| --- | --- |
| `GET /server` | Publique : version et adresse de connexion |
| `GET`, `DELETE /me` | Profil, suppression du compte |
| `PATCH /me` | Langue choisie, `fr` ou `en` |
| `PATCH /me/notifications` | Types de notification voulus |
| `POST /household`, `PATCH /household` | Créer ou renommer le foyer |
| `POST /household/invitations`, `POST /household/join` | Inviter, rejoindre |
| `DELETE /household/members/{id}`, `PUT /household/administrator` | Retirer ou quitter, désigner l’administrateur |
| `POST /operations` | Toutes les actions sur les listes et les articles |
| `GET /changes` | Changements depuis une révision |
| `GET /events` | Flux en direct (SSE) |
| `PUT`, `DELETE /devices/{id}` | Jeton FCM du téléphone, ou abonnement du navigateur |
| `GET /stores/directory` | Répertoire compressé des magasins |
| `POST /stores/nearby` | Magasins proches, hors de la région |
| `GET /app/version`, `GET /app/apk` | Mise à jour ; l’APK est public pour permettre la première installation |

## Sécurité et vie privée

- HTTPS uniquement ; la version publiée de l’application refuse le HTTP simple.
- Chaque requête est limitée au foyer du jeton. Une donnée d’un autre foyer répond « introuvable ».
- Conteneurs sans privilèges ; base sans port publié ; console Keycloak fermée à Internet par défaut, ouverte sur `/auth/admin/` si `ADMIN_URL` est rempli.
- Secrets dans `.env`, dont la clé de compte de service Firebase et celle du Web Push. Clé de signature de l’APK hors du dépôt.
- Journaux sans jeton, nom d’article ni position.
- Aucune sauvegarde de l’application vers Google (`allowBackup="false"`).
- Autorisations Android : réseau, notifications, position précise pendant l’utilisation, microphone pendant la dictée. Selon le téléphone, le son dicté peut être traité par le service vocal de Google. Aucune localisation en arrière-plan (GEN-8).

## Déploiement

| Conteneur | Rôle | Accès à Internet en sortie |
| --- | --- | --- |
| `edge` | nginx : entrée unique, site, page de téléchargement de l’APK réservée aux comptes | Non |
| `oauth2-proxy` | Connexion au site par Keycloak, session de 30 jours dans un cookie chiffré | Non |
| `api` | FastAPI, règles, flux en direct | Non |
| `worker` | FCM, Web Push, import des magasins, nettoyage | Oui |
| `keycloak` | Comptes | Non nécessaire |
| `postgres` | Bases de l’application et de Keycloak | Non |
| `caddy` | Certificat HTTPS, facultatif | Oui |

La pile est **séparée de celle de SaveForDidine**, même sur le même serveur : autres ports, autre base, autre Keycloak. Une panne ou une mise à jour de l’une ne touche pas l’autre. Le prix est d’environ 1 Go de mémoire supplémentaire, d’après la mesure faite sur SaveForDidine, dont 0,8 Go pour Keycloak.

La sauvegarde quotidienne garde 14 copies et peut les envoyer sur une autre machine.

### Installation de l’APK en 2027

Google étend en 2027 à tous les pays la vérification des développeurs, y compris pour les applications installées hors du Play Store. Le compte gratuit à **diffusion limitée** convient à un foyer : 50 téléphones au plus, sans pièce d’identité. Il faudra y enregistrer le nom de l’application et sa clé de signature. SaveForDidine est concerné aussi.

## Organisation du dépôt

```text
ma-liste-de-courses-partagee/
├── application/
│   ├── android/        application Kotlin
│   ├── web/            site React
│   ├── server/         API, worker, migrations
│   ├── edge/           nginx
│   ├── keycloak/       realm, script de réglage, thème
│   └── tests/          essais de bout en bout, exemples communs
├── deploy/             compose.yaml, déploiement, sauvegarde
├── publier-images.ps1  images vers Docker Hub
├── VERSION             numéro de version des images
├── VERSION_APK         numéro de version de l’application Android
└── spécifications/
```

Versions de départ, celles de SaveForDidine : Python 3.14, FastAPI 0.168, SQLAlchemy 2.1, PostgreSQL 18.7, Keycloak 26.8.3, Kotlin 2.5.0, Room 2.8.5, WorkManager 2.12.0, Android 10 au minimum. S’y ajoutent `osmium` 4.4.0, `shapely` 2.2.0, `play-services-location` 21.4.0 et Firebase BoM 35.3.0. Toutes sont figées par fichier de verrouillage.

## Lots de réalisation

Au 28 décembre 2026, les lots 1 à 5 sont réalisés, et le site web en reprend les fonctions. Chaque lot se termine par une version utilisable. Les numéros de recette renvoient aux spécifications.

| Lot | Contenu | Recette |
| --- | --- | --- |
| 1. Socle | Copie et renommage, serveur, comptes, foyer, invitations | 1 |
| 2. Listes | Listes, articles, dictée, opérations, hors ligne, flux en direct | 6, 7, 15 et 17, hors notifications |
| 3. Notifications | FCM, regroupement, préférences | 2 à 5, 8 |
| 4. Magasins | Import, position, logos, correction à la main | 9 à 12 |
| 5. Historique | Archivage, classement automatique, recherche, filtres | 13, 14, 16 |
| 6. Mise en service | APK signé, sauvegarde restaurée une fois, essai en magasin | Les 17 scénarios |

Les règles CNF, le regroupement des notifications et le choix du magasin ont des tests automatiques. La précision du GPS ne se vérifie qu’en magasin.

## Risques

| Risque | Réponse |
| --- | --- |
| GPS imprécis dans un bâtiment | Reprise du dernier magasin, question unique, correction à la main |
| Magasin absent ou erroné dans OpenStreetMap | Saisie à la main ; correction possible dans OpenStreetMap, reprise à l’import suivant |
| Économie d’énergie de certains téléphones | Messages FCM prioritaires ; synchronisation à chaque ouverture |
| Perte de la clé de signature | Copie hors du PC : sans elle, chacun doit réinstaller l’application |

## Points à décider

- [x] **Serveur et nom de domaine** : même machine que SaveForDidine, avec une pile séparée. L’adresse et les accès sont dans le dépôt de déploiement privé.
- [x] **Comptes** : créés par l’administrateur dans Keycloak, sans inscription ni e-mail, comme dans SaveForDidine.
- [ ] **Notifications** : accepter que leur texte transite par Google (proposé), ou afficher un message neutre du type « Nouvelle activité » ?
- [ ] **Foyers** : création d’un second foyer bloquée une fois le vôtre créé (proposé), ou laissée possible ?
- [ ] **Régions** : l’Île-de-France suffit-elle ?

## Sources

- [Tarifs Firebase](https://firebase.google.com/pricing) et [priorité des messages FCM](https://firebase.google.com/docs/cloud-messaging/android-message-priority)
- [Vérification des développeurs Android](https://developer.android.com/developer-verification/guides) et [diffusion limitée](https://developer.android.com/developer-verification/guides/limited-distribution)
- [Conservation des données Google Places](https://developers.google.com/maps/documentation/places/web-service/policies) et [usage d’Overpass](https://wiki.openstreetmap.org/wiki/Overpass_API)
- [Extraits Geofabrik](https://download.geofabrik.de/europe/france.html) et [administration de Keycloak](https://www.keycloak.org/docs/latest/server_admin/)
