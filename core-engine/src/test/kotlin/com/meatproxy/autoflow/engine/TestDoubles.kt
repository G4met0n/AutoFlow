package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ConstraintResult
import com.meatproxy.autoflow.engine.model.ContinuationCheckpoint
import com.meatproxy.autoflow.engine.model.EvalCost
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.ExecutionStepRecord
import com.meatproxy.autoflow.engine.model.ProfileRuntimeState
import com.meatproxy.autoflow.engine.model.RestorableStateSnapshot
import com.meatproxy.autoflow.engine.model.SettingClaim
import com.meatproxy.autoflow.engine.model.TelemetryDelta
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ConstraintEvaluator
import com.meatproxy.autoflow.engine.spi.ContinuationRepository
import com.meatproxy.autoflow.engine.spi.ContinuationSchedulerPort
import com.meatproxy.autoflow.engine.spi.EvaluationContext
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.ProfileStateRepository
import com.meatproxy.autoflow.engine.spi.VariableRepository
import com.meatproxy.autoflow.engine.spi.WakeLockLeaseManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicLong

class FakeClock(var epochMs: Long = 1_700_000_000_000L, var nanoTime: Long = 0L) : Clock {
    override fun nowEpochMs(): Long = epochMs
    override fun nowNanoTime(): Long = nanoTime
    fun advanceMs(delta: Long) {
        epochMs += delta
        nanoTime += delta * 1_000_000L
    }
}

class InMemoryAutomationRepository : AutomationRepository {
    private val map = MutableStateFlow<Map<String, AutomationRule>>(emptyMap())

    override fun observeAllRules(): Flow<List<AutomationRule>> = map.map { it.values.toList() }
    override fun observeEnabledRules(): Flow<List<AutomationRule>> = map.map { m -> m.values.filter { it.enabled } }
    override suspend fun getRule(id: String): AutomationRule? = map.value[id]
    override suspend fun getEnabledRules(): List<AutomationRule> = map.value.values.filter { it.enabled }
    override suspend fun upsertRule(rule: AutomationRule) { map.value = map.value + (rule.id to rule) }
    override suspend fun setEnabled(id: String, enabled: Boolean) {
        map.value[id]?.let { map.value = map.value + (id to it.copy(enabled = enabled)) }
    }
    override suspend fun deleteRule(id: String) { map.value = map.value - id }
}

class InMemoryVariableRepository : VariableRepository {
    private val data = LinkedHashMap<Triple<VariableScope, String, String>, VariableEntry>()

    override suspend fun getVariable(scope: VariableScope, ownerId: String, name: String): VariableEntry? =
        data[Triple(scope, ownerId, name)]

    override suspend fun getAllForScope(scope: VariableScope, ownerId: String): List<VariableEntry> =
        data.values.filter { it.scope == scope && it.ownerId == ownerId }

    override suspend fun putVariable(entry: VariableEntry) {
        data[Triple(entry.scope, entry.ownerId, entry.name)] = entry
    }

    override suspend fun deleteVariable(scope: VariableScope, ownerId: String, name: String) {
        data.remove(Triple(scope, ownerId, name))
    }
}

class InMemoryProfileStateRepository : ProfileStateRepository {
    private val states = LinkedHashMap<String, ProfileRuntimeState>()
    private val claims = LinkedHashMap<Long, SettingClaim>()
    private val seq = AtomicLong(1L)

    override suspend fun getProfileState(automationId: String): ProfileRuntimeState? = states[automationId]
    override suspend fun saveProfileState(state: ProfileRuntimeState) { states[state.automationId] = state }
    override suspend fun pushSettingClaim(claim: SettingClaim): Long {
        val id = seq.getAndIncrement()
        claims[id] = claim.copy(claimId = id)
        return id
    }
    override suspend fun getClaimsForAutomation(automationId: String): List<SettingClaim> =
        claims.values.filter { it.automationId == automationId }.sortedByDescending { it.acquiredAtMs }
    override suspend fun getClaimsForSetting(settingKey: String): List<SettingClaim> =
        claims.values.filter { it.settingKey == settingKey }.sortedWith(compareByDescending<SettingClaim> { it.priority }.thenByDescending { it.acquiredAtMs })
    override suspend fun deleteClaim(claimId: Long) { claims.remove(claimId) }
}

class InMemoryContinuationRepository : ContinuationRepository {
    val items = LinkedHashMap<String, ContinuationCheckpoint>()
    override suspend fun save(checkpoint: ContinuationCheckpoint) { items[checkpoint.continuationId] = checkpoint }
    override suspend fun get(continuationId: String): ContinuationCheckpoint? = items[continuationId]
    override suspend fun delete(continuationId: String) { items.remove(continuationId) }
    override suspend fun listDue(nowEpochMs: Long): List<ContinuationCheckpoint> =
        items.values.filter { it.resumeAtEpochMs != null && it.resumeAtEpochMs <= nowEpochMs }
}

class RecordingContinuationScheduler : ContinuationSchedulerPort {
    val scheduled = mutableListOf<ContinuationCheckpoint>()
    val cancelled = mutableListOf<String>()
    override suspend fun schedule(checkpoint: ContinuationCheckpoint) { scheduled.add(checkpoint) }
    override suspend fun cancel(continuationId: String) { cancelled.add(continuationId) }
}

class RecordingExecutionJournal : ExecutionJournal {
    val runs = mutableListOf<ExecutionRunRecord>()
    val steps = mutableListOf<ExecutionStepRecord>()
    val telemetry = mutableListOf<TelemetryDelta>()
    private val runsFlow = MutableStateFlow<List<ExecutionRunRecord>>(emptyList())

    override suspend fun recordRunStart(record: ExecutionRunRecord) {
        runs.add(record)
        runsFlow.value = runs.toList()
    }
    override suspend fun recordRunComplete(record: ExecutionRunRecord) {
        val idx = runs.indexOfFirst { it.runId == record.runId }
        if (idx >= 0) runs[idx] = record else runs.add(record)
        runsFlow.value = runs.toList()
    }
    override suspend fun recordStep(step: ExecutionStepRecord) { steps.add(step) }
    override suspend fun recordTelemetry(delta: TelemetryDelta) { telemetry.add(delta) }
    override fun observeRecentRuns(limit: Int): Flow<List<ExecutionRunRecord>> = runsFlow.map { it.takeLast(limit) }
    override fun observeStepsForRun(runId: String): Flow<List<ExecutionStepRecord>> =
        MutableStateFlow(steps.filter { it.runId == runId })
}

class FakeWakeLockLeaseManager : WakeLockLeaseManager {
    var acquireCount = 0
    var releaseCount = 0
    override suspend fun <T> withLease(
        automationId: String,
        reason: String,
        maxDurationMs: Long,
        block: suspend () -> T
    ): T {
        acquireCount++
        return try {
            block()
        } finally {
            releaseCount++
        }
    }
}

class ExprTestConstraint : ConstraintEvaluator {
    override val typeId: String = "constraint.expression"
    override val evalCost: EvalCost = EvalCost.IN_MEMORY
    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val expr = config["expression"]?.jsonPrimitive?.contentOrNull ?: return ConstraintResult(false)
        val matched = ctx.evalExpression(expr).value.asBool()
        return ConstraintResult(matched, "$expr=$matched")
    }
}

class RecordingActionExecutor(
    override val typeId: String,
    private val handler: suspend (JsonObject, ExecutionContext) -> ActionResult = { config, ctx ->
        val msg = config["msg"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val interpolated = ctx.interpolate(msg)
        ActionResult.Success(VariableValue.Str(interpolated.text), interpolated.text, interpolated.containsSecret)
    }
) : ActionExecutor {
    val calls = mutableListOf<String>()
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val res = handler(config, ctx)
        if (res is ActionResult.Success) {
            calls.add(res.summary)
        }
        return res
    }
}
