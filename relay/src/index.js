// Relais CarboGO (Cloudflare Worker, offre gratuite).
//
// - GET /arrivals?stops=71264,42587 : prochains passages de 1 à 10 zones
//   d'arrêt IDFM, cache partagé de 30 s par zone (un seul appel PRIM par zone
//   et par 30 s, quel que soit le nombre d'utilisateurs).
// - GET /trips?t=…&t=… : temps réel de courses hors Île-de-France (V2.1), voir trips.js.
// - Tâche planifiée toutes les 2 min : info trafic globale IDFM recopiée telle
//   quelle dans le bucket R2 privé (traffic.json). Le Worker ne la lit pas : les
//   jours de grève elle pèse plusieurs Mo et son analyse dépasserait les 10 ms de
//   calcul de l'offre gratuite. C'est l'app qui la réduit (PrimParse.bulkDisruptions).
//   Écritures R2 réduites au strict nécessaire : un seul fichier par copie (heure,
//   taille et empreinte dans ses métadonnées), rien si l'info trafic n'a pas changé,
//   et une copie toutes les 10 min seulement entre 1 h et 5 h (heure de Paris).
//   status.json n'existe que si la dernière copie a échoué.
// - GET /traffic : ce fichier, servi par le Worker (cache de 60 s en mémoire,
//   ETag et If-None-Match, compression gzip ou brotli par Cloudflare).
// - GET /health : version du relais et état de la dernière copie de l'info trafic.
//   Le bucket n'a pas d'accès public : l'offre gratuite
//   du Worker (100 000 requêtes par jour, jamais facturée) borne donc aussi les
//   lectures R2, à 3 millions par mois au plus, sous les 10 millions gratuites.
//
// La clé PRIM est le secret PRIM_KEY (wrangler secret put PRIM_KEY) : elle
// n'est jamais dans le dépôt. Aucune donnée personnelle n'est gardée.

import { PRIM, areaNumber, parisStamp, reduceStopMonitoring } from "./prim.js";
import { MAX_TRIPS, tripUpdates, wantedTrips } from "./trips.js";

/** À changer à chaque modification du relais : /health dit si le déploiement est à jour. */
const VERSION = "2026-12-24b";

const MAX_STOPS = 10;
const CACHE_S = 30;
const PER_MINUTE = 30; // requêtes par minute et par adresse IP (au mieux, par instance)
const hits = new Map();

function json(body, status = 200, extra = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", ...extra },
  });
}

/** Limitation simple par IP, en mémoire, sans rien enregistrer. */
function limited(ip) {
  const minute = Math.floor(Date.now() / 60000);
  const k = `${ip}|${minute}`;
  const n = (hits.get(k) ?? 0) + 1;
  hits.set(k, n);
  if (hits.size > 5000) {
    for (const key of hits.keys()) if (!key.endsWith(`|${minute}`)) hits.delete(key);
  }
  return n > PER_MINUTE;
}

// Cache en mémoire de l'instance : le Cache API ne sert pas sur *.workers.dev,
// seulement sur un domaine à soi ; les deux sont donc utilisés.
const memory = new Map();

async function stopArrivals(num, env, ctx) {
  const now = Date.now();
  const m = memory.get(num);
  if (m && m.until > now) return m.body;
  const cache = caches.default;
  const key = new Request(`https://relais.carbogo/arrivals/${num}`);
  const hit = await cache.match(key);
  if (hit) return hit.json();
  const url = `${PRIM}/stop-monitoring?MonitoringRef=${encodeURIComponent(`STIF:StopArea:SP:${num}:`)}`;
  const r = await fetch(url, { headers: { apikey: env.PRIM_KEY, accept: "application/json" } });
  let body;
  if (r.status === 429) body = { error: "quota" };
  else if (!r.ok) body = { error: `prim ${r.status}` };
  else body = { visits: reduceStopMonitoring(await r.json()) };
  const res = new Response(JSON.stringify(body), {
    headers: { "content-type": "application/json", "cache-control": `public, max-age=${body.error ? 10 : CACHE_S}` },
  });
  ctx.waitUntil(cache.put(key, res));
  memory.set(num, { body, until: now + (body.error ? 10 : CACHE_S) * 1000 });
  if (memory.size > 2000) {
    for (const [k, v] of memory) if (v.until <= now) memory.delete(k);
  }
  return body;
}

/** Au-delà, pas d'empreinte : elle prendrait trop des 10 ms de calcul de l'offre gratuite (jours de grève). */
const MAX_HASH_BYTES = 4 * 1024 * 1024;
/** Même inchangée, l'info trafic est recopiée au moins une fois par heure : /health montre que le relais vit. */
const REWRITE_MS = 60 * 60_000;

/** Entre 1 h et 5 h (heure de Paris), une copie toutes les 10 min au lieu de 2. */
function due(date) {
  const stamp = parisStamp(date); // « 20261214T221500 »
  const hour = Number(stamp.slice(9, 11));
  return hour < 1 || hour >= 5 || Number(stamp.slice(11, 13)) % 10 === 0;
}

async function fingerprint(body) {
  if (body.byteLength > MAX_HASH_BYTES) return null;
  const digest = await crypto.subtle.digest("SHA-256", body);
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** Note l'échec, sans réécrire le même : une panne d'une nuit coûte une écriture, pas des centaines. */
async function noteFailure(env, error) {
  const st = await env.TRAFFIC.get("status.json");
  const known = st ? JSON.parse(await st.text()) : null;
  if (known?.ok === false && known.error === error) return;
  await env.TRAFFIC.put("status.json", JSON.stringify({ at: new Date().toISOString(), ok: false, error }));
}

async function copyTraffic(env) {
  const r = await fetch(`${PRIM}/disruptions_bulk/disruptions/v2`, {
    headers: { apikey: env.PRIM_KEY, accept: "application/json" },
  });
  if (!r.ok) throw new Error(r.status === 429 ? "quota PRIM atteint" : `PRIM répond ${r.status}`);
  // Recopie sans analyse : seule l'empreinte lit le contenu.
  const body = await r.arrayBuffer();
  if (body.byteLength < 20) throw new Error("réponse PRIM vide");
  const sha = await fingerprint(body);
  const last = await env.TRAFFIC.head("traffic.json");
  const fresh = last && Date.now() - last.uploaded.getTime() < REWRITE_MS;
  if (sha && fresh && last.customMetadata?.sha === sha) return;
  await env.TRAFFIC.put("traffic.json", body, {
    httpMetadata: { contentType: "application/json; charset=utf-8", cacheControl: "public, max-age=60" },
    customMetadata: sha ? { sha } : {},
  });
}

async function refreshTraffic(env) {
  try {
    if (!env.PRIM_KEY) throw new Error("secret PRIM_KEY absent");
    await copyTraffic(env);
  } catch (e) {
    await noteFailure(env, String(e?.message ?? e));
    return;
  }
  // Une suppression R2 est gratuite, même si le fichier n'existe pas.
  await env.TRAFFIC.delete("status.json");
}

/** État pour /health : dernière copie écrite, et l'échec en cours s'il y en a un. */
async function trafficStatus(env) {
  const [last, st] = await Promise.all([env.TRAFFIC?.head("traffic.json"), env.TRAFFIC?.get("status.json")]);
  const failure = st ? JSON.parse(await st.text()) : null;
  const copy = last ? { copied: last.uploaded.toISOString(), bytes: last.size } : {};
  if (failure?.ok === false) return { ok: false, error: failure.error, since: failure.at, ...copy };
  return last ? { ok: true, ...copy } : "aucune copie (tâche planifiée pas encore passée ?)";
}

// Dernière info trafic lue dans R2, gardée 60 s par instance.
let trafficMemo = null;

async function traffic(request, env) {
  const now = Date.now();
  if (!trafficMemo || trafficMemo.until <= now) {
    const obj = await env.TRAFFIC.get("traffic.json");
    if (!obj) return json({ error: "info trafic pas encore disponible" }, 503);
    trafficMemo = { body: await obj.arrayBuffer(), etag: obj.httpEtag, modified: obj.uploaded.toUTCString(), until: now + 60_000 };
  }
  const headers = { etag: trafficMemo.etag, "last-modified": trafficMemo.modified, "cache-control": "public, max-age=60" };
  if (request.headers.get("if-none-match") === trafficMemo.etag) return new Response(null, { status: 304, headers });
  return new Response(trafficMemo.body, { headers: { ...headers, "content-type": "application/json; charset=utf-8" } });
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (request.method !== "GET") return json({ error: "méthode" }, 405);
    if (url.pathname === "/health") {
      return json({
        ok: true,
        version: VERSION,
        prim_key: Boolean(env.PRIM_KEY),
        traffic: await trafficStatus(env),
      });
    }
    if (url.pathname === "/traffic") {
      const ip = request.headers.get("cf-connecting-ip") ?? "?";
      if (limited(ip)) return json({ error: "trop de requêtes" }, 429, { "retry-after": "60" });
      return traffic(request, env);
    }
    if (url.pathname === "/trips") {
      const ip = request.headers.get("cf-connecting-ip") ?? "?";
      if (limited(ip)) return json({ error: "trop de requêtes" }, 429, { "retry-after": "30" });
      const ids = wantedTrips(url.searchParams);
      if (!ids) return json({ error: `1 à ${MAX_TRIPS} courses` }, 400);
      return json(await tripUpdates(ids));
    }
    if (url.pathname !== "/arrivals") return json({ error: "introuvable" }, 404);
    if (!env.PRIM_KEY) return json({ error: "clé PRIM absente du relais" }, 503);
    const ip = request.headers.get("cf-connecting-ip") ?? "?";
    if (limited(ip)) return json({ error: "trop de requêtes" }, 429, { "retry-after": "30" });
    const stops = [...new Set((url.searchParams.get("stops") ?? "").split(",").map(areaNumber).filter(Boolean))];
    if (!stops.length || stops.length > MAX_STOPS) return json({ error: `1 à ${MAX_STOPS} zones d'arrêt` }, 400);
    const entries = await Promise.all(stops.map(async (n) => [n, await stopArrivals(n, env, ctx)]));
    return json({ ts: Math.floor(Date.now() / 1000), stops: Object.fromEntries(entries) });
  },

  async scheduled(event, env, ctx) {
    if (due(new Date(event.scheduledTime))) ctx.waitUntil(refreshTraffic(env));
  },
};
