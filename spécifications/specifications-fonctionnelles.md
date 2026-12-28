# Ma liste de courses partagée : spécifications fonctionnelles

28 déc. 2026 · José Torres

## Objectif et périmètre

L’application permet aux membres d’un même foyer de tenir leurs listes de courses en commun et de savoir, pendant les achats, ce qui est déjà dans le panier. Elle est réservée à un usage privé sur téléphone Android.

**Inclus dans la version 1**

- Compte personnel avec e-mail et mot de passe
- Un foyer, que les membres rejoignent sur invitation
- Plusieurs listes partagées
- Ajout, modification, suppression et validation d’articles
- Notifications de création de liste, d’ajout d’article et d’achat
- Fonctionnement complet sans réseau

**Exclu de la version 1**

- Publication sur le Google Play Store
- Tri par rayon
- Articles favoris et habituels
- Prix, budget, photos et lecture de codes-barres
- Version iPhone ou web

## Utilisateurs et droits

Tous les membres ont les mêmes droits sur les listes et les articles. Seule la gestion du foyer est réservée à l’administrateur, c’est-à-dire la personne qui l’a créé.

| Action | Membre | Administrateur |
| --- | --- | --- |
| Voir toutes les listes du foyer | Oui | Oui |
| Créer, renommer, archiver ou supprimer une liste | Oui | Oui |
| Ajouter, modifier, supprimer ou valider un article | Oui | Oui |
| Régler ses propres notifications | Oui | Oui |
| Quitter le foyer | Oui | Oui, après avoir désigné un autre administrateur |
| Inviter ou retirer un membre | Non | Oui |
| Renommer le foyer | Non | Oui |

## Fonctions et règles de gestion

Chaque règle porte un code, repris dans les critères de recette.

### Compte

- **CPT-1** : l’inscription demande un prénom, un e-mail et un mot de passe d’au moins 8 caractères.
- **CPT-2** : l’adresse e-mail est confirmée par un lien avant le premier accès aux listes.
- **CPT-3** : un mot de passe oublié se réinitialise par un lien envoyé par e-mail.
- **CPT-4** : l’utilisateur reste connecté jusqu’à ce qu’il se déconnecte.
- **CPT-5** : l’utilisateur peut supprimer son compte. Ses articles restent dans les listes, sous la mention « Ancien membre ».

### Foyer

- **FOY-1** : après l’inscription, l’utilisateur crée un foyer ou en rejoint un.
- **FOY-2** : l’administrateur génère un code d’invitation à usage unique, valable 7 jours, et l’envoie par l’application de son choix.
- **FOY-3** : un utilisateur appartient à un seul foyer à la fois.
- **FOY-4** : un membre retiré perd l’accès aux listes dès que son téléphone se reconnecte.

### Listes

- **LIS-1** : une liste a un nom obligatoire de 50 caractères au maximum, par exemple « Supermarché » ou « Anniversaire ».
- **LIS-2** : toute liste est visible par l’ensemble du foyer dès sa création.
- **LIS-3** : l’accueil affiche pour chaque liste le nombre d’articles achetés et le total, par exemple « 4 sur 12 ».
- **LIS-4** : une liste terminée peut être archivée. Elle reste consultable et peut être réactivée.
- **LIS-5** : la suppression d’une liste demande une confirmation et s’applique à tout le foyer.

### Articles

- **ART-1** : un article a un nom obligatoire, une quantité et une note facultatives, par exemple « Lait », « 2 », « demi-écrémé ».
- **ART-2** : la saisie permet d’ajouter plusieurs articles à la suite sans quitter l’écran.
- **ART-3** : si le même nom figure déjà parmi les articles à acheter, l’application le signale et propose d’augmenter la quantité.
- **ART-4** : un appui sur l’article le valide comme acheté. Il passe dans la partie « Achetés », avec le prénom de l’acheteur et l’heure.
- **ART-5** : un second appui annule l’achat.
- **ART-6** : un article supprimé peut être rétabli pendant 5 secondes.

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
- **HLG-4** : l’inscription, la connexion et la gestion du foyer demandent du réseau.

Quand deux membres modifient la même chose avant de se synchroniser, ces règles s’appliquent :

| Code | Situation | Résultat |
| --- | --- | --- |
| CNF-1 | Deux personnes valident le même article | L’article est acheté ; le premier achat est conservé et le second acheteur est averti du doublon |
| CNF-2 | L’une valide l’article, l’autre le supprime | L’achat l’emporte, l’article reste visible dans « Achetés » |
| CNF-3 | Deux personnes modifient le nom, la quantité ou la note | La modification la plus récente est conservée |
| CNF-4 | Deux personnes ajoutent un article du même nom | Les deux lignes sont gardées et signalées comme doublon possible |
| CNF-5 | L’une ajoute un article, l’autre supprime la liste | La liste est rétablie avec cet article |

## Écrans

L’application compte six écrans. Une fois connecté, l’utilisateur arrive directement sur ses listes.

| Écran | Contenu | Actions principales |
| --- | --- | --- |
| Connexion | E-mail, mot de passe | Se connecter, s’inscrire, réinitialiser le mot de passe |
| Rejoindre un foyer | Code d’invitation | Créer un foyer, saisir un code |
| Mes listes | Listes actives et leur avancement, accès aux archives | Ouvrir, créer, renommer, archiver, supprimer |
| Détail d’une liste | Articles à acheter, puis articles achetés | Ajouter, valider, modifier, supprimer |
| Foyer | Membres et administrateur | Inviter, retirer, quitter |
| Réglages | Profil, notifications | Modifier, se déconnecter, supprimer le compte |

Le détail d’une liste doit s’utiliser d’une seule main en magasin : grandes lignes, zone d’appui sur toute la largeur et champ d’ajout en bas de l’écran.

## Données et exigences générales

Le partage entre téléphones impose un service en ligne qui gère les comptes, conserve les listes et envoie les notifications.

| Donnée | Informations conservées |
| --- | --- |
| Utilisateur | Prénom, e-mail, foyer, préférences de notification |
| Foyer | Nom, administrateur, membres, invitations en cours |
| Liste | Nom, auteur, date de création, état (active ou archivée) |
| Article | Nom, quantité, note, auteur, état, acheteur, date d’achat |

- **GEN-1** : avec du réseau, une modification apparaît chez les autres membres en moins de 3 secondes, application ouverte.
- **GEN-2** : un article validé change d’état immédiatement à l’écran, avec ou sans réseau.
- **GEN-3** : les échanges sont chiffrés, et le mot de passe n’est jamais conservé en clair.
- **GEN-4** : un foyer n’accède jamais aux données d’un autre.
- **GEN-5** : l’application est en français et suit le thème clair ou sombre du téléphone.
- **GEN-6** : les textes suivent la taille de police du téléphone, et l’état d’un article ne repose pas sur la seule couleur.

## Critères de recette

La version 1 est acceptée quand ces huit scénarios réussissent sur deux téléphones, A et B, appartenant au même foyer.

| N° | Scénario | Résultat attendu | Règles |
| --- | --- | --- | --- |
| 1 | B s’inscrit et saisit le code envoyé par A | B voit toutes les listes du foyer | CPT-1, CPT-2, FOY-2, LIS-2 |
| 2 | A crée une liste | B est notifié et l’ouvre depuis la notification | NOT-1, NOT-5 |
| 3 | A ajoute un article | B est notifié | ART-1, NOT-2 |
| 4 | B valide un article en magasin | A est notifié et voit l’article dans « Achetés » avec le prénom de B | ART-4, NOT-3 |
| 5 | B valide 6 articles en une minute | A n’a qu’une notification, qui indique 6 articles | NOT-4 |
| 6 | B passe en mode avion, valide 3 articles, redémarre son téléphone puis retrouve le réseau | Les 3 achats arrivent chez A, sans perte | HLG-2, HLG-3 |
| 7 | A et B valident le même article hors ligne | Un seul achat est conservé et le second acheteur est averti | CNF-1 |
| 8 | B coupe les notifications d’ajout | B ne reçoit plus que les créations de liste et les achats | NOT-6 |

## Points à décider

Les règles ci-dessus reposent sur des propositions à valider avant le développement.

- [ ] **Regroupement des notifications** : une seule notification mise à jour pour les actions rapprochées (proposé), ou une par article ?
- [ ] **Visibilité des listes** : toutes visibles par le foyer (proposé), ou possibilité de listes privées ?
- [ ] **Invitations** : réservées à l’administrateur (proposé), ou ouvertes à tous les membres ?
- [ ] **Articles non achetés** : ils restent dans la liste archivée (proposé), ou sont reportés dans une nouvelle liste ?
- [ ] **Service en ligne** : solution hébergée prête à l’emploi, ou serveur personnel ?
- [ ] **Téléphones** : quels modèles et quelle version d’Android le foyer utilise-t-il ?
