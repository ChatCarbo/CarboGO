// GET /trips?t=<course>&t=<course> : temps réel de 1 à 20 courses hors Île-de-France.
//
// Réponse : { ts, trips: { "<course>": résultat } }, où le résultat est
// - { none: true } : pas de temps réel pour ce réseau ;
// - { error: "…" } : le flux du réseau ne répond pas, ou n'est plus à jour ;
// - { runs: [{ d?: "20261224", x?: 1, u: [[arrêt, heure, retard, sauté]] }] } : la course
//   dans le flux, une fois par jour de service. Vide si le flux ne la suit pas (pas encore
//   partie, véhicule non équipé). x : supprimée ; heure en s epoch et retard en s, ou null.
// Les identifiants d'arrêts portent le même préfixe que dans l'app.

import { exactMatcher, pickTrips } from "./gtfsrt.js";
import { locate } from "./flux.js";

export const MAX_TRIPS = 20;
const MAX_ID = 200;
const CACHE_S = 30;
const ERROR_S = 10;
const TIMEOUT_MS = 6000;
/** Au-delà, ce n'est plus un flux de courses : on ne le garde pas en mémoire. */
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
      headers: { "user-agent": "CarboGO" },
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

/** Trains SNCF demandés par leur numéro (voir trainNumber), lu sans décoder de texte. */
function trainMatcher(numbers) {
  const wanted = new Map([...numbers].map((n) => [Number(n), n]));
  return (buf, from, to) => {
    // « OCE », des lettres, puis le numéro.
    let i = from + 3;
    if (buf[from] !== 79 || buf[from + 1] !== 67 || buf[from + 2] !== 69) return null;
    while (i < to && buf[i] >= 65 && buf[i] <= 90) i++;
    let n = 0;
    while (i < to && buf[i] >= 48 && buf[i] <= 57) n = n * 10 + buf[i++] - 48;
    return wanted.get(n) ?? null;
  };
}

/** Résultats des courses d'un même flux : [[course, résultat]]. */
async function fromFeed(url, wanted, nowS) {
  const all = (result) => wanted.map(({ trip }) => [trip, result]);
  const file = await download(url);
  if (file.error) return all({ error: file.error });
  const trains = wanted[0].at.train !== undefined;
  // Deux réseaux de l'agrégat normand peuvent demander le même identifiant : la clé est celui du flux.
  const keys = new Set(wanted.map(({ at }) => at.train ?? at.id));
  let found;
  try {
    found = pickTrips(file.buf, trains ? trainMatcher(keys) : exactMatcher([...keys].map((k) => [k, k])));
  } catch {
    return all({ error: "flux illisible" });
  }
  if (found.ts !== null && nowS - found.ts > STALE_S) return all({ error: "flux ancien" });
  return wanted.map(({ trip, at }) => {
    const runs = (found.trips.get(at.train ?? at.id) ?? []).map((r) => ({
      ...r,
      u: r.u.map(([stop, ...rest]) => [at.prefix + stop, ...rest]),
    }));
    return [trip, { runs }];
  });
}

/** Identifiants demandés, sans doublon ; null si la demande n'est pas valable. */
export function wantedTrips(params) {
  const ids = [...new Set(params.getAll("t"))];
  return ids.length && ids.length <= MAX_TRIPS && ids.every((t) => t && t.length <= MAX_ID) ? ids : null;
}

export async function tripUpdates(ids, nowS = Math.floor(Date.now() / 1000)) {
  const trips = {};
  const byUrl = new Map();
  for (const trip of ids) {
    const at = locate(trip);
    if (!at) {
      trips[trip] = { none: true };
      continue;
    }
    for (const url of at.urls) {
      if (!byUrl.has(url)) byUrl.set(url, []);
      byUrl.get(url).push({ trip, at });
    }
  }
  const results = await Promise.all([...byUrl].map(([url, wanted]) => fromFeed(url, wanted, nowS)));
  for (const [trip, r] of results.flat()) {
    const known = trips[trip];
    // Réseau en plusieurs flux (Rouen) : la course n'est que dans l'un d'eux, et la panne
    // d'un autre ne compte que si elle n'est trouvée nulle part.
    if (!known || r.runs?.length || (r.error && !known.runs?.length)) trips[trip] = r;
  }
  return { ts: nowS, trips };
}
