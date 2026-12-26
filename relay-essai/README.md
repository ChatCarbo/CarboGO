# Relais d'essai de la V2

Un deuxième Worker Cloudflare, `carbogo-relais-essai`, pour essayer le temps réel des régions
ajoutées par la V2.5 **sans toucher au relais de production** (`relay/`), que la V1 publiée utilise.

L'app lit elle-même le fichier temps réel de chaque réseau, qu'elle demande directement au réseau
(`RegionalFeeds.kt`, liste dans `android/app/src/main/assets/temps-reel.json`).

- `GET /flux?u=<adresse>` : un fichier de cette liste, tel quel. L'app ne passe par là que pour ceux de
  `"relais"` : plus de 200 Ko, que leur réseau envoie sans les compresser. Cloudflare les compresse au passage et les garde
  20 s (`[cache]` dans `wrangler.toml`, wrangler 4.69 ou plus récent). Si le relais ne répond pas, l'app demande au réseau.
- `GET /trips` : comme en production, avec les réseaux de `src/flux.js` en plus, pour les APK d'essai déjà installés.
- `GET /health` : version du relais d'essai et nombre de réseaux.

Pour ajouter un réseau : une ligne dans `src/flux.js` et une dans `temps-reel.json` ; `npm test` vérifie qu'elles s'accordent.

Ce relais n'a ni clé PRIM, ni bucket R2, ni tâche planifiée : l'Île-de-France et l'info trafic restent sur le
relais de production. Seul l'APK d'essai de la CI l'utilise (`.github/workflows/android.yml`) ; une version signée demande tout aux réseaux.

La limite de 100 000 requêtes par jour est celle du compte : les deux relais se la partagent.

## Mise en ligne

Avec le compte Cloudflare du relais de production :

```sh
git fetch && git checkout v2 && git pull
cd relay-essai && npx wrangler@4 deploy
```

L'adresse doit être celle du relais de production avec `carbogo-relais-essai` au lieu de `carbogo-relais` :
la CI la déduit. Vérifier `…/health`.

## Après l'essai

Quand Google Play aura accepté la V1 : porter `/flux` et les réseaux de `src/flux.js` dans `relay/`, dans `main`,
déployer le relais de production, puis supprimer ce dossier et le Worker d'essai.
