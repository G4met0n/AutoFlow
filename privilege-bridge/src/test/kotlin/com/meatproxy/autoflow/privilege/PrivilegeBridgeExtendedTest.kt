package com.meatproxy.autoflow.privilege

import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.engine.spi.SettingTable
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegeBridgeExtendedTest {

    @Test
    fun `quotePosixArg neutralizes shell injection payloads`() {
        assertEquals("'foo; rm -rf /'", PrivilegedCommandTranslator.quotePosixArg("foo; rm -rf /"))
        assertEquals("'a'\"'\"'b'\"'\"'c'", PrivilegedCommandTranslator.quotePosixArg("a'b'c"))
        assertEquals("'$(whoami)'", PrivilegedCommandTranslator.quotePosixArg("$(whoami)"))
        assertEquals("'`id`'", PrivilegedCommandTranslator.quotePosixArg("`id`"))
    }

    @Test
    fun `toArgv produces expected parameterized commands`() {
        val pkg = "com.meatproxy.autoflow"
        assertEquals(
            listOf("cmd", "wifi", "set-wifi-enabled", "enabled"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetWifiEnabled(true), pkg)
        )
        assertEquals(
            listOf("svc", "data", "disable"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetMobileDataEnabled(false), pkg)
        )
        assertEquals(
            listOf("cmd", "bluetooth_manager", "enable"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetBluetoothEnabled(true), pkg)
        )
        assertEquals(
            listOf("cmd", "connectivity", "airplane-mode", "enable"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetAirplaneMode(true), pkg)
        )
        assertEquals(
            listOf("settings", "put", "secure", "location_mode", "3"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetLocationMode(true), pkg)
        )
        assertEquals(
            listOf("am", "force-stop", "com.example.app"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.ForceStopPackage("com.example.app"), pkg)
        )
        assertEquals(
            listOf("input", "keyevent", "KEYCODE_SLEEP"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.LockScreen(), pkg)
        )
        assertEquals(
            listOf("settings", "put", "global", "adb_enabled", "1"),
            PrivilegedCommandTranslator.toArgv(
                PrivilegedCommand.WriteSystemSetting(SettingTable.GLOBAL, "adb_enabled", "1"),
                pkg
            )
        )
        assertEquals(
            listOf("pm", "grant", pkg, "android.permission.WRITE_SECURE_SETTINGS"),
            PrivilegedCommandTranslator.toArgv(
                PrivilegedCommand.GrantSelfPermission("android.permission.WRITE_SECURE_SETTINGS"),
                pkg
            )
        )
        assertEquals(
            listOf("ls", "-la", "/sdcard"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.ExecuteArgv(listOf("ls", "-la", "/sdcard")), pkg)
        )
        assertEquals(
            listOf("cmd", "uimode", "night", "yes"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetDarkMode("on"), pkg)
        )
        assertEquals(
            listOf("svc", "nfc", "disable"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetNfcEnabled(false), pkg)
        )
        assertEquals(
            listOf("cmd", "wifi", "stop-softap"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetHotspotEnabled(false), pkg)
        )
        assertEquals(
            listOf("pm", "disable-user", "--user", "0", "com.example.app"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetAppEnabled("com.example.app", false), pkg)
        )
        assertEquals(
            listOf("pm", "enable", "--user", "0", "com.example.app"),
            PrivilegedCommandTranslator.toArgv(PrivilegedCommand.SetAppEnabled("com.example.app", true), pkg)
        )
    }

    @Test
    fun `parseFramedOutput handles success, failure, and malformed strings`() {
        val ok = PrivilegedCommandTranslator.parseFramedOutput(PrivilegeTier.SHIZUKU, "0\u0000hello world\n\u0000")
        assertTrue(ok is PrivilegeResult.Success)
        assertEquals("hello world", (ok as PrivilegeResult.Success).stdout)

        val fail = PrivilegedCommandTranslator.parseFramedOutput(PrivilegeTier.SHIZUKU, "1\u0000\u0000permission denied\n")
        assertTrue(fail is PrivilegeResult.Failure)
        assertEquals("EXIT_1", (fail as PrivilegeResult.Failure).code)
        assertEquals("permission denied", fail.message)

        val malformed = PrivilegedCommandTranslator.parseFramedOutput(PrivilegeTier.ROOT, "bad")
        assertTrue(malformed is PrivilegeResult.Failure)
        assertEquals("EXIT_-1", (malformed as PrivilegeResult.Failure).code)
    }

    @Test
    fun `router falls back across all 6 tiers down to accessibility and user intent`() = runTest {
        fun stub(tier: PrivilegeTier, avail: Boolean, support: Boolean) = object : PrivilegeProvider {
            override val tier = tier
            override suspend fun isAvailable() = avail
            override fun supports(command: PrivilegedCommand) = support
            override suspend fun execute(command: PrivilegedCommand) =
                PrivilegeResult.Success(tier, "handled by $tier")
        }

        val router = PrivilegeRouter(
            setOf(
                stub(PrivilegeTier.SHIZUKU, avail = false, support = true),
                stub(PrivilegeTier.ROOT, avail = false, support = true),
                stub(PrivilegeTier.ADB_WIFI, avail = false, support = true),
                stub(PrivilegeTier.STANDARD_ANDROID, avail = false, support = true),
                stub(PrivilegeTier.ACCESSIBILITY_FALLBACK, avail = true, support = true),
                stub(PrivilegeTier.USER_ASSISTED_INTENT, avail = true, support = true)
            )
        )
        val lockRes = router.execute(PrivilegedCommand.LockScreen())
        assertTrue(lockRes is PrivilegeResult.Success)
        assertEquals(PrivilegeTier.ACCESSIBILITY_FALLBACK, (lockRes as PrivilegeResult.Success).providerTier)

        val wifiRouter = PrivilegeRouter(
            setOf(
                stub(PrivilegeTier.SHIZUKU, avail = false, support = true),
                stub(PrivilegeTier.ROOT, avail = false, support = true),
                stub(PrivilegeTier.ADB_WIFI, avail = false, support = true),
                stub(PrivilegeTier.STANDARD_ANDROID, avail = false, support = false),
                stub(PrivilegeTier.ACCESSIBILITY_FALLBACK, avail = true, support = false),
                stub(PrivilegeTier.USER_ASSISTED_INTENT, avail = true, support = true)
            )
        )
        val wifiRes = wifiRouter.execute(PrivilegedCommand.SetWifiEnabled(true))
        assertTrue(wifiRes is PrivilegeResult.Success)
        assertEquals(PrivilegeTier.USER_ASSISTED_INTENT, (wifiRes as PrivilegeResult.Success).providerTier)
    }
}
