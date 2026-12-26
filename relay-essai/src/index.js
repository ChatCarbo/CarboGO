// Relais d'essai de la V2 : GET /flux, GET /trips et GET /health.
//
// L'app lit elle-même le fichier temps réel de chaque réseau (RegionalFeeds.kt) et le demande au
// réseau. Seuls passent ici, par /flux, les gros fichiers que leur réseau envoie sans les
// compresser : Cloudflare les compresse au passage (Bordeaux : 1,6 Mo -> 0,5 Mo). Le relais ne les
// ouvre pas, donc ne consomme presque pas de calcul.
//
// /trips sert aux APK d'essai déjà installés ; son code est celui de relay/, sans copie. Ce relais
// est séparé de celui de production, que la V1 publiée utilise. Ni clé PRIM, ni bucket R2, ni
// tâche planifiée : l'Île-de-France reste à l'autre.

import relay from "../../relay/src/index.js";
import { FEEDS } from "../../relay/src/flux.js";
import { NEW_FEEDS } from "./flux.js";

/** À changer à chaque modification : /health dit si le déploiement est à jour. */
const VERSION = "2026-12-26c-essai";

Object.assign(FEEDS, NEW_FEEDS);

/** Seules adresses acceptées : ce relais n'est pas un passage vers n'importe quel site. */
const ALLOWED = new Set(Object.values(FEEDS).flat());
const TIMEOUT_MS = 6000;
/**
 * Fichier gardé par Cloudflare ([cache] dans wrangler.toml) : la même demande est servie sans
 * exécuter ce code. Sans « cache-control », elle le serait 2 heures.
 */
const KEPT = { "cache-control": "public, max-age=20" };
const NEVER = { "cache-control": "no-store" };

const failure = (error, status) => Response.json({ error }, { status, headers: NEVER });

async function file(url) {
  if (!ALLOWED.has(url)) return failure("fichier inconnu", 404);
  try {
    const r = await fetch(url, { headers: { "user-agent": "CarboGO" }, signal: AbortSignal.timeout(TIMEOUT_MS) });
    if (!r.ok) return failure(`flux ${r.status}`, 502);
    // Ce type est de ceux que Cloudflare compresse, quel que soit celui annoncé par le réseau.
    return new Response(r.body, { headers: { ...KEPT, "content-type": "application/x-protobuf" } });
  } catch {
    return failure("flux injoignable", 502);
  }
}

export default {
  async fetch(request, env, ctx) {
    const { pathname, searchParams } = new URL(request.url);
    if (pathname === "/flux" && request.method === "GET") return file(searchParams.get("u"));
    if (pathname === "/trips") return relay.fetch(request, env, ctx);
    if (pathname === "/health") {
      return Response.json({ ok: true, version: VERSION, reseaux: Object.keys(FEEDS).length }, { headers: NEVER });
    }
    return failure("introuvable", 404);
  },
};
