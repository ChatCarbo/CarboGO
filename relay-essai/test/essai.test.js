import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { FEEDS, locate } from "../../relay/src/flux.js";
import { NEW_FEEDS } from "../src/flux.js";

const PRODUCTION = { ...FEEDS }; // avant l'ajout fait par index.js
const production = new Set(Object.keys(PRODUCTION));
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

test("rien d'autre que /flux, /trips et /health", async () => {
  assert.equal((await get("/arrivals?stops=71264")).status, 404);
  assert.equal((await get("/traffic")).status, 404);
  const health = await (await get("/health")).json();
  assert.equal(health.reseaux, production.size + Object.keys(NEW_FEEDS).length);
});

const liste = JSON.parse(readFileSync(new URL("../../android/app/src/main/assets/temps-reel.json", import.meta.url), "utf8"));

test("la liste livrée avec l'app est celle des relais", () => {
  const app = Object.fromEntries(Object.entries(liste.reseaux).map(([key, { flux }]) => [key, flux]));
  assert.deepEqual(app, { ...PRODUCTION, ...NEW_FEEDS });
  assert.deepEqual(locate("OCESN1F1:TER").urls, [liste.trains]);
  for (const [trip, i] of [["REMI28:1", 0], ["REMI_45:1", 0], ["ATOUMOD004:1", 1], ["ATOUMOD007:1", 2]]) {
    assert.ok(new RegExp(`^${liste.debuts[i].debut}`).test(trip), trip);
    assert.deepEqual(locate(trip).urls, liste.debuts[i].flux, trip);
  }
});

test("/flux : le fichier tel quel, gardé 20 s, pour les gros fichiers de l'app", async (t) => {
  let answer = () => new Response("contenu", { headers: { "content-type": "application/octet-stream" } });
  t.mock.method(globalThis, "fetch", async () => answer());
  for (const url of liste.relais) {
    const r = await get(`/flux?u=${encodeURIComponent(url)}`);
    assert.equal(await r.text(), "contenu", url);
    assert.equal(r.headers.get("cache-control"), "public, max-age=20");
    assert.equal(r.headers.get("content-type"), "application/x-protobuf");
  }
  const kept = async (path) => {
    const r = await get(path);
    return [r.status, r.headers.get("cache-control")];
  };
  const known = `/flux?u=${encodeURIComponent(liste.relais[0])}`;
  answer = () => new Response("", { status: 503 });
  assert.deepEqual(await kept(known), [502, "no-store"]);
  answer = () => { throw new Error("coupé"); };
  assert.deepEqual(await kept(known), [502, "no-store"]);
});

test("/flux n'ouvre pas une autre adresse, et rien d'autre n'est gardé", async (t) => {
  const { mock } = t.mock.method(globalThis, "fetch", async () => new Response(new Uint8Array()));
  assert.equal((await get("/flux?u=https://example.com/")).status, 404);
  assert.equal((await get("/flux")).status, 404);
  assert.equal(mock.callCount(), 0);
  for (const path of ["/health", "/ailleurs", "/trips?t=star:A", "/trips"]) {
    assert.equal((await get(path)).headers.get("cache-control"), "no-store", path);
  }
});
