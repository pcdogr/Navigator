package au.phev.copilot.domain

import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.domain.algorithm.PhevEnergyScorer
import au.phev.copilot.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class PhevEnergyScorerTest {

    private val scorer = PhevEnergyScorer()
    private val phev = VehicleProfile(
        id = "phev_1",
        name = "BYD PHEV",
        hevLPer100km = 6.0,
        evKwhPer100km = 17.5,
        highwayEvFactor = 1.0,
        chargingEfficiency = 0.90,
        maxAcKw = 7.0,
        maxDcKw = 18.0
    )

    @Test
    fun `expensive commercial DC charger above physical ceiling is rejected in ZH and EN`() {
        val ctx = TripScoringContext(refFuelPriceAud = 1.90, plannedBreakMin = 30.0, isHighwayTrip = false)
        val ceiling = scorer.computeEvPriceCeilingAudPerKwh(phev, ctx)
        assertEquals(0.586, ceiling, 0.01)

        val expensiveDc = EnergyStopCandidate(
            id = "ev_expensive",
            mode = EnergyMode.CHARGE,
            name = "Highway 68c DC",
            brand = "Evie",
            lat = -33.0,
            lng = 151.0,
            unitPriceAud = 0.68,
            deltaKm = 0.2,
            deltaDetourMin = 1.0,
            stationPowerKw = 50.0,
            isDc = true
        )
        val resultZh = scorer.scoreCandidate(expensiveDc, phev, ctx, baselineEffectiveCentsPerKm = 11.4)
        assertFalse(resultZh.recommended)
        assertEquals("电价高于物理红线", resultZh.rejectionReason)
        assertEquals(StopRejectionCode.EV_ABOVE_PRICE_CEILING, resultZh.rejectionCode)

        val resultEn = scorer.scoreCandidate(
            expensiveDc,
            phev,
            ctx,
            baselineEffectiveCentsPerKm = 11.4,
            language = AppLanguage.EN
        )
        assertFalse(resultEn.recommended)
        assertEquals("EV tariff exceeds petrol-equivalent ceiling", resultEn.rejectionReason)
    }

    @Test
    fun `cheap detour fuel beats on-route station when net save exceeds threshold`() {
        val ctx = TripScoringContext(
            refFuelPriceAud = 1.95,
            litresToAdd = 50.0,
            timeValueAudHr = 25.0,
            minNetSaveAud = 1.50
        )
        val onRoute = EnergyStopCandidate(
            id = "fuel_on_route",
            mode = EnergyMode.FUEL,
            name = "On Route Servo",
            brand = "BP",
            lat = -33.5,
            lng = 151.2,
            unitPriceAud = 1.95,
            deltaKm = 0.0,
            deltaDetourMin = 0.0
        )
        val cheapDetour = EnergyStopCandidate(
            id = "fuel_cheap",
            mode = EnergyMode.FUEL,
            name = "Cheap Metro 3min Detour",
            brand = "Metro",
            lat = -33.51,
            lng = 151.21,
            unitPriceAud = 1.78,
            deltaKm = 1.8,
            deltaDetourMin = 3.0
        )

        val ranked = scorer.rankCandidates(listOf(onRoute, cheapDetour), phev, ctx)
        assertEquals("fuel_cheap", ranked.first().candidate.id)
        assertTrue(ranked.first().recommended)
        assertTrue(ranked.first().netSaveVsBaselineAud > 5.0)
    }

    @Test
    fun `free destination AC during planned lunch break produces zero extra wait and top rank`() {
        val ctx = TripScoringContext(
            refFuelPriceAud = 1.92,
            plannedBreakMin = 45.0,
            truncateChargeToBreak = true,
            minNetSaveAud = 1.0,
            isHighwayTrip = false
        )
        val freeAc = EnergyStopCandidate(
            id = "ev_free_council",
            mode = EnergyMode.CHARGE,
            name = "Council Free AC",
            brand = "Council",
            lat = -33.1,
            lng = 151.3,
            unitPriceAud = 0.00,
            deltaKm = 0.4,
            deltaDetourMin = 1.0,
            stationPowerKw = 11.0,
            isDc = false
        )
        val scored = scorer.scoreCandidate(freeAc, phev, ctx, baselineEffectiveCentsPerKm = 11.5)
        assertTrue(scored.recommended)
        assertEquals(0.0, scored.extraWaitMin, 0.01)
        assertTrue(scored.effectiveCentsPerKm < 3.5)
    }
}
