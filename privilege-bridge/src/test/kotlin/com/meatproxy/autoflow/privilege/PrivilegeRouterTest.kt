package com.meatproxy.autoflow.privilege

import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegeRouterTest {

    private class FakeProvider(
        override val tier: PrivilegeTier,
        private val available: Boolean,
        private val supported: Boolean,
        private val fail: Boolean = false
    ) : PrivilegeProvider {
        override suspend fun isAvailable(): Boolean = available
        override fun supports(command: PrivilegedCommand): Boolean = supported
        override suspend fun execute(command: PrivilegedCommand): PrivilegeResult =
            if (fail) PrivilegeResult.Failure(tier, "FAIL", "boom")
            else PrivilegeResult.Success(tier, "ok")
    }

    @Test
    fun `selects highest ranked available provider supporting command`() = runTest {
        val router = PrivilegeRouter(
            setOf(
                FakeProvider(PrivilegeTier.STANDARD_ANDROID, available = true, supported = true),
                FakeProvider(PrivilegeTier.SHIZUKU, available = false, supported = true),
                FakeProvider(PrivilegeTier.ADB_WIFI, available = true, supported = true),
                FakeProvider(PrivilegeTier.ROOT, available = true, supported = false)
            )
        )
        val res = router.execute(PrivilegedCommand.SetWifiEnabled(true))
        assertTrue(res is PrivilegeResult.Success)
        assertEquals(PrivilegeTier.ADB_WIFI, (res as PrivilegeResult.Success).providerTier)
    }

    @Test
    fun `falls back to lower tier when higher provider fails`() = runTest {
        val router = PrivilegeRouter(
            setOf(
                FakeProvider(PrivilegeTier.SHIZUKU, available = true, supported = true, fail = true),
                FakeProvider(PrivilegeTier.STANDARD_ANDROID, available = true, supported = true, fail = false)
            )
        )
        val res = router.execute(PrivilegedCommand.SetLocationMode(true))
        assertTrue(res is PrivilegeResult.Success)
        assertEquals(PrivilegeTier.STANDARD_ANDROID, (res as PrivilegeResult.Success).providerTier)
    }

    @Test
    fun `returns UNAVAILABLE when no provider supports command`() = runTest {
        val router = PrivilegeRouter(
            setOf(FakeProvider(PrivilegeTier.STANDARD_ANDROID, available = true, supported = false))
        )
        val res = router.execute(PrivilegedCommand.ForceStopPackage("com.example"))
        assertTrue(res is PrivilegeResult.Failure)
        assertEquals(PrivilegeTier.UNAVAILABLE, (res as PrivilegeResult.Failure).providerTier)
    }
}
