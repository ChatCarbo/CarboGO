// GET /trips?t=<course>&…&s=<arrêt>&… : comme relay/src/trips.js, mais ne lit que les arrêts
// demandés. L'app n'a besoin que de l'arrêt de montée : lire tous les autres (30 environ par
// course) et les écrire dans la réponse prenait une bonne part du temps de calcul.
//
// Même réponse, avec `u` réduit à ces arrêts. Sans `s`, relay/src/trips.js répond (index.js).
// À part de relay/, qui sert la V1 et reste identique dans `main` et `v2`. À y reporter après
// l'essai, avec les réseaux de flux.js.

import { locate } from "../../relay/src/flux.js";
import { tripUpdates, wantedTrips } from "../../relay/src/trips.js";
import { matcher, readTrips } from "./lecture.js";

const MAX_STOPS = 200;
const MAX_ID = 200;
const CACHE_S = 30;
const ERROR_S = 10;
const TIMEOUT_MS = 6000;
const MAX_BYTES = 8 * 1024 * 1024;
/** Un flux figé depuis plus longtemps annoncerait des retards périmés. */
const STALE_S = 15 * 60;

/** Fichiers bruts gardés par l'instance : adresse -> { buf | error, until }. */
const files = new Map();

async function download(url) {
  const now = Date.now();
  const known = files.get(url);
  if (known && known.until > now) return known;
  let file;
  try {
    const r = await fetch(url, {
      // Sans compression : la défaire compte dans le temps de calcul du relais (5 ms par Mo).
      headers: { "user-agent": "CarboGO", "accept-encoding": "identity" },
      signal: AbortSignal.timeout(TIMEOUT_MS),
      // Cache de Cloudflare, commun à toutes les instances d'un même centre.
      cf: { cacheEverything: true, cacheTtlByStatus: { "200-299": CACHE_S, "300-599": -1 } },
    });
    if (!r.ok) file = { error: `flux ${r.status}` };
    else {
      const buf = new Uint8Array(await r.arrayBuffer());
      file = buf.length > MAX_BYTES ? { error: "flux trop gros" } : { buf };
    }
  } catch {
    file = { error: "flux injoignable" };
  }
  file.until = now + (file.error ? ERROR_S : CACHE_S) * 1000;
  for (const [k, f] of files) if (f.until <= now) files.delete(k);
  files.set(url, file);
  return file;
}

/** Résultats des courses d'un même flux : [[course, résultat]]. */
async function fromFeed(url, wanted, stops, nowS) {
  const all = (result) => wanted.map(({ trip }) => [trip, result]);
  const file = await download(url);
  if (file.error) return all({ error: file.error });
  // Deux réseaux de l'agrégat normand partagent un flux, avec des préfixes différents.
  const prefixes = new Set(wanted.map(({ at }) => at.prefix));
  const ids = new Set();
  for (const p of prefixes) for (const s of stops) if (s.startsWith(p)) ids.add(s.slice(p.length));
  let found;
  try {
    found = readTrips(file.buf, matcher(wanted.map(({ at }) => at.id)), matcher(ids));
  } catch {
    return all({ error: "flux illisible" });
  }
  if (found.ts !== null && nowS - found.ts > STALE_S) return all({ error: "flux ancien" });
  return wanted.map(({ trip, at }) => {
    const runs = (found.trips.get(at.id) ?? []).map((r) => ({
      ...r,
      u: r.u.map(([stop, ...rest]) => [at.prefix + stop, ...rest]),
    }));
    return [trip, { runs }];
  });
}

/** Courses et arrêts demandés ; null si relay/ doit répondre : sans arrêt, ou demande non valable. */
export function wanted(params) {
  const ids = wantedTrips(params);
  const stops = [...new Set(params.getAll("s"))];
  if (!ids || !stops.length || stops.length > MAX_STOPS || stops.some((s) => !s || s.length > MAX_ID)) return null;
  return { ids, stops };
}

export async function tripsAtStops({ ids, stops }, nowS = Math.floor(Date.now() / 1000)) {
  const trips = {};
  const trains = [];
  const byUrl = new Map();
  for (const trip of ids) {
    const at = locate(trip);
    if (!at) trips[trip] = { none: true };
    else if (at.train) trains.push(trip); // reconnus par leur numéro : relay/ les lit
    else
      for (const url of at.urls) {
        if (!byUrl.has(url)) byUrl.set(url, []);
        byUrl.get(url).push({ trip, at });
      }
  }
  const [bySncf, ...results] = await Promise.all([
    trains.length ? tripUpdates(trains, nowS) : { trips: {} },
    ...[...byUrl].map(([url, list]) => fromFeed(url, list, stops, nowS)),
  ]);
  Object.assign(trips, bySncf.trips);
  for (const [trip, r] of results.flat()) {
    // Réseau en plusieurs flux (Rouen) : la course n'est que dans l'un d'eux.
    const known = trips[trip];
    if (!known || r.runs?.length || (r.error && !known.runs?.length)) trips[trip] = r;
  }
  return { ts: nowS, trips };
}
