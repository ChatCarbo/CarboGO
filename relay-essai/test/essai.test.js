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
