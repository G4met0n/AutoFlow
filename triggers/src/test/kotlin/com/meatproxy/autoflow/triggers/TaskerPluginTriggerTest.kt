package com.meatproxy.autoflow.triggers

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.plugin.TaskerPluginContract
import com.meatproxy.autoflow.engine.runtime.ResourceGraphPlanner
import com.meatproxy.autoflow.triggers.plugin.TaskerConditionTriggerAdapter
import com.meatproxy.autoflow.triggers.plugin.TaskerConditionTriggerDescriptor
import com.meatproxy.autoflow.triggers.plugin.TaskerEventTriggerDescriptor
import com.meatproxy.autoflow.triggers.plugin.TaskerPluginBindingRegistry
import com.meatproxy.autoflow.triggers.plugin.TaskerPluginQueryReceiver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskerPluginTriggerTest {

    @After
    fun tearDown() {
        TaskerPluginBindingRegistry.clearAll()
    }

    @Test
    fun `TaskerPluginQueryReceiver queries plugin and emits satisfied signal with vars`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val emitted = CompletableDeferred<TriggerSignal>()
        TaskerPluginBindingRegistry.testSignalSink = { emitted.complete(it) }
        TaskerPluginBindingRegistry.setBindings(
            TaskerConditionTriggerAdapter.TYPE_ID,
            listOf(
                ActiveTriggerBinding(
                    automationId = "auto-cond",
                    triggerId = "trig-cond",
                    triggerTypeId = TaskerConditionTriggerAdapter.TYPE_ID,
                    role = TriggerRole.STATE,
                    config = buildJsonObject {
                        put("packageName", app.packageName)
                        put("activityClassName", "com.example.DoorConditionActivity")
                    }
                )
            )
        )

        val pluginReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val extras = getResultExtras(true)
                extras.putBundle(
                    TaskerPluginContract.EXTRA_VARS_BUNDLE,
                    Bundle().apply { putString("%msg", "door_open") }
                )
                resultCode = TaskerPluginContract.RESULT_CONDITION_SATISFIED
            }
        }
        ContextCompat.registerReceiver(
            app,
            pluginReceiver,
            IntentFilter(TaskerPluginContract.ACTION_QUERY_CONDITION),
            ContextCompat.RECEIVER_EXPORTED
        )
        try {
            val req = Intent(TaskerPluginContract.ACTION_REQUEST_QUERY).apply {
                putExtra(TaskerPluginContract.EXTRA_STRING_ACTIVITY_CLASS_NAME, "com.example.DoorConditionActivity")
            }
            TaskerPluginQueryReceiver().onReceive(app, req)

            var waited = 0
            while (!emitted.isCompleted && waited < 100) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
                waited++
            }
            val sig = emitted.await()
            assertEquals(TaskerConditionTriggerAdapter.TYPE_ID, sig.triggerTypeId)
            assertEquals("auto-cond", sig.automationIdHint)
            assertEquals(true, sig.isStateActive)
            assertEquals(VariableValue.Str("door_open"), sig.payload["msg"])
        } finally {
            app.unregisterReceiver(pluginReceiver)
        }
    }

    @Test
    fun `ResourceGraphPlanner enables TaskerPluginQueryReceiver ONLY when plugin trigger rule is active`() {
        val descriptors = listOf(
            TaskerConditionTriggerDescriptor(),
            TaskerEventTriggerDescriptor()
        )
        val catalog = object : com.meatproxy.autoflow.engine.spi.CatalogRegistry {
            override fun allDescriptors() = descriptors
            override fun findDescriptor(typeId: String) = descriptors.firstOrNull { it.typeId == typeId }
            override fun descriptorsByKind(kind: com.meatproxy.autoflow.engine.model.BlockKind) =
                descriptors.filter { it.kind == kind }
        }
        val planner = ResourceGraphPlanner(
            catalogRegistry = catalog,
            ownPackage = "com.meatproxy.autoflow"
        )
        val idlePlan = planner.plan(emptyList())
        assertFalse(idlePlan.enabledManifestComponents.contains(TaskerPluginQueryReceiver::class.java.name))

        val rule = AutomationRule(
            id = "p1",
            name = "Plugin Trigger Rule",
            kind = AutomationKind.MACRO,
            enabled = true,
            triggers = listOf(
                TriggerSpec(
                    id = "t1",
                    typeId = TaskerConditionTriggerAdapter.TYPE_ID,
                    role = TriggerRole.STATE,
                    config = buildJsonObject { put("packageName", "com.example.plugin") }
                )
            ),
            entryAst = com.meatproxy.autoflow.engine.model.ActionNode.Sequence("seq_1", emptyList())
        )
        val activePlan = planner.plan(listOf(rule))
        assertTrue(activePlan.enabledManifestComponents.contains(TaskerPluginQueryReceiver::class.java.name))
    }
}
