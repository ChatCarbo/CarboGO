# Relais CarboGO

Le relais garde la clé PRIM hors de l'APK. C'est un Worker Cloudflare gratuit et un
bucket R2 public :

- `GET /arrivals?stops=71264,42587` : prochains passages de 1 à 10 zones d'arrêt
  IDFM. Chaque zone est mise en cache 30 s : mille personnes qui regardent Châtelet
  coûtent un seul appel PRIM toutes les 30 s.
- Toutes les 2 minutes, une tâche planifiée récupère l'info trafic globale, la réduit
  et l'écrit dans `traffic.json` sur le bucket R2 public. L'app lit ce fichier
  directement, sans passer par le Worker (720 appels PRIM par jour, quel que soit le
  nombre d'utilisateurs).

Aucune donnée personnelle n'est gardée : pas de compte, pas de journal d'adresses IP.
La limitation à 30 requêtes par minute et par IP se fait en mémoire.

## Mise en ligne (une fois, environ 10 minutes)

Il faut Node.js 20 ou plus et un compte Cloudflare gratuit.

1. Se connecter : `npx wrangler login` (ouvre le navigateur).
2. Créer le bucket : `npx wrangler r2 bucket create carbogo-trafic`.
3. Rendre le bucket lisible par l'app : tableau de bord Cloudflare → R2 →
   `carbogo-trafic` → Settings → Public access → **R2.dev subdomain : Allow**.
   Noter l'adresse affichée, du type `https://pub-xxxx.r2.dev`.
4. Donner la clé PRIM au relais (elle est demandée, puis chiffrée chez Cloudflare) :
   `npx wrangler secret put PRIM_KEY`
5. Publier : `npx wrangler deploy`. Noter l'adresse du Worker, du type
   `https://carbogo-relais.<compte>.workers.dev`.
6. Vérifier : ouvrir `https://carbogo-relais.<compte>.workers.dev/arrivals?stops=71264`
   (Châtelet). Au bout de 2 minutes, `https://pub-xxxx.r2.dev/traffic.json` existe.

Ensuite, ajouter les deux adresses dans les variables du dépôt GitHub (Settings →
Secrets and variables → Actions → **Variables**, pas Secrets, car elles sont publiques) :

| Variable | Valeur |
|---|---|
| `CARBOGO_RELAY_URL` | `https://carbogo-relais.<compte>.workers.dev` |
| `CARBOGO_TRAFFIC_URL` | `https://pub-xxxx.r2.dev/traffic.json` |

La CI les passe à Gradle ; sans elles, l'app fonctionne avec les horaires théoriques
et la clé personnelle (Réglages → Temps réel).

## Limites de l'offre gratuite

- 10 millions de lectures R2 par mois, puis 0,36 $ par million : l'app garde l'info
  trafic sur le téléphone, ne la relit qu'au premier plan et au plus toutes les 5 min
  (2 min avec le bouton « Actualiser »), avec If-None-Match. Conseil : activer une
  alerte de facturation dans Cloudflare (Manage account → Billing → Notifications).
- 100 000 requêtes de Worker par jour : l'app groupe les gares d'un trajet en un seul
  appel et ne rafraîchit que l'écran visible, toutes les 30 s au plus.
- 10 ms de CPU par exécution : la réponse d'info trafic de PRIM est lourde. Si la
  tâche planifiée dépasse cette limite, Cloudflare l'indique dans l'onglet Logs du
  Worker ; il faudra alors l'offre payante (5 $ par mois) ou un autre hébergement.
- Quota PRIM obtenu : 1 000 000 d'appels par jour aux prochains passages, 18 000 à
  l'info trafic globale.

## Tests

`npm test` (Node 20+) vérifie la réduction des réponses PRIM.
