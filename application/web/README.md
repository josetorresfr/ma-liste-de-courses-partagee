# Le site

Les mêmes listes que l'application Android, dans un navigateur : React, TypeScript et Vite, avec i18next pour les textes. Les logos et la police viennent du dossier Android, pour n'exister qu'une fois.

| Fichier | Rôle |
| --- | --- |
| `src/library.ts` | Règles des listes, sans écran ni réseau |
| `src/places.ts` | Choix du magasin d'après la position |
| `src/engine.ts` | Copie locale, file d'attente, synchronisation, abonnement aux notifications |
| `src/i18n.ts`, `src/locales/` | Textes en français et en anglais ; un test compare les deux |
| `src/sw.js` | Ouverture sans réseau et affichage des notifications |
| `src/App.tsx` et les autres `.tsx` | Écrans |
| `public/application/` | Page de téléchargement de l'application Android |

```bash
npm ci
npm run lint
npm test
```

Le site a besoin du serveur : `docker compose up -d --build edge` dans `deploy` le reconstruit, sur http://localhost:8096.
