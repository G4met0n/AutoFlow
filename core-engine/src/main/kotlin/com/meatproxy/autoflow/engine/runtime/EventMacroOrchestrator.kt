package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ConcurrencyPolicy
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.ExecutionStatus
import com.meatproxy.autoflow.engine.model.TelemetryDelta
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ContinuationSchedulerPort
import com.meatproxy.autoflow.engine.spi.EvaluationContext
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.SystemClock
import com.meatproxy.autoflow.engine.spi.VariableReadView
import com.meatproxy.autoflow.engine.spi.VariableRepository
import com.meatproxy.autoflow.engine.spi.WakeLockLeaseManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Orchestrates event-driven Macro execution with:
 * - per-rule debounce & cooldown
 * - global runaway circuit breaker (> 60 triggers in 60s sliding window)
 * - cost-ordered constraint tree short-circuiting
 * - concurrency policies (QUEUE, CANCEL_PREVIOUS, DROP_IF_RUNNING, PARALLEL)
 * - bounded WakeLock lease & per-automation telemetry attribution
 */
class EventMacroOrchestrator(
    private val ruleRegistry: CompiledRuleRegistry,
    private val automationRepository: AutomationRepository,
    private val variableRepository: VariableRepository,
    private val constraintEvaluator: ConstraintTreeEvaluator,
    private val interpreter: AstInterpreter,
    private val expressionEvaluator: ExpressionEvaluator,
    private val templateInterpolator: TemplateInterpolator,
    private val executionJournal: ExecutionJournal,
    private val wakeLockLeaseManager: WakeLockLeaseManager,
    private val continuationScheduler: ContinuationSchedulerPort,
    private val clock: Clock = SystemClock,
    private val systemFacts: SystemFactsProvider = DefaultSystemFactsProvider,
    private val maxFiresPerMinute: Int = DEFAULT_MAX_FIRES_PER_MINUTE
) {
    private val stateMutex = Mutex()
    private val lastFiredAtMs = ConcurrentHashMap<String, Long>()
    private val fireHistory = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val queueMutexes = ConcurrentHashMap<String, Mutex>()
    private val debounceJobs = ConcurrentHashMap<String, Job>()

    suspend fun dispatchSignal(
        signal: TriggerSignal,
        scope: CoroutineScope,
        debugHook: DebugHook = NoOpDebugHook
    ): List<ExecutionStatus> {
        val candidates = if (signal.automationIdHint != null) {
            listOfNotNull(ruleRegistry.findRule(signal.automationIdHint))
        } else {
            ruleRegistry.rulesForTrigger(signal.triggerTypeId)
        }.filter { it.rule.kind == AutomationKind.MACRO }

        val statuses = ArrayList<ExecutionStatus>(candidates.size)
        for (compiled in candidates) {
            val status = dispatchToRule(compiled, signal, scope, debugHook)
            statuses.add(status)
        }
        return statuses
    }

    suspend fun runRuleManually(
        rule: AutomationRule,
        triggerPayload: Map<String, VariableValue> = emptyMap(),
        debugHook: DebugHook = NoOpDebugHook,
        isDryRun: Boolean = false
    ): InterpreterOutcome {
        val runId = UUID.randomUUID().toString()
        val compiled = CompiledRule(rule, rule.rootConstraint?.let(constraintEvaluator::compile))
        return executePipeline(
            runId = runId,
            compiled = compiled,
            signal = TriggerSignal(
                triggerTypeId = "trigger.manual",
                automationIdHint = rule.id,
                timestampMs = clock.nowEpochMs(),
                payload = triggerPayload
            ),
            skipConstraints = false,
            debugHook = debugHook,
            isDryRun = isDryRun
        )
    }

    private suspend fun dispatchToRule(
        compiled: CompiledRule,
        signal: TriggerSignal,
        scope: CoroutineScope,
        debugHook: DebugHook
    ): ExecutionStatus {
        val rule = compiled.rule
        val now = signal.timestampMs.takeIf { it > 0L } ?: clock.nowEpochMs()

        // 1. Runaway loop circuit breaker
        val tripped = stateMutex.withLock {
            val window = fireHistory.getOrPut(rule.id) { ArrayDeque() }
            val cutoff = now - CIRCUIT_WINDOW_MS
            while (window.isNotEmpty() && window.first() < cutoff) {
                window.removeFirst()
            }
            window.addLast(now)
            window.size > maxFiresPerMinute
        }
        if (tripped) {
            automationRepository.setEnabled(rule.id, false)
            executionJournal.recordRunComplete(
                ExecutionRunRecord(
                    runId = UUID.randomUUID().toString(),
                    automationId = rule.id,
                    triggerTypeId = signal.triggerTypeId,
                    status = ExecutionStatus.CIRCUIT_BROKEN,
                    startedAtMs = now,
                    errorMessage = "Auto-paused after exceeding $maxFiresPerMinute triggers in 60s"
                )
            )
            recordTelemetry(rule.id, now, triggerDelta = 1, errorDelta = 1)
            return ExecutionStatus.CIRCUIT_BROKEN
        }

        // 2. Cooldown check
        val prevFire = lastFiredAtMs[rule.id]
        if (rule.cooldownMs > 0L && prevFire != null && (now - prevFire) < rule.cooldownMs) {
            recordTelemetry(rule.id, now, triggerDelta = 1)
            return ExecutionStatus.DEBOUNCED
        }

        // 3. Debounce (trailing edge)
        if (rule.debounceMs > 0L) {
            debounceJobs[rule.id]?.cancel()
            val debouncedJob = scope.launch {
                delay(rule.debounceMs)
                lastFiredAtMs[rule.id] = clock.nowEpochMs()
                launchWithPolicy(compiled, signal, scope, debugHook)
            }
            debounceJobs[rule.id] = debouncedJob
            recordTelemetry(rule.id, now, triggerDelta = 1)
            return ExecutionStatus.DEBOUNCED
        }

        lastFiredAtMs[rule.id] = now
        return launchWithPolicy(compiled, signal, scope, debugHook)
    }

    private suspend fun launchWithPolicy(
        compiled: CompiledRule,
        signal: TriggerSignal,
        scope: CoroutineScope,
        debugHook: DebugHook
    ): ExecutionStatus {
        val rule = compiled.rule
        val runId = UUID.randomUUID().toString()

        when (rule.concurrencyPolicy) {
            ConcurrencyPolicy.DROP_IF_RUNNING -> {
                val active = runningJobs[rule.id]
                if (active != null && active.isActive) {
                    return ExecutionStatus.DEBOUNCED
                }
                val job = scope.launch {
                    try {
                        executePipeline(runId, compiled, signal, false, debugHook, false)
                    } finally {
                        runningJobs.remove(rule.id, coroutineContext[Job])
                    }
                }
                runningJobs[rule.id] = job
            }
            ConcurrencyPolicy.CANCEL_PREVIOUS -> {
                runningJobs.remove(rule.id)?.cancel()
                val job = scope.launch {
                    try {
                        executePipeline(runId, compiled, signal, false, debugHook, false)
                    } finally {
                        runningJobs.remove(rule.id, coroutineContext[Job])
                    }
                }
                runningJobs[rule.id] = job
            }
            ConcurrencyPolicy.QUEUE -> {
                val queueMutex = queueMutexes.getOrPut(rule.id) { Mutex() }
                val job = scope.launch {
                    queueMutex.withLock {
                        executePipeline(runId, compiled, signal, false, debugHook, false)
                    }
                }
                runningJobs[rule.id] = job
            }
            ConcurrencyPolicy.PARALLEL -> {
                scope.launch {
                    executePipeline(runId, compiled, signal, false, debugHook, false)
                }
            }
        }
        return ExecutionStatus.RUNNING
    }

    private suspend fun executePipeline(
        runId: String,
        compiled: CompiledRule,
        signal: TriggerSignal,
        skipConstraints: Boolean,
        debugHook: DebugHook,
        isDryRun: Boolean
    ): InterpreterOutcome {
        val rule = compiled.rule
        val startEpoch = clock.nowEpochMs()
        val startNs = clock.nowNanoTime()
        val startCpuNs = clock.currentThreadCpuTimeNanos()
        var wakeLockMs = 0L

        return wakeLockLeaseManager.withLease(rule.id, "Run macro ${rule.name}") {
            val leaseStartNs = clock.nowNanoTime()
            try {
                // Cost-ordered constraint evaluation
                if (!skipConstraints && compiled.compiledConstraint != null) {
                    val varStore = ScopedVariableStore.load(
                        automationId = rule.id,
                        variableRepository = variableRepository,
                        triggerPayload = signal.payload,
                        systemFacts = systemFacts,
                        clock = clock
                    )
                    val evalCtx = object : EvaluationContext {
                        override val automationId: String = rule.id
                        override val runId: String = runId
                        override val variables: VariableReadView = varStore
                        override val triggerPayload: Map<String, VariableValue> = signal.payload
                        override fun interpolate(template: String): InterpolatedResult =
                            templateInterpolator.interpolate(template, varStore)
                        override fun evalExpression(expression: String): TrackedValue =
                            expressionEvaluator.evaluate(expression, varStore)
                    }
                    val result = constraintEvaluator.evaluateCompiled(compiled.compiledConstraint, evalCtx)
                    if (!result.matched) {
                        val durMs = elapsedMs(startNs)
                        wakeLockMs = elapsedMs(leaseStartNs)
                        executionJournal.recordRunComplete(
                            ExecutionRunRecord(
                                runId = runId,
                                automationId = rule.id,
                                triggerTypeId = signal.triggerTypeId,
                                status = ExecutionStatus.SKIPPED_CONSTRAINT,
                                startedAtMs = startEpoch,
                                durationMs = durMs,
                                wakeLockMs = wakeLockMs,
                                errorMessage = result.detail
                            )
                        )
                        recordTelemetry(rule.id, startEpoch, triggerDelta = 1, durationMs = durMs, wakeLockMs = wakeLockMs)
                        return@withLease InterpreterOutcome.Completed()
                    }
                }

                executionJournal.recordRunStart(
                    ExecutionRunRecord(
                        runId = runId,
                        automationId = rule.id,
                        triggerTypeId = signal.triggerTypeId,
                        status = ExecutionStatus.RUNNING,
                        startedAtMs = startEpoch
                    )
                )

                val outcome = interpreter.execute(
                    runId = runId,
                    automationId = rule.id,
                    rootNode = rule.entryAst,
                    triggerPayload = signal.payload,
                    debugHook = debugHook,
                    isDryRun = isDryRun
                )

                val durMs = elapsedMs(startNs)
                val cpuMs = ((clock.currentThreadCpuTimeNanos() - startCpuNs) / 1_000_000L).coerceAtLeast(0L)
                wakeLockMs = elapsedMs(leaseStartNs)

                val finalStatus = when (outcome) {
                    is InterpreterOutcome.Completed -> ExecutionStatus.SUCCESS
                    is InterpreterOutcome.Failed -> ExecutionStatus.FAILED
                    is InterpreterOutcome.Cancelled -> ExecutionStatus.CANCELLED
                    is InterpreterOutcome.SuspendedForContinuation -> {
                        continuationScheduler.schedule(outcome.checkpoint)
                        ExecutionStatus.SUSPENDED_CONTINUATION
                    }
                }
                val errorMessage = (outcome as? InterpreterOutcome.Failed)?.message

                executionJournal.recordRunComplete(
                    ExecutionRunRecord(
                        runId = runId,
                        automationId = rule.id,
                        triggerTypeId = signal.triggerTypeId,
                        status = finalStatus,
                        startedAtMs = startEpoch,
                        durationMs = durMs,
                        cpuTimeMs = cpuMs,
                        wakeLockMs = wakeLockMs,
                        errorMessage = errorMessage
                    )
                )
                recordTelemetry(
                    automationId = rule.id,
                    nowEpochMs = startEpoch,
                    triggerDelta = 1,
                    execDelta = 1,
                    durationMs = durMs,
                    cpuMs = cpuMs,
                    wakeLockMs = wakeLockMs,
                    wakeupDelta = 1,
                    errorDelta = if (finalStatus == ExecutionStatus.FAILED) 1 else 0
                )
                outcome
            } catch (ce: CancellationException) {
                val durMs = elapsedMs(startNs)
                wakeLockMs = elapsedMs(leaseStartNs)
                executionJournal.recordRunComplete(
                    ExecutionRunRecord(
                        runId = runId,
                        automationId = rule.id,
                        triggerTypeId = signal.triggerTypeId,
                        status = ExecutionStatus.CANCELLED,
                        startedAtMs = startEpoch,
                        durationMs = durMs,
                        wakeLockMs = wakeLockMs
                    )
                )
                throw ce
            }
        }
    }

    private suspend fun recordTelemetry(
        automationId: String,
        nowEpochMs: Long,
        triggerDelta: Int = 0,
        execDelta: Int = 0,
        durationMs: Long = 0L,
        cpuMs: Long = 0L,
        wakeLockMs: Long = 0L,
        wakeupDelta: Int = 0,
        errorDelta: Int = 0
    ) {
        val bucketHour = nowEpochMs / 3_600_000L
        executionJournal.recordTelemetry(
            TelemetryDelta(
                automationId = automationId,
                bucketHourEpoch = bucketHour,
                triggerCount = triggerDelta,
                executionCount = execDelta,
                durationMs = durationMs,
                cpuMs = cpuMs,
                wakeLockMs = wakeLockMs,
                wakeupCount = wakeupDelta,
                errorCount = errorDelta
            )
        )
    }

    private fun elapsedMs(startNs: Long): Long = ((clock.nowNanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)

    companion object {
        const val DEFAULT_MAX_FIRES_PER_MINUTE = 60
        const val CIRCUIT_WINDOW_MS = 60_000L
    }
}
