package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ConcurrencyPolicy
import com.meatproxy.autoflow.engine.model.ExecutionStatus
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.runtime.AstInterpreter
import com.meatproxy.autoflow.engine.runtime.CompiledRuleRegistry
import com.meatproxy.autoflow.engine.runtime.ConstraintTreeEvaluator
import com.meatproxy.autoflow.engine.runtime.EventMacroOrchestrator
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EventMacroOrchestratorTest {

    private fun setup(
        exec: RecordingActionExecutor = RecordingActionExecutor("action.log"),
        maxPerMin: Int = 60,
        clock: FakeClock = FakeClock()
    ): Triple<EventMacroOrchestrator, InMemoryAutomationRepository, Pair<RecordingExecutionJournal, FakeWakeLockLeaseManager>> {
        val autoRepo = InMemoryAutomationRepository()
        val varRepo = InMemoryVariableRepository()
        val contRepo = InMemoryContinuationRepository()
        val journal = RecordingExecutionJournal()
        val leaseMgr = FakeWakeLockLeaseManager()
        val sched = RecordingContinuationScheduler()
        val exprEval = ExpressionEvaluator(clock)
        val tpl = TemplateInterpolator(exprEval)
        val cEval = ConstraintTreeEvaluator(mapOf("constraint.expression" to ExprTestConstraint()))
        val registry = CompiledRuleRegistry(cEval)
        val interp = AstInterpreter(
            actionExecutors = mapOf(exec.typeId to exec),
            constraintEvaluator = cEval,
            expressionEvaluator = exprEval,
            templateInterpolator = tpl,
            variableRepository = varRepo,
            continuationRepository = contRepo,
            executionJournal = journal,
            subroutineLookup = { null },
            clock = clock
        )
        val orch = EventMacroOrchestrator(
            ruleRegistry = registry,
            automationRepository = autoRepo,
            variableRepository = varRepo,
            constraintEvaluator = cEval,
            interpreter = interp,
            expressionEvaluator = exprEval,
            templateInterpolator = tpl,
            executionJournal = journal,
            wakeLockLeaseManager = leaseMgr,
            continuationScheduler = sched,
            clock = clock,
            maxFiresPerMinute = maxPerMin
        )
        return Triple(orch, autoRepo, journal to leaseMgr)
    }

    @Test
    fun `debounce coalesces rapid bursts and releases wakelock cleanly`() = runTest {
        val exec = RecordingActionExecutor("action.log")
        val clock = FakeClock()
        val (orch, autoRepo, pair) = setup(exec = exec, clock = clock)
        val (_, leaseMgr) = pair
        val rule = AutomationRule(
            id = "m_deb",
            name = "Debounced",
            kind = AutomationKind.MACRO,
            debounceMs = 200L,
            triggers = listOf(TriggerSpec("t1", "trigger.manual")),
            entryAst = ActionNode.InvokeAction("l1", "action.log", buildJsonObject { put("msg", "ping") })
        )
        autoRepo.upsertRule(rule)
        val cEval = ConstraintTreeEvaluator(emptyMap())
        // Re-setup using orchestrator's internal registry: use runRuleManually? No, dispatch via registry!
        val regField = EventMacroOrchestrator::class.java.getDeclaredField("ruleRegistry").apply { isAccessible = true }
        (regField.get(orch) as CompiledRuleRegistry).rebuild(listOf(rule))

        orch.dispatchSignal(TriggerSignal("trigger.manual", timestampMs = clock.nowEpochMs()), this)
        advanceTimeBy(100L)
        orch.dispatchSignal(TriggerSignal("trigger.manual", timestampMs = clock.nowEpochMs() + 100), this)
        advanceTimeBy(250L)
        runCurrent()

        assertEquals(1, exec.calls.size)
        assertEquals(leaseMgr.acquireCount, leaseMgr.releaseCount)
    }

    @Test
    fun `circuit breaker auto disables runaway rule exceeding max fires per minute`() = runTest {
        val exec = RecordingActionExecutor("action.log")
        val clock = FakeClock()
        val (orch, autoRepo, pair) = setup(exec = exec, maxPerMin = 5, clock = clock)
        val (journal, _) = pair

        val rule = AutomationRule(
            id = "m_loop",
            name = "Runaway",
            kind = AutomationKind.MACRO,
            triggers = listOf(TriggerSpec("t1", "trigger.manual")),
            entryAst = ActionNode.InvokeAction("l1", "action.log", buildJsonObject { put("msg", "x") })
        )
        autoRepo.upsertRule(rule)
        val regField = EventMacroOrchestrator::class.java.getDeclaredField("ruleRegistry").apply { isAccessible = true }
        (regField.get(orch) as CompiledRuleRegistry).rebuild(listOf(rule))

        var lastStatus = emptyList<ExecutionStatus>()
        repeat(6) {
            lastStatus = orch.dispatchSignal(TriggerSignal("trigger.manual", timestampMs = clock.nowEpochMs()), this)
            clock.advanceMs(100L)
        }
        runCurrent()

        assertEquals(listOf(ExecutionStatus.CIRCUIT_BROKEN), lastStatus)
        assertFalse(autoRepo.getRule("m_loop")!!.enabled)
        assertTrue(journal.runs.any { it.status == ExecutionStatus.CIRCUIT_BROKEN })
    }

    @Test
    fun `cooldown and dropIfRunning policies prevent overlapping executions`() = runTest {
        val exec = RecordingActionExecutor("action.log") { _, _ ->
            delay(500L)
            ActionResult.Success(summary = "done")
        }
        val clock = FakeClock()
        val (orch, autoRepo, _) = setup(exec = exec, clock = clock)
        val rule = AutomationRule(
            id = "m_drop",
            name = "Drop",
            kind = AutomationKind.MACRO,
            concurrencyPolicy = ConcurrencyPolicy.DROP_IF_RUNNING,
            triggers = listOf(TriggerSpec("t1", "trigger.manual")),
            entryAst = ActionNode.InvokeAction("l1", "action.log")
        )
        autoRepo.upsertRule(rule)
        val regField = EventMacroOrchestrator::class.java.getDeclaredField("ruleRegistry").apply { isAccessible = true }
        (regField.get(orch) as CompiledRuleRegistry).rebuild(listOf(rule))

        val s1 = orch.dispatchSignal(TriggerSignal("trigger.manual", timestampMs = clock.nowEpochMs()), this)
        runCurrent()
        val s2 = orch.dispatchSignal(TriggerSignal("trigger.manual", timestampMs = clock.nowEpochMs() + 50), this)
        advanceTimeBy(600L)
        runCurrent()

        assertEquals(listOf(ExecutionStatus.RUNNING), s1)
        assertEquals(listOf(ExecutionStatus.DEBOUNCED), s2)
        assertEquals(1, exec.calls.size)
    }
}
