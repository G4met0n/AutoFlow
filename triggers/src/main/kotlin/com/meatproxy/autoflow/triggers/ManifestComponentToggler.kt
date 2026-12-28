package com.meatproxy.autoflow.triggers

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Idempotently enables/disables manifest-declared BroadcastReceivers and Activities
 * using `DONT_KILL_APP` so unused OS entry points add zero wakeup overhead.
 */
@Singleton
class ManifestComponentToggler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val pm: PackageManager = context.packageManager

    fun setEnabled(componentClassName: String, enabled: Boolean) {
        val component = ComponentName(context, componentClassName)
        val desired = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (pm.getComponentEnabledSetting(component) != desired) {
            pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP)
        }
    }

    fun isEnabled(componentClassName: String): Boolean {
        val component = ComponentName(context, componentClassName)
        val state = pm.getComponentEnabledSetting(component)
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    }
}
