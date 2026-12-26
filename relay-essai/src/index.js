// Relais d'essai de la V2 : GET /trips avec les réseaux de NEW_FEEDS en plus, et GET /health.
//
// Il est séparé du relais de production (relay/), que la V1 publiée utilise : une erreur, un
// calcul trop long ou trop de mémoire ici ne touche pas la V1. Le code est celui de relay/,
// sans copie. Ni clé PRIM, ni bucket R2, ni tâche planifiée : l'Île-de-France reste à l'autre.

import relay from "../../relay/src/index.js";
import { FEEDS } from "../../relay/src/flux.js";
import { NEW_FEEDS } from "./flux.js";
import { tripsAtStops, wanted } from "./trips.js";

/** À changer à chaque modification : /health dit si le déploiement est à jour. */
const VERSION = "2026-12-26b-essai";

Object.assign(FEEDS, NEW_FEEDS);

/**
 * Réponse gardée quelques secondes par Cloudflare ([cache] dans wrangler.toml) : la même demande
 * est alors servie sans exécuter ce code. Sans « cache-control », elle le serait 2 heures.
 */
const KEPT_S = 15;
const NEVER = { "cache-control": "no-store" };

const PER_MINUTE = 30; // requêtes par minute et par adresse IP (au mieux, par instance)
let minute = 0;
let hits = new Map();
function limited(ip) {
  const now = Math.floor(Date.now() / 60000);
  if (now !== minute) [minute, hits] = [now, new Map()];
  hits.set(ip, (hits.get(ip) ?? 0) + 1);
  return hits.get(ip) > PER_MINUTE;
}

async function trips(request, env, ctx, params) {
  const ask = request.method === "GET" ? wanted(params) : null;
  if (!ask) return relay.fetch(request, env, ctx);
  if (limited(request.headers.get("cf-connecting-ip") ?? "?")) {
    return Response.json({ error: "trop de requêtes" }, { status: 429, headers: { ...NEVER, "retry-after": "30" } });
  }
  const body = await tripsAtStops(ask);
  const failed = Object.values(body.trips).some((t) => t.error);
  return Response.json(body, { headers: failed ? NEVER : { "cache-control": `public, max-age=${KEPT_S}` } });
}

export default {
  async fetch(request, env, ctx) {
    const { pathname, searchParams } = new URL(request.url);
    if (pathname === "/trips") return trips(request, env, ctx, searchParams);
    if (pathname === "/health") {
      return Response.json({ ok: true, version: VERSION, reseaux: Object.keys(FEEDS).length }, { headers: NEVER });
    }
    return Response.json({ error: "introuvable" }, { status: 404, headers: NEVER });
  },
};
