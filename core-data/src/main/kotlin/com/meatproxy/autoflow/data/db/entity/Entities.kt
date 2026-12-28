package com.meatproxy.autoflow.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "automations",
    indices = [Index(value = ["enabled"]), Index(value = ["kind"])]
)
data class AutomationEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val kind: String,
    val enabled: Boolean,
    val category: String,
    val priority: Int,
    @ColumnInfo(name = "concurrency_policy") val concurrencyPolicy: String,
    @ColumnInfo(name = "debounce_ms") val debounceMs: Long,
    @ColumnInfo(name = "cooldown_ms") val cooldownMs: Long,
    @ColumnInfo(name = "restore_settings_on_exit") val restoreSettingsOnExit: Boolean,
    @ColumnInfo(name = "triggers_json") val triggersJson: String,
    @ColumnInfo(name = "params_schema_json") val paramsSchemaJson: String,
    @ColumnInfo(name = "root_constraint_json") val rootConstraintJson: String?,
    @ColumnInfo(name = "entry_ast_json") val entryAstJson: String,
    @ColumnInfo(name = "exit_ast_json") val exitAstJson: String?,
    @ColumnInfo(name = "schema_version") val schemaVersion: Int,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long
)

@Entity(
    tableName = "trigger_index",
    foreignKeys = [
        ForeignKey(
            entity = AutomationEntity::class,
            parentColumns = ["id"],
            childColumns = ["automation_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["automation_id"]),
        Index(value = ["trigger_type_id"]),
        Index(value = ["capability_key"]),
        Index(value = ["enabled"])
    ]
)
data class TriggerIndexEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "automation_id") val automationId: String,
    @ColumnInfo(name = "trigger_type_id") val triggerTypeId: String,
    val role: String,
    @ColumnInfo(name = "capability_key") val capabilityKey: String,
    @ColumnInfo(name = "config_json") val configJson: String,
    val enabled: Boolean
)

@Entity(
    tableName = "variables",
    primaryKeys = ["scope", "owner_id", "name"]
)
data class VariableEntity(
    val scope: String,
    @ColumnInfo(name = "owner_id") val ownerId: String,
    val name: String,
    @ColumnInfo(name = "value_type") val valueType: String,
    @ColumnInfo(name = "value_json") val valueJson: String,
    @ColumnInfo(name = "is_secret") val isSecret: Boolean,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long
)

@Entity(
    tableName = "profile_runtime_state",
    foreignKeys = [
        ForeignKey(
            entity = AutomationEntity::class,
            parentColumns = ["id"],
            childColumns = ["automation_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ProfileRuntimeStateEntity(
    @PrimaryKey @ColumnInfo(name = "automation_id") val automationId: String,
    @ColumnInfo(name = "is_active") val isActive: Boolean,
    @ColumnInfo(name = "activated_at_ms") val activatedAtMs: Long,
    @ColumnInfo(name = "state_mask") val stateMask: Long
)

@Entity(
    tableName = "setting_restore_stack",
    foreignKeys = [
        ForeignKey(
            entity = AutomationEntity::class,
            parentColumns = ["id"],
            childColumns = ["automation_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["setting_key"]),
        Index(value = ["automation_id"])
    ]
)
data class SettingRestoreClaimEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "claim_id") val claimId: Long = 0L,
    @ColumnInfo(name = "setting_key") val settingKey: String,
    @ColumnInfo(name = "action_type_id") val actionTypeId: String,
    @ColumnInfo(name = "automation_id") val automationId: String,
    val priority: Int,
    @ColumnInfo(name = "original_value_json") val originalValueJson: String,
    @ColumnInfo(name = "applied_value_json") val appliedValueJson: String,
    @ColumnInfo(name = "acquired_at_ms") val acquiredAtMs: Long
)

@Entity(
    tableName = "scheduled_continuations",
    foreignKeys = [
        ForeignKey(
            entity = AutomationEntity::class,
            parentColumns = ["id"],
            childColumns = ["automation_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["automation_id"]),
        Index(value = ["resume_at_epoch_ms"])
    ]
)
data class ScheduledContinuationEntity(
    @PrimaryKey @ColumnInfo(name = "continuation_id") val continuationId: String,
    @ColumnInfo(name = "run_id") val runId: String,
    @ColumnInfo(name = "automation_id") val automationId: String,
    @ColumnInfo(name = "resume_node_id") val resumeNodeId: String,
    @ColumnInfo(name = "call_stack_json") val callStackJson: String,
    @ColumnInfo(name = "local_vars_json") val localVarsJson: String,
    @ColumnInfo(name = "resume_at_epoch_ms") val resumeAtEpochMs: Long?,
    @ColumnInfo(name = "wait_condition_json") val waitConditionJson: String?
)

@Entity(
    tableName = "execution_runs",
    indices = [
        Index(value = ["automation_id"]),
        Index(value = ["started_at_ms"])
    ]
)
data class ExecutionRunEntity(
    @PrimaryKey @ColumnInfo(name = "run_id") val runId: String,
    @ColumnInfo(name = "automation_id") val automationId: String,
    @ColumnInfo(name = "trigger_type_id") val triggerTypeId: String,
    val status: String,
    @ColumnInfo(name = "started_at_ms") val startedAtMs: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "cpu_time_ms") val cpuTimeMs: Long,
    @ColumnInfo(name = "wakelock_ms") val wakeLockMs: Long,
    @ColumnInfo(name = "error_message") val errorMessage: String?
)

@Entity(
    tableName = "execution_steps",
    foreignKeys = [
        ForeignKey(
            entity = ExecutionRunEntity::class,
            parentColumns = ["run_id"],
            childColumns = ["run_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["run_id"])]
)
data class ExecutionStepEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "step_id") val stepId: Long = 0L,
    @ColumnInfo(name = "run_id") val runId: String,
    @ColumnInfo(name = "node_id") val nodeId: String,
    @ColumnInfo(name = "action_type_id") val actionTypeId: String,
    val status: String,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "input_summary") val inputSummary: String,
    @ColumnInfo(name = "output_summary") val outputSummary: String
)

@Entity(
    tableName = "telemetry_rollups",
    primaryKeys = ["automation_id", "bucket_hour_epoch"]
)
data class TelemetryRollupEntity(
    @ColumnInfo(name = "automation_id") val automationId: String,
    @ColumnInfo(name = "bucket_hour_epoch") val bucketHourEpoch: Long,
    @ColumnInfo(name = "trigger_count") val triggerCount: Int,
    @ColumnInfo(name = "execution_count") val executionCount: Int,
    @ColumnInfo(name = "total_duration_ms") val totalDurationMs: Long,
    @ColumnInfo(name = "total_cpu_ms") val totalCpuMs: Long,
    @ColumnInfo(name = "total_wakelock_ms") val totalWakeLockMs: Long,
    @ColumnInfo(name = "wakeup_count") val wakeupCount: Int,
    @ColumnInfo(name = "error_count") val errorCount: Int
)
