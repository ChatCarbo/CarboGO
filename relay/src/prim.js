// Réduction des réponses PRIM (Île-de-France Mobilités) en petits JSON pour
// l'app CarboGO. Fonctions pures, testées avec `node --test`.

export const PRIM = "https://prim.iledefrance-mobilites.fr/marketplace";

/** Valeur SIRI : chaîne, { value } ou [{ value }]. */
export function val(x) {
  if (x == null) return null;
  if (Array.isArray(x)) return x.length ? val(x[0]) : null;
  if (typeof x === "object") return x.value ?? null;
  return String(x);
}

/** « STIF:Line::C01742: » ou « line:IDFM:C01742 » -> « IDFM:C01742 ». */
export function lineId(ref) {
  if (!ref) return null;
  const m = /C\d{5}/.exec(ref);
  return m ? `IDFM:${m[0]}` : null;
}

/** Numéro de zone d'arrêt : « IDFM:71264 », « STIF:StopArea:SP:71264: », « stop_area:IDFM:monomodalStopPlace:71264 ». */
export function areaNumber(id) {
  if (!id) return null;
  const last = String(id).replace(/:+$/, "").split(":").pop();
  return /^\d+$/.test(last) ? last : null;
}

const seconds = (iso) => (iso ? Math.floor(Date.parse(iso) / 1000) || null : null);

/**
 * Prochains passages d'une zone d'arrêt (stop-monitoring) :
 * [{ l: ligne, d: destination, a: heure prévue, e: heure estimée (s epoch), s: état, q: quai, t?: "long" | "court",
 *    j?: référence de la course (DatedVehicleJourneyRef), pour la reconnaître exactement (C16) }]
 * triés par heure, passés de plus d'une minute retirés, 30 au plus.
 */
export function reduceStopMonitoring(json, nowS = Math.floor(Date.now() / 1000)) {
  const visits = json?.Siri?.ServiceDelivery?.StopMonitoringDelivery?.[0]?.MonitoredStopVisit ?? [];
  const out = [];
  for (const v of visits) {
    const j = v?.MonitoredVehicleJourney;
    const c = j?.MonitoredCall;
    if (!j || !c) continue;
    const a = seconds(c.AimedDepartureTime ?? c.AimedArrivalTime);
    const e = seconds(c.ExpectedDepartureTime ?? c.ExpectedArrivalTime) ?? a;
    if (e == null || e < nowS - 60) continue;
    out.push({
      l: lineId(val(j.LineRef)),
      d: val(c.DestinationDisplay) ?? val(j.DestinationName) ?? "",
      a,
      e,
      s: (c.DepartureStatus ?? c.ArrivalStatus ?? "").toLowerCase() || null,
      q: val(c.ArrivalPlatformName) ?? val(c.DeparturePlatformName),
      ...(trainLength(j) ? { t: trainLength(j) } : {}),
      ...(journeyRef(j) ? { j: journeyRef(j) } : {}),
    });
  }
  out.sort((x, y) => x.e - y.e);
  return out.slice(0, 30);
}

/** Référence de la course SIRI (FramedVehicleJourneyRef.DatedVehicleJourneyRef), ou null. */
export function journeyRef(j) {
  return val(j?.FramedVehicleJourneyRef?.DatedVehicleJourneyRef) ?? val(j?.DatedVehicleJourneyRef) ?? null;
}

/**
 * Train long ou court, quand l'exploitant l'indique (VehicleFeatureRef ou
 * JourneyNote, surtout pour des trains SNCF) ; null sinon.
 */
export function trainLength(j) {
  const texts = [j?.VehicleFeatureRef, j?.JourneyNote]
    .flatMap((x) => (Array.isArray(x) ? x : x == null ? [] : [x]))
    .map((x) => String(val(x) ?? "").toLowerCase());
  if (texts.some((t) => /\blong/.test(t))) return "long";
  if (texts.some((t) => /court|short/.test(t))) return "court";
  return null;
}

/** BLOCKING / BLOQUANTE -> blocking ; DISTURBED / PERTURBEE -> disturbed ; sinon info. */
export function severity(s) {
  const u = String(s ?? "").toUpperCase();
  if (u.startsWith("BLOCK") || u.startsWith("BLOQU")) return "blocking";
  if (u.startsWith("DISTURB") || u.startsWith("PERTURB")) return "disturbed";
  return "info";
}

/** Texte brut d'un message HTML, 1 500 caractères au plus. */
export function plainText(html) {
  return String(html ?? "")
    .replace(/<br\s*\/?>/gi, "\n")
    .replace(/<\/p>/gi, "\n")
    .replace(/<[^>]*>/g, "")
    .replace(/&nbsp;/g, " ")
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'")
    .replace(/[ \t]+/g, " ")
    .replace(/\n\s*\n+/g, "\n")
    .trim()
    .slice(0, 1500);
}

/** Dernier dimanche d'un mois (0 = janvier) à 1 h UTC : les changements d'heure européens. */
function lastSunday(year, month) {
  const d = new Date(Date.UTC(year, month + 1, 0, 1));
  return d.getTime() - d.getUTCDay() * 86_400_000;
}

/**
 * Heure de Paris au format des périodes PRIM : « 20261214T221500 ».
 * Calculée par la règle européenne (heure d'été du dernier dimanche de mars au dernier
 * dimanche d'octobre) : le premier usage d'Intl.DateTimeFormat prend à lui seul une dizaine
 * de ms, soit tout le calcul permis par l'offre gratuite de Cloudflare.
 */
export function parisStamp(date = new Date()) {
  const t = date.getTime();
  const year = date.getUTCFullYear();
  const summer = t >= lastSunday(year, 2) && t < lastSunday(year, 9);
  const local = new Date(t + (summer ? 2 : 1) * 3_600_000).toISOString(); // « 2026-12-14T22:15:00.000Z »
  return local.slice(0, 19).replace(/[-:]/g, "");
}

/** Horodatage de période PRIM lisible (« 20261214T221500 »), sinon null. */
export function periodStamp(s) {
  const t = String(s ?? "").trim();
  return /^\d{8}T\d{6}$/.test(t) ? t : null;
}

/**
 * Info trafic globale (disruptions_bulk v2) réduite :
 * { v, updated, disruptions: { id: { sev, cause, title, msg, periods } },
 *   lines: { "IDFM:C01742": [{ d: id, whole: bool, stops: ["71264"] }] } }
 * Seules les perturbations qui ne sont pas terminées sont gardées.
 */
export function reduceDisruptions(json, now = new Date()) {
  const stamp = parisStamp(now);
  const disruptions = {};
  for (const d of json?.disruptions ?? []) {
    const periods = (d.applicationPeriods ?? [])
      // Début illisible : déjà commencée ; fin absente, vide ou illisible : pas
      // encore finie. Une comparaison de chaînes sur un autre format serait fausse (C40).
      .map((p) => [periodStamp(p.begin) ?? "", periodStamp(p.end) ?? "99991231T235959"])
      .filter(([, end]) => end >= stamp);
    if (!d.id || !periods.length) continue;
    disruptions[d.id] = {
      sev: severity(d.severity),
      cause: d.cause ?? null,
      title: plainText(d.title).slice(0, 200),
      msg: plainText(d.message),
      periods,
    };
  }
  const lines = {};
  for (const l of json?.lines ?? []) {
    const id = lineId(l.id);
    if (!id) continue;
    const byD = new Map();
    for (const o of l.impactedObjects ?? []) {
      for (const did of o.disruptionIds ?? []) {
        if (!disruptions[did]) continue;
        const e = byD.get(did) ?? { d: did, whole: false, stops: [] };
        const type = String(o.type ?? "").toLowerCase();
        if (type === "line" || type === "route" || type === "network") e.whole = true;
        else {
          const n = areaNumber(o.id);
          if (n && !e.stops.includes(n)) e.stops.push(n);
          else if (!n) e.whole = true;
        }
        byD.set(did, e);
      }
    }
    if (byD.size) lines[id] = [...byD.values()];
  }
  return { v: 1, updated: now.toISOString(), disruptions, lines };
}
