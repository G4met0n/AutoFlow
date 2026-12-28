package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.model.AccessibilityMaskPlan
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.runtime.CatalogRegistryImpl
import com.meatproxy.autoflow.engine.runtime.ResourceGraphPlanner
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ResourceGraphPlannerTest {

    private fun fakeDesc(
        typeId: String,
        lifecycle: TriggerLifecycleRequirement = TriggerLifecycleRequirement.NONE,
        manifest: String? = null,
        isGeofence: Boolean = false,
        isScheduled: Boolean = false,
        sensor: String? = null,
        accMask: Int = 0,
        accPkgKey: String? = null
    ) = object : BlockDescriptor {
        override val typeId = typeId
        override val displayName = typeId
        override val kind = BlockKind.TRIGGER_EVENT
        override val category = "Test"
        override val lifecycleRequirement = lifecycle
        override val manifestComponentName = manifest
        override val isGeofence = isGeofence
        override val isScheduled = isScheduled
        override val sensorTypeId = sensor
        override val accessibilityEventMask = accMask
        override val accessibilityPackageConfigKey = accPkgKey
        override fun summarize(config: JsonObject) = typeId
    }

    private val catalog = CatalogRegistryImpl(
        setOf(
            fakeDesc("trigger.geofence", TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK, isGeofence = true),
            fakeDesc("trigger.schedule", TriggerLifecycleRequirement.MANIFEST_RECEIVER, manifest = "AlarmReceiver", isScheduled = true),
            fakeDesc("trigger.notification", TriggerLifecycleRequirement.NOTIFICATION_LISTENER),
            fakeDesc("trigger.app_launch", TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE, accMask = AccessibilityMaskPlan.EVENT_WINDOW_STATE_CHANGED),
            fakeDesc("trigger.ui_click", TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE, accMask = AccessibilityMaskPlan.EVENT_VIEW_CLICKED, accPkgKey = "packages"),
            fakeDesc("trigger.shake", TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE, sensor = "accelerometer")
        )
    )

    private val planner = ResourceGraphPlanner(catalog, "com.meatproxy.autoflow")

    @Test
    fun `geofence schedule notification and app launch require ZERO foreground service`() {
        val rules = listOf(
            AutomationRule(
                id = "r1", name = "Home", triggers = listOf(TriggerSpec("t1", "trigger.geofence")),
                entryAst = ActionNode.StopExecution("s1")
            ),
            AutomationRule(
                id = "r2", name = "Morning", triggers = listOf(TriggerSpec("t2", "trigger.schedule")),
                entryAst = ActionNode.StopExecution("s2")
            ),
            AutomationRule(
                id = "r3", name = "Notif", triggers = listOf(TriggerSpec("t3", "trigger.notification")),
                entryAst = ActionNode.StopExecution("s3")
            )
        )
        val plan = planner.plan(rules)
        assertFalse(plan.requiresForegroundService)
        assertTrue(plan.fgsReasons.isEmpty())
        assertTrue(plan.needsNotificationListener)
        assertEquals(setOf("AlarmReceiver"), plan.enabledManifestComponents)
        assertEquals(0, plan.accessibilityPlan.eventTypesMask)
        assertFalse(plan.accessibilityPlan.enabled)
    }

    @Test
    fun `ui click narrows accessibility package mask and app launch uses WINDOW_STATE_CHANGED`() {
        val clickRule = AutomationRule(
            id = "r_click", name = "Click",
            triggers = listOf(
                TriggerSpec(
                    "t1", "trigger.ui_click",
                    config = buildJsonObject {
                        put("packages", JsonArray(listOf(JsonPrimitive("com.example.a"), JsonPrimitive("com.example.b"))))
                    }
                )
            ),
            entryAst = ActionNode.StopExecution("s1")
        )
        val clickPlan = planner.plan(listOf(clickRule))
        assertTrue(clickPlan.accessibilityPlan.enabled)
        assertEquals(AccessibilityMaskPlan.EVENT_VIEW_CLICKED, clickPlan.accessibilityPlan.eventTypesMask)
        assertEquals(setOf("com.example.a", "com.example.b"), clickPlan.accessibilityPlan.watchedPackages)

        val appRule = AutomationRule(
            id = "r_app", name = "App",
            triggers = listOf(TriggerSpec("t2", "trigger.app_launch")),
            entryAst = ActionNode.StopExecution("s2")
        )
        val appPlan = planner.plan(listOf(appRule))
        assertEquals(AccessibilityMaskPlan.EVENT_WINDOW_STATE_CHANGED, appPlan.accessibilityPlan.eventTypesMask)
        assertNull(appPlan.accessibilityPlan.watchedPackages)
    }

    @Test
    fun `sensor trigger enables FGS with explicit reason`() {
        val shakeRule = AutomationRule(
            id = "r_shake", name = "Shake Torch",
            triggers = listOf(TriggerSpec("t1", "trigger.shake")),
            entryAst = ActionNode.StopExecution("s1")
        )
        val plan = planner.plan(listOf(shakeRule))
        assertTrue(plan.requiresForegroundService)
        assertEquals(1, plan.fgsReasons.size)
        assertEquals("r_shake", plan.fgsReasons.first().automationId)
        assertEquals(setOf("accelerometer"), plan.activeSensorTypes)
    }
}
