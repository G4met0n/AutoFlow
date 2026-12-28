package com.meatproxy.autoflow.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.meatproxy.autoflow.data.db.dao.AutomationDao
import com.meatproxy.autoflow.data.db.dao.ContinuationDao
import com.meatproxy.autoflow.data.db.dao.ExecutionLogDao
import com.meatproxy.autoflow.data.db.dao.ProfileStateDao
import com.meatproxy.autoflow.data.db.dao.RestoreStackDao
import com.meatproxy.autoflow.data.db.dao.TelemetryDao
import com.meatproxy.autoflow.data.db.dao.TriggerIndexDao
import com.meatproxy.autoflow.data.db.dao.VariableDao
import com.meatproxy.autoflow.data.db.entity.AutomationEntity
import com.meatproxy.autoflow.data.db.entity.ExecutionRunEntity
import com.meatproxy.autoflow.data.db.entity.ExecutionStepEntity
import com.meatproxy.autoflow.data.db.entity.ProfileRuntimeStateEntity
import com.meatproxy.autoflow.data.db.entity.ScheduledContinuationEntity
import com.meatproxy.autoflow.data.db.entity.SettingRestoreClaimEntity
import com.meatproxy.autoflow.data.db.entity.TelemetryRollupEntity
import com.meatproxy.autoflow.data.db.entity.TriggerIndexEntity
import com.meatproxy.autoflow.data.db.entity.VariableEntity

@Database(
    entities = [
        AutomationEntity::class,
        TriggerIndexEntity::class,
        VariableEntity::class,
        ProfileRuntimeStateEntity::class,
        SettingRestoreClaimEntity::class,
        ScheduledContinuationEntity::class,
        ExecutionRunEntity::class,
        ExecutionStepEntity::class,
        TelemetryRollupEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class AutoFlowDatabase : RoomDatabase() {
    abstract fun automationDao(): AutomationDao
    abstract fun triggerIndexDao(): TriggerIndexDao
    abstract fun variableDao(): VariableDao
    abstract fun profileStateDao(): ProfileStateDao
    abstract fun restoreStackDao(): RestoreStackDao
    abstract fun continuationDao(): ContinuationDao
    abstract fun executionLogDao(): ExecutionLogDao
    abstract fun telemetryDao(): TelemetryDao

    companion object {
        const val DATABASE_NAME = "autoflow.db"
    }
}
