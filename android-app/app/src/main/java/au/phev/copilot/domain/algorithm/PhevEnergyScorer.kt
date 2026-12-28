package au.phev.copilot.domain.algorithm

import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.domain.model.*
import kotlin.math.max
import kotlin.math.min

/**
 * 插混（PHEV）油电统一补能打分引擎（纯 JVM，无任何 Android SDK 依赖）。
 * 核心思想：将油站与充电站全部折算为“每公里等效成本 (¢/km)”，结合电价红线、计划休息重叠与净省门槛排序。
 */
class PhevEnergyScorer {

    /**
     * 计算物理充电电价红线 (AUD/kWh)：超过此电价的充电站，即使 0 绕路 0 等待也比烧油更贵。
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
        language: AppLanguage = AppLanguage.ZH
    ): ScoredEnergyStop {
        val detourEnergyAud = candidate.deltaKm * (profile.hevLPer100km / 100.0) * ctx.refFuelPriceAud
        val detourWearAud = candidate.deltaKm * ctx.wearPerKmAud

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
                energyCostAud + detourEnergyAud + detourWearAud + timeCostAud + candidate.frictionAud
            val effectiveCpk = (totalCost / rangeAddedKm) * 100.0
            val netSave =
                baselineEffectiveCentsPerKm?.let { ((it - effectiveCpk) / 100.0) * rangeAddedKm } ?: 0.0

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
                energyCostAud + detourEnergyAud + detourWearAud + timeCostAud + candidate.frictionAud - evBonusAud
            val effectiveCpk = (totalCost / rangeAddedKm) * 100.0
            val netSave =
                baselineEffectiveCentsPerKm?.let { ((it - effectiveCpk) / 100.0) * rangeAddedKm } ?: 0.0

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
                recommended = rejectCode == null,
                rejectionReason = rejectCode?.localizedMessage(language),
                rejectionCode = rejectCode
            )
        }
    }

    /**
     * 先计算最顺路油站基准线，再统一对全部油站与充电站打分排序。
     */
    fun rankCandidates(
        candidates: List<EnergyStopCandidate>,
        profile: VehicleProfile,
        ctx: TripScoringContext,
        language: AppLanguage = AppLanguage.ZH
    ): List<ScoredEnergyStop> {
        val baselineFuel = candidates
            .filter { it.mode == EnergyMode.FUEL }
            .minByOrNull { it.deltaDetourMin }
            ?.let { scoreCandidate(it, profile, ctx, null, language).effectiveCentsPerKm }
            ?: (profile.hevLPer100km * max(0.1, ctx.refFuelPriceAud - ctx.personalFuelDiscountAud))

        return candidates
            .map { scoreCandidate(it, profile, ctx, baselineFuel, language) }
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
