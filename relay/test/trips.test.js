import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import worker from "../src/index.js";
import { exactMatcher, pickTrips } from "../src/gtfsrt.js";
import { FEEDS, locate, trainNumber } from "../src/flux.js";
import { tripUpdates, wantedTrips } from "../src/trips.js";

// Petit encodeur protobuf : [numéro de champ, entier | texte | sous-message].
const varint = (n) => {
  let v = BigInt.asUintN(64, BigInt(n));
  const out = [];
  do {
    out.push(Number(v & 127n) | (v > 127n ? 128 : 0));
    v >>= 7n;
  } while (v);
  return out;
};
const msg = (...fields) =>
  fields.flatMap(([f, v]) => {
    if (typeof v === "number") return [...varint(f << 3), ...varint(v)];
    const bytes = typeof v === "string" ? [...new TextEncoder().encode(v)] : v;
    return [...varint((f << 3) | 2), ...varint(bytes.length), ...bytes];
  });
const stop = (id, { time, delay, relation, arrival } = {}) => {
  const e = msg(...(delay === undefined ? [] : [[1, delay]]), ...(time ? [[2, time]] : []));
  return msg([1, 1], ...(e.length ? [[arrival ? 2 : 3, e]] : []), [4, id], ...(relation ? [[5, relation]] : []));
};
const trip = (id, stops, { day, relation } = {}) =>
  msg([1, `e-${id}`], [3, msg([1, msg([1, id], ...(day ? [[3, day]] : []), ...(relation ? [[4, relation]] : []))], ...stops.map((s) => [2, s]))]);
const feed = (ts, ...entities) => Uint8Array.from(msg([1, msg([1, "2.0"], [3, ts])], ...entities.map((e) => [2, e])));

const NOW = 1798096500;
const pick = (buf, ...ids) => pickTrips(buf, exactMatcher(ids.map((i) => [i, i])));

/** Remplace fetch : { adresse: octets | code HTTP | Error }. */
function serve(t, pages) {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url) => {
    calls.push(url);
    const p = pages[url];
    if (p instanceof Error) throw p;
    return typeof p === "number" ? new Response("", { status: p }) : new Response(p);
  });
  return calls;
}

test("seules les courses demandées sont décodées", () => {
  const buf = feed(
    NOW,
    msg([1, "v"], [4, msg([1, msg([1, "A"])])]), // position de véhicule de la même course
    trip("A", [stop("S1", { time: NOW + 60, delay: -120 }), stop("S2", { delay: 90, arrival: true })], { day: "20261224" }),
    trip("B", [stop("S1", { time: NOW })]),
    trip("AA", [stop("S1", { time: NOW })]),
    trip("A", [stop("S1", { relation: 1 }), stop("S2", { relation: 2 })], { day: "20261225", relation: 3 }),
  );
  const { ts, trips } = pick(buf, "A", "absente");
  assert.equal(ts, NOW);
  assert.deepEqual([...trips.keys()], ["A"]);
  assert.deepEqual(trips.get("A"), [
    { u: [["S1", NOW + 60, -120, 0], ["S2", null, 90, 0]], d: "20261224" },
    { u: [["S1", null, null, 1]], d: "20261225", x: 1 },
  ]);
});

test("flux vide, coupé ou illisible", () => {
  assert.equal(pick(new Uint8Array(), "A").trips.size, 0);
  const buf = feed(NOW, trip("A", [stop("S1", { time: NOW })]));
  assert.throws(() => pick(buf.subarray(0, buf.length - 3), "A"));
  assert.throws(() => pick(new TextEncoder().encode("<html>Erreur</html>"), "A"));
});

test("réseau d'une course", () => {
  assert.equal(trainNumber("OCESN876550F1187_F:TER:FR:Line::A997:20270531"), "876550");
  assert.equal(trainNumber("tao:OCESN12"), null);
  assert.equal(locate("tao:42:7").id, "42:7");
  assert.equal(locate("REMI_18:VehicleJourney:1").prefix, "");
  assert.equal(locate("ATOUMOD040:ServiceJourney:1:LOC"), null); // Nomad Car : pas de temps réel
  assert.equal(locate("IDFM:SNCF:1"), null);
  assert.equal(locate("constructor:1"), null);
  assert.equal(locate("sans-reseau"), null);
});

// regions.toml n'existe que dans la branche v2 : dans main, ce contrôle attend le report du relais.
const REGIONS = new URL("../../crates/carbogo-builder/regions.toml", import.meta.url);
test("chaque préfixe existe dans les paquets de l'app", { skip: !existsSync(REGIONS) && "pas de regions.toml dans main" }, () => {
  const toml = readFileSync(REGIONS, "utf8");
  const known = new Set([...toml.matchAll(/^prefix = "(.+):"$/gm)].map((m) => m[1]));
  assert.deepEqual(Object.keys(FEEDS).filter((k) => !known.has(k)), []);
  for (const u of Object.values(FEEDS).flat()) assert.match(u, /^https:\/\//);
});

test("réponse par course, préfixes compris", async (t) => {
  const calls = serve(t, {
    [FEEDS.tao[0]]: feed(NOW, trip("7", [stop("Q1", { time: NOW + 300 })])),
    [FEEDS.nancy[0]]: 503,
    [FEEDS.dijon[0]]: new Error("coupé"),
    [FEEDS.reims[0]]: feed(NOW - 3600, trip("7", [stop("Q1", { time: NOW })])),
    [FEEDS.metz[0]]: "<html>maintenance</html>",
  });
  const ids = ["tao:7", "tao:8", "nancy:1", "dijon:1", "reims:7", "metz:1", "chartres:1"];
  const { trips } = await tripUpdates(ids, NOW);
  assert.deepEqual(trips, {
    "tao:7": { runs: [{ u: [["tao:Q1", NOW + 300, null, 0]] }] },
    "tao:8": { runs: [] },
    "nancy:1": { error: "flux 503" },
    "dijon:1": { error: "flux injoignable" },
    "reims:7": { error: "flux ancien" },
    "metz:1": { error: "flux illisible" },
    "chartres:1": { none: true },
  });
  assert.equal(calls.length, 5); // un appel par flux
  await tripUpdates(["tao:9"], NOW);
  assert.equal(calls.length, 5); // gardé 30 s
});

test("train reconnu par son numéro, même si les horaires ont changé de version", async (t) => {
  const sncf = locate("OCESN1F").urls[0];
  serve(t, {
    [sncf]: feed(
      NOW,
      trip("OCESN876550F1187_F:TER:X:20270531", [stop("StopPoint:OCETrain TER-87751008", { time: NOW, delay: 600 })], { day: "20261224" }),
      trip("OCESN87655F1187_F:TER:X:20270531", [stop("autre", { time: NOW })], { day: "20261224" }),
    ),
  });
  const id = "OCESN876550F1187_F:TER:X:20270102";
  const { trips } = await tripUpdates([id], NOW);
  assert.deepEqual(trips[id], { runs: [{ u: [["StopPoint:OCETrain TER-87751008", NOW, 600, 0]], d: "20261224" }] });
});

test("réseau en plusieurs flux : la panne d'un seul ne cache pas la course", async (t) => {
  const [a, b, c] = FEEDS.rouen;
  serve(t, { [a]: 500, [b]: feed(NOW), [c]: feed(NOW, trip("T", [stop("S", { time: NOW })])) });
  const { trips } = await tripUpdates(["rouen:T", "rouen:U"], NOW);
  assert.equal(trips["rouen:T"].runs.length, 1);
  assert.equal(trips["rouen:U"].error, "flux 500"); // peut-être dans le flux en panne
});

test("demandes refusées", async () => {
  const q = (s) => wantedTrips(new URLSearchParams(s));
  assert.deepEqual(q("t=a&t=a&t=b"), ["a", "b"]);
  assert.equal(q(""), null);
  assert.equal(q("t="), null);
  assert.equal(q(`t=${"x".repeat(201)}`), null);
  assert.equal(q(Array.from({ length: 21 }, (_, i) => `t=${i}`).join("&")), null);
  const r = await worker.fetch(new Request("https://relais/trips"), {}, {});
  assert.equal(r.status, 400);
  // Sans clé PRIM : ce chemin n'en a pas besoin.
  const ok = await worker.fetch(new Request("https://relais/trips?t=inconnu:1"), {}, {});
  assert.deepEqual((await ok.json()).trips, { "inconnu:1": { none: true } });
});
