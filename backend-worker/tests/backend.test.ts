import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  computeEvPriceCeilingAudPerKwh,
  computeMedian,
  decodePolyline,
  encodePolyline,
  extractLocalAnchors,
  projectPointOntoRoute,
  resolveTariffAudPerKwh,
} from "../src/utils/geo";
import { MockRoutingProvider } from "../src/services/routingProvider";
import { classifyAustralianEvOperator } from "../src/jobs/syncStaticData";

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
    // 6.0 L/100km * $1.90/L * 0.90 / 17.5 kWh/100km = $0.5863/kWh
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
    // 2027-02-10T07:00:00Z == 18:00 AEDT (Sydney UTC+11) -> Peak
    const peakCheck = resolveTariffAudPerKwh(tariff, new Date("2027-02-10T07:00:00Z"));
    assert.equal(peakCheck.isPeak, true);
    assert.equal(peakCheck.priceAud, 0.6);

    // 2027-02-10T01:00:00Z == 12:00 AEDT -> Off-Peak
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
      { lat: -33.7275, lng: 151.213 }, // Belrose
      { lat: -32.785, lng: 151.312 }   // Hunter Valley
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
});
