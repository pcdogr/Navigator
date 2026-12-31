package au.phev.copilot.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import au.phev.copilot.data.local.dao.AlertPointDao
import au.phev.copilot.data.local.dao.EvTariffDao
import au.phev.copilot.data.local.dao.VehicleDao
import au.phev.copilot.data.local.entity.AlertPointEntity
import au.phev.copilot.data.local.entity.EvTariffEntity
import au.phev.copilot.data.local.entity.VehicleProfileEntity

@Database(
    entities = [VehicleProfileEntity::class, AlertPointEntity::class, EvTariffEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao
    abstract fun alertPointDao(): AlertPointDao
    abstract fun evTariffDao(): EvTariffDao

    companion object {
        /**
         * v1 -> v2 无损升级：为离线预警点位表补充所属州列 (NSW / SA)，100% 保留用户已保存的自定义车型数据。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE alert_points ADD COLUMN state TEXT NOT NULL DEFAULT 'NSW'"
                )
            }
        }
    }
}
