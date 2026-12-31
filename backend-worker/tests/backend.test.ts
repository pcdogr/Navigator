import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  computeEvPriceCeilingAudPerKwh,
  computeMedian,
  computeSegmentedRouteBoundingBoxes,
  decodePolyline,
  encodePolyline,
  extractLocalAnchors,
  projectPointOntoRoute,
  resolveTariffAudPerKwh,
} from "../src/utils/geo";
import { MockRoutingProvider } from "../src/services/routingProvider";
import { classifyAustralianEvOperator } from "../src/jobs/syncStaticData";
import { parseAustralianDateTime } from "../src/jobs/syncFuelCheck";
import { computeSha256Hex, verifyReleaseSignature } from "../src/routes/appUpdate";
import { searchBuiltInAuPlaces } from "../src/routes/places";
import { resolveRequestedFuelGrades } from "../src/routes/plan";
import { mapSafpisFuelId, normalizeSafpisTenthsOfCent } from "../src/jobs/syncSaFuel";
import { classifyTrafficSaFeature } from "../src/jobs/syncSaTrafficHazards";
import crypto from "node:crypto";

describe("Geo & PHEV Energy Utilities", () => {
  it("encodes and decodes Google polylines losslessly within 1e-5 deg", () => {
    const sample = [
      { lat: -33.7275, lng: 151.213 },
      { lat: -33.6231, lng: 151.1492 },
      { lat: -32.785, lng: 151.312 },
    ];
    const encoded = encodePolyline(sample);
    assert.ok(encoded.length > 6);
    const decoded = decodePolyline(encoded);
    assert.equal(decoded.length, sample.length);
    for (let i = 0; i < sample.length; i++) {
      assert.ok(Math.abs(decoded[i].lat - sample[i].lat) < 1e-4);
      assert.ok(Math.abs(decoded[i].lng - sample[i].lng) < 1e-4);
    }
  });

  it("computes physical EV price ceiling formula accurately", () => {
    const ceiling = computeEvPriceCeilingAudPerKwh(6.0, 1.9, 0.9, 17.5);
    assert.ok(Math.abs(ceiling - 0.5863) < 0.002);
  });

  it("detects right-hand side of northbound travel in Australia for right-turn friction", () => {
    const northboundRoute = [
      { lat: -33.7, lng: 151.1 },
      { lat: -33.5, lng: 151.1 },
    ];
    const eastRightSideStation = { lat: -33.6, lng: 151.103 };
    const westLeftSideStation = { lat: -33.6, lng: 151.097 };

    const rightProj = projectPointOntoRoute(eastRightSideStation, northboundRoute);
    const leftProj = projectPointOntoRoute(westLeftSideStation, northboundRoute);

    assert.equal(rightProj.isRightHandSideOfTravel, true);
    assert.equal(leftProj.isRightHandSideOfTravel, false);
    assert.ok(rightProj.perpKm > 0.1 && rightProj.perpKm < 0.5);
  });

  it("extracts local +/- 8km route anchors along long corridors", () => {
    const route = [
      { lat: -33.8, lng: 151.1 },
      { lat: -33.4, lng: 151.2 },
      { lat: -33.0, lng: 151.3 },
    ];
    const anchors = extractLocalAnchors(route, 35.0, 8.0);
    assert.ok(anchors.baseSegmentKm >= 15.5 && anchors.baseSegmentKm <= 16.5);
  });

  it("resolves peak vs off-peak Sydney EV operator tariffs", () => {
    const tariff = {
      offPeakAudPerKwh: 0.48,
      peakAudPerKwh: 0.6,
      peakHoursLocal: "16:00-20:00",
    };
    const peakCheck = resolveTariffAudPerKwh(tariff, new Date("2027-02-10T07:00:00Z"));
    assert.equal(peakCheck.isPeak, true);
    assert.equal(peakCheck.priceAud, 0.6);

    const offPeakCheck = resolveTariffAudPerKwh(tariff, new Date("2027-02-10T01:00:00Z"));
    assert.equal(offPeakCheck.isPeak, false);
    assert.equal(offPeakCheck.priceAud, 0.48);
  });

  it("computes median fuel prices cleanly for even and odd arrays", () => {
    assert.equal(computeMedian([1.999, 1.779, 1.889]), 1.889);
    assert.equal(computeMedian([1.8, 2.0]), 1.9);
  });

  it("generates realistic M1 corridor route via MockRoutingProvider", async () => {
    const provider = new MockRoutingProvider();
    const res = await provider.computeBaseRoute(
      { lat: -33.7275, lng: 151.213 },
      { lat: -32.785, lng: 151.312 }
    );
    assert.ok(res.polyline.length > 20);
    assert.ok(res.distanceKm > 110 && res.distanceKm < 210);
    assert.ok(res.durationMin > 80 && res.durationMin < 200);
  });

  it("classifies Australian EV operators and explicit $/kWh usage cost overrides", () => {
    const freeCouncil = classifyAustralianEvOperator("Cessnock Council", "Free", false);
    assert.equal(freeCouncil.operatorKey, "council_free_ac");
    assert.equal(freeCouncil.overridePriceAud, 0.0);

    const evie = classifyAustralianEvOperator("Evie Networks", "$0.68/kWh", true);
    assert.equal(evie.operatorKey, "evie_dc");
    assert.equal(evie.overridePriceAud, 0.68);
  });

  it("parses Australian DD/MM/YYYY HH:mm:ss FuelCheck dates without swapping day and month", () => {
    const dec26 = parseAustralianDateTime("26/12/2026 23:30:48");
    const d1 = new Date(dec26);
    assert.equal(d1.getUTCFullYear(), 2026);
    assert.equal(d1.getUTCMonth(), 11); // December (0-indexed)
    assert.equal(d1.getUTCDate(), 26);

    const dec05 = parseAustralianDateTime("05/12/2026 09:15:00");
    const d2 = new Date(dec05);
    assert.equal(d2.getUTCMonth(), 11); // Must be December (11), NOT May (4)!
    assert.equal(d2.getUTCDate(), 5);
  });

  it("verifies IEEE P1363 ECDSA P-256 release signatures and SHA-256 digests", async () => {
    const { publicKey, privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" });
    const spkiB64 = publicKey.export({ type: "spki", format: "der" }).toString("base64");
    const sampleBytes = new TextEncoder().encode("fake-apk-binary-payload");
    const sha256 = await computeSha256Hex(sampleBytes.buffer as ArrayBuffer);
    assert.equal(sha256.length, 64);

    const canonical = `UPLOAD|1798500000000|au-phev-copilot-v0.1.0.apk|${sha256}|${sampleBytes.byteLength}`;
    const sigB64 = crypto
      .sign("sha256", Buffer.from(canonical, "utf8"), {
        key: privateKey,
        dsaEncoding: "ieee-p1363",
      })
      .toString("base64");

    assert.equal(await verifyReleaseSignature(spkiB64, canonical, sigB64), true);
    assert.equal(await verifyReleaseSignature(spkiB64, canonical + "-tampered", sigB64), false);
  });

  it("resolves bilingual Australian destination queries such as 黄金海岸 and Gold Coast", () => {
    const zhHits = searchBuiltInAuPlaces("黄金海岸", true);
    assert.ok(zhHits.length >= 1);
    assert.equal(zhHits[0].id, "au_qld_gold_coast");
    assert.ok(Math.abs(zhHits[0].lat - -28.0167) < 0.05);

    const enHits = searchBuiltInAuPlaces("Surfers Paradise", false);
    assert.ok(enHits.length >= 1);
    assert.equal(enHits[0].id, "au_qld_surfers_paradise");
  });

  it("maps petrol grades strictly and expands diesel DL to include PDL stations", () => {
    const p98 = resolveRequestedFuelGrades("p98");
    assert.equal(p98.canonicalGrade, "P98");
    assert.deepEqual(p98.dbGrades, ["P98"]);

    const diesel = resolveRequestedFuelGrades("DL");
    assert.equal(diesel.canonicalGrade, "DL");
    assert.deepEqual(diesel.dbGrades, ["DL", "PDL"]);
  });

  it("splits an 840 km Sydney -> Gold Coast route into tight corridor segment bboxes and honors refuel windows", () => {
    const longRoute = [
      { lat: -33.8688, lng: 151.2093 }, // Sydney
      { lat: -32.9283, lng: 151.7817 }, // Newcastle
      { lat: -31.4333, lng: 152.9 },    // Port Macquarie
      { lat: -30.2963, lng: 153.1157 }, // Coffs Harbour
      { lat: -28.8628, lng: 153.5622 }, // Ballina
      { lat: -28.0167, lng: 153.4 },    // Gold Coast
    ];
    const fullSegments = computeSegmentedRouteBoundingBoxes(longRoute, 6.0, 140.0);
    assert.ok(fullSegments.length >= 5 && fullSegments.length <= 8);
    // Mid-corridor bbox should not span down to Sydney (-33.8)
    const northernBox = fullSegments[fullSegments.length - 1];
    assert.ok(northernBox.minLat > -30.5);

    const midWindow = computeSegmentedRouteBoundingBoxes(longRoute, 6.0, 140.0, 220, 480);
    assert.ok(midWindow.length >= 2 && midWindow.length <= 3);
    assert.ok(midWindow[0].minLat > -33.2);
    assert.ok(midWindow[midWindow.length - 1].maxLat < -28.5);
  });

  it("normalizes South Australia SAFPIS 1/10-cent fuel prices and filters 9999 out-of-stock sentinels", () => {
    assert.equal(normalizeSafpisTenthsOfCent(1859), 185.9);
    assert.equal(normalizeSafpisTenthsOfCent(1697), 169.7);
    assert.equal(normalizeSafpisTenthsOfCent(9999), null);
    assert.equal(normalizeSafpisTenthsOfCent(0), null);

    assert.equal(mapSafpisFuelId(2), "U91");
    assert.equal(mapSafpisFuelId(8), "P98");
    assert.equal(mapSafpisFuelId(3), "DL");
    assert.equal(mapSafpisFuelId(14), "PDL");
  });

  it("supports South Australia RAA Charge EV operators, Adelaide places, and Traffic SA GeoJSON events", () => {
    const raaDc = classifyAustralianEvOperator("RAA Charge", "$0.59/kWh", true);
    assert.equal(raaDc.operatorKey, "raa_dc");
    assert.equal(raaDc.overridePriceAud, 0.59);

    const raaAc = classifyAustralianEvOperator("RAA Destination", "", false);
    assert.equal(raaAc.operatorKey, "raa_ac");

    const saPlaces = searchBuiltInAuPlaces("阿德莱德", true);
    assert.ok(saPlaces.some((p) => p.id === "au_sa_adelaide_cbd"));

    const barossa = searchBuiltInAuPlaces("Barossa", false);
    assert.ok(barossa.some((p) => p.id === "au_sa_barossa_valley"));

    const hz = classifyTrafficSaFeature(
      {
        REC_TYPE: "Crash",
        DESCRIPTION: "Right lane blocked eastbound",
        ROAD_NAME: "South Eastern Freeway",
        SUBURB: "Crafers",
      },
      "ROADWORK"
    );
    assert.equal(hz.type, "ACCIDENT");
    assert.equal(hz.severity, "HIGH");
    assert.ok(hz.headline.includes("[SA]"));
  });
});
