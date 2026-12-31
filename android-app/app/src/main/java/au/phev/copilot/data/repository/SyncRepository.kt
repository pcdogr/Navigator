package au.phev.copilot.data.repository

import au.phev.copilot.core.geo.SpatialCorridorMatcher
import au.phev.copilot.data.local.dao.AlertPointDao
import au.phev.copilot.data.local.dao.EvTariffDao
import au.phev.copilot.data.local.dao.VehicleDao
import au.phev.copilot.data.local.entity.AlertPointEntity
import au.phev.copilot.data.local.entity.EvTariffEntity
import au.phev.copilot.data.local.entity.VehicleProfileEntity
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.data.remote.CoPilotApi
import au.phev.copilot.di.DynamicBaseUrlHolder
import au.phev.copilot.domain.model.Powertrain
import au.phev.copilot.domain.model.VehicleProfile
import javax.inject.Inject
import javax.inject.Singleton

data class SyncOutcome(
    val success: Boolean,
    val version: String,
    val alertCount: Int,
    val message: String
)

/**
 * 负责离线兜底种子初始化与 `/v1/sync/static` 增量拉取入库。
 * 保证无网首次启动也有完整的 NSW 核心测速点位与默认插混车型可用（不变量 #5）。
 */
@Singleton
class SyncRepository @Inject constructor(
    private val api: CoPilotApi,
    private val vehicleDao: VehicleDao,
    private val alertPointDao: AlertPointDao,
    private val evTariffDao: EvTariffDao,
    private val settingsRepo: UserSettingsRepository,
    private val baseUrlHolder: DynamicBaseUrlHolder
) {
    suspend fun ensureLocalSeedData() {
        val settings = settingsRepo.currentSettings()
        baseUrlHolder.baseUrl = settings.apiBaseUrl

        if (vehicleDao.count() == 0) {
            vehicleDao.upsertAll(
                listOf(
                    VehicleProfileEntity(
                        id = "default_phev_suv",
                        name = "BYD Sealion 6 PHEV",
                        powertrain = Powertrain.PHEV.name,
                        fuelGrade = "U91",
                        tankCapacityL = 60.0,
                        hevLPer100km = 6.0,
                        evKwhPer100km = 17.5,
                        highwayEvFactor = 1.15,
                        batteryUsableKwh = 14.5,
                        maxAcKw = 7.0,
                        maxDcKw = 18.0,
                        chargingEfficiency = 0.90,
                        connectorsCsv = "Type2,CCS2",
                        evPreferenceAudPerKm = 0.0,
                        isActive = true
                    ),
                    VehicleProfileEntity(
                        id = "outlander_phev",
                        name = "Mitsubishi Outlander PHEV",
                        powertrain = Powertrain.PHEV.name,
                        fuelGrade = "U91",
                        tankCapacityL = 56.0,
                        hevLPer100km = 6.7,
                        evKwhPer100km = 19.0,
                        highwayEvFactor = 1.15,
                        batteryUsableKwh = 16.0,
                        maxAcKw = 3.7,
                        maxDcKw = 22.0,
                        chargingEfficiency = 0.89,
                        connectorsCsv = "Type2,CHAdeMO",
                        evPreferenceAudPerKm = 0.0,
                        isActive = false
                    )
                )
            )
        }

        if (alertPointDao.count() == 0) {
            alertPointDao.upsertAll(buildOfflineSeedAlerts())
        }
    }

    suspend fun syncStaticBundle(forceFull: Boolean = false): SyncOutcome {
        ensureLocalSeedData()
        val settings = settingsRepo.currentSettings()
        baseUrlHolder.baseUrl = settings.apiBaseUrl
        val clientVer = if (forceFull) null else settings.staticBundleVersion

        return runCatching {
            val res = api.syncStatic(clientVer)
            if (!res.upToDate) {
                if (res.alertPoints.isNotEmpty()) {
                    val entities = res.alertPoints.map { dto ->
                        AlertPointEntity(
                            id = dto.id,
                            type = dto.type,
                            state = dto.state.ifBlank { "NSW" },
                            lat = dto.lat,
                            lng = dto.lng,
                            gridKey = SpatialCorridorMatcher.toGridKey(dto.lat, dto.lng),
                            speedLimitKmh = dto.speedLimitKmh,
                            headingDeg = dto.headingDeg?.toFloat(),
                            roadName = dto.roadName,
                            sourceUpdatedAt = dto.sourceUpdatedAt
                        )
                    }
                    alertPointDao.upsertAll(entities)
                }
                if (res.evOperatorTariffs.isNotEmpty()) {
                    val tariffs = res.evOperatorTariffs.map { dto ->
                        EvTariffEntity(
                            operatorKey = dto.operatorKey,
                            operatorName = dto.operatorName,
                            chargeType = dto.chargeType,
                            minKw = dto.minKw,
                            maxKw = dto.maxKw,
                            offPeakAudPerKwh = dto.offPeakAudPerKwh,
                            peakAudPerKwh = dto.peakAudPerKwh,
                            peakHoursLocal = dto.peakHoursLocal
                        )
                    }
                    evTariffDao.upsertAll(tariffs)
                }
                settingsRepo.saveStaticSyncMeta(res.version, res.calendarRules)
            }
            val total = alertPointDao.count()
            val msg = if (settings.language.isZh) {
                if (res.upToDate) "已是最新离线包 (${res.version})" else "同步成功：共 $total 个 P0 点位"
            } else {
                if (res.upToDate) "Bundle up to date (${res.version})" else "Synced $total P0 alert points"
            }
            SyncOutcome(true, res.version, total, msg)
        }.getOrElse { err ->
            val total = alertPointDao.count()
            val msg = if (settings.language.isZh) {
                "离线模式（已就绪本地 $total 个 P0 点位）: ${err.message ?: "网络不可达"}"
            } else {
                "Offline mode ($total local P0 points ready): ${err.message ?: "Unreachable"}"
            }
            SyncOutcome(false, settings.staticBundleVersion ?: "local-seed", total, msg)
        }
    }

    private fun buildOfflineSeedAlerts(): List<AlertPointEntity> {
        data class Seed(
            val id: String,
            val type: String,
            val state: String,
            val lat: Double,
            val lng: Double,
            val limit: Int?,
            val heading: Float?,
            val road: String
        )
        val seeds = listOf(
            Seed("nsw_cam_1001", "FIXED_SPEED", "NSW", -33.7512, 151.2681, 70, 185f, "Warringah Rd, Brookvale"),
            Seed("nsw_cam_1002", "FIXED_SPEED", "NSW", -33.6215, 151.1505, 90, 10f, "Pacific Hwy, Berowra (Northbound)"),
            Seed("nsw_cam_1003", "FIXED_SPEED", "NSW", -33.6218, 151.1502, 90, 190f, "Pacific Hwy, Berowra (Southbound)"),
            Seed("nsw_cam_1004", "RED_LIGHT_SPEED", "NSW", -33.7045, 151.0988, 60, 355f, "Pacific Hwy & George St, Hornsby"),
            Seed("nsw_cam_1005", "PHONE_SEATBELT", "NSW", -33.4250, 151.3180, 110, 15f, "M1 Pacific Mwy, Somersby"),
            Seed("nsw_cam_1006", "P2P_START", "NSW", -33.2550, 151.4020, 110, 20f, "M1 Pacific Mwy P2P Start, Wyong"),
            Seed("nsw_cam_1007", "P2P_END", "NSW", -33.1120, 151.4410, 110, 20f, "M1 Pacific Mwy P2P End, Morisset"),
            Seed("nsw_cam_1008", "SCHOOL_ZONE", "NSW", -33.7260, 151.2145, 40, null, "Forest Way School Zone, Belrose"),
            Seed("nsw_cam_1009", "MOBILE_ZONE", "NSW", -32.8340, 151.3560, 80, null, "Wine Country Dr, Cessnock"),
            // South Australia (SA) Offline Safety Seeds
            Seed("sa_mpdc_101", "PHONE_SEATBELT", "SA", -34.9182, 138.5635, 60, null, "South Rd, Torrensville (SA MPDC)"),
            Seed("sa_mpdc_102", "PHONE_SEATBELT", "SA", -35.0235, 138.5592, 90, null, "North-South Mwy, Darlington (SA MPDC)"),
            Seed("sa_p2p_201_s", "P2P_START", "SA", -34.9912, 138.7055, 90, 305f, "South Eastern Fwy Downhill P2P Start, Crafers"),
            Seed("sa_p2p_201_e", "P2P_END", "SA", -34.9625, 138.6455, 90, 305f, "South Eastern Fwy Downhill P2P End, Tollgate"),
            Seed("sa_sch_401", "SCHOOL_ZONE", "SA", -34.9465, 138.6230, 25, null, "Glen Osmond Rd School Zone, Parkside")
        )
        val ts = 1798500000000L
        return seeds.map { s ->
            AlertPointEntity(
                id = s.id,
                type = s.type,
                state = s.state,
                lat = s.lat,
                lng = s.lng,
                gridKey = SpatialCorridorMatcher.toGridKey(s.lat, s.lng),
                speedLimitKmh = s.limit,
                headingDeg = s.heading,
                roadName = s.road,
                sourceUpdatedAt = ts
            )
        }
    }
}

fun VehicleProfileEntity.toDomain(): VehicleProfile = VehicleProfile(
    id = id,
    name = name,
    powertrain = runCatching { Powertrain.valueOf(powertrain) }.getOrDefault(Powertrain.PHEV),
    fuelGrade = fuelGrade,
    tankCapacityL = tankCapacityL,
    hevLPer100km = hevLPer100km,
    evKwhPer100km = evKwhPer100km,
    highwayEvFactor = highwayEvFactor,
    batteryUsableKwh = batteryUsableKwh,
    maxAcKw = maxAcKw,
    maxDcKw = maxDcKw,
    chargingEfficiency = chargingEfficiency,
    connectors = connectorsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
    evPreferenceAudPerKm = evPreferenceAudPerKm
)

fun VehicleProfile.toEntity(isActive: Boolean): VehicleProfileEntity = VehicleProfileEntity(
    id = id,
    name = name,
    powertrain = powertrain.name,
    fuelGrade = fuelGrade,
    tankCapacityL = tankCapacityL,
    hevLPer100km = hevLPer100km,
    evKwhPer100km = evKwhPer100km,
    highwayEvFactor = highwayEvFactor,
    batteryUsableKwh = batteryUsableKwh,
    maxAcKw = maxAcKw,
    maxDcKw = maxDcKw,
    chargingEfficiency = chargingEfficiency,
    connectorsCsv = connectors.joinToString(","),
    evPreferenceAudPerKm = evPreferenceAudPerKm,
    isActive = isActive
)
