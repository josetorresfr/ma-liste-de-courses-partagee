# Ma liste de courses partagée : spécifications fonctionnelles

28 déc. 2026 · José Torres

## Objectif et périmètre

L’application permet aux membres d’un même foyer de tenir leurs listes de courses en commun et de savoir, pendant les achats, ce qui est déjà dans le panier. Elle retient aussi dans quel magasin chaque article a été acheté et conserve l’historique des listes. Elle est réservée à un usage privé, sur téléphone Android et dans un navigateur.

**Inclus dans la version 1**

- Compte personnel, créé par l’administrateur du serveur, avec identifiant et mot de passe
- Un foyer, que les membres rejoignent sur invitation
- Plusieurs listes partagées
- Ajout, modification, suppression et validation d’articles
- Ajout d’un article à la voix
- Localisation au moment de l’achat et reconnaissance de l’enseigne du magasin
- Affichage du logo du magasin sur les articles achetés
- Historique des listes de courses
- Notifications de création de liste, d’ajout d’article et d’achat
- Fonctionnement complet sans réseau
- Site web offrant les mêmes fonctions

**Exclu de la version 1**

- Publication sur le Google Play Store
- Tri par rayon
- Articles favoris et habituels
- Prix, budget, photos et lecture de codes-barres
- Application iPhone (le site s’y utilise dans le navigateur)
- Inscription libre et envoi d’e-mails
- Suivi de la position en dehors des achats, carte et itinéraires

## Utilisateurs et droits

Tous les membres ont les mêmes droits sur les listes et les articles. Seule la gestion du foyer est réservée à l’administrateur, c’est-à-dire la personne qui l’a créé.

| Action | Membre | Administrateur |
| --- | --- | --- |
| Voir toutes les listes du foyer | Oui | Oui |
| Créer, renommer ou archiver une liste | Oui | Oui |
| Supprimer une liste sans achat | Oui | Oui |
| Consulter l’historique des listes | Oui | Oui |
| Ajouter, modifier, supprimer ou valider un article | Oui | Oui |
| Choisir ou corriger le magasin d’un article acheté | Oui | Oui |
| Régler ses propres notifications et sa localisation | Oui | Oui |
| Quitter le foyer | Oui | Oui, après avoir désigné un autre administrateur |
| Inviter ou retirer un membre | Non | Oui |
| Renommer le foyer | Non | Oui |

## Fonctions et règles de gestion

Chaque règle porte un code, repris dans les critères de recette.

### Compte

- **CPT-1** : l’administrateur du serveur crée chaque compte dans Keycloak, avec un identifiant, un prénom et un mot de passe temporaire. L’e-mail est facultatif. Il n’y a pas d’inscription libre.
- **CPT-2** : à la première connexion, l’utilisateur remplace le mot de passe temporaire par le sien, d’au moins 8 caractères.
- **CPT-3** : en cas d’oubli, l’administrateur du serveur donne un nouveau mot de passe temporaire.
- **CPT-4** : l’utilisateur reste connecté jusqu’à ce qu’il se déconnecte.
- **CPT-5** : l’utilisateur peut supprimer son compte. Ses articles restent dans les listes, sous la mention « Ancien membre ».

### Foyer

- **FOY-1** : après sa première connexion, l’utilisateur crée un foyer ou en rejoint un.
- **FOY-2** : l’administrateur génère un code d’invitation de 4 chiffres, nouveau à chaque invitation, à usage unique et valable une heure, et l’envoie par l’application de son choix.
- **FOY-3** : un utilisateur appartient à un seul foyer à la fois.
- **FOY-4** : un membre retiré perd l’accès aux listes dès que son téléphone se reconnecte.

### Listes

- **LIS-1** : n’importe quel membre du foyer peut créer une liste. Elle a un nom obligatoire de 50 caractères au maximum, par exemple « Supermarché » ou « Anniversaire ».
- **LIS-2** : toute liste est visible par l’ensemble du foyer dès sa création.
- **LIS-3** : l’accueil affiche pour chaque liste le nombre d’articles achetés et le total, par exemple « 4 sur 12 ».
- **LIS-4** : une liste est classée automatiquement dans l’historique dès que tous ses articles ont été achetés. Un membre peut aussi l’archiver à la main avant la fin. Une liste classée peut être réactivée.
- **LIS-5** : seule une liste sans aucun article acheté peut être supprimée. La suppression demande une confirmation et s’applique à tout le foyer. Une liste qui contient au moins un achat ne peut qu’être archivée.
- **LIS-6** : tous les membres du foyer peuvent ajouter des articles à une même liste en même temps. Aucun ajout n’est perdu.
- **LIS-7** : tous les membres du foyer peuvent faire les courses d’une même liste, en tout ou en partie, ensemble ou séparément, dans un ou plusieurs magasins. Chacun voit ce que les autres ont déjà acheté.
- **LIS-8** : une liste vide n’est jamais classée automatiquement. Une liste classée automatiquement redevient active si un achat est annulé ou si un article ajouté hors ligne par un autre membre arrive ensuite.

### Articles

- **ART-1** : un article a un nom obligatoire, une quantité et une note facultatives, par exemple « Lait », « 2 », « demi-écrémé ».
- **ART-2** : la saisie permet d’ajouter plusieurs articles à la suite sans quitter l’écran.
- **ART-3** : si le même nom figure déjà parmi les articles à acheter, l’application le signale et propose d’augmenter la quantité.
- **ART-4** : un appui sur l’article le valide comme acheté. Il passe dans la partie « Achetés », avec le prénom de l’acheteur, l’heure et, s’il est reconnu, le logo du magasin.
- **ART-5** : un second appui annule l’achat et efface le magasin et la position associés.
- **ART-6** : un article supprimé peut être rétabli pendant 5 secondes.
- **ART-7** : une icône « microphone », à côté du champ d’ajout, permet de dicter un article. Un appui lance l’écoute, signalée à l’écran.
- **ART-8** : l’application reconnaît la fin de la phrase, arrête l’écoute d’elle-même et ajoute l’article à la liste. Une phrase ajoute un seul article. Un second appui sur l’icône annule l’écoute. Le microphone n’est jamais actif en dehors de cette écoute.
- **ART-9** : l’article dicté suit les mêmes règles qu’un article saisi, doublons compris (ART-3), et peut être modifié ou supprimé. Si rien n’est compris, l’application le signale et n’ajoute rien.
- **ART-10** : l’application demande l’autorisation Android d’utiliser le microphone au premier appui sur l’icône. En cas de refus, ou si le téléphone n’a pas de reconnaissance vocale, la saisie au clavier fonctionne normalement.

### Localisation et magasin

- **MAG-1** : à la validation d’un article, l’application relève la position GPS du téléphone de l’acheteur. Une position de moins de 2 minutes est réutilisée, pour éviter un relevé à chaque article.
- **MAG-2** : la validation n’attend jamais la position. L’article passe aussitôt dans « Achetés » et le logo apparaît dès que le magasin est reconnu.
- **MAG-3** : la position est comparée à un répertoire de magasins (voir « Reconnaissance du magasin »). S’il n’y a qu’un magasin dans un rayon de 150 mètres, il est retenu automatiquement.
- **MAG-4** : si plusieurs magasins se trouvent dans ce rayon, l’application demande une seule fois « Dans quel magasin êtes-vous ? » et propose les plus proches. La réponse vaut pour les achats suivants, tant que l’acheteur reste dans ce rayon et pendant 2 heures au plus.
- **MAG-5** : si la position est imprécise ou absente, ce qui est fréquent à l’intérieur d’un bâtiment, le magasin du dernier achat de la même personne est repris s’il date de moins de 30 minutes.
- **MAG-6** : sans magasin reconnu, l’article est acheté normalement et affiche « Magasin non précisé ».
- **MAG-7** : tout membre peut choisir ou corriger le magasin d’un article acheté, puis appliquer ce choix aux autres articles de la même liste achetés par la même personne le même jour. Un magasin absent du répertoire se saisit par son nom et sa commune.
- **MAG-8** : chaque article acheté est associé à un seul magasin : une enseigne et une commune, par exemple « Lidl Livry-Gargan », avec l’adresse si elle est connue. Une même liste peut donc contenir des achats faits dans plusieurs magasins.
- **MAG-9** : le logo de l’enseigne s’affiche sur la ligne de l’article acheté, suivi de la commune : logo Lidl et « Livry-Gargan ». Un appui long montre le nom complet et l’adresse du magasin. Sans logo disponible, une pastille porte l’initiale de l’enseigne.
- **MAG-10** : l’application demande l’autorisation Android de localisation précise, « pendant l’utilisation de l’application », au premier achat et en expliquant son utilité. En cas de refus ou de position approximative seulement, le magasin se choisit à la main et le reste fonctionne normalement.
- **MAG-11** : chaque membre peut couper la localisation dans les réglages.

### Historique

- **HIS-1** : toute liste archivée est conservée dans l’historique du foyer, sans limite de durée.
- **HIS-2** : l’historique présente les listes de la plus récente à la plus ancienne, regroupées par mois, avec leur nom, la date d’archivage, le nombre d’articles achetés et les logos des magasins fréquentés.
- **HIS-3** : une liste de l’historique s’ouvre en lecture seule, avec pour chaque article la quantité, la note, l’acheteur, la date, le magasin et sa commune. Seul le magasin peut y être corrigé (MAG-7).
- **HIS-4** : l’historique se filtre par enseigne ou par commune et se cherche par nom de liste ou d’article.
- **HIS-5** : les listes restent dans l’historique quand un membre quitte le foyer ou supprime son compte.
- **HIS-6** : quand le dernier article est acheté, l’application signale que la liste est classée et permet d’annuler.

## Reconnaissance du magasin

La reconnaissance s’appuie sur un répertoire de magasins tiré d’OpenStreetMap, base de données libre qui indique la position, le nom et l’enseigne des commerces.

| Besoin | Service proposé | Règle d’utilisation |
| --- | --- | --- |
| Position du téléphone | Service de localisation d’Android | Uniquement application ouverte, au moment d’un achat |
| Magasins proches et enseigne | OpenStreetMap, par import d’un extrait régional dans le service en ligne | Mise à jour chaque mois ; mention « © OpenStreetMap » dans les réglages |
| Logos | Jeu de logos intégré à l’application, un par enseigne | Lidl, naturéO et Grand Frais au minimum ; liste à compléter avec les magasins du foyer |

- **REC-1** : l’enseigne est reconnue par son identifiant commun (`brand:wikidata`) et non par son nom, dont l’écriture varie d’un magasin à l’autre (« Naturéo », « NaturéO », « naturéO »). Le nom ne sert qu’en l’absence d’identifiant.
- **REC-2** : le téléphone garde une copie du répertoire pour la zone habituelle du foyer. La recherche s’y fait directement, même hors ligne, sans envoyer la position à un service extérieur.
- **REC-3** : hors de cette zone, la recherche passe par le service en ligne de l’application, dès que le réseau le permet.
- **REC-4** : l’application n’interroge pas les serveurs publics d’OpenStreetMap (Overpass, Nominatim) à chaque achat, car ils ne sont pas prévus pour l’usage courant d’une application.
- **REC-5** : la commune de chaque magasin est déterminée à l’import du répertoire, d’après les limites communales d’OpenStreetMap, car l’adresse n’est pas toujours renseignée.

Présence des trois enseignes citées dans OpenStreetMap en France, relevée le 28 décembre 2026 :

| Enseigne | Identifiant | Magasins portant cet identifiant |
| --- | --- | --- |
| Lidl | Q151954 | environ 1 700 |
| Grand Frais | Q3114675 | environ 360 |
| naturéO | Q6981018 | environ 30 |

Google Places offre une alternative, mais impose une clé et un compte de facturation, et n’autorise pas à conserver durablement le nom et la position des magasins. Ce dernier point s’accorde mal avec l’historique et le fonctionnement hors ligne.

## Notifications

Trois événements préviennent tous les membres du foyer, sauf l’auteur de l’action.

| Code | Événement | Exemple de message |
| --- | --- | --- |
| NOT-1 | Création d’une liste | Marie a créé la liste « Supermarché » |
| NOT-2 | Ajout d’un article | Marie a ajouté Lait à « Supermarché » |
| NOT-3 | Validation d’un achat en magasin | Paul a acheté Lait (« Supermarché », 5 sur 12) |

- **NOT-4** : les ajouts ou les achats d’une même personne sur une même liste, à moins de 2 minutes d’intervalle, mettent à jour une seule notification : « Paul a acheté 6 articles ». Le téléphone ne sonne qu’au premier.
- **NOT-5** : un appui sur la notification ouvre la liste concernée.
- **NOT-6** : chaque membre active ou coupe séparément les trois types de notification.
- **NOT-7** : aucune notification ne s’affiche pour la liste que le membre est en train de regarder ; l’écran se met à jour directement.
- **NOT-8** : l’application demande l’autorisation Android d’envoyer des notifications en expliquant leur utilité. En cas de refus, le reste fonctionne normalement.

## Fonctionnement hors ligne

Sans réseau, toutes les actions sur les listes et les articles restent possibles. Elles sont enregistrées sur le téléphone, puis envoyées automatiquement au retour du réseau.

- **HLG-1** : un bandeau discret indique « Hors ligne » et le nombre de modifications en attente.
- **HLG-2** : les modifications en attente survivent à la fermeture de l’application et au redémarrage du téléphone.
- **HLG-3** : les autres membres sont notifiés quand les modifications sont envoyées, pas au moment de l’action hors ligne.
- **HLG-4** : la connexion et la gestion du foyer demandent du réseau.
- **HLG-5** : la position est relevée au moment de l’achat, même sans réseau. Le magasin est recherché dans le répertoire du téléphone, ou au retour du réseau hors de la zone habituelle.
- **HLG-6** : l’historique des 12 derniers mois reste consultable sans réseau.
- **HLG-7** : sans réseau, la dictée ne fonctionne que si le téléphone dispose de la reconnaissance vocale hors ligne de la langue affichée. Sinon, l’application le signale.

Quand deux membres modifient la même chose avant de se synchroniser, ces règles s’appliquent :

| Code | Situation | Résultat |
| --- | --- | --- |
| CNF-1 | Deux personnes valident le même article | L’article est acheté ; le premier achat est conservé, avec son magasin, et le second acheteur est averti du doublon |
| CNF-2 | L’une valide l’article, l’autre le supprime | L’achat l’emporte, l’article reste visible dans « Achetés » |
| CNF-3 | Deux personnes modifient le nom, la quantité ou la note | La modification la plus récente est conservée |
| CNF-4 | Deux personnes ajoutent un article du même nom | Les deux lignes sont gardées et signalées comme doublon possible |
| CNF-5 | L’une ajoute ou valide un article, l’autre supprime la liste | La liste est rétablie avec cet article |
| CNF-6 | L’une valide un article, l’autre archive la liste | L’achat est enregistré dans la liste archivée |
| CNF-7 | Deux personnes corrigent le magasin d’un même article | La correction la plus récente est conservée ; elle l’emporte toujours sur la reconnaissance automatique |

## Écrans

L’application compte sept écrans. Une fois connecté, l’utilisateur arrive directement sur ses listes.

| Écran | Contenu | Actions principales |
| --- | --- | --- |
| Connexion | Identifiant, mot de passe | Se connecter, remplacer le mot de passe temporaire |
| Rejoindre un foyer | Code d’invitation | Créer un foyer, saisir un code |
| Mes listes | Listes actives et leur avancement, accès à l’historique | Ouvrir, créer, renommer, archiver, supprimer une liste sans achat |
| Détail d’une liste | Articles à acheter, puis articles achetés avec le logo du magasin | Ajouter au clavier ou à la voix, valider, modifier, supprimer, corriger le magasin |
| Historique | Listes archivées par mois, avec les logos des magasins | Ouvrir, chercher, filtrer par enseigne ou commune, réactiver |
| Foyer | Membres et administrateur | Inviter, retirer, quitter |
| Réglages | Profil, notifications, localisation, mentions légales | Modifier, se déconnecter, supprimer le compte |

Le détail d’une liste doit s’utiliser d’une seule main en magasin : grandes lignes, zone d’appui sur toute la largeur et champ d’ajout en bas de l’écran.

## Site web

Les règles de ce document s’appliquent aussi au site, avec ces particularités :

- **WEB-1** : la session reste ouverte tant que le site est utilisé au moins une fois tous les 30 jours.
- **WEB-2** : le navigateur demande lui-même les autorisations de position, de microphone et de notification. Un refus laisse le reste fonctionner.
- **WEB-3** : l’icône du microphone n’apparaît que si le navigateur propose la reconnaissance vocale.
- **WEB-4** : le site s’ouvre sans réseau s’il a déjà été ouvert sur cet appareil. Les modifications en attente partent à la prochaine ouverture avec du réseau.
- **WEB-5** : se déconnecter efface les listes de cet appareil.
- **WEB-6** : sur iPhone, les notifications demandent d’ajouter le site à l’écran d’accueil.

## Données et exigences générales

Le partage entre téléphones impose un service en ligne qui gère les comptes, conserve les listes et leur historique, tient à jour le répertoire des magasins et envoie les notifications.

| Donnée | Informations conservées |
| --- | --- |
| Utilisateur | Identifiant, prénom, e-mail facultatif, foyer, préférences de notification et de localisation |
| Foyer | Nom, administrateur, membres, invitations en cours |
| Liste | Nom, auteur, date de création, état (active ou archivée), date d’archivage |
| Article | Nom, quantité, note, auteur, état, acheteur, date d’achat, magasin, origine du magasin (reconnu ou choisi à la main) |
| Position d’achat (temporaire) | Latitude, longitude, précision et heure du relevé, effacées selon GEN-7 |
| Magasin | Enseigne, nom, commune, adresse, position du magasin, identifiant OpenStreetMap |
| Enseigne | Nom, identifiant commun, logo |

- **GEN-1** : avec du réseau, une modification apparaît chez les autres membres en moins de 3 secondes, application ouverte.
- **GEN-2** : un article validé change d’état immédiatement à l’écran, avec ou sans réseau.
- **GEN-3** : les échanges sont chiffrés, et le mot de passe n’est jamais conservé en clair.
- **GEN-4** : un foyer n’accède jamais aux données d’un autre.
- **GEN-5** : l’application et le site sont en français et en anglais. Ils suivent la langue du téléphone ou du navigateur, et sont en français si elle n’est ni l’une ni l’autre. L’utilisateur peut changer de langue dans les réglages : ce choix suit son compte sur tous ses appareils, notifications comprises. L’application suit aussi le thème clair ou sombre du téléphone.
- **GEN-6** : les textes suivent la taille de police du téléphone, et l’état d’un article ne repose pas sur la seule couleur.
- **GEN-7** : la position d’achat sert uniquement à trouver le magasin. Elle n’est jamais montrée aux autres membres, qui ne voient que le magasin, et elle est effacée dès que le magasin est connu, ou après 30 jours sinon. Seuls le magasin et sa commune sont conservés avec l’article.
- **GEN-8** : la position n’est jamais relevée en arrière-plan ni en dehors d’un achat.
- **GEN-9** : dans un magasin du répertoire, avec une position précise, le logo s’affiche en moins de 5 secondes.
- **GEN-10** : le logo est toujours accompagné du nom de l’enseigne pour les lecteurs d’écran, et reste lisible en thème clair comme en thème sombre.
- **GEN-11** : l’application n’enregistre et ne conserve aucun son. Seul le texte reconnu est utilisé.

## Critères de recette

La version 1 est acceptée quand ces dix-sept scénarios réussissent sur deux téléphones, A et B, appartenant au même foyer.

| N° | Scénario | Résultat attendu | Règles |
| --- | --- | --- | --- |
| 1 | B se connecte avec le mot de passe temporaire reçu, choisit le sien et saisit le code envoyé par A | B voit toutes les listes du foyer | CPT-1, CPT-2, FOY-2, LIS-2 |
| 2 | A crée une liste | B est notifié et l’ouvre depuis la notification | NOT-1, NOT-5 |
| 3 | A ajoute un article | B est notifié | ART-1, NOT-2 |
| 4 | B valide un article en magasin | A est notifié et voit l’article dans « Achetés » avec le prénom de B | ART-4, NOT-3 |
| 5 | B valide 6 articles en une minute | A n’a qu’une notification, qui indique 6 articles | NOT-4 |
| 6 | B passe en mode avion, valide 3 articles, redémarre son téléphone puis retrouve le réseau | Les 3 achats arrivent chez A, sans perte | HLG-2, HLG-3 |
| 7 | A et B valident le même article hors ligne | Un seul achat est conservé et le second acheteur est averti | CNF-1 |
| 8 | B coupe les notifications d’ajout | B ne reçoit plus que les créations de liste et les achats | NOT-6 |
| 9 | B valide un article dans un Lidl, puis un autre dans un Grand Frais | A voit chaque article avec le logo du bon magasin et sa commune | MAG-1, MAG-3, MAG-8, MAG-9 |
| 10 | B, en mode avion, valide un article dans un magasin de la zone habituelle | Le logo s’affiche chez B sans réseau, puis chez A après l’envoi | REC-2, HLG-5 |
| 11 | B refuse la localisation et valide un article | L’achat est enregistré sans magasin, et B peut le choisir à la main | MAG-6, MAG-7, MAG-10 |
| 12 | B valide un article là où deux magasins sont voisins | L’application demande le magasin une seule fois et le garde pour l’article suivant | MAG-4 |
| 13 | A archive une liste contenant des achats | A et B la retrouvent dans l’historique avec acheteurs, dates et magasins | LIS-4, HIS-1, HIS-2, HIS-3 |
| 14 | A tente de supprimer une liste contenant un achat | La suppression est refusée et l’archivage est proposé | LIS-5 |
| 15 | A et B ajoutent chacun des articles à la même liste au même moment, puis en achètent chacun une partie | Tous les articles sont présents, chacun avec son acheteur | LIS-6, LIS-7 |
| 16 | B achète le dernier article d’une liste | La liste passe dans l’historique chez A et B sans autre action | LIS-4, HIS-6 |
| 17 | A appuie sur le microphone, dit « lait demi-écrémé », puis se tait | L’écoute s’arrête seule et « Lait demi-écrémé » apparaît dans la liste chez A et B | ART-7, ART-8 |

## Points à décider

Les règles ci-dessus reposent sur des propositions à valider avant le développement.

- [ ] **Regroupement des notifications** : une seule notification mise à jour pour les actions rapprochées (proposé), ou une par article ?
- [ ] **Visibilité des listes** : toutes visibles par le foyer (proposé), ou possibilité de listes privées ?
- [ ] **Invitations** : réservées à l’administrateur (proposé), ou ouvertes à tous les membres ?
- [ ] **Articles non achetés** : ils restent dans la liste archivée (proposé), ou sont reportés dans une nouvelle liste ?
- [ ] **Source des magasins** : OpenStreetMap (proposé), ou Google Places ?
- [ ] **Durée de l’historique** : illimitée et sans suppression possible (proposé), ou suppression autorisée à l’administrateur ?
- [ ] **Enseignes** : quels magasins le foyer fréquente-t-il, pour préparer les logos ? Les logos sont des marques déposées : leur usage est à réexaminer si l’application sort du cadre privé.
- [ ] **Service en ligne** : solution hébergée prête à l’emploi, ou serveur personnel ?
- [ ] **Téléphones** : quels modèles et quelle version d’Android le foyer utilise-t-il ?
