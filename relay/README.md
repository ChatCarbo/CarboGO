# Relais CarboGO

Le relais garde la clé PRIM hors de l'APK. C'est un Worker Cloudflare gratuit et un
bucket R2 **privé** :

- `GET /arrivals?stops=71264,42587` : prochains passages de 1 à 10 zones d'arrêt
  IDFM. Chaque zone est mise en cache 30 s : mille personnes qui regardent Châtelet
  coûtent un seul appel PRIM toutes les 30 s.
- Toutes les 2 minutes, une tâche planifiée récupère l'info trafic globale et la
  recopie **sans la lire** dans `traffic.json`, dans le bucket R2 (624 appels PRIM par
  jour au plus, quel que soit le nombre d'utilisateurs). Entre 1 h et 5 h, heure de
  Paris, la copie passe à une toutes les 10 minutes. Si l'info n'a pas changé, rien
  n'est écrit, sauf une copie par heure pour montrer que le relais vit. C'est l'app qui la réduit : les jours
  de grève, la réponse pèse plusieurs Mo et son analyse dépasserait les 10 ms de
  calcul de l'offre gratuite.
- `GET /traffic` : ce fichier, servi par le Worker avec un cache de 60 s, un ETag
  (une info inchangée n'est pas retéléchargée) et la compression de Cloudflare.
- `GET /health` : version du relais (pour savoir si le déploiement est à jour), clé
  PRIM présente ou non, et état de l'info trafic : dernière copie écrite (heure,
  taille) et erreur en cours éventuelle. Une copie qui date de moins d'une heure est
  normale quand l'info trafic ne change pas ; au-delà, la tâche planifiée est en panne. À ouvrir en premier quand l'info trafic ne s'affiche pas.

Aucune donnée personnelle n'est gardée : pas de compte, pas de journal d'adresses IP.
La limitation à 30 requêtes par minute et par IP se fait en mémoire.

## Aucun risque de facturation

Le bucket n'a **pas** d'accès public : tout passe par le Worker gratuit. Au-delà de
100 000 requêtes par jour, le Worker gratuit s'arrête jusqu'au lendemain, sans rien
facturer (l'app affiche alors les horaires théoriques). Les lectures R2 restent donc
sous 3 millions par mois, loin des 10 millions gratuits, et les écritures sont
de 19 000 par mois au plus pour 1 million gratuites.

## Mise en ligne (une fois, environ 10 minutes)

Il faut Node.js 20 ou plus et un compte Cloudflare gratuit.

1. Se connecter : `npx wrangler login` (ouvre le navigateur).
2. Créer le bucket : `npx wrangler r2 bucket create carbogo-trafic`. Ne pas activer
   l'accès public.
   **Si l'accès public est déjà activé** : tableau de bord Cloudflare → R2 →
   `carbogo-trafic` → Settings → Public access → R2.dev subdomain → **Disallow**.
3. Donner la clé PRIM au relais (elle est demandée, puis chiffrée chez Cloudflare) :
   `npx wrangler secret put PRIM_KEY`
4. Publier : `npx wrangler deploy`. Noter l'adresse du Worker, du type
   `https://carbogo-relais.<compte>.workers.dev`.
5. Vérifier : ouvrir `https://carbogo-relais.<compte>.workers.dev/arrivals?stops=71264`
   (Châtelet). Au bout de 2 minutes, `…/traffic` renvoie l'info trafic.
6. Alerte de facturation, par précaution : tableau de bord Cloudflare → Manage
   account → Billing → Notifications → ajouter une alerte « Usage-based billing »
   sur R2 et Workers. Un mail arrive si un coût apparaît.

Ensuite, ajouter l'adresse dans les variables du dépôt GitHub (Settings → Secrets and
variables → Actions → **Variables**, pas Secrets, car elle est publique) :

| Variable | Valeur |
|---|---|
| `CARBOGO_RELAY_URL` | `https://carbogo-relais.<compte>.workers.dev` |

La CI la passe à Gradle ; sans elle, l'app fonctionne avec les horaires théoriques et
la clé personnelle (Réglages → Temps réel). La variable `CARBOGO_TRAFFIC_URL` n'existe
plus : l'info trafic passe par le Worker.

## Limites de l'offre gratuite

- 100 000 requêtes de Worker par jour : l'app groupe les gares d'un trajet en un seul
  appel, ne rafraîchit que l'écran visible (passages toutes les 30 s au plus, info
  trafic toutes les 5 min au plus), et rien en arrière-plan.
- 10 ms de CPU par exécution : le Worker recopie l'info trafic sans l'analyser. Il
  calcule seulement son empreinte pour savoir si elle a changé, et y renonce au-delà
  de 4 Mo (jours de grève).
- Quota PRIM obtenu : 1 000 000 d'appels par jour aux prochains passages, 18 000 à
  l'info trafic globale.

## Tests

`npm test` (Node 20+) vérifie la réduction des réponses PRIM (même logique que l'app)
et les écritures de la tâche planifiée.
