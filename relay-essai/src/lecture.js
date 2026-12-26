// Lecture d'un flux GTFS-RT réduite aux courses et aux arrêts demandés, sans rien décoder d'autre.
// Variante de relay/src/gtfsrt.js, qui décode tous les arrêts des courses demandées.

const VARINT = 0;
const FIXED64 = 1;
const BYTES = 2;
const FIXED32 = 5;

const CANCELED = 3; // TripDescriptor.ScheduleRelationship
const DELETED = 7;
const SKIPPED = 1; // StopTimeUpdate.ScheduleRelationship
const NO_DATA = 2;

const text = new TextDecoder();

/** Dernier champ trouvé par `find` : début et fin (BYTES), ou valeur (VARINT). */
let from = 0;
let to = 0;
let value = 0;

/**
 * Cherche le premier champ `want` d'un message, de `pos` à `end`. À plat et sans objet : ce code
 * passe sur toutes les courses, avant que le moteur JavaScript ne l'ait optimisé.
 */
function find(buf, pos, end, want) {
  while (pos < end) {
    let b = buf[pos++];
    let key = b & 127;
    for (let shift = 7; b >= 128; shift += 7) {
      b = buf[pos++];
      key |= (b & 127) << shift;
    }
    const type = key & 7;
    if (type === BYTES) {
      b = buf[pos++];
      let n = b & 127;
      for (let shift = 7; b >= 128; shift += 7) {
        b = buf[pos++];
        n |= (b & 127) << shift;
      }
      if (n < 0 || pos + n > end) throw new Error("flux GTFS-RT tronqué");
      if (key >>> 3 === want) {
        from = pos;
        to = pos + n;
        return true;
      }
      pos += n;
    } else if (type === VARINT) {
      if (key >>> 3 === want) return varint(buf, pos, end);
      while (buf[pos++] >= 128);
    } else if (type === FIXED64) pos += 8;
    else if (type === FIXED32) pos += 4;
    else throw new Error("flux GTFS-RT illisible");
  }
  return false;
}

/** Entier signé sur 64 bits, laissé dans `value` ; exact jusqu'à 2^53. */
function varint(buf, pos, end) {
  let low = 0; // 28 premiers bits
  let high = 0; // les suivants
  for (let shift = 0; shift < 70 && pos < end; shift += 7) {
    const b = buf[pos++];
    if (shift < 28) low |= (b & 127) << shift;
    else high += (b & 127) * 2 ** (shift - 28);
    if (b < 128) {
      // Complément à deux : un retard négatif occupe dix octets.
      value = high >= 2 ** 35 ? low - (2 ** 36 - high) * 2 ** 28 : high * 2 ** 28 + low;
      return true;
    }
  }
  throw new Error("flux GTFS-RT tronqué");
}

/** Arrêt entre `a` et `z`, déjà reconnu : [arrêt, heure ou null, retard ou null, 1 si non desservi], ou null. */
function stopUpdate(buf, a, z, stop) {
  const relation = find(buf, a, z, 5) ? value : 0;
  if (relation === NO_DATA) return null;
  let time = null;
  let delay = null;
  const known = find(buf, a, z, 3) || find(buf, a, z, 2); // départ, sinon arrivée
  if (known) {
    const f = from;
    const t = to;
    if (find(buf, f, t, 2) && value > 0) time = value;
    if (find(buf, f, t, 1)) delay = value;
  }
  if (relation === SKIPPED) return [stop, time, null, 1];
  return time === null && delay === null ? null : [stop, time, delay, 0];
}

/** Octets lus pour l'empreinte d'un identifiant, depuis la fin : c'est là qu'ils diffèrent. */
const HASHED = 12;

/**
 * Reconnaît les identifiants `ids` : (buf, début, fin) -> identifiant, ou null. Une empreinte par
 * identifiant lu, au lieu d'une comparaison avec chacun de ceux demandés.
 */
export function matcher(ids) {
  const encoder = new TextEncoder();
  const byHash = new Map();
  const hash = (buf, a, z) => {
    let h = z - a;
    for (let i = z - 1, stop = Math.max(a, z - HASHED); i >= stop; i--) h = (h * 31 + buf[i]) | 0;
    return h;
  };
  for (const id of new Set(ids)) {
    const bytes = encoder.encode(id);
    const h = hash(bytes, 0, bytes.length);
    const same = byHash.get(h);
    if (same) same.push([bytes, id]);
    else byHash.set(h, [[bytes, id]]);
  }
  return (buf, a, z) => {
    const same = byHash.get(hash(buf, a, z));
    if (same === undefined) return null;
    search: for (const [bytes, id] of same) {
      if (bytes.length !== z - a) continue;
      for (let i = 0; i < bytes.length; i++) if (buf[a + i] !== bytes[i]) continue search;
      return id;
    }
    return null;
  };
}

/**
 * Courses reconnues par `trip`, avec les seuls arrêts reconnus par `stop` (voir matcher).
 * Renvoie { ts, trips: Map(identifiant -> [{ d?, x?, u }]) }, comme pickTrips.
 */
export function readTrips(buf, trip, stop) {
  const trips = new Map();
  const end = buf.length;
  const ts = find(buf, 0, end, 1) && find(buf, from, to, 3) ? value : null;
  let pos = 0;
  while (find(buf, pos, end, 2)) {
    pos = to;
    if (!find(buf, from, to, 3)) continue; // position de véhicule ou alerte
    let a = from;
    const z = to;
    if (!find(buf, a, z, 1)) continue;
    const f = from;
    const t = to;
    if (!find(buf, f, t, 1)) continue; // sans identifiant
    const key = trip(buf, from, to);
    if (key === null) continue;
    const run = { u: [] };
    if (find(buf, f, t, 3)) run.d = text.decode(buf.subarray(from, to));
    if (find(buf, f, t, 4) && (value === CANCELED || value === DELETED)) run.x = 1;
    while (find(buf, a, z, 2)) {
      const s = from;
      a = to;
      if (!find(buf, s, a, 4)) continue;
      const id = stop(buf, from, to);
      if (id === null) continue;
      const u = stopUpdate(buf, s, a, id);
      if (u) run.u.push(u);
    }
    const runs = trips.get(key);
    if (runs) runs.push(run);
    else trips.set(key, [run]);
  }
  return { ts, trips };
}
