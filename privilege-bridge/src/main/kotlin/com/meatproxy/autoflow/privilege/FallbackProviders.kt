package com.meatproxy.autoflow.privilege

import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.provider.Settings
import com.meatproxy.autoflow.engine.spi.AccessibilityControllerPort
import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local Wireless ADB discovery (`_adb-tls-pairing._tcp` / `_adb-tls-connect._tcp`)
 * and execution bridge hook. On Android 17+, requires `ACCESS_LOCAL_NETWORK`.
 */
@Singleton
class AdbWifiPrivilegeProvider @Inject constructor(
    @ApplicationContext private val context: Context
) : PrivilegeProvider {

    override val tier: PrivilegeTier = PrivilegeTier.ADB_WIFI

    private val _discoveredEndpoint = MutableStateFlow<String?>(null)
    val discoveredEndpoint: StateFlow<String?> = _discoveredEndpoint.asStateFlow()

    @Volatile var localCommandBridge: (suspend (List<String>, Long) -> Pair<Int, String>)? = null

    fun startDiscovery(): () -> Unit {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return {}
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("_adb-tls-connect")) {
                    _discoveredEndpoint.value = "${service.serviceName}@local"
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                _discoveredEndpoint.value = null
            }
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        }
        runCatching { nsd.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }
        return { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    override suspend fun isAvailable(): Boolean = localCommandBridge != null

    override fun supports(command: PrivilegedCommand): Boolean =
        localCommandBridge != null && command !is PrivilegedCommand.ExecuteUserShell

    override suspend fun execute(command: PrivilegedCommand): PrivilegeResult {
        val bridge = localCommandBridge
            ?: return PrivilegeResult.Failure(tier, "NOT_PAIRED", "Wireless ADB bridge not connected")
        val argv = PrivilegedCommandTranslator.toArgv(command, context.packageName)
            ?: return PrivilegeResult.Failure(tier, "UNSUPPORTED", "Unsupported ADB command")
        val timeout = (command as? PrivilegedCommand.ExecuteArgv)?.timeoutMs ?: 10_000L
        val (code, output) = bridge(argv, timeout)
        return if (code == 0) PrivilegeResult.Success(tier, output, 0)
        else PrivilegeResult.Failure(tier, "ADB_EXIT_$code", output)
    }
}

@Singleton
class AccessibilityFallbackProvider @Inject constructor(
    private val accessibilityController: AccessibilityControllerPort
) : PrivilegeProvider {
    override val tier: PrivilegeTier = PrivilegeTier.ACCESSIBILITY_FALLBACK

    override suspend fun isAvailable(): Boolean = accessibilityController.isServiceConnected.value

    override fun supports(command: PrivilegedCommand): Boolean = command is PrivilegedCommand.LockScreen

    override suspend fun execute(command: PrivilegedCommand): PrivilegeResult {
        return if (command is PrivilegedCommand.LockScreen && accessibilityController.performGlobalLockScreen()) {
            PrivilegeResult.Success(tier, "Screen locked via GLOBAL_ACTION_LOCK_SCREEN (biometrics preserved)")
        } else {
            PrivilegeResult.Failure(tier, "ACC_FAILED", "AccessibilityService not enabled or lock failed")
        }
    }
}

@Singleton
class UserAssistedIntentFallback @Inject constructor(
    @ApplicationContext private val context: Context
) : PrivilegeProvider {
    override val tier: PrivilegeTier = PrivilegeTier.USER_ASSISTED_INTENT

    override suspend fun isAvailable(): Boolean = true

    override fun supports(command: PrivilegedCommand): Boolean = when (command) {
        is PrivilegedCommand.SetWifiEnabled,
        is PrivilegedCommand.SetMobileDataEnabled,
        is PrivilegedCommand.SetBluetoothEnabled,
        is PrivilegedCommand.SetAirplaneMode,
        is PrivilegedCommand.SetLocationMode,
        is PrivilegedCommand.SetDarkMode,
        is PrivilegedCommand.SetNfcEnabled,
        is PrivilegedCommand.SetHotspotEnabled,
        is PrivilegedCommand.SetAppEnabled -> true
        is PrivilegedCommand.WriteSystemSetting ->
            (command.table == com.meatproxy.autoflow.engine.spi.SettingTable.GLOBAL && command.key == "low_power") ||
                (command.table == com.meatproxy.autoflow.engine.spi.SettingTable.SECURE && command.key == "night_display_activated")
        else -> false
    }

    override suspend fun execute(command: PrivilegedCommand): PrivilegeResult {
        val intent = when (command) {
            is PrivilegedCommand.SetWifiEnabled -> Intent(Settings.Panel.ACTION_WIFI)
            is PrivilegedCommand.SetMobileDataEnabled -> Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            is PrivilegedCommand.SetBluetoothEnabled -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            is PrivilegedCommand.SetAirplaneMode -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            is PrivilegedCommand.SetLocationMode -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            is PrivilegedCommand.SetDarkMode -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            is PrivilegedCommand.SetNfcEnabled -> Intent(Settings.ACTION_NFC_SETTINGS)
            is PrivilegedCommand.SetHotspotEnabled -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            is PrivilegedCommand.SetAppEnabled -> Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:${command.packageName}")
            )
            is PrivilegedCommand.WriteSystemSetting -> when {
                command.table == com.meatproxy.autoflow.engine.spi.SettingTable.GLOBAL && command.key == "low_power" ->
                    Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                command.table == com.meatproxy.autoflow.engine.spi.SettingTable.SECURE && command.key == "night_display_activated" ->
                    Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS)
                else -> return PrivilegeResult.Failure(tier, "UNSUPPORTED", "No settings panel for command")
            }
            else -> return PrivilegeResult.Failure(tier, "UNSUPPORTED", "No settings panel for command")
        }
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            PrivilegeResult.Success(tier, "Opened user-assisted panel: ${intent.action}")
        }.getOrElse {
            PrivilegeResult.Failure(tier, "INTENT_FAILED", it.message ?: "Unable to open settings panel")
        }
    }
}

@Singleton
class PermissionBootstrapper @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PrivilegeRouter
) {
    suspend fun grantWriteSecureSettings(): PrivilegeResult =
        router.execute(PrivilegedCommand.GrantSelfPermission("android.permission.WRITE_SECURE_SETTINGS"))

    fun manualAdbCommand(): String =
        "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
}
