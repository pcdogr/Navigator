package au.phev.copilot.domain.algorithm

import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.domain.model.*
import kotlin.math.max
import kotlin.math.min

/**
 * 插混（PHEV）油电统一补能打分引擎（纯 JVM，无任何 Android SDK 依赖）。
 * 核心思想：将指定油品油站与充电站全部折算为“每公里等效成本 (¢/km)”，
 * 同时输出透明柜台实付账单、优惠券折后单价、牌价毛省与扣绕路后真实净省，结合电价红线与计划休息重叠排序。
 */
class PhevEnergyScorer {

    /**
     * 计算物理充电电价红线 (AUD/kWh)：超过此电价的充电站，即使 0 绕路 0 等待也比加当前指定燃油更贵。
     */
    fun computeEvPriceCeilingAudPerKwh(profile: VehicleProfile, ctx: TripScoringContext): Double {
        val effectiveEvKwhPer100 =
            profile.evKwhPer100km * if (ctx.isHighwayTrip) profile.highwayEvFactor else 1.0
        val effectiveRefFuel = max(0.1, ctx.refFuelPriceAud - ctx.personalFuelDiscountAud)
        return (profile.hevLPer100km * effectiveRefFuel * profile.chargingEfficiency) /
            max(1.0, effectiveEvKwhPer100)
    }

    fun scoreCandidate(
        candidate: EnergyStopCandidate,
        profile: VehicleProfile,
        ctx: TripScoringContext,
        baselineEffectiveCentsPerKm: Double? = null,
        language: AppLanguage = AppLanguage.ZH,
        baselinePumpUnitPriceAud: Double? = null,
        minCorridorFuelUnitPriceAud: Double? = null
    ): ScoredEnergyStop {
        val effectiveRefFuel = max(0.1, ctx.refFuelPriceAud - ctx.personalFuelDiscountAud)
        val detourEnergyAud = candidate.deltaKm * (profile.hevLPer100km / 100.0) * effectiveRefFuel
        val detourWearAud = candidate.deltaKm * ctx.wearPerKmAud
        val detourHardCostAud = detourEnergyAud + detourWearAud
        val baselineActualFuelAud =
            max(0.0, (baselinePumpUnitPriceAud ?: ctx.refFuelPriceAud) - ctx.personalFuelDiscountAud)

        if (candidate.mode == EnergyMode.FUEL) {
            if (profile.powertrain == Powertrain.BEV) {
                return rejected(candidate, StopRejectionCode.UNSUPPORTED_CHARGER, language)
            }
            val actualFuelPrice = max(0.0, candidate.unitPriceAud - ctx.personalFuelDiscountAud)
            val litres = max(1.0, min(ctx.litresToAdd, profile.tankCapacityL))
            val energyCostAud = litres * actualFuelPrice
            val rangeAddedKm = litres / (profile.hevLPer100km / 100.0)
            val serviceMin = 5.0
            val extraWaitMin = max(0.0, serviceMin - ctx.plannedBreakMin)
            val timeCostAud = ((candidate.deltaDetourMin + extraWaitMin) / 60.0) * ctx.timeValueAudHr

            val totalCost =
                energyCostAud + detourHardCostAud + timeCostAud + candidate.frictionAud
            val effectiveCpk = (totalCost / rangeAddedKm) * 100.0
            val netSave =
                baselineEffectiveCentsPerKm?.let { ((it - effectiveCpk) / 100.0) * rangeAddedKm } ?: 0.0
            val pumpSave =
                if (baselinePumpUnitPriceAud != null) (baselineActualFuelAud - actualFuelPrice) * litres else 0.0
            val isCheapestPump =
                minCorridorFuelUnitPriceAud != null &&
                    candidate.unitPriceAud <= minCorridorFuelUnitPriceAud + 0.0005

            val rejectCode = when {
                candidate.deltaDetourMin > ctx.maxDetourMin -> StopRejectionCode.DETOUR_EXCEEDS_MAX
                baselineEffectiveCentsPerKm != null &&
                    candidate.deltaDetourMin > 0.5 &&
                    netSave < ctx.minNetSaveAud -> StopRejectionCode.FUEL_NET_SAVE_TOO_LOW
                else -> null
            }

            return ScoredEnergyStop(
                candidate = candidate,
                effectiveCentsPerKm = effectiveCpk,
                rangeAddedKm = rangeAddedKm,
                extraWaitMin = extraWaitMin,
                totalEffectiveCostAud = totalCost,
                netSaveVsBaselineAud = netSave,
                effectiveUnitPriceAud = actualFuelPrice,
                quantityAdded = litres,
                energyPurchaseAud = energyCostAud,
                detourHardCostAud = detourHardCostAud,
                pumpSaveVsBaselineAud = pumpSave,
                isCheapestPumpInCorridor = isCheapestPump,
                recommended = rejectCode == null,
                rejectionReason = rejectCode?.localizedMessage(language),
                rejectionCode = rejectCode
            )
        } else {
            // CHARGE 模式
            if (profile.powertrain == Powertrain.ICE) {
                return rejected(candidate, StopRejectionCode.UNSUPPORTED_CHARGER, language)
            }
            val evCeiling = computeEvPriceCeilingAudPerKwh(profile, ctx)
            val effectiveEvKwhPer100 =
                profile.evKwhPer100km * if (ctx.isHighwayTrip) profile.highwayEvFactor else 1.0
            val carLimitKw = if (candidate.isDc) profile.maxDcKw else profile.maxAcKw
            val effectiveKw = min(candidate.stationPowerKw, carLimitKw)

            if (effectiveKw <= 0.1) {
                return rejected(candidate, StopRejectionCode.UNSUPPORTED_CHARGER, language)
            }

            // 插枪/扫码固定开销 2 分钟
            val plugOverheadMin = 2.0
            val targetBattKwh = min(ctx.kwhNeededInBattery, profile.batteryUsableKwh)
            val maxChargeKwhInBreak =
                if (ctx.truncateChargeToBreak && ctx.plannedBreakMin > plugOverheadMin) {
                    val availHours = (ctx.plannedBreakMin - plugOverheadMin) / 60.0
                    availHours * effectiveKw * profile.chargingEfficiency
                } else {
                    targetBattKwh
                }

            val actualBattKwh = max(0.5, min(targetBattKwh, maxChargeKwhInBreak))
            val billedKwh = actualBattKwh / profile.chargingEfficiency
            val energyCostAud = billedKwh * candidate.unitPriceAud
            val rangeAddedKm = actualBattKwh / (effectiveEvKwhPer100 / 100.0)

            val serviceMin = (billedKwh / effectiveKw) * 60.0 + plugOverheadMin
            val extraWaitMin = max(0.0, serviceMin - ctx.plannedBreakMin)
            val timeCostAud = ((candidate.deltaDetourMin + extraWaitMin) / 60.0) * ctx.timeValueAudHr
            val evBonusAud = rangeAddedKm * profile.evPreferenceAudPerKm

            val totalCost =
                energyCostAud + detourHardCostAud + timeCostAud + candidate.frictionAud - evBonusAud
            val effectiveCpk = (totalCost / rangeAddedKm) * 100.0
            val netSave =
                baselineEffectiveCentsPerKm?.let { ((it - effectiveCpk) / 100.0) * rangeAddedKm } ?: 0.0
            val equivalentFuelPurchaseAud =
                (rangeAddedKm / 100.0) * profile.hevLPer100km * baselineActualFuelAud
            val pumpSave = equivalentFuelPurchaseAud - energyCostAud

            val rejectCode = when {
                candidate.unitPriceAud > evCeiling && profile.evPreferenceAudPerKm <= 0.0 ->
                    StopRejectionCode.EV_ABOVE_PRICE_CEILING
                candidate.deltaDetourMin > ctx.maxDetourMin ->
                    StopRejectionCode.DETOUR_EXCEEDS_MAX
                baselineEffectiveCentsPerKm != null && netSave < ctx.minNetSaveAud ->
                    StopRejectionCode.EV_NET_SAVE_TOO_LOW
                else -> null
            }

            return ScoredEnergyStop(
                candidate = candidate,
                effectiveCentsPerKm = effectiveCpk,
                rangeAddedKm = rangeAddedKm,
                extraWaitMin = extraWaitMin,
                totalEffectiveCostAud = totalCost,
                netSaveVsBaselineAud = netSave,
                effectiveUnitPriceAud = candidate.unitPriceAud,
                quantityAdded = billedKwh,
                energyPurchaseAud = energyCostAud,
                detourHardCostAud = detourHardCostAud,
                pumpSaveVsBaselineAud = pumpSave,
                isCheapestPumpInCorridor = false,
                recommended = rejectCode == null,
                rejectionReason = rejectCode?.localizedMessage(language),
                rejectionCode = rejectCode
            )
        }
    }

    /**
     * 先计算最顺路油站基准线，再统一对全部指定油品油站与充电站打分排序。
     */
    fun rankCandidates(
        candidates: List<EnergyStopCandidate>,
        profile: VehicleProfile,
        ctx: TripScoringContext,
        language: AppLanguage = AppLanguage.ZH
    ): List<ScoredEnergyStop> {
        val fuelCandidates = candidates.filter { it.mode == EnergyMode.FUEL }
        val baselineCandidate = fuelCandidates.minByOrNull { it.deltaDetourMin }
        val baselinePumpPrice = baselineCandidate?.unitPriceAud ?: ctx.refFuelPriceAud
        val minCorridorFuelPrice = fuelCandidates.minOfOrNull { it.unitPriceAud }

        val baselineFuelCpk = baselineCandidate
            ?.let {
                scoreCandidate(
                    candidate = it,
                    profile = profile,
                    ctx = ctx,
                    baselineEffectiveCentsPerKm = null,
                    language = language,
                    baselinePumpUnitPriceAud = baselinePumpPrice,
                    minCorridorFuelUnitPriceAud = minCorridorFuelPrice
                ).effectiveCentsPerKm
            }
            ?: (profile.hevLPer100km * max(0.1, ctx.refFuelPriceAud - ctx.personalFuelDiscountAud))

        return candidates
            .map {
                scoreCandidate(
                    candidate = it,
                    profile = profile,
                    ctx = ctx,
                    baselineEffectiveCentsPerKm = baselineFuelCpk,
                    language = language,
                    baselinePumpUnitPriceAud = baselinePumpPrice,
                    minCorridorFuelUnitPriceAud = minCorridorFuelPrice
                )
            }
            .sortedWith(
                compareByDescending<ScoredEnergyStop> { it.recommended }
                    .thenBy { it.effectiveCentsPerKm }
            )
    }

    private fun rejected(
        c: EnergyStopCandidate,
        code: StopRejectionCode,
        lang: AppLanguage
    ) = ScoredEnergyStop(
        candidate = c,
        effectiveCentsPerKm = Double.MAX_VALUE,
        rangeAddedKm = 0.0,
        extraWaitMin = 0.0,
        totalEffectiveCostAud = Double.MAX_VALUE,
        netSaveVsBaselineAud = 0.0,
        recommended = false,
        rejectionReason = code.localizedMessage(lang),
        rejectionCode = code
    )
}
