package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.ArrayOp
import com.meatproxy.autoflow.engine.model.ContinuationCheckpoint
import com.meatproxy.autoflow.engine.model.ExecutionStatus
import com.meatproxy.autoflow.engine.model.ExecutionStepRecord
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ContinuationRepository
import com.meatproxy.autoflow.engine.spi.EvaluationContext
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.SystemClock
import com.meatproxy.autoflow.engine.spi.VariableReadView
import com.meatproxy.autoflow.engine.spi.VariableRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

sealed interface InterpreterOutcome {
    data class Completed(val returnValue: TrackedValue = TrackedValue.NULL) : InterpreterOutcome
    data class Failed(val code: String, val message: String) : InterpreterOutcome
    data class Cancelled(val reason: String = "Cancelled") : InterpreterOutcome
    data class SuspendedForContinuation(val checkpoint: ContinuationCheckpoint) : InterpreterOutcome
}

@Serializable
sealed interface PersistedFrame {
    @Serializable
    @SerialName("seq")
    data class SequenceFrame(
        val node: ActionNode.Sequence,
        val nextIndex: Int
    ) : PersistedFrame

    @Serializable
    @SerialName("foreach")
    data class ForEachFrame(
        val node: ActionNode.ForEachLoop,
        val items: List<VariableValue>,
        val nextIndex: Int,
        val iterations: Int
    ) : PersistedFrame

    @Serializable
    @SerialName("while")
    data class WhileFrame(
        val node: ActionNode.WhileLoop,
        val iterations: Int,
        val bodyPending: Boolean
    ) : PersistedFrame

    @Serializable
    @SerialName("try")
    data class TryCatchFrame(
        val node: ActionNode.TryCatch,
        val inCatch: Boolean = false
    ) : PersistedFrame

    @Serializable
    @SerialName("sub")
    data class SubroutineFrame(
        val callerAutomationId: String,
        val returnVar: String?,
        val callerLocals: Map<String, SerializedTrackedValue>
    ) : PersistedFrame
}

@Serializable
data class SerializedTrackedValue(
    val value: VariableValue,
    val isSecret: Boolean
)

/**
 * Iterative, heap-stack trampolined AST interpreter.
 *
 * - Avoids JVM stack recursion (explicit [ArrayDeque] stack, [MAX_CALL_DEPTH] = 32).
 * - Checkpoints long waits (`> 15s`) and unmet `WaitUntil` nodes into [ContinuationRepository].
 * - Propagates secret taint flags and redacts secret summaries from [ExecutionJournal].
 * - Exposes cooperative [DebugHook] breakpoints & stepping without overhead when detached.
 */
class AstInterpreter(
    private val actionExecutors: Map<String, ActionExecutor>,
    private val constraintEvaluator: ConstraintTreeEvaluator,
    private val expressionEvaluator: ExpressionEvaluator,
    private val templateInterpolator: TemplateInterpolator,
    private val variableRepository: VariableRepository,
    private val continuationRepository: ContinuationRepository,
    private val executionJournal: ExecutionJournal,
    private val subroutineLookup: suspend (String) -> ActionNode?,
    private val clock: Clock = SystemClock,
    private val systemFacts: SystemFactsProvider = DefaultSystemFactsProvider
) {
    private val json = Json {
        classDiscriminator = "ftype"
        ignoreUnknownKeys = true
    }

    suspend fun execute(
        runId: String,
        automationId: String,
        rootNode: ActionNode,
        triggerPayload: Map<String, VariableValue> = emptyMap(),
        initialLocals: Map<String, TrackedValue> = emptyMap(),
        debugHook: DebugHook = NoOpDebugHook,
        isDryRun: Boolean = false
    ): InterpreterOutcome {
        val varStore = ScopedVariableStore.load(
            automationId = automationId,
            variableRepository = variableRepository,
            triggerPayload = triggerPayload,
            systemFacts = systemFacts,
            clock = clock,
            initialLocals = initialLocals
        )
        val stack = ArrayDeque<PersistedFrame>()
        return runLoop(
            runId = runId,
            initialAutomationId = automationId,
            initialNode = rootNode,
            initialStack = stack,
            initialVarStore = varStore,
            triggerPayload = triggerPayload,
            debugHook = debugHook,
            isDryRun = isDryRun
        )
    }

    suspend fun resume(
        checkpoint: ContinuationCheckpoint,
        triggerPayload: Map<String, VariableValue> = emptyMap(),
        debugHook: DebugHook = NoOpDebugHook,
        isDryRun: Boolean = false
    ): InterpreterOutcome {
        val restoredFrames = json.decodeFromString<List<PersistedFrame>>(checkpoint.callStackJson)
        val restoredLocals = json.decodeFromString<Map<String, SerializedTrackedValue>>(checkpoint.localVarsJson)
            .mapValues { (_, v) -> TrackedValue(v.value, v.isSecret) }

        val varStore = ScopedVariableStore.load(
            automationId = checkpoint.automationId,
            variableRepository = variableRepository,
            triggerPayload = triggerPayload,
            systemFacts = systemFacts,
            clock = clock,
            initialLocals = restoredLocals
        )

        val stack = ArrayDeque<PersistedFrame>(restoredFrames.size)
        restoredFrames.forEach { stack.addLast(it) }

        // If the checkpoint paused on a WaitUntil, verify condition before resuming
        if (checkpoint.waitConditionJson != null) {
            val condNode = json.decodeFromString<com.meatproxy.autoflow.engine.model.ConstraintNode>(
                checkpoint.waitConditionJson
            )
            val evalCtx = makeEvalContext(checkpoint.automationId, checkpoint.runId, varStore, triggerPayload)
            val result = constraintEvaluator.evaluate(condNode, evalCtx)
            if (!result.matched) {
                // Re-save checkpoint and stay suspended until the condition becomes true
                continuationRepository.save(checkpoint)
                return InterpreterOutcome.SuspendedForContinuation(checkpoint)
            }
        }

        continuationRepository.delete(checkpoint.continuationId)

        return runLoop(
            runId = checkpoint.runId,
            initialAutomationId = checkpoint.automationId,
            initialNode = null, // continue immediately from top frame on stack
            initialStack = stack,
            initialVarStore = varStore,
            triggerPayload = triggerPayload,
            debugHook = debugHook,
            isDryRun = isDryRun
        )
    }

    private suspend fun runLoop(
        runId: String,
        initialAutomationId: String,
        initialNode: ActionNode?,
        initialStack: ArrayDeque<PersistedFrame>,
        initialVarStore: ScopedVariableStore,
        triggerPayload: Map<String, VariableValue>,
        debugHook: DebugHook,
        isDryRun: Boolean
    ): InterpreterOutcome {
        var currentAutomationId = initialAutomationId
        var currentVarStore = initialVarStore
        var pendingNode: ActionNode? = initialNode
        val stack = initialStack
        var lastReturnValue: TrackedValue = TrackedValue.NULL

        while (true) {
            // Pull next node to execute from stack when pendingNode is null
            if (pendingNode == null) {
                if (stack.isEmpty()) {
                    return InterpreterOutcome.Completed(lastReturnValue)
                }
                when (val top = stack.last()) {
                    is PersistedFrame.SequenceFrame -> {
                        if (top.nextIndex < top.node.nodes.size) {
                            stack[stack.lastIndex] = top.copy(nextIndex = top.nextIndex + 1)
                            pendingNode = top.node.nodes[top.nextIndex]
                        } else {
                            stack.removeLast()
                        }
                    }
                    is PersistedFrame.ForEachFrame -> {
                        if (top.nextIndex < top.items.size) {
                            if (top.iterations >= top.node.maxIterations) {
                                stack.removeLast()
                                val errMsg = "ForEach '${top.node.id}' exceeded maxIterations=${top.node.maxIterations}"
                                val errOutcome = handleErrorWithRestore("LOOP_LIMIT", errMsg, stack, triggerPayload) { id, store ->
                                    currentAutomationId = id
                                    currentVarStore = store
                                }
                                if (errOutcome != null) return errOutcome
                                val catchFrame = stack.last() as PersistedFrame.TryCatchFrame
                                stack[stack.lastIndex] = catchFrame.copy(inCatch = true)
                                currentVarStore.write(
                                    VariableScope.LOCAL,
                                    catchFrame.node.errorVar,
                                    TrackedValue(VariableValue.Str(errMsg))
                                )
                                pendingNode = catchFrame.node.catchBody
                                continue
                            }
                            val item = top.items[top.nextIndex]
                            currentVarStore.write(VariableScope.LOCAL, top.node.itemVar, TrackedValue(item))
                            top.node.indexVar?.let { idxVar ->
                                currentVarStore.write(
                                    VariableScope.LOCAL,
                                    idxVar,
                                    TrackedValue(VariableValue.IntVal(top.nextIndex.toLong()))
                                )
                            }
                            stack[stack.lastIndex] = top.copy(
                                nextIndex = top.nextIndex + 1,
                                iterations = top.iterations + 1
                            )
                            pendingNode = top.node.body
                        } else {
                            stack.removeLast()
                        }
                    }
                    is PersistedFrame.WhileFrame -> {
                        if (top.bodyPending) {
                            stack[stack.lastIndex] = top.copy(bodyPending = false)
                            pendingNode = top.node.body
                        } else {
                            val evalCtx = makeEvalContext(currentAutomationId, runId, currentVarStore, triggerPayload)
                            val check = try {
                                constraintEvaluator.evaluate(top.node.condition, evalCtx)
                            } catch (e: Exception) {
                                stack.removeLast()
                                val errMsg = e.message ?: "While condition failed"
                                val errOutcome = handleErrorWithRestore("EXPR_ERROR", errMsg, stack, triggerPayload) { id, store ->
                                    currentAutomationId = id
                                    currentVarStore = store
                                }
                                if (errOutcome != null) return errOutcome
                                val catchFrame = stack.last() as PersistedFrame.TryCatchFrame
                                stack[stack.lastIndex] = catchFrame.copy(inCatch = true)
                                currentVarStore.write(
                                    VariableScope.LOCAL,
                                    catchFrame.node.errorVar,
                                    TrackedValue(VariableValue.Str(errMsg))
                                )
                                pendingNode = catchFrame.node.catchBody
                                continue
                            }
                            if (check.matched) {
                                if (top.iterations >= top.node.maxIterations) {
                                    stack.removeLast()
                                    val errMsg = "While '${top.node.id}' exceeded maxIterations=${top.node.maxIterations}"
                                    val errOutcome = handleErrorWithRestore("LOOP_LIMIT", errMsg, stack, triggerPayload) { id, store ->
                                        currentAutomationId = id
                                        currentVarStore = store
                                    }
                                    if (errOutcome != null) return errOutcome
                                    val catchFrame = stack.last() as PersistedFrame.TryCatchFrame
                                    stack[stack.lastIndex] = catchFrame.copy(inCatch = true)
                                    currentVarStore.write(
                                        VariableScope.LOCAL,
                                        catchFrame.node.errorVar,
                                        TrackedValue(VariableValue.Str(errMsg))
                                    )
                                    pendingNode = catchFrame.node.catchBody
                                    continue
                                }
                                stack[stack.lastIndex] = top.copy(iterations = top.iterations + 1, bodyPending = false)
                                pendingNode = top.node.body
                            } else {
                                stack.removeLast()
                            }
                        }
                    }
                    is PersistedFrame.TryCatchFrame -> {
                        stack.removeLast()
                    }
                    is PersistedFrame.SubroutineFrame -> {
                        stack.removeLast()
                        val restoredLocals = top.callerLocals.mapValues { (_, v) -> TrackedValue(v.value, v.isSecret) }
                        currentAutomationId = top.callerAutomationId
                        currentVarStore = ScopedVariableStore.load(
                            automationId = currentAutomationId,
                            variableRepository = variableRepository,
                            triggerPayload = triggerPayload,
                            systemFacts = systemFacts,
                            clock = clock,
                            initialLocals = restoredLocals
                        )
                        top.returnVar?.let { retVar ->
                            currentVarStore.write(VariableScope.LOCAL, retVar, lastReturnValue)
                        }
                        lastReturnValue = TrackedValue.NULL
                    }
                }
                continue
            }

            val node = pendingNode
            pendingNode = null
            val callDepth = stack.count { it is PersistedFrame.SubroutineFrame }

            if (!debugHook.beforeNode(runId, currentAutomationId, node, callDepth, currentVarStore.snapshotLocals())) {
                return InterpreterOutcome.Cancelled("Aborted by debugger")
            }

            val startNs = clock.nowNanoTime()
            var stepStatus = ExecutionStatus.SUCCESS
            var stepSummary = ""

            try {
                when (node) {
                    is ActionNode.Sequence -> {
                        if (node.nodes.isNotEmpty()) {
                            stack.addLast(PersistedFrame.SequenceFrame(node, nextIndex = 0))
                        }
                    }

                    is ActionNode.SetVariable -> {
                        val evaluated = expressionEvaluator.evaluate(node.expression, currentVarStore)
                        currentVarStore.write(node.scope, node.name, evaluated)
                        stepSummary = if (evaluated.isSecret) {
                            "${node.name}=${TrackedValue.REDACTED}"
                        } else {
                            "${node.name}=${evaluated.value.asDisplayString()}"
                        }
                        recordStep(runId, node.id, "set_var", stepStatus, elapsedMs(startNs), node.expression, stepSummary)
                    }

                    is ActionNode.ArrayMutate -> {
                        stepSummary = executeArrayMutation(node, currentVarStore)
                        recordStep(runId, node.id, "array_op.${node.operation.name.lowercase()}", stepStatus, elapsedMs(startNs), node.arrayName, stepSummary)
                    }

                    is ActionNode.IfBranch -> {
                        val evalCtx = makeEvalContext(currentAutomationId, runId, currentVarStore, triggerPayload)
                        var matchedBody: ActionNode? = null
                        for (branch in node.branches) {
                            if (constraintEvaluator.evaluate(branch.condition, evalCtx).matched) {
                                matchedBody = branch.body
                                break
                            }
                        }
                        pendingNode = matchedBody ?: node.elseBranch
                        stepSummary = if (matchedBody != null) "branch_matched" else if (node.elseBranch != null) "else" else "skipped"
                        recordStep(runId, node.id, "if", stepStatus, elapsedMs(startNs), "", stepSummary)
                    }

                    is ActionNode.ForEachLoop -> {
                        val evaluated = expressionEvaluator.evaluate(node.collectionExpr, currentVarStore)
                        val items = when (val v = evaluated.value) {
                            is VariableValue.Arr -> v.items
                            VariableValue.Null -> emptyList()
                            else -> listOf(v)
                        }
                        if (items.isNotEmpty()) {
                            stack.addLast(PersistedFrame.ForEachFrame(node, items, nextIndex = 0, iterations = 0))
                        }
                        stepSummary = "items=${items.size}"
                        recordStep(runId, node.id, "for_each", stepStatus, elapsedMs(startNs), node.collectionExpr, stepSummary)
                    }

                    is ActionNode.WhileLoop -> {
                        stack.addLast(PersistedFrame.WhileFrame(node, iterations = 0, bodyPending = false))
                        recordStep(runId, node.id, "while", stepStatus, elapsedMs(startNs), "", "enter")
                    }

                    is ActionNode.TryCatch -> {
                        stack.addLast(PersistedFrame.TryCatchFrame(node, inCatch = false))
                        pendingNode = node.tryBody
                        recordStep(runId, node.id, "try_catch", stepStatus, elapsedMs(startNs), "", "enter_try")
                    }

                    is ActionNode.Break -> {
                        val popped = unwindToLoop(stack, popLoop = true)
                        if (!popped) throw IllegalStateException("Break used outside loop")
                        recordStep(runId, node.id, "break", stepStatus, elapsedMs(startNs), "", "break")
                    }

                    is ActionNode.Continue -> {
                        val found = unwindToLoop(stack, popLoop = false)
                        if (!found) throw IllegalStateException("Continue used outside loop")
                        recordStep(runId, node.id, "continue", stepStatus, elapsedMs(startNs), "", "continue")
                    }

                    is ActionNode.Return -> {
                        lastReturnValue = if (node.valueExpr != null) {
                            expressionEvaluator.evaluate(node.valueExpr, currentVarStore)
                        } else {
                            TrackedValue.NULL
                        }
                        stepSummary = if (lastReturnValue.isSecret) TrackedValue.REDACTED else lastReturnValue.value.asDisplayString()
                        recordStep(runId, node.id, "return", stepStatus, elapsedMs(startNs), "", stepSummary)
                        // Unwind to enclosing SubroutineFrame (or finish root automation)
                        while (stack.isNotEmpty() && stack.last() !is PersistedFrame.SubroutineFrame) {
                            stack.removeLast()
                        }
                        if (stack.isEmpty()) {
                            debugHook.afterNode(runId, currentAutomationId, node, callDepth, stepStatus, stepSummary, currentVarStore.snapshotLocals())
                            return InterpreterOutcome.Completed(lastReturnValue)
                        }
                    }

                    is ActionNode.StopExecution -> {
                        recordStep(runId, node.id, "stop", stepStatus, elapsedMs(startNs), "", "stopped")
                        debugHook.afterNode(runId, currentAutomationId, node, callDepth, stepStatus, "stopped", currentVarStore.snapshotLocals())
                        return InterpreterOutcome.Completed(lastReturnValue)
                    }

                    is ActionNode.WaitDuration -> {
                        val durationMs = expressionEvaluator.evaluate(node.durationExpr, currentVarStore)
                            .value.asLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        if (durationMs <= IN_PROCESS_WAIT_THRESHOLD_MS) {
                            if (durationMs > 0L) delay(durationMs)
                            stepSummary = "waited=${durationMs}ms"
                            recordStep(runId, node.id, "wait", stepStatus, elapsedMs(startNs), "${durationMs}ms", stepSummary)
                        } else {
                            val checkpoint = ContinuationCheckpoint(
                                continuationId = UUID.randomUUID().toString(),
                                runId = runId,
                                automationId = currentAutomationId,
                                resumeNodeId = node.id,
                                callStackJson = json.encodeToString(stack.toList()),
                                localVarsJson = encodeLocals(currentVarStore.snapshotLocals()),
                                resumeAtEpochMs = clock.nowEpochMs() + durationMs,
                                waitConditionJson = null
                            )
                            continuationRepository.save(checkpoint)
                            stepStatus = ExecutionStatus.SUSPENDED_CONTINUATION
                            stepSummary = "checkpointed=${durationMs}ms"
                            recordStep(runId, node.id, "wait", stepStatus, elapsedMs(startNs), "${durationMs}ms", stepSummary)
                            debugHook.afterNode(runId, currentAutomationId, node, callDepth, stepStatus, stepSummary, currentVarStore.snapshotLocals())
                            return InterpreterOutcome.SuspendedForContinuation(checkpoint)
                        }
                    }

                    is ActionNode.WaitUntil -> {
                        val evalCtx = makeEvalContext(currentAutomationId, runId, currentVarStore, triggerPayload)
                        val immediate = constraintEvaluator.evaluate(node.condition, evalCtx)
                        if (immediate.matched) {
                            stepSummary = "condition_already_met"
                            recordStep(runId, node.id, "wait_until", stepStatus, elapsedMs(startNs), "", stepSummary)
                        } else {
                            val timeoutMs = node.timeoutExpr?.let {
                                expressionEvaluator.evaluate(it, currentVarStore).value.asLongOrNull()
                            }
                            val checkpoint = ContinuationCheckpoint(
                                continuationId = UUID.randomUUID().toString(),
                                runId = runId,
                                automationId = currentAutomationId,
                                resumeNodeId = node.id,
                                callStackJson = json.encodeToString(stack.toList()),
                                localVarsJson = encodeLocals(currentVarStore.snapshotLocals()),
                                resumeAtEpochMs = timeoutMs?.let { clock.nowEpochMs() + it },
                                waitConditionJson = json.encodeToString(node.condition)
                            )
                            continuationRepository.save(checkpoint)
                            stepStatus = ExecutionStatus.SUSPENDED_CONTINUATION
                            stepSummary = "checkpointed_wait_until"
                            recordStep(runId, node.id, "wait_until", stepStatus, elapsedMs(startNs), "", stepSummary)
                            debugHook.afterNode(runId, currentAutomationId, node, callDepth, stepStatus, stepSummary, currentVarStore.snapshotLocals())
                            return InterpreterOutcome.SuspendedForContinuation(checkpoint)
                        }
                    }

                    is ActionNode.CallSubroutine -> {
                        if (callDepth >= MAX_CALL_DEPTH) {
                            throw IllegalStateException("Max subroutine call depth ($MAX_CALL_DEPTH) exceeded")
                        }
                        val targetAst = subroutineLookup(node.targetAutomationId)
                            ?: throw IllegalStateException("Subroutine '${node.targetAutomationId}' not found")

                        val evaluatedArgs = node.arguments.mapValues { (_, expr) ->
                            expressionEvaluator.evaluate(expr, currentVarStore)
                        }
                        stack.addLast(
                            PersistedFrame.SubroutineFrame(
                                callerAutomationId = currentAutomationId,
                                returnVar = node.returnVar,
                                callerLocals = currentVarStore.snapshotLocals().mapValues { (_, v) ->
                                    SerializedTrackedValue(v.value, v.isSecret)
                                }
                            )
                        )
                        currentAutomationId = node.targetAutomationId
                        currentVarStore = ScopedVariableStore.load(
                            automationId = currentAutomationId,
                            variableRepository = variableRepository,
                            triggerPayload = triggerPayload,
                            systemFacts = systemFacts,
                            clock = clock,
                            initialLocals = evaluatedArgs
                        )
                        pendingNode = targetAst
                        stepSummary = "call=${node.targetAutomationId}"
                        recordStep(runId, node.id, "call", stepStatus, elapsedMs(startNs), node.targetAutomationId, stepSummary)
                    }

                    is ActionNode.InvokeAction -> {
                        val executor = actionExecutors[node.typeId]
                            ?: throw IllegalStateException("Unknown action executor '${node.typeId}'")
                        val execCtx = makeExecContext(currentAutomationId, runId, node.id, currentVarStore, triggerPayload, isDryRun)
                        val result = executeActionWithRetry(executor, node, execCtx)
                        when (result) {
                            is ActionResult.Success -> {
                                val outTracked = TrackedValue(result.output, result.containsSecret)
                                node.outputVar?.let { outVar ->
                                    currentVarStore.write(VariableScope.LOCAL, outVar, outTracked)
                                }
                                stepSummary = if (result.containsSecret) TrackedValue.REDACTED else result.summary
                                recordStep(runId, node.id, node.typeId, ExecutionStatus.SUCCESS, elapsedMs(startNs), "", stepSummary)
                            }
                            is ActionResult.Failure -> {
                                if (node.continueOnError) {
                                    stepStatus = ExecutionStatus.FAILED
                                    stepSummary = "continued_on_error: ${result.message}"
                                    currentVarStore.write(VariableScope.LOCAL, "last_error", TrackedValue(VariableValue.Str(result.message)))
                                    recordStep(runId, node.id, node.typeId, ExecutionStatus.FAILED, elapsedMs(startNs), "", stepSummary)
                                } else {
                                    throw ActionExecutionException(result.code, result.message)
                                }
                            }
                        }
                    }
                }

                debugHook.afterNode(runId, currentAutomationId, node, callDepth, stepStatus, stepSummary, currentVarStore.snapshotLocals())
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val code = if (e is ActionExecutionException) e.code else "RUNTIME_ERROR"
                val message = e.message ?: e::class.simpleName ?: "Unknown error"
                recordStep(runId, node.id, node::class.simpleName ?: "node", ExecutionStatus.FAILED, elapsedMs(startNs), "", message)
                debugHook.afterNode(runId, currentAutomationId, node, callDepth, ExecutionStatus.FAILED, message, currentVarStore.snapshotLocals())

                val unhandled = handleErrorWithRestore(code, message, stack, triggerPayload) { id, store ->
                    currentAutomationId = id
                    currentVarStore = store
                }
                if (unhandled != null) {
                    return unhandled
                }
                val catchFrame = stack.last() as PersistedFrame.TryCatchFrame
                stack[stack.lastIndex] = catchFrame.copy(inCatch = true)
                currentVarStore.write(VariableScope.LOCAL, catchFrame.node.errorVar, TrackedValue(VariableValue.Str(message)))
                pendingNode = catchFrame.node.catchBody
            }
        }
    }

    private suspend fun executeActionWithRetry(
        executor: ActionExecutor,
        node: ActionNode.InvokeAction,
        ctx: ExecutionContext
    ): ActionResult {
        val attempts = node.retryCount.coerceAtLeast(0) + 1
        var lastFailure = ActionResult.Failure("UNKNOWN", "No attempt executed")
        repeat(attempts) { attempt ->
            val result = try {
                withTimeout(node.timeoutMs.coerceAtLeast(100L)) {
                    executor.execute(node.config, ctx)
                }
            } catch (ce: CancellationException) {
                if (ce is kotlinx.coroutines.TimeoutCancellationException) {
                    ActionResult.Failure("TIMEOUT", "Action '${node.typeId}' timed out after ${node.timeoutMs}ms")
                } else {
                    throw ce
                }
            }
            if (result is ActionResult.Success) return result
            lastFailure = result as ActionResult.Failure
            if (attempt + 1 < attempts) {
                delay(100L * (attempt + 1))
            }
        }
        return lastFailure
    }

    private suspend fun executeArrayMutation(
        node: ActionNode.ArrayMutate,
        store: ScopedVariableStore
    ): String {
        val existingTracked = when (node.scope) {
            VariableScope.LOCAL -> store.readScoped("local", node.arrayName)
            VariableScope.PROFILE -> store.readScoped("profile", node.arrayName)
            VariableScope.GLOBAL -> store.readScoped("global", node.arrayName)
        }
        val items = when (val v = existingTracked.value) {
            is VariableValue.Arr -> v.items.toMutableList()
            VariableValue.Null -> mutableListOf()
            else -> mutableListOf(v)
        }
        var secret = existingTracked.isSecret
        var outputVal: TrackedValue = TrackedValue.NULL

        when (node.operation) {
            ArrayOp.PUSH -> {
                val arg = expressionEvaluator.evaluate(node.argExpr ?: "null", store)
                secret = secret || arg.isSecret
                items.add(arg.value)
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(items), secret))
                outputVal = TrackedValue(VariableValue.IntVal(items.size.toLong()), secret)
            }
            ArrayOp.POP -> {
                val popped = if (items.isNotEmpty()) items.removeAt(items.lastIndex) else VariableValue.Null
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(items), secret))
                outputVal = TrackedValue(popped, secret)
            }
            ArrayOp.SET_AT -> {
                val idx = expressionEvaluator.evaluate(node.indexExpr ?: "0", store).value.asLongOrNull()?.toInt() ?: 0
                val arg = expressionEvaluator.evaluate(node.argExpr ?: "null", store)
                secret = secret || arg.isSecret
                val resolved = if (idx < 0) items.size + idx else idx
                if (resolved in items.indices) items[resolved] = arg.value
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(items), secret))
            }
            ArrayOp.REMOVE_AT -> {
                val idx = expressionEvaluator.evaluate(node.indexExpr ?: "0", store).value.asLongOrNull()?.toInt() ?: 0
                val resolved = if (idx < 0) items.size + idx else idx
                val removed = if (resolved in items.indices) items.removeAt(resolved) else VariableValue.Null
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(items), secret))
                outputVal = TrackedValue(removed, secret)
            }
            ArrayOp.SORT -> {
                val sorted = com.meatproxy.autoflow.engine.expr.BuiltinFunctions.sortValues(items)
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(sorted), secret))
            }
            ArrayOp.REVERSE -> {
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(items.reversed()), secret))
            }
            ArrayOp.SPLIT -> {
                val src = expressionEvaluator.evaluate(node.argExpr ?: "''", store)
                val delim = expressionEvaluator.evaluate(node.indexExpr ?: "','", store).value.asDisplayString()
                val split = if (src.value.asDisplayString().isEmpty()) emptyList()
                else src.value.asDisplayString().split(delim).map(VariableValue::Str)
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(split), src.isSecret))
                outputVal = TrackedValue(VariableValue.IntVal(split.size.toLong()), src.isSecret)
            }
            ArrayOp.JOIN -> {
                val sep = node.argExpr?.let { expressionEvaluator.evaluate(it, store).value.asDisplayString() } ?: ","
                val joined = items.joinToString(sep) { it.asDisplayString() }
                outputVal = TrackedValue(VariableValue.Str(joined), secret)
            }
            ArrayOp.CLEAR -> {
                store.write(node.scope, node.arrayName, TrackedValue(VariableValue.Arr(emptyList()), false))
            }
        }

        node.outputVar?.let { outVar ->
            store.write(VariableScope.LOCAL, outVar, outputVal)
        }
        return if (secret) "${node.arrayName}:${TrackedValue.REDACTED}" else "${node.operation.name}(${node.arrayName})"
    }

    /**
     * Unwinds frames until a matching active [PersistedFrame.TryCatchFrame] (with `inCatch == false`)
     * is on top of the stack. Returns `null` if caught; returns [InterpreterOutcome.Failed] if uncaught.
     */
    private suspend fun handleErrorWithRestore(
        code: String,
        message: String,
        stack: ArrayDeque<PersistedFrame>,
        triggerPayload: Map<String, VariableValue>,
        onRestoreFrame: (String, ScopedVariableStore) -> Unit
    ): InterpreterOutcome.Failed? {
        while (stack.isNotEmpty()) {
            val top = stack.last()
            if (top is PersistedFrame.TryCatchFrame && !top.inCatch) {
                return null
            }
            stack.removeLast()
            if (top is PersistedFrame.SubroutineFrame) {
                val restoredLocals = top.callerLocals.mapValues { (_, v) -> TrackedValue(v.value, v.isSecret) }
                val restoredStore = ScopedVariableStore.load(
                    automationId = top.callerAutomationId,
                    variableRepository = variableRepository,
                    triggerPayload = triggerPayload,
                    systemFacts = systemFacts,
                    clock = clock,
                    initialLocals = restoredLocals
                )
                onRestoreFrame(top.callerAutomationId, restoredStore)
            }
        }
        return InterpreterOutcome.Failed(code, message)
    }

    private fun unwindToLoop(stack: ArrayDeque<PersistedFrame>, popLoop: Boolean): Boolean {
        while (stack.isNotEmpty()) {
            val top = stack.last()
            if (top is PersistedFrame.ForEachFrame || top is PersistedFrame.WhileFrame) {
                if (popLoop) stack.removeLast()
                return true
            }
            if (top is PersistedFrame.SubroutineFrame) {
                return false
            }
            stack.removeLast()
        }
        return false
    }

    private fun makeEvalContext(
        automationId: String,
        runId: String,
        store: ScopedVariableStore,
        triggerPayload: Map<String, VariableValue>
    ): EvaluationContext = object : EvaluationContext {
        override val automationId: String = automationId
        override val runId: String = runId
        override val variables: VariableReadView = store
        override val triggerPayload: Map<String, VariableValue> = triggerPayload
        override fun interpolate(template: String): InterpolatedResult = templateInterpolator.interpolate(template, store)
        override fun evalExpression(expression: String): TrackedValue = expressionEvaluator.evaluate(expression, store)
    }

    private fun makeExecContext(
        automationId: String,
        runId: String,
        nodeId: String,
        store: ScopedVariableStore,
        triggerPayload: Map<String, VariableValue>,
        isDryRun: Boolean
    ): ExecutionContext = object : ExecutionContext {
        override val automationId: String = automationId
        override val runId: String = runId
        override val currentNodeId: String = nodeId
        override val isDryRun: Boolean = isDryRun
        override val variables: VariableReadView = store
        override val triggerPayload: Map<String, VariableValue> = triggerPayload
        override fun interpolate(template: String): InterpolatedResult = templateInterpolator.interpolate(template, store)
        override fun evalExpression(expression: String): TrackedValue = expressionEvaluator.evaluate(expression, store)
    }

    private fun encodeLocals(locals: Map<String, TrackedValue>): String =
        json.encodeToString(locals.mapValues { (_, v) -> SerializedTrackedValue(v.value, v.isSecret) })

    private suspend fun recordStep(
        runId: String,
        nodeId: String,
        actionTypeId: String,
        status: ExecutionStatus,
        durationMs: Long,
        inputSummary: String,
        outputSummary: String
    ) {
        executionJournal.recordStep(
            ExecutionStepRecord(
                runId = runId,
                nodeId = nodeId,
                actionTypeId = actionTypeId,
                status = status,
                durationMs = durationMs,
                inputSummary = inputSummary,
                outputSummary = outputSummary
            )
        )
    }

    private fun elapsedMs(startNs: Long): Long = ((clock.nowNanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)

    private class ActionExecutionException(val code: String, message: String) : RuntimeException(message)

    companion object {
        const val MAX_CALL_DEPTH = 32
        const val IN_PROCESS_WAIT_THRESHOLD_MS = 15_000L
    }
}
