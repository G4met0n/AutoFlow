package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ExecutionStatus
import com.meatproxy.autoflow.engine.model.TrackedValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DebugCommand {
    STEP_INTO,
    STEP_OVER,
    RESUME,
    ABORT
}

data class DebugSnapshot(
    val runId: String,
    val automationId: String,
    val nodeId: String,
    val nodeKind: String,
    val callDepth: Int,
    val locals: Map<String, String>,
    val paused: Boolean,
    val lastStatus: ExecutionStatus? = null,
    val lastSummary: String = ""
)

interface DebugHook {
    suspend fun beforeNode(
        runId: String,
        automationId: String,
        node: ActionNode,
        callDepth: Int,
        locals: Map<String, TrackedValue>
    ): Boolean // returns false to abort execution

    suspend fun afterNode(
        runId: String,
        automationId: String,
        node: ActionNode,
        callDepth: Int,
        status: ExecutionStatus,
        summary: String,
        locals: Map<String, TrackedValue>
    )
}

object NoOpDebugHook : DebugHook {
    override suspend fun beforeNode(
        runId: String,
        automationId: String,
        node: ActionNode,
        callDepth: Int,
        locals: Map<String, TrackedValue>
    ): Boolean = true

    override suspend fun afterNode(
        runId: String,
        automationId: String,
        node: ActionNode,
        callDepth: Int,
        status: ExecutionStatus,
        summary: String,
        locals: Map<String, TrackedValue>
    ) = Unit
}

/**
 * Cooperative interactive debugger controller attachable to [AstInterpreter].
 */
class InteractiveDebugController : DebugHook {
    private val mutex = Mutex()
    private val breakpoints = HashSet<String>()
    private var stepMode: StepMode = StepMode.RUN_TO_BREAKPOINT
    private var stepOverTargetDepth: Int = Int.MAX_VALUE
    private var pendingResume: CompletableDeferred<DebugCommand>? = null

    private val _state = MutableStateFlow<DebugSnapshot?>(null)
    val state: StateFlow<DebugSnapshot?> = _state.asStateFlow()

    private enum class StepMode {
        RUN_TO_BREAKPOINT,
        STEP_INTO,
        STEP_OVER
    }

    suspend fun setBreakpoint(nodeId: String, enabled: Boolean) {
        mutex.withLock {
            if (enabled) breakpoints.add(nodeId) else breakpoints.remove(nodeId)
        }
    }

    suspend fun startPaused() {
        mutex.withLock {
            stepMode = StepMode.STEP_INTO
        }
    }

    suspend fun sendCommand(command: DebugCommand) {
        val deferred = mutex.withLock {
            when (command) {
                DebugCommand.STEP_INTO -> stepMode = StepMode.STEP_INTO
                DebugCommand.STEP_OVER -> {
                    stepMode = StepMode.STEP_OVER
                    stepOverTargetDepth = _state.value?.callDepth ?: Int.MAX_VALUE
                }
                DebugCommand.RESUME -> stepMode = StepMode.RUN_TO_BREAKPOINT
                DebugCommand.ABORT -> stepMode = StepMode.RUN_TO_BREAKPOINT
            }
            pendingResume.also { pendingResume = null }
        }
        deferred?.complete(command)
    }

    override suspend fun beforeNode(
        runId: String,
        automationId: String,
        node: ActionNode,
        callDepth: Int,
        locals: Map<String, TrackedValue>
    ): Boolean {
        val shouldPause = mutex.withLock {
            when {
                node.id in breakpoints -> true
                stepMode == StepMode.STEP_INTO -> true
                stepMode == StepMode.STEP_OVER && callDepth <= stepOverTargetDepth -> true
                else -> false
            }
        }
        if (!shouldPause) return true

        val deferred = CompletableDeferred<DebugCommand>()
        mutex.withLock {
            pendingResume = deferred
        }
        _state.value = DebugSnapshot(
            runId = runId,
            automationId = automationId,
            nodeId = node.id,
            nodeKind = node::class.simpleName ?: "Node",
            callDepth = callDepth,
            locals = locals.mapValues { (_, v) ->
                if (v.isSecret) TrackedValue.REDACTED else v.value.asDisplayString()
            },
            paused = true
        )
        val cmd = deferred.await()
        return cmd != DebugCommand.ABORT
    }

    override suspend fun afterNode(
        runId: String,
        automationId: String,
        node: ActionNode,
        callDepth: Int,
        status: ExecutionStatus,
        summary: String,
        locals: Map<String, TrackedValue>
    ) {
        val current = _state.value
        if (current != null && current.nodeId == node.id) {
            _state.value = current.copy(
                paused = false,
                lastStatus = status,
                lastSummary = summary,
                locals = locals.mapValues { (_, v) ->
                    if (v.isSecret) TrackedValue.REDACTED else v.value.asDisplayString()
                }
            )
        }
    }
}
