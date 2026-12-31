package au.phev.copilot.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "vehicle_profiles")
data class VehicleProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val powertrain: String,
    val fuelGrade: String,
    val tankCapacityL: Double,
    val hevLPer100km: Double,
    val evKwhPer100km: Double,
    val highwayEvFactor: Double = 1.15,
    val batteryUsableKwh: Double,
    val maxAcKw: Double,
    val maxDcKw: Double,
    val chargingEfficiency: Double = 0.90,
    val connectorsCsv: String,
    val evPreferenceAudPerKm: Double = 0.0,
    val isActive: Boolean = false
)

@Entity(
    tableName = "alert_points",
    indices = [Index(value = ["gridKey"]), Index(value = ["type"])]
)
data class AlertPointEntity(
    @PrimaryKey val id: String,
    val type: String,
    val state: String = "NSW",
    val lat: Double,
    val lng: Double,
    val gridKey: Long,
    val speedLimitKmh: Int?,
    val headingDeg: Float?,
    val roadName: String,
    val sourceUpdatedAt: Long
)

@Entity(tableName = "ev_tariffs")
data class EvTariffEntity(
    @PrimaryKey val operatorKey: String,
    val operatorName: String,
    val chargeType: String,
    val minKw: Double,
    val maxKw: Double,
    val offPeakAudPerKwh: Double,
    val peakAudPerKwh: Double,
    val peakHoursLocal: String?
)
