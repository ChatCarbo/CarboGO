import { test } from "node:test";
import assert from "node:assert/strict";
import { areaNumber, journeyRef, lineId, parisStamp, plainText, reduceDisruptions, reduceStopMonitoring, severity, trainLength, val } from "../src/prim.js";

test("identifiants", () => {
  assert.equal(lineId("STIF:Line::C01742:"), "IDFM:C01742");
  assert.equal(lineId("line:IDFM:C01110"), "IDFM:C01110");
  assert.equal(areaNumber("STIF:StopArea:SP:71264:"), "71264");
  assert.equal(areaNumber("stop_area:IDFM:monomodalStopPlace:47900"), "47900");
  assert.equal(areaNumber("abc"), null);
  assert.equal(val([{ value: "Gare" }]), "Gare");
  assert.equal(val({ value: "Quai 2" }), "Quai 2");
});

test("prochains passages", () => {
  const now = Date.parse("2026-12-14T21:00:00Z") / 1000;
  const json = {
    Siri: {
      ServiceDelivery: {
        StopMonitoringDelivery: [
          {
            MonitoredStopVisit: [
              {
                MonitoredVehicleJourney: {
                  LineRef: { value: "STIF:Line::C01742:" },
                  DestinationName: [{ value: "Saint-Rémy-lès-Chevreuse" }],
                  MonitoredCall: {
                    AimedDepartureTime: "2026-12-14T21:10:00.000Z",
                    ExpectedDepartureTime: "2026-12-14T21:14:00.000Z",
                    DepartureStatus: "delayed",
                    ArrivalPlatformName: { value: "B" },
                  },
                },
              },
              {
                MonitoredVehicleJourney: {
                  LineRef: { value: "STIF:Line::C01371:" },
                  MonitoredCall: { ExpectedArrivalTime: "2026-12-14T21:02:00.000Z", DestinationDisplay: [{ value: "Mairie d'Issy" }] },
                },
              },
              {
                MonitoredVehicleJourney: {
                  LineRef: { value: "STIF:Line::C01371:" },
                  MonitoredCall: { ExpectedArrivalTime: "2026-12-14T20:50:00.000Z" },
                },
              },
            ],
          },
        ],
      },
    },
  };
  const v = reduceStopMonitoring(json, now);
  assert.equal(v.length, 2);
  assert.deepEqual(v[0], { l: "IDFM:C01371", d: "Mairie d'Issy", a: null, e: now + 120, s: null, q: null });
  assert.equal(v[1].l, "IDFM:C01742");
  assert.equal(v[1].e - v[1].a, 240);
  assert.equal(v[1].s, "delayed");
  assert.equal(v[1].q, "B");
  assert.deepEqual(reduceStopMonitoring({}), []);
});

test("info trafic", () => {
  assert.equal(severity("BLOQUANTE"), "blocking");
  assert.equal(severity("DISTURBED"), "disturbed");
  assert.equal(severity("INFORMATION"), "info");
  assert.equal(plainText("<p>Trafic <b>interrompu</b>&nbsp;entre A &amp; B</p>"), "Trafic interrompu entre A & B");
  const now = new Date("2026-12-14T21:00:00Z"); // 22 h à Paris
  assert.equal(parisStamp(now), "20261214T220000");
  const out = reduceDisruptions(
    {
      disruptions: [
        { id: "d1", severity: "BLOCKING", cause: "PERTURBATION", title: "RER B : trafic interrompu", message: "<p>Panne</p>", applicationPeriods: [{ begin: "20261214T200000", end: "20261214T235900" }] },
        { id: "d2", severity: "DISTURBED", title: "Fini", applicationPeriods: [{ begin: "20261201T000000", end: "20261202T000000" }] },
        { id: "d3", severity: "DISTURBED", title: "Travaux", applicationPeriods: [{ begin: "20261214T000000", end: "20261231T000000" }] },
      ],
      lines: [
        { id: "line:IDFM:C01743", impactedObjects: [{ type: "line", id: "line:IDFM:C01743", disruptionIds: ["d1", "d2"] }] },
        { id: "line:IDFM:C01371", impactedObjects: [{ type: "stop_area", id: "stop_area:IDFM:71264", disruptionIds: ["d3"] }, { type: "stop_area", id: "stop_area:IDFM:42587", disruptionIds: ["d3"] }] },
      ],
    },
    now,
  );
  assert.deepEqual(Object.keys(out.disruptions).sort(), ["d1", "d3"]);
  assert.equal(out.disruptions.d1.sev, "blocking");
  assert.equal(out.disruptions.d1.msg, "Panne");
  assert.deepEqual(out.lines["IDFM:C01743"], [{ d: "d1", whole: true, stops: [] }]);
  assert.deepEqual(out.lines["IDFM:C01371"], [{ d: "d3", whole: false, stops: ["71264", "42587"] }]);
});

test("train long ou court", () => {
  assert.equal(trainLength({ VehicleFeatureRef: [{ value: "longTrain" }] }), "long");
  assert.equal(trainLength({ JourneyNote: [{ value: "Train court" }] }), "court");
  assert.equal(trainLength({ JourneyNote: [] }), null);
  assert.equal(trainLength({}), null);
});

// C40 : bornes des périodes, dates absentes ou illisibles, périodes multiples,
// changement d'heure.
test("info trafic : bornes et dates", () => {
  const now = new Date("2026-12-14T21:00:00Z"); // 20261214T220000 à Paris
  const d = (id, periods) => ({ id, severity: "DISTURBED", title: id, applicationPeriods: periods });
  const out = reduceDisruptions(
    {
      disruptions: [
        d("fin-a-l-instant", [{ begin: "20261214T200000", end: "20261214T220000" }]),
        d("finie-une-seconde-avant", [{ begin: "20261214T200000", end: "20261214T215959" }]),
        d("debut-a-l-instant", [{ begin: "20261214T220000", end: "20261214T230000" }]),
        d("future", [{ begin: "20261220T000000", end: "20261221T000000" }]),
        d("fin-vide", [{ begin: "20261214T200000", end: "" }]),
        d("fin-absente", [{ begin: "20261214T200000" }]),
        d("fin-illisible", [{ begin: "20261214T200000", end: "2026-12-14T21:00:00" }]),
        d("debut-illisible", [{ begin: "demain", end: "20261214T230000" }]),
        d("plusieurs", [
          { begin: "20261201T000000", end: "20261202T000000" },
          { begin: "20261215T000000", end: "20261216T000000" },
        ]),
        d("sans-periode", []),
      ],
      lines: [],
    },
    now,
  );
  assert.deepEqual(Object.keys(out.disruptions).sort(), [
    "debut-a-l-instant",
    "debut-illisible",
    "fin-a-l-instant",
    "fin-absente",
    "fin-illisible",
    "fin-vide",
    "future",
    "plusieurs",
  ]);
  // Période terminée retirée, période à venir gardée ; dates illisibles bornées
  // prudemment (déjà commencée, pas encore finie).
  assert.deepEqual(out.disruptions.plusieurs.periods, [["20261215T000000", "20261216T000000"]]);
  assert.deepEqual(out.disruptions["fin-illisible"].periods, [["20261214T200000", "99991231T235959"]]);
  assert.deepEqual(out.disruptions["debut-illisible"].periods, [["", "20261214T230000"]]);
  // Heure de Paris aux changements d'heure (mars : +1 h -> +2 h ; octobre : retour à +1 h).
  assert.equal(parisStamp(new Date("2026-03-29T00:59:59Z")), "20260329T015959");
  assert.equal(parisStamp(new Date("2026-03-29T01:00:00Z")), "20260329T030000");
  assert.equal(parisStamp(new Date("2026-10-25T00:30:00Z")), "20261025T023000");
  assert.equal(parisStamp(new Date("2026-10-25T01:30:00Z")), "20261025T023000");
});

// C39 : deux trains de la même ligne et destination à quelques minutes, sans
// heure prévue, supprimé sans heure attendue, doublon, changement de quai.
test("prochains passages : cas limites", () => {
  const nowS = Date.parse("2026-12-14T07:00:00Z") / 1000;
  const v = (call, extra = {}) => ({
    MonitoredVehicleJourney: { LineRef: { value: "STIF:Line::C01742:" }, DestinationName: [{ value: "Chessy" }], MonitoredCall: call, ...extra },
  });
  const json = {
    Siri: {
      ServiceDelivery: {
        StopMonitoringDelivery: [
          {
            MonitoredStopVisit: [
              v({ AimedDepartureTime: "2026-12-14T07:05:00Z", ExpectedDepartureTime: "2026-12-14T07:06:00Z", DeparturePlatformName: { value: "1" } }),
              v({ AimedDepartureTime: "2026-12-14T07:08:00Z", ExpectedDepartureTime: "2026-12-14T07:08:00Z", DeparturePlatformName: { value: "2" } }),
              v({ ExpectedDepartureTime: "2026-12-14T07:10:00Z" }),
              v({ AimedDepartureTime: "2026-12-14T07:12:00Z", DepartureStatus: "cancelled" }),
              v({ AimedDepartureTime: "2026-12-14T07:05:00Z", ExpectedDepartureTime: "2026-12-14T07:06:00Z", DeparturePlatformName: { value: "1" } }),
              v({}),
            ],
          },
        ],
      },
    },
  };
  const out = reduceStopMonitoring(json, nowS);
  const at = (iso) => Date.parse(iso) / 1000;
  // Les deux trains proches restent distincts, chacun avec son quai.
  const two = out.filter((x) => x.a === at("2026-12-14T07:05:00Z") || x.a === at("2026-12-14T07:08:00Z"));
  assert.deepEqual(two.map((x) => x.q).sort(), ["1", "1", "2"]);
  // Sans heure prévue : a = null, heure estimée gardée.
  assert.ok(out.some((x) => x.a === null && x.e === at("2026-12-14T07:10:00Z")));
  // Supprimé sans heure attendue : gardé, à l'heure prévue, avec son état.
  assert.ok(out.some((x) => x.s === "cancelled" && x.e === at("2026-12-14T07:12:00Z")));
  // Sans aucune heure : ignoré.
  assert.equal(out.length, 5);
});

// C16 : la référence de course SIRI est transmise quand PRIM la donne.
test("référence de course", () => {
  const nowS = Date.parse("2026-12-14T07:00:00Z") / 1000;
  const visit = (extra) => ({
    MonitoredVehicleJourney: {
      LineRef: { value: "STIF:Line::C01742:" },
      MonitoredCall: { AimedDepartureTime: "2026-12-14T07:05:00Z" },
      ...extra,
    },
  });
  const json = (v) => ({ Siri: { ServiceDelivery: { StopMonitoringDelivery: [{ MonitoredStopVisit: [v] }] } } });
  const framed = visit({ FramedVehicleJourneyRef: { DataFrameRef: { value: "2026-12-14" }, DatedVehicleJourneyRef: "SNCF:VJ:123" } });
  assert.equal(reduceStopMonitoring(json(framed), nowS)[0].j, "SNCF:VJ:123");
  assert.equal(journeyRef({ DatedVehicleJourneyRef: [{ value: "RATP:VJ:9" }] }), "RATP:VJ:9");
  assert.equal("j" in reduceStopMonitoring(json(visit({})), nowS)[0], false);
});

test("heure de Paris : même résultat que la base des fuseaux horaires, de 2026 à 2037", () => {
  const f = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Europe/Paris", year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23",
  });
  const expected = (d) => {
    const p = Object.fromEntries(f.formatToParts(d).map((x) => [x.type, x.value]));
    return `${p.year}${p.month}${p.day}T${p.hour}${p.minute}${p.second}`;
  };
  // Toutes les heures, et la seconde qui précède : les changements d'heure tombent à une heure ronde.
  for (let t = Date.UTC(2026, 0, 1); t < Date.UTC(2038, 0, 1); t += 3_600_000) {
    for (const d of [new Date(t - 1000), new Date(t)]) {
      const got = parisStamp(d);
      if (got !== expected(d)) assert.equal(got, expected(d), d.toISOString());
    }
  }
});
