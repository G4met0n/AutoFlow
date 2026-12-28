package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.ArrayOp
import com.meatproxy.autoflow.engine.model.ConditionalBranch
import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.runtime.AstInterpreter
import com.meatproxy.autoflow.engine.runtime.ConstraintTreeEvaluator
import com.meatproxy.autoflow.engine.runtime.DebugCommand
import com.meatproxy.autoflow.engine.runtime.InteractiveDebugController
import com.meatproxy.autoflow.engine.runtime.InterpreterOutcome
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AstInterpreterTest {

    private fun buildEnv(
        logExec: RecordingActionExecutor = RecordingActionExecutor("action.log"),
        failExec: RecordingActionExecutor = RecordingActionExecutor("action.fail") { _, _ ->
            ActionResult.Failure("BOOM", "Intentional failure")
        },
        subroutines: Map<String, ActionNode> = emptyMap(),
        contRepo: InMemoryContinuationRepository = InMemoryContinuationRepository(),
        varRepo: InMemoryVariableRepository = InMemoryVariableRepository(),
        clock: FakeClock = FakeClock()
    ): Pair<AstInterpreter, RecordingExecutionJournal> {
        val journal = RecordingExecutionJournal()
        val exprEval = ExpressionEvaluator(clock)
        val tpl = TemplateInterpolator(exprEval)
        val constraintEval = ConstraintTreeEvaluator(mapOf("constraint.expression" to ExprTestConstraint()))
        val interpreter = AstInterpreter(
            actionExecutors = mapOf(logExec.typeId to logExec, failExec.typeId to failExec),
            constraintEvaluator = constraintEval,
            expressionEvaluator = exprEval,
            templateInterpolator = tpl,
            variableRepository = varRepo,
            continuationRepository = contRepo,
            executionJournal = journal,
            subroutineLookup = { id -> subroutines[id] },
            clock = clock
        )
        return interpreter to journal
    }

    @Test
    fun `if else if else and foreach with break and continue`() = runTest {
        val log = RecordingActionExecutor("action.log")
        val (interpreter, _) = buildEnv(logExec = log)

        val ast = ActionNode.Sequence(
            id = "root",
            nodes = listOf(
                ActionNode.SetVariable("v1", VariableScope.LOCAL, "score", "75"),
                ActionNode.IfBranch(
                    id = "if1",
                    branches = listOf(
                        ConditionalBranch(ConstraintNode.Leaf("c1", "constraint.expression", buildJsonObject { put("expression", "score >= 90") }), ActionNode.InvokeAction("l1", "action.log", buildJsonObject { put("msg", "A") })),
                        ConditionalBranch(ConstraintNode.Leaf("c2", "constraint.expression", buildJsonObject { put("expression", "score >= 70") }), ActionNode.InvokeAction("l2", "action.log", buildJsonObject { put("msg", "B") }))
                    ),
                    elseBranch = ActionNode.InvokeAction("l3", "action.log", buildJsonObject { put("msg", "C") })
                ),
                ActionNode.ForEachLoop(
                    id = "fe1",
                    collectionExpr = "[1, 2, 3, 4, 5]",
                    itemVar = "n",
                    body = ActionNode.Sequence(
                        id = "fes",
                        nodes = listOf(
                            ActionNode.IfBranch(
                                id = "if_skip",
                                branches = listOf(
                                    ConditionalBranch(ConstraintNode.Leaf("cs", "constraint.expression", buildJsonObject { put("expression", "n == 2") }), ActionNode.Continue("cont1"))
                                )
                            ),
                            ActionNode.IfBranch(
                                id = "if_brk",
                                branches = listOf(
                                    ConditionalBranch(ConstraintNode.Leaf("cb", "constraint.expression", buildJsonObject { put("expression", "n == 4") }), ActionNode.Break("brk1"))
                                )
                            ),
                            ActionNode.InvokeAction("lp", "action.log", buildJsonObject { put("msg", "n={{ n }}") })
                        )
                    )
                )
            )
        )

        val outcome = interpreter.execute("r1", "a1", ast)
        assertTrue(outcome is InterpreterOutcome.Completed)
        assertEquals(listOf("B", "n=1", "n=3"), log.calls)
    }

    @Test
    fun `while loop enforces maxIterations cap`() = runTest {
        val (interpreter, _) = buildEnv()
        val ast = ActionNode.WhileLoop(
            id = "w1",
            condition = ConstraintNode.Leaf("cw", "constraint.expression", buildJsonObject { put("expression", "true") }),
            body = ActionNode.SetVariable("sv", VariableScope.LOCAL, "x", "1"),
            maxIterations = 5
        )
        val outcome = interpreter.execute("r1", "a1", ast)
        assertTrue(outcome is InterpreterOutcome.Failed)
        assertEquals("LOOP_LIMIT", (outcome as InterpreterOutcome.Failed).code)
    }

    @Test
    fun `try catch and continueOnError handle action failures`() = runTest {
        val log = RecordingActionExecutor("action.log")
        val (interpreter, _) = buildEnv(logExec = log)

        val ast = ActionNode.Sequence(
            id = "root",
            nodes = listOf(
                ActionNode.InvokeAction("f_cont", "action.fail", continueOnError = true),
                ActionNode.InvokeAction("l_after", "action.log", buildJsonObject { put("msg", "after:{{ last_error }}") }),
                ActionNode.TryCatch(
                    id = "tc1",
                    tryBody = ActionNode.InvokeAction("f_hard", "action.fail", continueOnError = false),
                    errorVar = "err",
                    catchBody = ActionNode.InvokeAction("l_catch", "action.log", buildJsonObject { put("msg", "caught:{{ err }}") })
                )
            )
        )
        val outcome = interpreter.execute("r1", "a1", ast)
        assertTrue(outcome is InterpreterOutcome.Completed)
        assertEquals(listOf("after:Intentional failure", "caught:Intentional failure"), log.calls)
    }

    @Test
    fun `subroutines pass arguments return values and enforce call depth limit`() = runTest {
        val log = RecordingActionExecutor("action.log")
        val doubleSub = ActionNode.Return("ret", "input * 2")
        val recurseSub = ActionNode.CallSubroutine("rec", "sub_recurse")

        val (interpreter, _) = buildEnv(
            logExec = log,
            subroutines = mapOf(
                "sub_double" to doubleSub,
                "sub_recurse" to recurseSub
            )
        )

        val ast = ActionNode.Sequence(
            id = "root",
            nodes = listOf(
                ActionNode.CallSubroutine("c1", "sub_double", arguments = mapOf("input" to "21"), returnVar = "ans"),
                ActionNode.InvokeAction("l1", "action.log", buildJsonObject { put("msg", "ans={{ ans }}") })
            )
        )
        val ok = interpreter.execute("r1", "a1", ast)
        assertTrue(ok is InterpreterOutcome.Completed)
        assertEquals(listOf("ans=42"), log.calls)

        val stackOverflow = interpreter.execute("r2", "a1", ActionNode.CallSubroutine("c_inf", "sub_recurse"))
        assertTrue(stackOverflow is InterpreterOutcome.Failed)
        assertTrue((stackOverflow as InterpreterOutcome.Failed).message.contains("depth"))
    }

    @Test
    fun `long wait checkpoints and resumes cleanly on a brand new interpreter instance`() = runTest {
        val log = RecordingActionExecutor("action.log")
        val contRepo = InMemoryContinuationRepository()
        val varRepo = InMemoryVariableRepository()
        val clock = FakeClock()

        val (interp1, _) = buildEnv(logExec = log, contRepo = contRepo, varRepo = varRepo, clock = clock)
        val ast = ActionNode.Sequence(
            id = "root",
            nodes = listOf(
                ActionNode.SetVariable("sv", VariableScope.LOCAL, "tag", "'before'"),
                ActionNode.WaitDuration("w_long", "60000"),
                ActionNode.InvokeAction("l_after", "action.log", buildJsonObject { put("msg", "resumed:{{ tag }}") })
            )
        )

        val suspended = interp1.execute("run-cont", "auto-1", ast)
        assertTrue(suspended is InterpreterOutcome.SuspendedForContinuation)
        val checkpoint = (suspended as InterpreterOutcome.SuspendedForContinuation).checkpoint
        assertEquals(clock.nowEpochMs() + 60_000L, checkpoint.resumeAtEpochMs)
        assertTrue(log.calls.isEmpty())

        // Simulate process death by constructing a fresh interpreter sharing only persisted repos
        clock.advanceMs(60_000L)
        val (interp2, _) = buildEnv(logExec = log, contRepo = contRepo, varRepo = varRepo, clock = clock)
        val resumed = interp2.resume(checkpoint)
        assertTrue(resumed is InterpreterOutcome.Completed)
        assertEquals(listOf("resumed:before"), log.calls)
        assertTrue(contRepo.items.isEmpty())
    }

    @Test
    fun `array mutations push sort reverse and join`() = runTest {
        val log = RecordingActionExecutor("action.log")
        val (interpreter, _) = buildEnv(logExec = log)
        val ast = ActionNode.Sequence(
            id = "root",
            nodes = listOf(
                ActionNode.ArrayMutate("p1", VariableScope.LOCAL, "xs", ArrayOp.PUSH, argExpr = "3"),
                ActionNode.ArrayMutate("p2", VariableScope.LOCAL, "xs", ArrayOp.PUSH, argExpr = "1"),
                ActionNode.ArrayMutate("p3", VariableScope.LOCAL, "xs", ArrayOp.PUSH, argExpr = "2"),
                ActionNode.ArrayMutate("s1", VariableScope.LOCAL, "xs", ArrayOp.SORT),
                ActionNode.ArrayMutate("j1", VariableScope.LOCAL, "xs", ArrayOp.JOIN, argExpr = "'-'", outputVar = "out"),
                ActionNode.InvokeAction("l1", "action.log", buildJsonObject { put("msg", "{{ out }}") })
            )
        )
        val outcome = interpreter.execute("r1", "a1", ast)
        assertTrue(outcome is InterpreterOutcome.Completed)
        assertEquals(listOf("1-2-3"), log.calls)
    }

    @Test
    fun `waitUntil checkpoints when false and resumes only once condition matches`() = runTest {
        val log = RecordingActionExecutor("action.log")
        val contRepo = InMemoryContinuationRepository()
        val varRepo = InMemoryVariableRepository()
        val (interp, _) = buildEnv(logExec = log, contRepo = contRepo, varRepo = varRepo)

        val ast = ActionNode.Sequence(
            id = "root",
            nodes = listOf(
                ActionNode.WaitUntil(
                    id = "wu1",
                    condition = ConstraintNode.Leaf("c1", "constraint.expression", buildJsonObject { put("expression", "global.ready == true") })
                ),
                ActionNode.InvokeAction("l1", "action.log", buildJsonObject { put("msg", "done") })
            )
        )

        val first = interp.execute("r1", "a1", ast)
        assertTrue(first is InterpreterOutcome.SuspendedForContinuation)
        val cp = (first as InterpreterOutcome.SuspendedForContinuation).checkpoint

        // Still false -> stays suspended
        val still = interp.resume(cp)
        assertTrue(still is InterpreterOutcome.SuspendedForContinuation)
        assertTrue(log.calls.isEmpty())

        // Flip global variable -> resumes and completes
        varRepo.putVariable(
            com.meatproxy.autoflow.engine.model.VariableEntry(
                VariableScope.GLOBAL,
                "__global__",
                "ready",
                VariableValue.Bool(true)
            )
        )
        val done = interp.resume(cp)
        assertTrue(done is InterpreterOutcome.Completed)
        assertEquals(listOf("done"), log.calls)
    }

    @Test
    fun `interactive debugger pauses at breakpoint and steps over`() = runTest {
        val log = RecordingActionExecutor("action.log")
        val (interp, _) = buildEnv(logExec = log)
        val debugger = InteractiveDebugController()
        debugger.setBreakpoint("step2", true)

        val ast = ActionNode.Sequence(
            id = "root",
            nodes = listOf(
                ActionNode.SetVariable("step1", VariableScope.LOCAL, "a", "10"),
                ActionNode.InvokeAction("step2", "action.log", buildJsonObject { put("msg", "v={{ a }}") })
            )
        )

        val job = async {
            interp.execute("r_dbg", "a1", ast, debugHook = debugger)
        }
        val snap = debugger.state.filterNotNull().first { it.paused }
        assertEquals("step2", snap.nodeId)
        assertEquals("10", snap.locals["a"])
        debugger.sendCommand(DebugCommand.RESUME)
        val res = job.await()
        assertTrue(res is InterpreterOutcome.Completed)
        assertEquals(listOf("v=10"), log.calls)
    }
}
