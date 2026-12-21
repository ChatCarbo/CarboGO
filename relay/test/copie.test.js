import { test } from "node:test";
import assert from "node:assert/strict";
import worker from "../src/index.js";

const NOON = Date.parse("2026-12-21T11:00:00Z");

/** Bucket R2 en mémoire, qui compte les écritures. */
function bucket(clock) {
  const files = new Map();
  return {
    files,
    puts: [],
    async put(key, body, opts = {}) {
      this.puts.push(key);
      const bytes = typeof body === "string" ? new TextEncoder().encode(body) : new Uint8Array(body);
      files.set(key, { bytes, uploaded: new Date(clock.now), customMetadata: opts.customMetadata ?? {} });
    },
    async head(key) {
      const f = files.get(key);
      return f ? { size: f.bytes.length, uploaded: f.uploaded, customMetadata: f.customMetadata, httpEtag: '"e"' } : null;
    },
    async get(key) {
      const f = files.get(key);
      const h = await this.head(key);
      return f ? { ...h, text: async () => new TextDecoder().decode(f.bytes), arrayBuffer: async () => f.bytes.buffer } : null;
    },
    async delete(key) {
      files.delete(key);
    },
  };
}

/** Relais avec une horloge et un PRIM simulés ; `run` lance la tâche planifiée. */
function relay(t, env = { PRIM_KEY: "k" }) {
  const clock = { now: NOON };
  const prim = { status: 200, body: JSON.stringify({ disruptions: [], lines: [], n: 1 }), calls: 0 };
  t.mock.method(Date, "now", () => clock.now);
  t.mock.method(globalThis, "fetch", async () => {
    prim.calls++;
    return new Response(prim.body, { status: prim.status });
  });
  const r2 = bucket(clock);
  const full = { ...env, TRAFFIC: r2 };
  return {
    clock,
    prim,
    r2,
    async run(at = clock.now) {
      clock.now = at;
      const pending = [];
      await worker.scheduled({ scheduledTime: at }, full, { waitUntil: (p) => pending.push(p) });
      await Promise.all(pending);
    },
    health: async () => (await (await worker.fetch(new Request("https://r/health"), full, {})).json()).traffic,
  };
}

test("une seule écriture par copie, aucune si rien n'a changé", async (t) => {
  const r = relay(t);
  await r.run();
  assert.deepEqual(r.r2.puts, ["traffic.json"]);
  await r.run(NOON + 2 * 60_000);
  assert.equal(r.r2.puts.length, 1);
  r.prim.body = JSON.stringify({ disruptions: [], lines: [], n: 2 });
  await r.run(NOON + 4 * 60_000);
  assert.equal(r.r2.puts.length, 2);
  assert.match(await (await r.r2.get("traffic.json")).text(), /"n":2/);
});

test("info inchangée recopiée une fois par heure", async (t) => {
  const r = relay(t);
  for (let m = 0; m < 120; m += 2) await r.run(NOON + m * 60_000);
  assert.equal(r.r2.puts.length, 2);
  assert.equal(r.prim.calls, 60);
});

test("très gros fichier : copié sans empreinte", async (t) => {
  const r = relay(t);
  r.prim.body = "x".repeat(5 * 1024 * 1024);
  await r.run();
  await r.run(NOON + 2 * 60_000);
  assert.deepEqual(r.r2.puts, ["traffic.json", "traffic.json"]);
});

test("panne de PRIM : notée une fois, info trafic gardée, effacée au retour", async (t) => {
  const r = relay(t);
  await r.run();
  r.prim.status = 500;
  for (let m = 2; m <= 20; m += 2) await r.run(NOON + m * 60_000);
  assert.deepEqual(r.r2.puts, ["traffic.json", "status.json"]);
  const down = await r.health();
  assert.equal(down.ok, false);
  assert.equal(down.error, "PRIM répond 500");
  assert.equal(down.copied, new Date(NOON).toISOString());
  r.prim.status = 200;
  await r.run(NOON + 22 * 60_000);
  assert.equal(r.r2.puts.length, 2);
  assert.equal((await r.health()).ok, true);
});

test("ancien status.json « ok » ignoré par /health", async (t) => {
  const r = relay(t);
  await r.r2.put("status.json", JSON.stringify({ ok: true, at: "2026-12-20T10:00:00Z" }));
  assert.match(await r.health(), /aucune copie/);
  await r.run();
  assert.equal((await r.health()).ok, true);
  assert.equal(r.r2.files.has("status.json"), false);
});

test("clé absente : signalée sans appeler PRIM", async (t) => {
  const r = relay(t, {});
  await r.run();
  await r.run(NOON + 2 * 60_000);
  assert.equal(r.prim.calls, 0);
  assert.deepEqual(r.r2.puts, ["status.json"]);
  assert.equal((await r.health()).error, "secret PRIM_KEY absent");
});

test("rythme de nuit entre 1 h et 5 h, heure de Paris, été comme hiver", async (t) => {
  for (const midnight of ["2026-12-21T00:00:00+01:00", "2026-07-01T00:00:00+02:00"]) {
    const r = relay(t);
    const calls = [];
    for (let m = 0; m < 1440; m += 2) {
      const before = r.prim.calls;
      r.prim.body = JSON.stringify({ disruptions: [], lines: [], m });
      await r.run(Date.parse(midnight) + m * 60_000);
      if (r.prim.calls > before) calls.push(m);
    }
    assert.equal(calls.length, 624);
    assert.equal(r.r2.puts.length, 624);
    assert.deepEqual(calls.filter((m) => m >= 58 && m <= 80), [58, 60, 70, 80]);
    assert.deepEqual(calls.filter((m) => m >= 280 && m <= 302), [280, 290, 300, 302]);
    t.mock.restoreAll();
  }
});
