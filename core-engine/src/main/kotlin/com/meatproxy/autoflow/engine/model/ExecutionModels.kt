package com.meatproxy.autoflow.engine.model

import kotlinx.serialization.Serializable

@Serializable
enum class ExecutionStatus {
    RUNNING,
    SUCCESS,
    FAILED,
    CANCELLED,
    SKIPPED_CONSTRAINT,
    DEBOUNCED,
    CIRCUIT_BROKEN,
    SUSPENDED_CONTINUATION
}

sealed interface ActionResult {
    data class Success(
        val output: VariableValue = VariableValue.Null,
        val summary: String = "",
        val containsSecret: Boolean = false
    ) : ActionResult

    data class Failure(
        val code: String,
        val message: String
    ) : ActionResult
}

data class ConstraintResult(
    val matched: Boolean,
    val detail: String = ""
)

@Serializable
data class RestorableStateSnapshot(
    val settingKey: String,
    val actionTypeId: String,
    val originalValueJson: String,
    val appliedValueJson: String
)

@Serializable
data class SettingClaim(
    val claimId: Long = 0L,
    val settingKey: String,
    val actionTypeId: String,
    val automationId: String,
    val priority: Int,
    val originalValueJson: String,
    val appliedValueJson: String,
    val acquiredAtMs: Long
)

@Serializable
data class ProfileRuntimeState(
    val automationId: String,
    val isActive: Boolean,
    val activatedAtMs: Long,
    val stateMask: Long = 0L
)

@Serializable
data class ContinuationCheckpoint(
    val continuationId: String,
    val runId: String,
    val automationId: String,
    val resumeNodeId: String,
    val callStackJson: String,
    val localVarsJson: String,
    val resumeAtEpochMs: Long? = null,
    val waitConditionJson: String? = null
)

@Serializable
data class ExecutionRunRecord(
    val runId: String,
    val automationId: String,
    val triggerTypeId: String,
    val status: ExecutionStatus,
    val startedAtMs: Long,
    val durationMs: Long = 0L,
    val cpuTimeMs: Long = 0L,
    val wakeLockMs: Long = 0L,
    val errorMessage: String? = null
)

@Serializable
data class ExecutionStepRecord(
    val stepId: Long = 0L,
    val runId: String,
    val nodeId: String,
    val actionTypeId: String,
    val status: ExecutionStatus,
    val durationMs: Long,
    val inputSummary: String = "",
    val outputSummary: String = ""
)

data class TelemetryDelta(
    val automationId: String,
    val bucketHourEpoch: Long,
    val triggerCount: Int = 0,
    val executionCount: Int = 0,
    val durationMs: Long = 0L,
    val cpuMs: Long = 0L,
    val wakeLockMs: Long = 0L,
    val wakeupCount: Int = 0,
    val errorCount: Int = 0
)

data class VariableEntry(
    val scope: VariableScope,
    val ownerId: String,
    val name: String,
    val value: VariableValue,
    val isSecret: Boolean = false,
    val updatedAtMs: Long = 0L
)
