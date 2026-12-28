package com.meatproxy.autoflow.triggers

import com.meatproxy.autoflow.engine.model.AccessibilityMaskPlan
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.triggers.system.AccessibilityControllerImpl
import com.meatproxy.autoflow.triggers.system.NotificationTriggerFilterHolder
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleAndFilterTest {

    @Test
    fun `notification filter compiles package and regex safely`() {
        val holder = NotificationTriggerFilterHolder()
        val compiled = holder.compile(
            listOf(
                ActiveTriggerBinding("a1", "t1", "trigger.notification_received", TriggerRole.EVENT, buildJsonObject {
                    put("packageName", "com.bank.app")
                    put("regex", "OTP: (\\d{6})")
                }),
                ActiveTriggerBinding("a2", "t2", "trigger.notification_received", TriggerRole.EVENT, buildJsonObject {
                    put("regex", "[invalid(")
                })
            )
        )
        assertEquals(2, compiled.size)
        assertEquals("com.bank.app", compiled[0].packageFilter)
        assertTrue(compiled[0].textRegex!!.containsMatchIn("Your OTP: 123456"))
        assertNull(compiled[1].textRegex)
    }

    @Test
    fun `accessibility mask reverts to idle 0 after UI action succeeds or throws`() = runTest {
        val controller = AccessibilityControllerImpl()
        val applied = mutableListOf<AccessibilityMaskPlan>()
        controller.maskApplierForTest = { applied.add(it) }
        controller.applyMaskPlan(AccessibilityMaskPlan.idle("com.meatproxy.autoflow"))
        applied.clear()

        // Normal execution
        val ok = controller.withTemporaryInspectionFlags { "clicked" }
        assertEquals("clicked", ok)
        assertEquals(1, applied.size)
        assertEquals(0, applied.last().eventTypesMask)

        // Exception inside UI action MUST still restore idle mask!
        applied.clear()
        runCatching {
            controller.withTemporaryInspectionFlags<Unit> {
                throw IllegalStateException("UI node disappeared")
            }
        }
        assertEquals(1, applied.size)
        assertEquals(0, applied.last().eventTypesMask)
    }
}
