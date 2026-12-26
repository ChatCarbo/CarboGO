import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { FEEDS as PRODUCTION } from "../../relay/src/flux.js";
import { NEW_FEEDS } from "../src/flux.js";

const production = new Set(Object.keys(PRODUCTION)); // avant l'ajout fait par index.js
const { default: worker } = await import("../src/index.js");
const get = (path) => worker.fetch(new Request(`https://essai${path}`, { headers: { "cf-connecting-ip": "1.2.3.4" } }), {}, {});

test("chaque réseau existe dans l'app et n'est pas déjà en production", () => {
  const regions = readFileSync(new URL("../../crates/carbogo-builder/regions.toml", import.meta.url), "utf8");
  for (const [key, urls] of Object.entries(NEW_FEEDS)) {
    assert.ok(regions.includes(`prefix = "${key}:"`), key);
    assert.ok(!production.has(key), key);
    for (const url of urls) assert.equal(new URL(url).protocol, "https:", key);
  }
});

test("un nouveau réseau et un réseau de production sont lus", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url) => {
    calls.push(url);
    return new Response(new Uint8Array());
  });
  const { trips } = await (await get("/trips?t=naolib:1&t=tao:2&t=inconnu:3")).json();
  assert.deepEqual(trips, { "naolib:1": { runs: [] }, "tao:2": { runs: [] }, "inconnu:3": { none: true } });
  assert.deepEqual(calls.sort(), [...NEW_FEEDS.naolib, ...PRODUCTION.tao].sort());
});

test("rien d'autre que /trips et /health", async () => {
  assert.equal((await get("/arrivals?stops=71264")).status, 404);
  assert.equal((await get("/traffic")).status, 404);
  const health = await (await get("/health")).json();
  assert.equal(health.reseaux, production.size + Object.keys(NEW_FEEDS).length);
});

// ---- Lecture réduite aux arrêts demandés (src/trips.js, src/lecture.js) ----

const varint = (n) => {
  let v = BigInt.asUintN(64, BigInt(n));
  const out = [];
  do {
    out.push(Number(v & 127n) | (v > 127n ? 128 : 0));
    v >>= 7n;
  } while (v);
  return out;
};
/** Petit encodeur protobuf : [numéro de champ, entier | texte | sous-message]. */
const msg = (...fields) =>
  fields.flatMap(([f, v]) => {
    if (typeof v === "number") return [...varint(f << 3), ...varint(v)];
    const bytes = typeof v === "string" ? [...new TextEncoder().encode(v)] : v;
    return [...varint((f << 3) | 2), ...varint(bytes.length), ...bytes];
  });
const now = Math.floor(Date.now() / 1000);
const event = (field, time, delay) => [field, msg(...(delay === undefined ? [] : [[1, delay]]), ...(time ? [[2, time]] : []))];
const course = (id, trip, ...stops) => [2, msg([1, `e${id}`], [3, msg([1, msg([1, id], ...trip)], ...stops.map((s) => [2, msg(...s)]))])];
const feed = Uint8Array.from(
  msg(
    [1, msg([1, "2.0"], [3, now])],
    [2, msg([1, "v"], [4, msg([1, msg([1, "A"])])])], // position de véhicule
    course("A", [[3, "20261226"]],
      [[1, 1], event(2, now + 30, 10), event(3, now + 60, -120), [4, "S1"]],
      [[1, 2], event(2, 0, 90), [4, "S2"]],
      [[1, 3], [4, "S3"], [5, 1]],
      [[1, 4], [4, "S4"], [5, 2]],
      [[1, 5], event(3, now + 600), [4, "S5"]]),
    course("A", [[3, "20261227"], [4, 3]]),
    course("B", [], [event(3, now + 5), [4, "S1"]]),
    course("AA", [], [event(3, now + 5), [4, "S1"]]),
  ),
);
const serve = (t, answer) => t.mock.method(globalThis, "fetch", async () => answer());

test("avec des arrêts, même réponse que relay/ réduite à ces arrêts", async (t) => {
  serve(t, () => new Response(feed));
  const courses = "t=qub:A&t=qub:B&t=qub:absente&t=inconnu:1";
  const full = (await (await get(`/trips?${courses}`)).json()).trips;
  for (const stops of [["S1"], ["S2", "S3"], ["S4"], ["S5", "S1"], ["S1", "S2", "S3", "S4", "S5"], ["ailleurs"]]) {
    const kept = structuredClone(full);
    for (const r of Object.values(kept)) for (const run of r.runs ?? []) run.u = run.u.filter(([s]) => stops.includes(s.slice(4)));
    const r = await get(`/trips?${courses}&${stops.map((s) => `s=qub:${s}`).join("&")}`);
    assert.deepEqual((await r.json()).trips, kept, stops.join());
  }
  assert.deepEqual(full["qub:A"].runs[0].u[0], ["qub:S1", now + 60, -120, 0]);
  assert.equal(full["qub:A"].runs[1].x, 1);
});

test("une réponse complète est gardée quelques secondes, jamais une panne ni /health", async (t) => {
  const kept = async (path) => (await get(path)).headers.get("cache-control");
  let answer = () => new Response(feed);
  serve(t, () => answer());
  assert.equal(await kept("/trips?t=star:A&s=star:S1"), "public, max-age=15");
  answer = () => new Response("", { status: 503 });
  assert.equal(await kept("/trips?t=bibus:A&s=bibus:S1"), "no-store");
  for (const path of ["/health", "/ailleurs", "/trips?t=star:A", "/trips"]) assert.equal(await kept(path), "no-store", path);
});

test("flux coupé, périmé ou page d'erreur : une erreur, pas une exception", async (t) => {
  let body;
  serve(t, () => new Response(body));
  const error = async (key) => (await (await get(`/trips?t=${key}:A&s=${key}:S1`)).json()).trips[`${key}:A`].error;
  body = feed.subarray(0, feed.length - 3);
  assert.equal(await error("tam"), "flux illisible");
  body = new TextEncoder().encode("<html>Erreur</html>");
  assert.equal(await error("lio"), "flux illisible");
  body = Uint8Array.from(msg([1, msg([1, "2.0"], [3, now - 3600])]));
  assert.equal(await error("zou"), "flux ancien");
});

test("les trains demandés avec des bus restent lus par relay/", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url) => {
    calls.push(url);
    return new Response(feed);
  });
  const { trips } = await (await get("/trips?t=OCESN876550F1187_F:TER:FR:Line::A997:20270531&t=izilo:A&s=izilo:S1")).json();
  assert.deepEqual(Object.values(trips).map((r) => r.runs.length).sort(), [0, 2]);
  assert.equal(calls.length, 2);
});
