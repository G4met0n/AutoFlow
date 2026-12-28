package com.meatproxy.autoflow.triggers.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.meatproxy.autoflow.triggers.DynamicTriggerManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import javax.inject.Inject

/**
 * Re-reconciles active alarms, geofences, and dynamic components after reboot
 * using `goAsync()` with a hard 7-second ceiling (zero unnecessary FGS startup).
 */
@AndroidEntryPoint
class BootCompletedReceiver : BroadcastReceiver() {
    @Inject lateinit var triggerManager: DynamicTriggerManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(HANDOFF_TIMEOUT_MS) {
                    triggerManager.reconcileNow()
                }
            } catch (e: Exception) {
                Log.w("BootReceiver", "Reconcile failed: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val HANDOFF_TIMEOUT_MS = 7_000L
    }
}

@AndroidEntryPoint
class AppUpdateReceiver : BroadcastReceiver() {
    @Inject lateinit var triggerManager: DynamicTriggerManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(HANDOFF_TIMEOUT_MS) {
                    triggerManager.reconcileNow()
                }
            } catch (e: Exception) {
                Log.w("AppUpdateReceiver", "Reconcile failed: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val HANDOFF_TIMEOUT_MS = 7_000L
    }
}
