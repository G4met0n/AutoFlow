package com.meatproxy.autoflow.data.prefs

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.meatproxy.autoflow.engine.spi.InstalledAppCatalogPort
import com.meatproxy.autoflow.engine.spi.InstalledAppInfo
import com.meatproxy.autoflow.engine.spi.UiMode
import com.meatproxy.autoflow.engine.spi.UiPreferencesPort
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SharedPreferences-backed UI mode preference.
 * Defaults to [UiMode.GUIDED] so newcomers get the step-by-step builder immediately,
 * while power users can toggle to [UiMode.LEGACY] anytime in Settings.
 */
@Singleton
class SharedPrefsUiPreferences @Inject constructor(
    @ApplicationContext context: Context
) : UiPreferencesPort {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _uiMode = MutableStateFlow(readStoredMode())
    override val uiMode: StateFlow<UiMode> = _uiMode.asStateFlow()

    override fun setUiMode(mode: UiMode) {
        prefs.edit().putString(KEY_UI_MODE, mode.name).apply()
        _uiMode.value = mode
    }

    private fun readStoredMode(): UiMode {
        val raw = prefs.getString(KEY_UI_MODE, null)
        return UiMode.entries.firstOrNull { it.name == raw } ?: UiMode.GUIDED
    }

    companion object {
        const val PREFS_NAME = "autoflow_ui_prefs"
        const val KEY_UI_MODE = "ui_mode"
    }
}

/**
 * Queries launchable installed applications via `PackageManager` (declared in `<queries>`).
 * Deduplicates by package name and sorts alphabetically by display label.
 */
@Singleton
class AndroidInstalledAppCatalog @Inject constructor(
    @ApplicationContext private val context: Context
) : InstalledAppCatalogPort {

    override suspend fun listLaunchableApps(includeSystem: Boolean): List<InstalledAppInfo> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            val seen = HashSet<String>()
            resolves.mapNotNull { info ->
                val act = info.activityInfo ?: return@mapNotNull null
                val pkg = act.packageName ?: return@mapNotNull null
                if (!seen.add(pkg)) return@mapNotNull null
                val appInfo = act.applicationInfo
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                if (!includeSystem && isSystem) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }
                    .getOrNull()
                    ?.takeIf(String::isNotBlank)
                    ?: pkg
                InstalledAppInfo(
                    packageName = pkg,
                    label = label,
                    isSystemApp = isSystem,
                    isEnabled = appInfo.enabled
                )
            }.sortedBy { it.label.lowercase() }
        }
}
