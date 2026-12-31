import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  CURATED_NSW_QLD_M1_ALERTS,
  inferAustralianState,
  parseMaxspeedKmh,
} from "../src/jobs/syncSafetyCameras";
import { isPlausibleLiquidFuelPriceCents } from "../src/jobs/syncFuelCheck";
import { mapSafpisFuelId, normalizeSafpisTenthsOfCent } from "../src/jobs/syncSaFuel";

describe("Multi-State Virtual Road-Trip & Fuel Integrity Suite", () => {
  it("accurately distinguishes NSW vs QLD across the Tweed Heads / Coolangatta M1 border and all AU states", () => {
    // Tweed Heads South / Sexton Hill -> NSW
    assert.equal(inferAustralianState(-28.205, 153.545), "NSW");
    assert.equal(inferAustralianState(-28.175, 153.520), "NSW");

    // Coolangatta / Tugun / Gold Coast / Brisbane -> QLD
    assert.equal(inferAustralianState(-28.152, 153.503), "QLD");
    assert.equal(inferAustralianState(-28.002, 153.414), "QLD");
    assert.equal(inferAustralianState(-27.470, 153.026), "QLD");

    // Adelaide / Barossa -> SA
    assert.equal(inferAustralianState(-34.9285, 138.6007), "SA");
    assert.equal(inferAustralianState(-34.5256, 138.9602), "SA");

    // Canberra -> ACT, Melbourne -> VIC, Perth -> WA
    assert.equal(inferAustralianState(-35.2809, 149.13), "ACT");
    assert.equal(inferAustralianState(-37.8136, 144.9631), "VIC");
    assert.equal(inferAustralianState(-31.9523, 115.8613), "WA");
  });

  it("includes dense curated NSW North Coast and QLD M1 Gold Coast/Brisbane enforcement points", () => {
    const nswM1 = CURATED_NSW_QLD_M1_ALERTS.filter((p) => p.state === "NSW");
    const qldM1 = CURATED_NSW_QLD_M1_ALERTS.filter((p) => p.state === "QLD");
    assert.ok(nswM1.length >= 18, "Should cover Hexham -> Tweed Heads M1");
    assert.ok(qldM1.length >= 12, "Should cover Tugun -> Gold Coast -> Brisbane M1");
  });

  it("maps SA ULSD (FuelId=6) to Diesel DL and rejects out-of-range fat-finger typos & EV rows", () => {
    assert.equal(mapSafpisFuelId(6), "DL");
    assert.equal(mapSafpisFuelId(3), "DL");
    assert.equal(mapSafpisFuelId(13), "P95");

    assert.equal(normalizeSafpisTenthsOfCent(1899, "U91"), 189.9);
    assert.equal(normalizeSafpisTenthsOfCent(199, "U91"), null); // 19.9 c/L typo rejected
    assert.equal(normalizeSafpisTenthsOfCent(9999, "U91"), null); // Out of stock sentinel rejected
    assert.equal(normalizeSafpisTenthsOfCent(989, "LPG"), 98.9); // Valid LPG price allowed

    assert.equal(isPlausibleLiquidFuelPriceCents("EV", 65.0), false);
    assert.equal(isPlausibleLiquidFuelPriceCents("U91", 45.0), false);
    assert.equal(isPlausibleLiquidFuelPriceCents("U91", 198.9), true);
  });

  it("parses OSM maxspeed strings cleanly", () => {
    assert.equal(parseMaxspeedKmh("110"), 110);
    assert.equal(parseMaxspeedKmh("100 km/h"), 100);
    assert.equal(parseMaxspeedKmh("none"), null);
  });
});
