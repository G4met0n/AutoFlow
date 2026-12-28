package com.meatproxy.autoflow.engine.spi

import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.ConstraintResult
import com.meatproxy.autoflow.engine.model.ContinuationCheckpoint
import com.meatproxy.autoflow.engine.model.EvalCost
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.ExecutionStepRecord
import com.meatproxy.autoflow.engine.model.PrivilegedCapability
import com.meatproxy.autoflow.engine.model.ProfileRuntimeState
import com.meatproxy.autoflow.engine.model.RestorableStateSnapshot
import com.meatproxy.autoflow.engine.model.SettingClaim
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TelemetryDelta
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/** Injectable monotonic & wall clock for deterministic unit tests. */
interface Clock {
    fun nowEpochMs(): Long
    fun nowNanoTime(): Long
    fun currentThreadCpuTimeNanos(): Long = 0L
}

object SystemClock : Clock {
    override fun nowEpochMs(): Long = System.currentTimeMillis()
    override fun nowNanoTime(): Long = System.nanoTime()
}

/** Pure-Kotlin metadata descriptor registered via Hilt @IntoSet for UI & resource planning. */
interface BlockDescriptor {
    val typeId: String
    val displayName: String
    val kind: BlockKind
    val category: String
    val requiredCapabilities: Set<SystemCapability> get() = emptySet()
    val requiredPrivileges: Set<PrivilegedCapability> get() = emptySet()
    val evalCostHint: EvalCost get() = EvalCost.IN_MEMORY
    val lifecycleRequirement: TriggerLifecycleRequirement get() = TriggerLifecycleRequirement.NONE
    val manifestComponentName: String? get() = null
    val dynamicBroadcastActions: Set<String> get() = emptySet()
    val sensorTypeId: String? get() = null
    val isGeofence: Boolean get() = false
    val isScheduled: Boolean get() = false
    val accessibilityEventMask: Int get() = 0
    val accessibilityFilterKeyEvents: Boolean get() = false
    val accessibilityReportViewIds: Boolean get() = false
    val accessibilityPackageConfigKey: String? get() = null
    val fgsDescription: String? get() = null

    fun summarize(config: JsonObject): String
}

interface CatalogRegistry {
    fun allDescriptors(): List<BlockDescriptor>
    fun findDescriptor(typeId: String): BlockDescriptor?
    fun descriptorsByKind(kind: BlockKind): List<BlockDescriptor>
}

/** Read-only view of scoped variables for expression and template evaluation. */
interface VariableReadView {
    fun readBare(name: String): TrackedValue
    fun readScoped(scope: String, name: String): TrackedValue
    fun snapshotLocals(): Map<String, TrackedValue>
}

interface EvaluationContext {
    val automationId: String
    val runId: String
    val variables: VariableReadView
    val triggerPayload: Map<String, VariableValue>
    fun interpolate(template: String): InterpolatedResult
    fun evalExpression(expression: String): TrackedValue
}

data class InterpolatedResult(
    val text: String,
    val containsSecret: Boolean
)

interface ExecutionContext : EvaluationContext {
    val currentNodeId: String
    val isDryRun: Boolean
}

interface TriggerAdapter {
    val typeId: String
    val lifecycleRequirement: TriggerLifecycleRequirement
    fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal>
    suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean = false
}

interface ConstraintEvaluator {
    val typeId: String
    val evalCost: EvalCost
    suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult
}

interface ActionExecutor {
    val typeId: String

    suspend fun captureRestorableSnapshot(
        config: JsonObject,
        ctx: ExecutionContext
    ): RestorableStateSnapshot? = null

    suspend fun execute(
        config: JsonObject,
        ctx: ExecutionContext
    ): ActionResult

    suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult =
        ActionResult.Success(summary = "No-op restore for ${snapshot.settingKey}")
}

interface SystemResourceController {
    suspend fun applyPlan(plan: ActiveResourcePlan)
}

interface ResourcePlanSource {
    val currentPlan: kotlinx.coroutines.flow.StateFlow<ActiveResourcePlan>
}

interface WakeLockLeaseManager {
    suspend fun <T> withLease(
        automationId: String,
        reason: String,
        maxDurationMs: Long = DEFAULT_LEASE_MS,
        block: suspend () -> T
    ): T

    companion object {
        const val DEFAULT_LEASE_MS = 10_000L
        const val HARD_MAX_LEASE_MS = 15_000L
    }
}

interface AutomationRepository {
    fun observeAllRules(): Flow<List<AutomationRule>>
    fun observeEnabledRules(): Flow<List<AutomationRule>>
    suspend fun getRule(id: String): AutomationRule?
    suspend fun getEnabledRules(): List<AutomationRule>
    suspend fun upsertRule(rule: AutomationRule)
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun deleteRule(id: String)
}

interface VariableRepository {
    suspend fun getVariable(scope: VariableScope, ownerId: String, name: String): VariableEntry?
    suspend fun getAllForScope(scope: VariableScope, ownerId: String): List<VariableEntry>
    suspend fun putVariable(entry: VariableEntry)
    suspend fun deleteVariable(scope: VariableScope, ownerId: String, name: String)
}

interface ProfileStateRepository {
    suspend fun getProfileState(automationId: String): ProfileRuntimeState?
    suspend fun saveProfileState(state: ProfileRuntimeState)
    suspend fun pushSettingClaim(claim: SettingClaim): Long
    suspend fun getClaimsForAutomation(automationId: String): List<SettingClaim>
    suspend fun getClaimsForSetting(settingKey: String): List<SettingClaim>
    suspend fun deleteClaim(claimId: Long)
}

interface ContinuationRepository {
    suspend fun save(checkpoint: ContinuationCheckpoint)
    suspend fun get(continuationId: String): ContinuationCheckpoint?
    suspend fun delete(continuationId: String)
    suspend fun listDue(nowEpochMs: Long): List<ContinuationCheckpoint>
}

interface ContinuationSchedulerPort {
    suspend fun schedule(checkpoint: ContinuationCheckpoint)
    suspend fun cancel(continuationId: String)
}

interface ExecutionJournal {
    suspend fun recordRunStart(record: ExecutionRunRecord)
    suspend fun recordRunComplete(record: ExecutionRunRecord)
    suspend fun recordStep(step: ExecutionStepRecord)
    suspend fun recordTelemetry(delta: TelemetryDelta)
    fun observeRecentRuns(limit: Int = 50): Flow<List<ExecutionRunRecord>>
    fun observeStepsForRun(runId: String): Flow<List<ExecutionStepRecord>>
}

// --- Privilege Bridge Contracts ---

enum class PrivilegeTier(val rank: Int) {
    ROOT(50),
    SHIZUKU(40),
    ADB_WIFI(30),
    STANDARD_ANDROID(20),
    ACCESSIBILITY_FALLBACK(10),
    USER_ASSISTED_INTENT(5),
    UNAVAILABLE(0)
}

enum class SettingTable {
    SYSTEM,
    SECURE,
    GLOBAL
}

sealed interface PrivilegedCommand {
    data class SetWifiEnabled(val enabled: Boolean) : PrivilegedCommand
    data class SetMobileDataEnabled(val enabled: Boolean, val subId: Int? = null) : PrivilegedCommand
    data class SetBluetoothEnabled(val enabled: Boolean) : PrivilegedCommand
    data class SetAirplaneMode(val enabled: Boolean) : PrivilegedCommand
    data class SetLocationMode(val enabled: Boolean) : PrivilegedCommand
    data class ForceStopPackage(val packageName: String) : PrivilegedCommand
    data class LockScreen(val preserveBiometrics: Boolean = true) : PrivilegedCommand
    data class WriteSystemSetting(
        val table: SettingTable,
        val key: String,
        val value: String
    ) : PrivilegedCommand

    data class GrantSelfPermission(val permission: String) : PrivilegedCommand
    data class SetDarkMode(val mode: String) : PrivilegedCommand
    data class SetNfcEnabled(val enabled: Boolean) : PrivilegedCommand
    data class SetHotspotEnabled(val enabled: Boolean) : PrivilegedCommand
    data class SetAppEnabled(val packageName: String, val enabled: Boolean) : PrivilegedCommand
    data class ExecuteArgv(val argv: List<String>, val timeoutMs: Long = 10_000L) : PrivilegedCommand
    data class ExecuteUserShell(val script: String, val timeoutMs: Long = 30_000L) : PrivilegedCommand
}

sealed interface PrivilegeResult {
    data class Success(
        val providerTier: PrivilegeTier,
        val stdout: String = "",
        val exitCode: Int = 0
    ) : PrivilegeResult

    data class Failure(
        val providerTier: PrivilegeTier,
        val code: String,
        val message: String,
        val stderr: String = ""
    ) : PrivilegeResult
}

interface PrivilegeProvider {
    val tier: PrivilegeTier
    suspend fun isAvailable(): Boolean
    fun supports(command: PrivilegedCommand): Boolean
    suspend fun execute(command: PrivilegedCommand): PrivilegeResult
}
