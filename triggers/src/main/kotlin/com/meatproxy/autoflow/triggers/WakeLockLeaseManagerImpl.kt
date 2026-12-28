package com.meatproxy.autoflow.triggers

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.WakeLockLeaseManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single centralized, reference-counted PARTIAL_WAKE_LOCK manager.
 *
 * Guarantees every lease carries a bounded hard timeout (`<= 15_000 ms`) and releases
 * deterministically inside `finally`.
 */
@Singleton
class WakeLockLeaseManagerImpl @Inject constructor(
    @ApplicationContext context: Context,
    private val clock: Clock
) : WakeLockLeaseManager {

    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val wakeLock: PowerManager.WakeLock? = powerManager?.newWakeLock(
        PowerManager.PARTIAL_WAKE_LOCK,
        "AutoFlow:EngineLease"
    )?.apply {
        setReferenceCounted(false)
    }

    private val mutex = Mutex()
    private var activeLeaseCount = 0

    override suspend fun <T> withLease(
        automationId: String,
        reason: String,
        maxDurationMs: Long,
        block: suspend () -> T
    ): T {
        val boundedMs = maxDurationMs.coerceIn(MIN_LEASE_MS, WakeLockLeaseManager.HARD_MAX_LEASE_MS)
        val startNs = clock.nowNanoTime()
        acquire(boundedMs)
        return try {
            withTimeout(boundedMs) {
                block()
            }
        } finally {
            release()
            val heldMs = ((clock.nowNanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            Log.d(TAG, "Lease released for $automationId ($reason) after ${heldMs}ms")
        }
    }

    private suspend fun acquire(timeoutMs: Long) {
        mutex.withLock {
            activeLeaseCount++
            if (activeLeaseCount == 1) {
                wakeLock?.acquire(timeoutMs)
            } else if (wakeLock != null && !wakeLock.isHeld) {
                wakeLock.acquire(timeoutMs)
            }
        }
    }

    private suspend fun release() {
        mutex.withLock {
            if (activeLeaseCount > 0) activeLeaseCount--
            if (activeLeaseCount == 0 && wakeLock?.isHeld == true) {
                wakeLock.release()
            }
        }
    }

    companion object {
        private const val TAG = "WakeLockLeaseMgr"
        private const val MIN_LEASE_MS = 1_000L
    }
}
