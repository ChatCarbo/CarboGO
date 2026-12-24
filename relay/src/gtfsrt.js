// Lecture partielle d'un flux GTFS-RT (protobuf), sans dépendance.
//
// Un flux pèse jusqu'à 2,3 Mo et l'offre gratuite de Cloudflare donne 10 ms de calcul :
// on ne décode donc pas tout. On saute d'une course à l'autre en lisant seulement son
// identifiant, et on ne décode que les courses demandées. Le coût dépend du nombre de
// courses (quelques milliers au plus), pas de la taille du fichier.
//
// Format : https://gtfs.org/documentation/realtime/proto/

const VARINT = 0;
const FIXED64 = 1;
const BYTES = 2;
const FIXED32 = 5;

const CANCELED = 3; // TripDescriptor.ScheduleRelationship
const DELETED = 7;
const SKIPPED = 1; // StopTimeUpdate.ScheduleRelationship
const NO_DATA = 2;

const text = new TextDecoder();

/** Parcourt les champs d'un message entre `pos` et `end`. */
class Reader {
  constructor(buf, pos = 0, end = buf.length) {
    this.buf = buf;
    this.pos = pos;
    this.end = end;
    this.field = 0;
    this.type = 0;
    this.from = 0; // début et fin d'un champ de type BYTES
    this.to = 0;
    this.value = 0; // valeur d'un champ VARINT
  }

  /** Entier signé sur 64 bits ; exact jusqu'à 2^53 (les heures et les retards en sont loin). */
  varint() {
    let low = 0; // 28 premiers bits
    let high = 0; // les suivants
    for (let shift = 0; shift < 70; shift += 7) {
      if (this.pos >= this.end) throw new Error("flux GTFS-RT tronqué");
      const b = this.buf[this.pos++];
      if (shift < 28) low |= (b & 127) << shift;
      else high += (b & 127) * 2 ** (shift - 28);
      if (b < 128) {
        const v = high * 2 ** 28 + low;
        // Complément à deux : un retard négatif occupe dix octets.
        return high >= 2 ** 35 ? low - (2 ** 36 - high) * 2 ** 28 : v;
      }
    }
    throw new Error("flux GTFS-RT illisible");
  }

  next() {
    if (this.pos >= this.end) return false;
    const key = this.varint();
    this.field = key >>> 3;
    this.type = key & 7;
    if (this.type === VARINT) this.value = this.varint();
    else if (this.type === BYTES) {
      const n = this.varint();
      this.from = this.pos;
      this.to = this.pos + n;
      if (n < 0 || this.to > this.end) throw new Error("flux GTFS-RT tronqué");
      this.pos = this.to;
    } else if (this.type === FIXED64) this.pos += 8;
    else if (this.type === FIXED32) this.pos += 4;
    else throw new Error("flux GTFS-RT illisible");
    return true;
  }

  sub() {
    return new Reader(this.buf, this.from, this.to);
  }

  string() {
    return text.decode(this.buf.subarray(this.from, this.to));
  }
}

/**
 * Suite d'un message, à plat : lit les champs de `pos` à `end` jusqu'au premier champ `want`
 * de type BYTES, et laisse sa place dans `span`. Sans objet intermédiaire : c'est le seul code
 * qui passe sur toutes les courses, souvent avant que le moteur JavaScript l'ait optimisé.
 */
const span = [0, 0];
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
        span[0] = pos;
        span[1] = pos + n;
        return true;
      }
      pos += n;
    } else if (type === VARINT) while (buf[pos++] >= 128);
    else if (type === FIXED64) pos += 8;
    else if (type === FIXED32) pos += 4;
    else throw new Error("flux GTFS-RT illisible");
  }
  return false;
}

/** Heure et retard d'un StopTimeEvent. */
function event(r) {
  const e = { time: null, delay: null };
  while (r.next()) {
    if (r.type !== VARINT) continue;
    if (r.field === 1) e.delay = r.value;
    else if (r.field === 2 && r.value > 0) e.time = r.value;
  }
  return e;
}

/** [arrêt, heure de départ estimée (s epoch) ou null, retard (s) ou null, 1 si non desservi], ou null. */
function stopUpdate(r) {
  let stop = null;
  let arrival = null;
  let departure = null;
  let relation = 0;
  while (r.next()) {
    if (r.field === 4 && r.type === BYTES) stop = r.string();
    else if (r.field === 2 && r.type === BYTES) arrival = event(r.sub());
    else if (r.field === 3 && r.type === BYTES) departure = event(r.sub());
    else if (r.field === 5 && r.type === VARINT) relation = r.value;
  }
  if (stop === null || relation === NO_DATA) return null;
  const e = departure ?? arrival;
  if (relation === SKIPPED) return [stop, e?.time ?? null, null, 1];
  if (!e || (e.time === null && e.delay === null)) return null;
  return [stop, e.time, e.delay, 0];
}

/** Course décodée : { d?: jour (AAAAMMJJ), x?: 1 si supprimée, u: arrêts }. */
function decodeTrip(update) {
  const out = { u: [] };
  while (update.next()) {
    if (update.type !== BYTES) continue;
    if (update.field === 1) {
      const trip = update.sub();
      while (trip.next()) {
        if (trip.field === 3 && trip.type === BYTES) out.d = trip.string();
        else if (trip.field === 4 && trip.type === VARINT && (trip.value === CANCELED || trip.value === DELETED)) out.x = 1;
      }
    } else if (update.field === 2) {
      const s = stopUpdate(update.sub());
      if (s) out.u.push(s);
    }
  }
  return out;
}

/**
 * Courses demandées, telles que le flux les donne.
 * `match(buf, from, to)` reçoit la place de l'identifiant et renvoie la clé demandée, ou null.
 * Renvoie { ts: heure du flux (s epoch) ou null, trips: Map(clé -> [course]) } : une même
 * course peut figurer plusieurs fois, pour plusieurs jours.
 */
export function pickTrips(buf, match) {
  const trips = new Map();
  const end = buf.length;
  let ts = null;
  if (find(buf, 0, end, 1)) {
    const header = new Reader(buf, span[0], span[1]);
    while (header.next()) if (header.field === 3 && header.type === VARINT) ts = header.value;
  }
  let pos = 0;
  while (find(buf, pos, end, 2)) {
    pos = span[1];
    if (!find(buf, span[0], span[1], 3)) continue; // position de véhicule ou alerte
    const from = span[0];
    const to = span[1];
    if (!find(buf, from, to, 1) || !find(buf, span[0], span[1], 1)) continue; // sans identifiant
    const key = match(buf, span[0], span[1]);
    if (key === null) continue;
    const list = trips.get(key);
    const trip = decodeTrip(new Reader(buf, from, to));
    if (list) list.push(trip);
    else trips.set(key, [trip]);
  }
  return { ts, trips };
}

/** Comparaison exacte d'identifiants, octet par octet : `keys` associe l'identifiant du flux à la clé. */
export function exactMatcher(keys) {
  const encoder = new TextEncoder();
  const byLength = [];
  for (const [id, key] of keys) {
    const bytes = encoder.encode(id);
    (byLength[bytes.length] ??= []).push([bytes, key]);
  }
  return (buf, from, to) => {
    const wanted = byLength[to - from];
    if (wanted === undefined) return null;
    search: for (const [bytes, key] of wanted) {
      // Les identifiants d'un réseau se ressemblent surtout au début : on compare depuis la fin.
      for (let i = bytes.length - 1; i >= 0; i--) if (buf[from + i] !== bytes[i]) continue search;
      return key;
    }
    return null;
  };
}
