import { test } from "node:test";
import assert from "node:assert/strict";
import { areaNumber, lineId, parisStamp, plainText, reduceDisruptions, reduceStopMonitoring, severity, trainLength, val } from "../src/prim.js";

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
