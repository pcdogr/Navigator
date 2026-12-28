package au.phev.copilot.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import au.phev.copilot.data.local.dao.AlertPointDao
import au.phev.copilot.data.local.dao.EvTariffDao
import au.phev.copilot.data.local.dao.VehicleDao
import au.phev.copilot.data.local.entity.AlertPointEntity
import au.phev.copilot.data.local.entity.EvTariffEntity
import au.phev.copilot.data.local.entity.VehicleProfileEntity

@Database(
    entities = [VehicleProfileEntity::class, AlertPointEntity::class, EvTariffEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao
    abstract fun alertPointDao(): AlertPointDao
    abstract fun evTariffDao(): EvTariffDao
}
