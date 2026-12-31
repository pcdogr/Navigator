package au.phev.copilot.domain.model

import au.phev.copilot.core.i18n.AppLanguage

enum class Powertrain { PHEV, ICE, BEV }
enum class EnergyMode { FUEL, CHARGE }

enum class SupportedFuelGrade(val code: String) {
    E10("E10"),
    U91("U91"),
    P95("P95"),
    P98("P98"),
    DL("DL");

    fun displayLabel(lang: AppLanguage): String = when (this) {
        E10 -> "E10"
        U91 -> "U91"
        P95 -> "P95"
        P98 -> "P98"
        DL -> if (lang.isZh) "柴油 DL" else "Diesel"
    }

    companion object {
        fun fromCode(raw: String?): SupportedFuelGrade {
            return when (raw?.trim()?.uppercase()) {
                "E10" -> E10
                "P95" -> P95
                "P98" -> P98
                "DL", "PDL", "DIESEL" -> DL
                else -> U91
            }
        }
    }
}

data class CorridorFuelStats(
    val fuelGrade: String,
    val stationCount: Int,
    val minPriceCents: Double,
    val minStationName: String,
    val minStationProgressKm: Double,
    val medianPriceCents: Double,
    val maxPriceCents: Double,
    val onRouteBaselinePriceCents: Double
)

enum class RoutePreferencePreset(
    val timeValueAudHr: Double,
    val minNetSaveAud: Double,
    val maxDetourMin: Double
) {
    FAST(50.0, 3.0, 4.0),
    BALANCED(28.0, 1.5, 8.0),
    SAVER(15.0, 0.5, 15.0)
}

enum class StopRejectionCode {
    UNSUPPORTED_CHARGER,
    EV_ABOVE_PRICE_CEILING,
    DETOUR_EXCEEDS_MAX,
    FUEL_NET_SAVE_TOO_LOW,
    EV_NET_SAVE_TOO_LOW;

    fun localizedMessage(lang: AppLanguage): String = when (this) {
        UNSUPPORTED_CHARGER ->
            if (lang.isZh) "车辆不支持该充电模式或功率为 0"
            else "Charger unsupported by vehicle or 0 kW"
        EV_ABOVE_PRICE_CEILING ->
            if (lang.isZh) "电价高于物理红线"
            else "EV tariff exceeds petrol-equivalent ceiling"
        DETOUR_EXCEEDS_MAX ->
            if (lang.isZh) "绕路耗时超过上限"
            else "Detour duration exceeds preset limit"
        FUEL_NET_SAVE_TOO_LOW ->
            if (lang.isZh) "净省金额未达门槛"
            else "Net saving below minimum threshold"
        EV_NET_SAVE_TOO_LOW ->
            if (lang.isZh) "顺便充电净省不足"
            else "Break-time EV net saving below threshold"
    }
}

data class VehicleProfile(
    val id: String,
    val name: String,
    val powertrain: Powertrain = Powertrain.PHEV,
    val fuelGrade: String = "U91",
    val tankCapacityL: Double = 60.0,
    val hevLPer100km: Double = 6.0,          // 必须填真实亏电油耗 (Charge-Sustaining)
    val evKwhPer100km: Double = 17.5,
    val highwayEvFactor: Double = 1.15,
    val batteryUsableKwh: Double = 14.0,
    val maxAcKw: Double = 7.0,
    val maxDcKw: Double = 18.0,
    val chargingEfficiency: Double = 0.90,
    val connectors: Set<String> = setOf("Type2", "CCS2"),
    val evPreferenceAudPerKm: Double = 0.0
)

data class TripScoringContext(
    val refFuelPriceAud: Double = 1.90,
    val litresToAdd: Double = 45.0,
    val kwhNeededInBattery: Double = 12.25,
    val timeValueAudHr: Double = 28.0,
    val plannedBreakMin: Double = 0.0,       // 行程中原本就要停下来吃饭/休息的分钟数
    val truncateChargeToBreak: Boolean = true,
    val minNetSaveAud: Double = 1.50,
    val maxDetourMin: Double = 10.0,
    val personalFuelDiscountAud: Double = 0.0,
    val isHighwayTrip: Boolean = true,
    val wearPerKmAud: Double = 0.0
)

data class EnergyStopCandidate(
    val id: String,
    val mode: EnergyMode,
    val name: String,
    val brand: String,
    val lat: Double,
    val lng: Double,
    val unitPriceAud: Double,                // 挂牌单价 AUD/L 或 AUD/kWh
    val deltaKm: Double,
    val deltaDetourMin: Double,
    val stationPowerKw: Double = 0.0,
    val isDc: Boolean = true,
    val frictionAud: Double = 0.0,           // 如澳洲右转跨车道惩罚
    val routeProgressKm: Double = 0.0,
    val fuelGrade: String? = null,
    val address: String? = null,
    val priceUpdatedAtMs: Long = 0L
)

data class ScoredEnergyStop(
    val candidate: EnergyStopCandidate,
    val effectiveCentsPerKm: Double,
    val rangeAddedKm: Double,
    val extraWaitMin: Double,
    val totalEffectiveCostAud: Double,
    val netSaveVsBaselineAud: Double,
    val effectiveUnitPriceAud: Double = candidate.unitPriceAud,
    val quantityAdded: Double = 0.0,
    val energyPurchaseAud: Double = 0.0,
    val detourHardCostAud: Double = 0.0,
    val pumpSaveVsBaselineAud: Double = 0.0,
    val isCheapestPumpInCorridor: Boolean = false,
    val recommended: Boolean,
    val rejectionReason: String? = null,
    val rejectionCode: StopRejectionCode? = null
)
