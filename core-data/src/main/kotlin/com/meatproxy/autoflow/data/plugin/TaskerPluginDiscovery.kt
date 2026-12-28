package com.meatproxy.autoflow.data.plugin

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.meatproxy.autoflow.engine.plugin.TaskerPluginContract
import com.meatproxy.autoflow.engine.spi.TaskerPluginCatalogPort
import com.meatproxy.autoflow.engine.spi.TaskerPluginInfo
import com.meatproxy.autoflow.engine.spi.TaskerPluginKind
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Discovers installed third-party Locale / Tasker plugins by querying intent activities
 * declared in `<queries>` (`EDIT_SETTING`, `EDIT_CONDITION`, `ACTION_EDIT_EVENT`).
 */
@Singleton
class TaskerPluginDiscovery @Inject constructor(
    @ApplicationContext private val context: Context
) : TaskerPluginCatalogPort {

    override fun discoverPlugins(kind: TaskerPluginKind): List<TaskerPluginInfo> {
        val action = when (kind) {
            TaskerPluginKind.SETTING -> TaskerPluginContract.ACTION_EDIT_SETTING
            TaskerPluginKind.CONDITION -> TaskerPluginContract.ACTION_EDIT_CONDITION
            TaskerPluginKind.EVENT -> TaskerPluginContract.ACTION_EDIT_EVENT
        }
        val intent = Intent(action)
        val pm = context.packageManager
        val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return resolves.mapNotNull { info ->
            val act = info.activityInfo ?: return@mapNotNull null
            TaskerPluginInfo(
                packageName = act.packageName,
                activityClassName = act.name,
                label = info.loadLabel(pm).toString().ifBlank { act.name.substringAfterLast('.') },
                kind = kind
            )
        }.sortedBy { it.label.lowercase() }
    }
}
