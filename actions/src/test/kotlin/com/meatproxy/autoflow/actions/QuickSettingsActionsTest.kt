package com.meatproxy.autoflow.actions

import android.app.Application
import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.autoflow.engine.model.AccessibilityMaskPlan
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.AccessibilityControllerPort
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.engine.spi.SettingTable
import com.meatproxy.autoflow.engine.spi.VariableReadView
import com.meatproxy.autoflow.privilege.PrivilegeRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickSettingsActionsTest {

    private fun fakeCtx(dryRun: Boolean = false) = object : ExecutionContext {
        override val automationId = "a1"
        override val runId = "r1"
        override val currentNodeId = "n1"
        override val isDryRun = dryRun
        override val triggerPayload = emptyMap<String, VariableValue>()
        override val variables = object : VariableReadView {
            override fun readBare(name: String) = TrackedValue.NULL
            override fun readScoped(scope: String, name: String) = TrackedValue.NULL
            override fun snapshotLocals() = emptyMap<String, TrackedValue>()
        }
        override fun interpolate(template: String) = InterpolatedResult(template, false)
        override fun evalExpression(expression: String) = TrackedValue.NULL
    }

    private fun recordingRouter(onCmd: (PrivilegedCommand) -> Unit): PrivilegeRouter {
        val provider = object : PrivilegeProvider {
            override val tier = PrivilegeTier.SHIZUKU
            override suspend fun isAvailable() = true
            override fun supports(command: PrivilegedCommand) = true
            override suspend fun execute(command: PrivilegedCommand): PrivilegeResult {
                onCmd(command)
                return PrivilegeResult.Success(tier, "ok")
            }
        }
        return PrivilegeRouter(setOf(provider))
    }

    @Test
    fun `ringer mode switches normal to vibrate and cycles`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val am = ctx.getSystemService(AudioManager::class.java)!!
        am.ringerMode = AudioManager.RINGER_MODE_NORMAL
        val exec = RingerModeActionExecutor(ctx)

        val res = exec.execute(buildJsonObject { put("mode", "vibrate") }, fakeCtx())
        assertTrue(res is ActionResult.Success)
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, am.ringerMode)
    }

    @Test
    fun `battery saver, dark mode, nfc, night light, hotspot, and app state dispatch typed commands`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val recorded = mutableListOf<PrivilegedCommand>()
        val router = recordingRouter { recorded.add(it) }

        assertTrue(BatterySaverActionExecutor(ctx, router).execute(buildJsonObject { put("mode", "on") }, fakeCtx()) is ActionResult.Success)
        assertTrue(DarkModeActionExecutor(ctx, router).execute(buildJsonObject { put("mode", "on") }, fakeCtx()) is ActionResult.Success)
        assertTrue(NfcControlActionExecutor(ctx, router).execute(buildJsonObject { put("mode", "off") }, fakeCtx()) is ActionResult.Success)
        assertTrue(NightLightActionExecutor(ctx, router).execute(buildJsonObject { put("mode", "on") }, fakeCtx()) is ActionResult.Success)
        assertTrue(HotspotActionExecutor(ctx, router).execute(buildJsonObject { put("mode", "on") }, fakeCtx()) is ActionResult.Success)
        assertTrue(AppStateToggleActionExecutor(ctx, router).execute(buildJsonObject {
            put("packageName", "com.example.app")
            put("appLabel", "Example")
            put("mode", "disable")
        }, fakeCtx()) is ActionResult.Success)

        assertEquals(PrivilegedCommand.WriteSystemSetting(SettingTable.GLOBAL, "low_power", "1"), recorded[0])
        assertEquals(PrivilegedCommand.SetDarkMode("on"), recorded[1])
        assertEquals(PrivilegedCommand.SetNfcEnabled(false), recorded[2])
        assertEquals(PrivilegedCommand.WriteSystemSetting(SettingTable.SECURE, "night_display_activated", "1"), recorded[3])
        assertEquals(PrivilegedCommand.SetHotspotEnabled(true), recorded[4])
        assertEquals(PrivilegedCommand.SetAppEnabled("com.example.app", false), recorded[5])
    }

    @Test
    fun `wifi, bluetooth, and rotation support mode=toggle and backward compatible booleans`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val recorded = mutableListOf<PrivilegedCommand>()
        val router = recordingRouter { recorded.add(it) }

        assertTrue(WifiControlActionExecutor(ctx, router).execute(buildJsonObject { put("mode", "toggle") }, fakeCtx()) is ActionResult.Success)
        assertTrue(WifiControlActionExecutor(ctx, router).execute(buildJsonObject { put("enabled", false) }, fakeCtx()) is ActionResult.Success)
        assertTrue(BluetoothControlActionExecutor(ctx, router).execute(buildJsonObject { put("mode", "on") }, fakeCtx()) is ActionResult.Success)
        assertTrue(RotationActionExecutor(ctx).execute(buildJsonObject { put("mode", "toggle") }, fakeCtx(dryRun = true)) is ActionResult.Success)

        assertTrue(recorded[0] is PrivilegedCommand.SetWifiEnabled)
        assertEquals(PrivilegedCommand.SetWifiEnabled(false), recorded[1])
        assertEquals(PrivilegedCommand.SetBluetoothEnabled(true), recorded[2])
    }

    @Test
    fun `system panel action delegates to AccessibilityControllerPort`() = runTest {
        var lastAction = -1
        val port = object : AccessibilityControllerPort {
            override val isServiceConnected = MutableStateFlow(true)
            override fun applyMaskPlan(plan: AccessibilityMaskPlan) = Unit
            override fun performGlobalLockScreen() = true
            override fun performGlobalAction(action: Int): Boolean {
                lastAction = action
                return true
            }
        }
        val exec = SystemPanelActionExecutor(port)
        val res = exec.execute(buildJsonObject { put("panel", "quick_settings") }, fakeCtx())
        assertTrue(res is ActionResult.Success)
        assertEquals(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, lastAction)
    }

    @Test
    fun `descriptors produce human-friendly summaries with appLabel`() {
        assertEquals("Open Spotify", LaunchAppActionDescriptor().summarize(buildJsonObject {
            put("packageName", "com.spotify.music")
            put("appLabel", "Spotify")
        }))
        assertEquals("App Info: Spotify", LaunchAppActionDescriptor().summarize(buildJsonObject {
            put("packageName", "com.spotify.music")
            put("appLabel", "Spotify")
            put("mode", "app_info")
        }))
        assertEquals("Disable Example", AppStateToggleActionDescriptor().summarize(buildJsonObject {
            put("packageName", "com.example")
            put("appLabel", "Example")
            put("mode", "disable")
        }))
        assertEquals("Toggle Wi-Fi", WifiControlDescriptor().summarize(buildJsonObject { put("mode", "toggle") }))
        assertEquals("Turn Dark Mode On", DarkModeActionDescriptor().summarize(buildJsonObject { put("mode", "on") }))
        assertEquals("Toggle DND", DndActionDescriptor().summarize(buildJsonObject { put("mode", "toggle") }))
    }

    @Test
    fun `auto sync and screen timeout execute cleanly in dry run`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(AutoSyncActionExecutor().execute(buildJsonObject { put("mode", "off") }, fakeCtx(true)) is ActionResult.Success)
        assertTrue(ScreenTimeoutActionExecutor(ctx).execute(buildJsonObject { put("seconds", 120) }, fakeCtx(true)) is ActionResult.Success)
        assertEquals("Screen timeout: 2 min", ScreenTimeoutActionDescriptor().summarize(buildJsonObject { put("seconds", 120) }))
    }
}
