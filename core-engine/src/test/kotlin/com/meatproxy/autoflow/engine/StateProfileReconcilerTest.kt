package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.RestorableStateSnapshot
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.runtime.AstInterpreter
import com.meatproxy.autoflow.engine.runtime.ConstraintTreeEvaluator
import com.meatproxy.autoflow.engine.runtime.ProfileTransition
import com.meatproxy.autoflow.engine.runtime.StateProfileReconciler
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StateProfileReconcilerTest {

    private class FakeBrightnessExecutor : ActionExecutor {
        override val typeId: String = "action.brightness"
        var osBrightness: Int = 50 // initial device state

        override suspend fun captureRestorableSnapshot(
            config: JsonObject,
            ctx: ExecutionContext
        ): RestorableStateSnapshot {
            val target = config["level"]!!.jsonPrimitive.content
            return RestorableStateSnapshot(
                settingKey = "screen.brightness",
                actionTypeId = typeId,
                originalValueJson = osBrightness.toString(),
                appliedValueJson = target
            )
        }

        override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
            osBrightness = config["level"]!!.jsonPrimitive.content.toInt()
            return ActionResult.Success(summary = "brightness=$osBrightness")
        }

        override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
            osBrightness = snapshot.appliedValueJson.toInt()
            return ActionResult.Success(summary = "restored=$osBrightness")
        }
    }

    @Test
    fun `overlapping profiles restore priority winner and then original value`() = runTest {
        val brightness = FakeBrightnessExecutor()
        val profileRepo = InMemoryProfileStateRepository()
        val varRepo = InMemoryVariableRepository()
        val contRepo = InMemoryContinuationRepository()
        val journal = RecordingExecutionJournal()
        val clock = FakeClock()
        val exprEval = ExpressionEvaluator(clock)
        val tpl = TemplateInterpolator(exprEval)
        val cEval = ConstraintTreeEvaluator(emptyMap())
        val interp = AstInterpreter(
            actionExecutors = mapOf(brightness.typeId to brightness),
            constraintEvaluator = cEval,
            expressionEvaluator = exprEval,
            templateInterpolator = tpl,
            variableRepository = varRepo,
            continuationRepository = contRepo,
            executionJournal = journal,
            subroutineLookup = { null },
            clock = clock
        )
        val reconciler = StateProfileReconciler(
            profileStateRepository = profileRepo,
            variableRepository = varRepo,
            actionExecutors = mapOf(brightness.typeId to brightness),
            constraintEvaluator = cEval,
            interpreter = interp,
            expressionEvaluator = exprEval,
            templateInterpolator = tpl,
            clock = clock
        )

        val p5 = AutomationRule(
            id = "p5", name = "Evening", kind = AutomationKind.PROFILE, priority = 5,
            restoreSettingsOnExit = true,
            triggers = listOf(TriggerSpec("t5", "state.time", TriggerRole.STATE)),
            entryAst = ActionNode.InvokeAction("a5", "action.brightness", buildJsonObject { put("level", "30") })
        )
        val p10 = AutomationRule(
            id = "p10", name = "NightMovie", kind = AutomationKind.PROFILE, priority = 10,
            restoreSettingsOnExit = true,
            triggers = listOf(TriggerSpec("t10", "state.app", TriggerRole.STATE)),
            entryAst = ActionNode.InvokeAction("a10", "action.brightness", buildJsonObject { put("level", "10") })
        )

        // Original brightness is 50
        assertEquals(ProfileTransition.ACTIVATED, reconciler.reconcile(p5, { true }))
        assertEquals(30, brightness.osBrightness)

        clock.advanceMs(1000L)
        assertEquals(ProfileTransition.ACTIVATED, reconciler.reconcile(p10, { true }))
        assertEquals(10, brightness.osBrightness)

        // Exiting higher-priority P10 while P5 stays active -> restores P5's 30!
        clock.advanceMs(1000L)
        assertEquals(ProfileTransition.DEACTIVATED, reconciler.reconcile(p10, { false }))
        assertEquals(30, brightness.osBrightness)

        // Re-enter P10 (10), then exit lower-priority P5 first -> P10 (10) MUST remain!
        clock.advanceMs(1000L)
        reconciler.reconcile(p10, { true })
        assertEquals(10, brightness.osBrightness)
        clock.advanceMs(1000L)
        reconciler.reconcile(p5, { false })
        assertEquals(10, brightness.osBrightness)

        // Finally exit P10 -> no remaining claims -> restores original 50!
        clock.advanceMs(1000L)
        reconciler.reconcile(p10, { false })
        assertEquals(50, brightness.osBrightness)
    }
}
