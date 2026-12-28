package com.meatproxy.autoflow.data.repo

import com.meatproxy.autoflow.data.db.dao.AutomationDao
import com.meatproxy.autoflow.data.db.dao.ContinuationDao
import com.meatproxy.autoflow.data.db.dao.ExecutionLogDao
import com.meatproxy.autoflow.data.db.dao.ProfileStateDao
import com.meatproxy.autoflow.data.db.dao.RestoreStackDao
import com.meatproxy.autoflow.data.db.dao.TelemetryDao
import com.meatproxy.autoflow.data.db.dao.VariableDao
import com.meatproxy.autoflow.data.db.entity.AutomationEntity
import com.meatproxy.autoflow.data.db.entity.ExecutionRunEntity
import com.meatproxy.autoflow.data.db.entity.ExecutionStepEntity
import com.meatproxy.autoflow.data.db.entity.ProfileRuntimeStateEntity
import com.meatproxy.autoflow.data.db.entity.ScheduledContinuationEntity
import com.meatproxy.autoflow.data.db.entity.SettingRestoreClaimEntity
import com.meatproxy.autoflow.data.db.entity.TriggerIndexEntity
import com.meatproxy.autoflow.data.db.entity.VariableEntity
import com.meatproxy.autoflow.data.security.SecretsVault
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ConcurrencyPolicy
import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.ContinuationCheckpoint
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.ExecutionStatus
import com.meatproxy.autoflow.engine.model.ExecutionStepRecord
import com.meatproxy.autoflow.engine.model.ParameterSpec
import com.meatproxy.autoflow.engine.model.ProfileRuntimeState
import com.meatproxy.autoflow.engine.model.SettingClaim
import com.meatproxy.autoflow.engine.model.TelemetryDelta
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.ContinuationRepository
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.ProfileStateRepository
import com.meatproxy.autoflow.engine.spi.TelemetryReadRepository
import com.meatproxy.autoflow.engine.spi.TelemetryRollupRecord
import com.meatproxy.autoflow.engine.spi.VariableInspectorPort
import com.meatproxy.autoflow.engine.spi.VariableRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomAutomationRepository @Inject constructor(
    private val automationDao: AutomationDao,
    private val json: Json
) : AutomationRepository {

    override fun observeAllRules(): Flow<List<AutomationRule>> =
        automationDao.observeAll().map { list -> list.map(::toDomain) }

    override fun observeEnabledRules(): Flow<List<AutomationRule>> =
        automationDao.observeEnabled().map { list -> list.map(::toDomain) }

    override suspend fun getRule(id: String): AutomationRule? =
        automationDao.getById(id)?.let(::toDomain)

    override suspend fun getEnabledRules(): List<AutomationRule> =
        automationDao.getEnabled().map(::toDomain)

    override suspend fun upsertRule(rule: AutomationRule) {
        val entity = toEntity(rule)
        val triggerEntities = rule.triggers.map { trig ->
            TriggerIndexEntity(
                id = "${rule.id}:${trig.id}",
                automationId = rule.id,
                triggerTypeId = trig.typeId,
                role = trig.role.name,
                capabilityKey = trig.capabilityKey,
                configJson = json.encodeToString(trig.config),
                enabled = rule.enabled
            )
        }
        automationDao.upsertWithTriggers(entity, triggerEntities)
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        automationDao.setEnabledWithTriggers(id, enabled)
    }

    override suspend fun deleteRule(id: String) {
        automationDao.deleteById(id)
    }

    private fun toEntity(rule: AutomationRule) = AutomationEntity(
        id = rule.id,
        name = rule.name,
        description = rule.description,
        kind = rule.kind.name,
        enabled = rule.enabled,
        category = rule.category,
        priority = rule.priority,
        concurrencyPolicy = rule.concurrencyPolicy.name,
        debounceMs = rule.debounceMs,
        cooldownMs = rule.cooldownMs,
        restoreSettingsOnExit = rule.restoreSettingsOnExit,
        triggersJson = json.encodeToString(rule.triggers),
        paramsSchemaJson = json.encodeToString(rule.parameters),
        rootConstraintJson = rule.rootConstraint?.let { json.encodeToString(it) },
        entryAstJson = json.encodeToString(rule.entryAst),
        exitAstJson = rule.exitAst?.let { json.encodeToString(it) },
        schemaVersion = rule.schemaVersion,
        createdAtMs = rule.createdAtMs,
        updatedAtMs = rule.updatedAtMs
    )

    private fun toDomain(e: AutomationEntity) = AutomationRule(
        id = e.id,
        name = e.name,
        description = e.description,
        kind = AutomationKind.valueOf(e.kind),
        enabled = e.enabled,
        category = e.category,
        priority = e.priority,
        concurrencyPolicy = ConcurrencyPolicy.valueOf(e.concurrencyPolicy),
        debounceMs = e.debounceMs,
        cooldownMs = e.cooldownMs,
        restoreSettingsOnExit = e.restoreSettingsOnExit,
        triggers = json.decodeFromString<List<TriggerSpec>>(e.triggersJson),
        parameters = json.decodeFromString<List<ParameterSpec>>(e.paramsSchemaJson),
        rootConstraint = e.rootConstraintJson?.let { json.decodeFromString<ConstraintNode>(it) },
        entryAst = json.decodeFromString<ActionNode>(e.entryAstJson),
        exitAst = e.exitAstJson?.let { json.decodeFromString<ActionNode>(it) },
        schemaVersion = e.schemaVersion,
        createdAtMs = e.createdAtMs,
        updatedAtMs = e.updatedAtMs
    )
}

@Singleton
class RoomVariableRepository @Inject constructor(
    private val variableDao: VariableDao,
    private val secretsVault: SecretsVault,
    private val json: Json
) : VariableRepository, VariableInspectorPort {

    override suspend fun getVariable(scope: VariableScope, ownerId: String, name: String): VariableEntry? =
        variableDao.get(scope.name, ownerId, name)?.let(::toDomain)

    override suspend fun getAllForScope(scope: VariableScope, ownerId: String): List<VariableEntry> =
        variableDao.getAllForScope(scope.name, ownerId).map(::toDomain)

    override fun observeAllVariables(): Flow<List<VariableEntry>> =
        variableDao.observeAll().map { list ->
            list.map { entity ->
                val scope = VariableScope.valueOf(entity.scope)
                val value = if (entity.isSecret) {
                    VariableValue.Str("[REDACTED]")
                } else {
                    json.decodeFromString<VariableValue>(entity.valueJson)
                }
                VariableEntry(
                    scope = scope,
                    ownerId = entity.ownerId,
                    name = entity.name,
                    value = value,
                    isSecret = entity.isSecret,
                    updatedAtMs = entity.updatedAtMs
                )
            }
        }

    override suspend fun putVariable(entry: VariableEntry) {
        val rawJson = json.encodeToString(entry.value)
        val storedJson = if (entry.isSecret) {
            secretsVault.encrypt(vaultKey(entry.scope, entry.ownerId, entry.name), rawJson)
        } else {
            rawJson
        }
        variableDao.upsert(
            VariableEntity(
                scope = entry.scope.name,
                ownerId = entry.ownerId,
                name = entry.name,
                valueType = entry.value.typeName,
                valueJson = storedJson,
                isSecret = entry.isSecret,
                updatedAtMs = entry.updatedAtMs
            )
        )
    }

    override suspend fun deleteVariable(scope: VariableScope, ownerId: String, name: String) {
        variableDao.delete(scope.name, ownerId, name)
    }

    private fun toDomain(e: VariableEntity): VariableEntry {
        val scope = VariableScope.valueOf(e.scope)
        val plainJson = if (e.isSecret) {
            secretsVault.decrypt(vaultKey(scope, e.ownerId, e.name), e.valueJson)
        } else {
            e.valueJson
        }
        val value = json.decodeFromString<VariableValue>(plainJson)
        return VariableEntry(
            scope = scope,
            ownerId = e.ownerId,
            name = e.name,
            value = value,
            isSecret = e.isSecret,
            updatedAtMs = e.updatedAtMs
        )
    }

    private fun vaultKey(scope: VariableScope, ownerId: String, name: String): String =
        "${scope.name}:$ownerId:$name"
}

@Singleton
class RoomProfileStateRepository @Inject constructor(
    private val profileStateDao: ProfileStateDao,
    private val restoreStackDao: RestoreStackDao
) : ProfileStateRepository {

    override suspend fun getProfileState(automationId: String): ProfileRuntimeState? =
        profileStateDao.get(automationId)?.let {
            ProfileRuntimeState(
                automationId = it.automationId,
                isActive = it.isActive,
                activatedAtMs = it.activatedAtMs,
                stateMask = it.stateMask
            )
        }

    override suspend fun saveProfileState(state: ProfileRuntimeState) {
        profileStateDao.upsert(
            ProfileRuntimeStateEntity(
                automationId = state.automationId,
                isActive = state.isActive,
                activatedAtMs = state.activatedAtMs,
                stateMask = state.stateMask
            )
        )
    }

    override suspend fun pushSettingClaim(claim: SettingClaim): Long =
        restoreStackDao.insert(
            SettingRestoreClaimEntity(
                settingKey = claim.settingKey,
                actionTypeId = claim.actionTypeId,
                automationId = claim.automationId,
                priority = claim.priority,
                originalValueJson = claim.originalValueJson,
                appliedValueJson = claim.appliedValueJson,
                acquiredAtMs = claim.acquiredAtMs
            )
        )

    override suspend fun getClaimsForAutomation(automationId: String): List<SettingClaim> =
        restoreStackDao.getForAutomation(automationId).map(::toDomain)

    override suspend fun getClaimsForSetting(settingKey: String): List<SettingClaim> =
        restoreStackDao.getForSetting(settingKey).map(::toDomain)

    override suspend fun deleteClaim(claimId: Long) {
        restoreStackDao.deleteById(claimId)
    }

    private fun toDomain(e: SettingRestoreClaimEntity) = SettingClaim(
        claimId = e.claimId,
        settingKey = e.settingKey,
        actionTypeId = e.actionTypeId,
        automationId = e.automationId,
        priority = e.priority,
        originalValueJson = e.originalValueJson,
        appliedValueJson = e.appliedValueJson,
        acquiredAtMs = e.acquiredAtMs
    )
}

@Singleton
class RoomContinuationRepository @Inject constructor(
    private val continuationDao: ContinuationDao
) : ContinuationRepository {

    override suspend fun save(checkpoint: ContinuationCheckpoint) {
        continuationDao.upsert(
            ScheduledContinuationEntity(
                continuationId = checkpoint.continuationId,
                runId = checkpoint.runId,
                automationId = checkpoint.automationId,
                resumeNodeId = checkpoint.resumeNodeId,
                callStackJson = checkpoint.callStackJson,
                localVarsJson = checkpoint.localVarsJson,
                resumeAtEpochMs = checkpoint.resumeAtEpochMs,
                waitConditionJson = checkpoint.waitConditionJson
            )
        )
    }

    override suspend fun get(continuationId: String): ContinuationCheckpoint? =
        continuationDao.get(continuationId)?.let(::toDomain)

    override suspend fun delete(continuationId: String) {
        continuationDao.delete(continuationId)
    }

    override suspend fun listDue(nowEpochMs: Long): List<ContinuationCheckpoint> =
        continuationDao.listDue(nowEpochMs).map(::toDomain)

    private fun toDomain(e: ScheduledContinuationEntity) = ContinuationCheckpoint(
        continuationId = e.continuationId,
        runId = e.runId,
        automationId = e.automationId,
        resumeNodeId = e.resumeNodeId,
        callStackJson = e.callStackJson,
        localVarsJson = e.localVarsJson,
        resumeAtEpochMs = e.resumeAtEpochMs,
        waitConditionJson = e.waitConditionJson
    )
}

@Singleton
class RoomExecutionJournal @Inject constructor(
    private val executionLogDao: ExecutionLogDao,
    private val telemetryDao: TelemetryDao
) : ExecutionJournal {

    override suspend fun recordRunStart(record: ExecutionRunRecord) {
        executionLogDao.upsertRun(toEntity(record))
    }

    override suspend fun recordRunComplete(record: ExecutionRunRecord) {
        executionLogDao.upsertRun(toEntity(record))
    }

    override suspend fun recordStep(step: ExecutionStepRecord) {
        executionLogDao.insertStep(
            ExecutionStepEntity(
                runId = step.runId,
                nodeId = step.nodeId,
                actionTypeId = step.actionTypeId,
                status = step.status.name,
                durationMs = step.durationMs,
                inputSummary = step.inputSummary,
                outputSummary = step.outputSummary
            )
        )
    }

    override suspend fun recordTelemetry(delta: TelemetryDelta) {
        telemetryDao.incrementRollup(
            automationId = delta.automationId,
            bucketHourEpoch = delta.bucketHourEpoch,
            triggerCount = delta.triggerCount,
            executionCount = delta.executionCount,
            durationMs = delta.durationMs,
            cpuMs = delta.cpuMs,
            wakeLockMs = delta.wakeLockMs,
            wakeupCount = delta.wakeupCount,
            errorCount = delta.errorCount
        )
    }

    override fun observeRecentRuns(limit: Int): Flow<List<ExecutionRunRecord>> =
        executionLogDao.observeRecentRuns(limit).map { rows ->
            rows.map { r ->
                ExecutionRunRecord(
                    runId = r.runId,
                    automationId = r.automationId,
                    triggerTypeId = r.triggerTypeId,
                    status = ExecutionStatus.valueOf(r.status),
                    startedAtMs = r.startedAtMs,
                    durationMs = r.durationMs,
                    cpuTimeMs = r.cpuTimeMs,
                    wakeLockMs = r.wakeLockMs,
                    errorMessage = r.errorMessage
                )
            }
        }

    override fun observeStepsForRun(runId: String): Flow<List<ExecutionStepRecord>> =
        executionLogDao.observeStepsForRun(runId).map { rows ->
            rows.map { s ->
                ExecutionStepRecord(
                    stepId = s.stepId,
                    runId = s.runId,
                    nodeId = s.nodeId,
                    actionTypeId = s.actionTypeId,
                    status = ExecutionStatus.valueOf(s.status),
                    durationMs = s.durationMs,
                    inputSummary = s.inputSummary,
                    outputSummary = s.outputSummary
                )
            }
        }

    private fun toEntity(r: ExecutionRunRecord) = ExecutionRunEntity(
        runId = r.runId,
        automationId = r.automationId,
        triggerTypeId = r.triggerTypeId,
        status = r.status.name,
        startedAtMs = r.startedAtMs,
        durationMs = r.durationMs,
        cpuTimeMs = r.cpuTimeMs,
        wakeLockMs = r.wakeLockMs,
        errorMessage = r.errorMessage
    )
}
