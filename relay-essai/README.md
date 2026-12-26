# Relais d'essai de la V2

Un deuxième Worker Cloudflare, `carbogo-relais-essai`, pour essayer le temps réel des régions
ajoutées par la V2.5 **sans toucher au relais de production** (`relay/`), que la V1 publiée utilise.

- `GET /trips` : comme en production, avec les réseaux de `src/flux.js` en plus.
  Avec `s=<arrêt>` en plus, seuls ces arrêts sont lus : l'app donne ceux de la montée.
- `GET /health` : version du relais d'essai et nombre de réseaux.

Le code vient de `relay/src/`, sauf la lecture réduite aux arrêts demandés (`src/trips.js`, `src/lecture.js`),
à reporter dans `relay/` après l'essai. Cloudflare garde chaque réponse complète 15 s (`[cache]` dans
`wrangler.toml`, wrangler 4.69 ou plus récent) : la même demande ne prend alors aucun temps de calcul, mais
compte toujours comme une requête. Ce relais n'a ni clé PRIM, ni bucket R2, ni tâche
planifiée : l'Île-de-France et l'info trafic restent sur le relais de production. Seul l'APK d'essai de la CI
l'utilise (`.github/workflows/android.yml`) ; une version signée garde le relais de production.

La limite de 100 000 requêtes par jour est celle du compte : les deux relais se la partagent.

## Mise en ligne

Avec le compte Cloudflare du relais de production :

```sh
git fetch && git checkout v2 && git pull
cd relay-essai && npx wrangler deploy
```

L'adresse doit être celle du relais de production avec `carbogo-relais-essai` au lieu de `carbogo-relais` :
la CI la déduit. Vérifier `…/health`, puis `…/trips?t=naolib:1` : `{"runs":[]}` veut dire que le
flux de Nantes est lu.

À mettre en ligne **avant** d'installer un APK d'essai qui l'utilise : sinon, les régions n'ont plus de temps réel.

## Après l'essai

Quand Google Play aura accepté la V1 : déplacer les lignes de `src/flux.js` dans `relay/src/flux.js`,
dans `main`, déployer le relais de production, puis supprimer ce dossier et le Worker d'essai.
