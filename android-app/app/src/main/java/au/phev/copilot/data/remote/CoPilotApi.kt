package au.phev.copilot.data.remote

import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

@Serializable
data class LatLngDto(val lat: Double, val lng: Double)

@Serializable
data class RoutePlanRequestDto(
    val origin: LatLngDto,
    val destination: LatLngDto,
    val fuelGrade: String,
    val connectors: List<String>,
    val hevLPer100km: Double,
    val evKwhPer100km: Double,
    val chargingEfficiency: Double,
    val corridorKm: Double = 6.0,
    val maxCandidatesPerType: Int = 10,
    val minProgressKm: Double? = null,
    val maxProgressKm: Double? = null
)

@Serializable
data class PlaceSuggestionDto(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val lat: Double,
    val lng: Double
)

@Serializable
data class PlaceSearchResponseDto(
    val provider: String = "BUILT_IN_AU",
    val results: List<PlaceSuggestionDto> = emptyList()
)

@Serializable
data class CorridorFuelStatsDto(
    val fuelGrade: String = "U91",
    val stationCount: Int = 0,
    val minPriceCents: Double = 0.0,
    val minStationName: String = "",
    val minStationProgressKm: Double = 0.0,
    val medianPriceCents: Double = 0.0,
    val maxPriceCents: Double = 0.0,
    val onRouteBaselinePriceCents: Double = 0.0
)

@Serializable
data class AlertPointDto(
    val id: String,
    val type: String,
    val state: String = "NSW",
    val lat: Double,
    val lng: Double,
    val speedLimitKmh: Int? = null,
    val headingDeg: Double? = null,
    val roadName: String,
    val sourceUpdatedAt: Long = 0L
)

@Serializable
data class EvOperatorTariffDto(
    val operatorKey: String,
    val operatorName: String,
    val chargeType: String,
    val minKw: Double,
    val maxKw: Double,
    val offPeakAudPerKwh: Double,
    val peakAudPerKwh: Double,
    val peakHoursLocal: String? = null,
    val confidence: String? = null
)

@Serializable
data class TimeWindowDto(
    val start: String,
    val end: String
)

@Serializable
data class NamedDatePeriodDto(
    val name: String = "",
    val start: String,
    val end: String
)

@Serializable
data class CalendarRulesDto(
    val timezone: String = "Australia/Sydney",
    val schoolZoneWindows: List<TimeWindowDto> = emptyList(),
    val schoolTerms: List<NamedDatePeriodDto> = emptyList(),
    val doubleDemeritPeriods: List<NamedDatePeriodDto> = emptyList()
)

@Serializable
data class SyncStaticResponseDto(
    val version: String,
    val upToDate: Boolean,
    val alertPoints: List<AlertPointDto> = emptyList(),
    val evOperatorTariffs: List<EvOperatorTariffDto> = emptyList(),
    val calendarRules: CalendarRulesDto? = null
)

@Serializable
data class RouteSummaryDto(
    val polyline: String,
    val distanceKm: Double,
    val durationMin: Double,
    val provider: String? = null
)

@Serializable
data class EnergyCandidateDto(
    val id: String,
    val mode: String,
    val name: String,
    val brand: String,
    val address: String? = null,
    val fuelGrade: String? = null,
    val lat: Double,
    val lng: Double,
    val unitPriceAud: Double,
    val priceSource: String,
    val priceUpdatedAt: Long = 0L,
    val routeProgressKm: Double = 0.0,
    val deltaKm: Double = 0.0,
    val deltaDetourMin: Double = 0.0,
    val stationPowerKw: Double? = null,
    val isDc: Boolean? = null,
    val rightTurnPenalty: Boolean = false
)

@Serializable
data class TrafficHazardDto(
    val id: String,
    val type: String,
    val severity: String,
    val lat: Double,
    val lng: Double,
    val headline: String,
    val advice: String? = null,
    val updatedAt: Long = 0L
)

@Serializable
data class RoutePlanResponseDto(
    val route: RouteSummaryDto,
    val selectedFuelGrade: String = "U91",
    val unconfiguredFuelStates: List<String> = emptyList(),
    val corridorFuelStats: CorridorFuelStatsDto? = null,
    val refFuelPriceAud: Double,
    val evPriceCeilingAudPerKwh: Double,
    val candidates: List<EnergyCandidateDto> = emptyList(),
    val hazards: List<TrafficHazardDto> = emptyList()
)

@Serializable
data class CorridorHazardsResponseDto(
    val hazards: List<TrafficHazardDto> = emptyList()
)

@Serializable
data class AppUpdateInfoDto(
    val hasUpdate: Boolean = false,
    val forceUpdate: Boolean = false,
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "0.1.0",
    val minSupportedVersionCode: Int = 1,
    val apkUrl: String? = null,
    val sha256: String? = null,
    val fileSizeBytes: Long = 0L,
    val abi: String = "arm64-v8a",
    val changelogZh: String = "",
    val changelogEn: String = "",
    val publishedAt: Long = 0L
)

interface CoPilotApi {
    @GET("v1/sync/static")
    suspend fun syncStatic(@Query("version") version: String? = null): SyncStaticResponseDto

    @POST("v1/route/plan")
    suspend fun planRoute(@Body request: RoutePlanRequestDto): RoutePlanResponseDto

    @GET("v1/places/search")
    suspend fun searchPlaces(
        @Query("q") query: String,
        @Query("lang") lang: String = "zh",
        @Query("lat") lat: Double? = null,
        @Query("lng") lng: Double? = null
    ): PlaceSearchResponseDto

    @GET("v1/hazards/corridor")
    suspend fun getCorridorHazards(
        @Query("minLat") minLat: Double,
        @Query("maxLat") maxLat: Double,
        @Query("minLng") minLng: Double,
        @Query("maxLng") maxLng: Double
    ): CorridorHazardsResponseDto

    @GET("v1/app/update")
    suspend fun checkAppUpdate(
        @Query("versionCode") versionCode: Int,
        @Query("channel") channel: String = "stable"
    ): AppUpdateInfoDto
}
