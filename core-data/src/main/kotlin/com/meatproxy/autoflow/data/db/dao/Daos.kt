package com.meatproxy.autoflow.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.meatproxy.autoflow.data.db.entity.AutomationEntity
import com.meatproxy.autoflow.data.db.entity.ExecutionRunEntity
import com.meatproxy.autoflow.data.db.entity.ExecutionStepEntity
import com.meatproxy.autoflow.data.db.entity.ProfileRuntimeStateEntity
import com.meatproxy.autoflow.data.db.entity.ScheduledContinuationEntity
import com.meatproxy.autoflow.data.db.entity.SettingRestoreClaimEntity
import com.meatproxy.autoflow.data.db.entity.TelemetryRollupEntity
import com.meatproxy.autoflow.data.db.entity.TriggerIndexEntity
import com.meatproxy.autoflow.data.db.entity.VariableEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AutomationDao {
    @Query("SELECT * FROM automations ORDER BY priority DESC, updated_at_ms DESC")
    fun observeAll(): Flow<List<AutomationEntity>>

    @Query("SELECT * FROM automations WHERE enabled = 1 ORDER BY priority DESC")
    fun observeEnabled(): Flow<List<AutomationEntity>>

    @Query("SELECT * FROM automations WHERE id = :id")
    suspend fun getById(id: String): AutomationEntity?

    @Query("SELECT * FROM automations WHERE enabled = 1 ORDER BY priority DESC")
    suspend fun getEnabled(): List<AutomationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AutomationEntity)

    @Query("UPDATE automations SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM automations WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM trigger_index WHERE automation_id = :automationId")
    suspend fun deleteTriggersForAutomation(automationId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTriggers(triggers: List<TriggerIndexEntity>)

    @Query("UPDATE trigger_index SET enabled = :enabled WHERE automation_id = :automationId")
    suspend fun setTriggersEnabled(automationId: String, enabled: Boolean)

    @Transaction
    suspend fun upsertWithTriggers(automation: AutomationEntity, triggers: List<TriggerIndexEntity>) {
        upsert(automation)
        deleteTriggersForAutomation(automation.id)
        if (triggers.isNotEmpty()) {
            insertTriggers(triggers)
        }
    }

    @Transaction
    suspend fun setEnabledWithTriggers(id: String, enabled: Boolean) {
        setEnabled(id, enabled)
        setTriggersEnabled(id, enabled)
    }
}

@Dao
interface TriggerIndexDao {
    @Query("SELECT * FROM trigger_index WHERE enabled = 1")
    suspend fun getAllEnabled(): List<TriggerIndexEntity>

    @Query("SELECT * FROM trigger_index WHERE enabled = 1 AND trigger_type_id = :typeId")
    suspend fun getEnabledByType(typeId: String): List<TriggerIndexEntity>

    @Query("SELECT * FROM trigger_index WHERE automation_id = :automationId")
    suspend fun getForAutomation(automationId: String): List<TriggerIndexEntity>
}

@Dao
interface VariableDao {
    @Query("SELECT * FROM variables WHERE scope = :scope AND owner_id = :ownerId AND name = :name")
    suspend fun get(scope: String, ownerId: String, name: String): VariableEntity?

    @Query("SELECT * FROM variables WHERE scope = :scope AND owner_id = :ownerId")
    suspend fun getAllForScope(scope: String, ownerId: String): List<VariableEntity>

    @Query("SELECT * FROM variables ORDER BY scope ASC, owner_id ASC, name ASC")
    fun observeAll(): Flow<List<VariableEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VariableEntity)

    @Query("DELETE FROM variables WHERE scope = :scope AND owner_id = :ownerId AND name = :name")
    suspend fun delete(scope: String, ownerId: String, name: String)
}

@Dao
interface ProfileStateDao {
    @Query("SELECT * FROM profile_runtime_state WHERE automation_id = :automationId")
    suspend fun get(automationId: String): ProfileRuntimeStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProfileRuntimeStateEntity)
}

@Dao
interface RestoreStackDao {
    @Insert
    suspend fun insert(entity: SettingRestoreClaimEntity): Long

    @Query("SELECT * FROM setting_restore_stack WHERE automation_id = :automationId ORDER BY acquired_at_ms DESC")
    suspend fun getForAutomation(automationId: String): List<SettingRestoreClaimEntity>

    @Query("SELECT * FROM setting_restore_stack WHERE setting_key = :settingKey ORDER BY priority DESC, acquired_at_ms DESC")
    suspend fun getForSetting(settingKey: String): List<SettingRestoreClaimEntity>

    @Query("DELETE FROM setting_restore_stack WHERE claim_id = :claimId")
    suspend fun deleteById(claimId: Long)
}

@Dao
interface ContinuationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ScheduledContinuationEntity)

    @Query("SELECT * FROM scheduled_continuations WHERE continuation_id = :id")
    suspend fun get(id: String): ScheduledContinuationEntity?

    @Query("DELETE FROM scheduled_continuations WHERE continuation_id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM scheduled_continuations WHERE resume_at_epoch_ms IS NOT NULL AND resume_at_epoch_ms <= :nowEpochMs")
    suspend fun listDue(nowEpochMs: Long): List<ScheduledContinuationEntity>
}

@Dao
interface ExecutionLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRun(entity: ExecutionRunEntity)

    @Insert
    suspend fun insertStep(entity: ExecutionStepEntity)

    @Query("SELECT * FROM execution_runs ORDER BY started_at_ms DESC LIMIT :limit")
    fun observeRecentRuns(limit: Int): Flow<List<ExecutionRunEntity>>

    @Query("SELECT * FROM execution_steps WHERE run_id = :runId ORDER BY step_id ASC")
    fun observeStepsForRun(runId: String): Flow<List<ExecutionStepEntity>>

    @Query("SELECT COUNT(*) FROM execution_steps")
    suspend fun countSteps(): Int

    @Query("DELETE FROM execution_steps WHERE step_id NOT IN (SELECT step_id FROM execution_steps ORDER BY step_id DESC LIMIT :maxKeep)")
    suspend fun pruneStepsKeepingLatest(maxKeep: Int)

    @Query("DELETE FROM execution_runs WHERE started_at_ms < :cutoffMs")
    suspend fun pruneRunsOlderThan(cutoffMs: Long)
}

@Dao
interface TelemetryDao {
    @Query("SELECT * FROM telemetry_rollups WHERE automation_id = :automationId AND bucket_hour_epoch = :bucketHourEpoch")
    suspend fun getBucket(automationId: String, bucketHourEpoch: Long): TelemetryRollupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TelemetryRollupEntity)

    @Query("SELECT * FROM telemetry_rollups ORDER BY bucket_hour_epoch DESC")
    fun observeAll(): Flow<List<TelemetryRollupEntity>>

    @Transaction
    suspend fun incrementRollup(
        automationId: String,
        bucketHourEpoch: Long,
        triggerCount: Int,
        executionCount: Int,
        durationMs: Long,
        cpuMs: Long,
        wakeLockMs: Long,
        wakeupCount: Int,
        errorCount: Int
    ) {
        val current = getBucket(automationId, bucketHourEpoch)
        val updated = if (current == null) {
            TelemetryRollupEntity(
                automationId = automationId,
                bucketHourEpoch = bucketHourEpoch,
                triggerCount = triggerCount,
                executionCount = executionCount,
                totalDurationMs = durationMs,
                totalCpuMs = cpuMs,
                totalWakeLockMs = wakeLockMs,
                wakeupCount = wakeupCount,
                errorCount = errorCount
            )
        } else {
            current.copy(
                triggerCount = current.triggerCount + triggerCount,
                executionCount = current.executionCount + executionCount,
                totalDurationMs = current.totalDurationMs + durationMs,
                totalCpuMs = current.totalCpuMs + cpuMs,
                totalWakeLockMs = current.totalWakeLockMs + wakeLockMs,
                wakeupCount = current.wakeupCount + wakeupCount,
                errorCount = current.errorCount + errorCount
            )
        }
        upsert(updated)
    }
}
