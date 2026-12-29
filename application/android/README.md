# Application Android

Kotlin et Jetpack Compose, à partir d'Android 10.

## Construire

Ouvrez ce dossier dans Android Studio, ou utilisez un JDK 21 ou plus récent :

```
./gradlew testDebugUnitTest lintTrial assembleTrial
```

| Variante | Usage | Serveur | Signature |
| --- | --- | --- | --- |
| `debug` | Développement | `http://localhost:8096` | Clé de débogage du PC |
| `trial` | Essai avec la vitesse réelle, installée à côté de la version publiée | Le vôtre | Clé de débogage du PC |
| `release` | Publication | Le vôtre | Clé de signature |

L'adresse de votre serveur n'est pas dans le dépôt. Écrivez-la dans `local.properties`, que Git ignore :

```
server.url=https://courses.example.org
```

Si Gradle échoue avec « Unable to establish loopback connection », donnez à Java un autre dossier temporaire : `JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:\chemin\court`.

Les notifications demandent aussi `app/google-services.json`, que Git ignore : voir [Notifications](../../deploy/README.md#notifications). Sans ce fichier, l'application se construit et fonctionne sans elles.

## Essayer avec le serveur de développement

Avec la [pile locale](../../deploy/README.md) démarrée et un téléphone ou un émulateur branché :

```
adb reverse tcp:8096 tcp:8096
./gradlew installDebug
```

## Publier

Une application ne se met à jour qu'avec une version signée par la même clé. **Si la clé est perdue, chacun doit désinstaller puis réinstaller l'application.** Gardez-en une copie, avec ses mots de passe, hors du PC.

1. Créez la clé une seule fois, hors de ce dossier : `keytool -genkeypair -v -keystore listecourses.keystore -alias listecourses -keyalg RSA -keysize 4096 -validity 10000`.
2. Décrivez-la dans `keystore.properties`, que Git ignore : `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
3. Augmentez le numéro du fichier `VERSION_APK`, à la racine du dépôt (`0.2` ou `0.2.1`) : le `versionCode` en est calculé. Puis lancez `./gradlew testDebugUnitTest assembleRelease`.

## Ajouter un logo

Déposez une image dans `app/src/main/assets/logos/`, nommée d'après l'identifiant de l'enseigne sur [Wikidata](https://www.wikidata.org) : `Q6981018.webp` pour naturéO. Une hauteur de 96 pixels suffit, sur fond blanc ou transparent. Sans image, l'application affiche l'initiale. Notez l'origine de l'image dans `app/src/main/assets/licenses.txt`.

Les logos présents viennent de Wikimedia Commons. Ce sont des marques déposées : leur usage est à réexaminer si l'application sort du cadre privé.

## Essayer la position sur l'émulateur

`adb emu geo fix 2.5140 48.9114` (longitude puis latitude) place le téléphone près d'un Lidl. Une position de moins de 2 minutes est réutilisée : attendez avant d'en changer.

## Le code

| Fichier | Rôle |
| --- | --- |
| `Places.kt`, `Here.kt` | Le magasin de chaque achat, et la position du téléphone |
| `Alerts.kt` | Les notifications : jeton du téléphone, affichage, ouverture |
| `ui/Dictation.kt` | La dictée d'un article, par le service vocal du téléphone |
| `Library.kt` | Les actions, leur effet immédiat et la synchronisation |
| `Store.kt` | La base du téléphone |
| `App.kt` | L'envoi, le flux en direct et le retour du réseau |
| `Account.kt`, `Vault.kt` | La connexion et les jetons chiffrés |
| `ui/` | Les écrans |
| `res/values`, `res/values-en` | Les textes en français et en anglais ; `lintDebug` refuse une traduction absente |

Les règles qui départagent deux téléphones sont dans le serveur (`operations.py`). `Library.apply` en reprend l'effet, pour l'afficher sans attendre.
