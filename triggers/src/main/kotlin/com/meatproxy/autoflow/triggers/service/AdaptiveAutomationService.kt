package com.meatproxy.autoflow.triggers.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint

/**
 * Single lightweight, adaptive Foreground Service started strictly when at least one
 * enabled automation legally requires continuous monitoring (e.g., sensors, local webhook).
 *
 * Uses `specialUse` (and dynamically ORs `connectedDevice` when BT/USB monitors are active).
 * Never uses `dataSync` to avoid Android 15's 6h/24h timeout and BOOT_COMPLETED ban.
 */
@AndroidEntryPoint
class AdaptiveAutomationService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val count = intent?.getIntExtra(EXTRA_REASON_COUNT, 1) ?: 1
        val summary = intent?.getStringExtra(EXTRA_REASONS_SUMMARY) ?: "Active automation monitor"
        val includeConnectedDevice = intent?.getBooleanExtra(EXTRA_INCLUDE_CONNECTED_DEVICE, false) == true

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("AutoFlow monitoring $count active trigger${if (count == 1) "" else "s"}")
            .setContentText(summary)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val fgsType = resolveFgsType(includeConnectedDevice)
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout reached for type=$fgsType; stopping cleanly")
        stopSelf(startId)
    }

    private fun resolveFgsType(includeConnectedDevice: Boolean): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (includeConnectedDevice) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            type
        } else if (includeConnectedDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Active Trigger Monitor",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                    description = "Shown only while an enabled automation requires live monitoring."
                }
            )
        }
    }

    companion object {
        private const val TAG = "AdaptiveAutoService"
        const val CHANNEL_ID = "autoflow_adaptive_monitor"
        const val NOTIFICATION_ID = 10_001
        const val EXTRA_REASONS_SUMMARY = "extra_reasons_summary"
        const val EXTRA_REASON_COUNT = "extra_reason_count"
        const val EXTRA_INCLUDE_CONNECTED_DEVICE = "extra_include_connected_device"
    }
}
