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

    @Test
    fun `voucher discount and transparent fuel bill breakdown rank cost-effective ramp servo ahead of far cheapest pump`() {
        val ctx = TripScoringContext(
            refFuelPriceAud = 1.96,
            litresToAdd = 45.0,
            timeValueAudHr = 28.0,
            minNetSaveAud = 1.50,
            maxDetourMin = 15.0,
            personalFuelDiscountAud = 0.04 // -4c/L supermarket voucher
        )
        val highwayBaseline = EnergyStopCandidate(
            id = "fuel_hwy",
            mode = EnergyMode.FUEL,
            name = "M1 Twin Servo",
            brand = "Ampol",
            lat = -33.24,
            lng = 151.39,
            unitPriceAud = 2.039,
            deltaKm = 0.1,
            deltaDetourMin = 0.3,
            fuelGrade = "P98"
        )
        val nearRampBestValue = EnergyStopCandidate(
            id = "fuel_ramp",
            mode = EnergyMode.FUEL,
            name = "Metro Near Exit",
            brand = "Metro",
            lat = -33.62,
            lng = 151.15,
            unitPriceAud = 1.859,
            deltaKm = 0.9,
            deltaDetourMin = 2.0,
            fuelGrade = "P98"
        )
        val farLowestPump = EnergyStopCandidate(
            id = "fuel_far_cheapest",
            mode = EnergyMode.FUEL,
            name = "Far Suburb Lowest Pump",
            brand = "Independent",
            lat = -33.60,
            lng = 151.05,
            unitPriceAud = 1.839,
            deltaKm = 11.0,
            deltaDetourMin = 14.0,
            fuelGrade = "P98"
        )

        val ranked = scorer.rankCandidates(
            listOf(highwayBaseline, nearRampBestValue, farLowestPump),
            phev,
            ctx
        )

        val winner = ranked.first()
        assertEquals("fuel_ramp", winner.candidate.id)
        // After -4c/L discount: 1.859 - 0.04 = 1.819 AUD/L -> 45L * 1.819 = $81.855
        assertEquals(1.819, winner.effectiveUnitPriceAud, 0.001)
        assertEquals(81.855, winner.energyPurchaseAud, 0.02)
        // Gross pump save vs highway baseline (2.039 - 1.859) * 45 = $8.10
        assertEquals(8.10, winner.pumpSaveVsBaselineAud, 0.02)
        assertTrue(winner.netSaveVsBaselineAud > 6.5 && winner.netSaveVsBaselineAud < winner.pumpSaveVsBaselineAud)

        val cheapestEntry = ranked.first { it.candidate.id == "fuel_far_cheapest" }
        assertTrue(cheapestEntry.isCheapestPumpInCorridor)
    }

    @Test
    fun `switching specified fuel grade from U91 to P98 raises EV price ceiling and unlocks mid-priced fast charger`() {
        val midFastCharger = EnergyStopCandidate(
            id = "ev_nrma_55c",
            mode = EnergyMode.CHARGE,
            name = "NRMA 75kW Coffs Harbour Highway Rest Area",
            brand = "NRMA",
            lat = -30.29,
            lng = 153.11,
            unitPriceAud = 0.55,
            deltaKm = 0.1,
            deltaDetourMin = 0.2,
            stationPowerKw = 75.0,
            isDc = true
        )

        // When driver selects U91 ($1.72/L), ceiling = 6.0 * 1.72 * 0.9 / 17.5 = $0.531/kWh -> $0.55 DC is rejected by ceiling
        val u91Ctx = TripScoringContext(refFuelPriceAud = 1.72, plannedBreakMin = 30.0, isHighwayTrip = false, minNetSaveAud = 0.5)
        val u91Scored = scorer.scoreCandidate(midFastCharger, phev, u91Ctx, baselineEffectiveCentsPerKm = 10.32)
        assertFalse(u91Scored.recommended)
        assertEquals(StopRejectionCode.EV_ABOVE_PRICE_CEILING, u91Scored.rejectionCode)

        // When driver selects P98 ($2.15/L), ceiling = 6.0 * 2.15 * 0.9 / 17.5 = $0.663/kWh -> $0.55 DC becomes cheaper than P98!
        val p98Ctx = TripScoringContext(refFuelPriceAud = 2.15, plannedBreakMin = 30.0, isHighwayTrip = false, minNetSaveAud = 0.5)
        val p98Scored = scorer.scoreCandidate(midFastCharger, phev, p98Ctx, baselineEffectiveCentsPerKm = 12.90)
        assertTrue(p98Scored.recommended)
        assertTrue(p98Scored.netSaveVsBaselineAud > 0.7)
    }
}
