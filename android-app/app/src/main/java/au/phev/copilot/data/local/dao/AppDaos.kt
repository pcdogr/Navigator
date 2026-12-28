package au.phev.copilot.data.local.dao

import androidx.room.*
import au.phev.copilot.data.local.entity.AlertPointEntity
import au.phev.copilot.data.local.entity.EvTariffEntity
import au.phev.copilot.data.local.entity.VehicleProfileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleDao {
    @Query("SELECT * FROM vehicle_profiles ORDER BY isActive DESC, name ASC")
    fun observeAll(): Flow<List<VehicleProfileEntity>>

    @Query("SELECT * FROM vehicle_profiles WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<VehicleProfileEntity?>

    @Query("SELECT * FROM vehicle_profiles WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): VehicleProfileEntity?

    @Query("SELECT COUNT(*) FROM vehicle_profiles")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: VehicleProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(profiles: List<VehicleProfileEntity>)

    @Query("UPDATE vehicle_profiles SET isActive = 0")
    suspend fun clearAllActive()

    @Query("UPDATE vehicle_profiles SET isActive = 1 WHERE id = :id")
    suspend fun markActive(id: String)

    @Transaction
    suspend fun setActiveProfile(id: String) {
        clearAllActive()
        markActive(id)
    }

    @Query("DELETE FROM vehicle_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AlertPointDao {
    @Query("SELECT * FROM alert_points WHERE gridKey IN (:keys)")
    suspend fun findByGridKeys(keys: List<Long>): List<AlertPointEntity>

    @Query("SELECT COUNT(*) FROM alert_points")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM alert_points")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(points: List<AlertPointEntity>)

    @Query("DELETE FROM alert_points")
    suspend fun clearAll()
}

@Dao
interface EvTariffDao {
    @Query("SELECT * FROM ev_tariffs")
    suspend fun getAll(): List<EvTariffEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tariffs: List<EvTariffEntity>)
}
