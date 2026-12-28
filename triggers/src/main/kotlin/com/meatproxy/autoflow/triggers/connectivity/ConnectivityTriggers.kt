package com.meatproxy.autoflow.triggers.connectivity

import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.DeviceStateCachePort
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.triggers.device.TriggerSignalBus
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WifiTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm == null) {
            awaitClose { }
            return@callbackFlow
        }
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val ssid = extractSsid(cm.getNetworkCapabilities(network))
                deviceStateCache.update { it.copy(wifiConnected = true, wifiSsid = ssid) }
                emitForBindings(bindings, connected = true, ssid = ssid)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val ssid = extractSsid(caps)
                deviceStateCache.update { it.copy(wifiConnected = true, wifiSsid = ssid) }
            }

            override fun onLost(network: Network) {
                deviceStateCache.update { it.copy(wifiConnected = false, wifiSsid = null) }
                emitForBindings(bindings, connected = false, ssid = null)
            }

            private fun emitForBindings(list: List<ActiveTriggerBinding>, connected: Boolean, ssid: String?) {
                for (b in list) {
                    val ssidFilter = b.config["ssid"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
                    val matched = (ssidFilter == null || ssid?.trim('"').equals(ssidFilter.trim('"'), ignoreCase = true)) && connected
                    trySend(
                        TriggerSignal(
                            triggerTypeId = TYPE_ID,
                            triggerId = b.triggerId,
                            automationIdHint = b.automationId,
                            timestampMs = clock.nowEpochMs(),
                            payload = mapOf(
                                "connected" to VariableValue.Bool(connected),
                                "ssid" to (ssid?.let(VariableValue::Str) ?: VariableValue.Null)
                            ),
                            isStateActive = matched
                        )
                    )
                }
            }
        }
        cm.registerNetworkCallback(req, callback)
        awaitClose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }

    override suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean {
        val snap = deviceStateCache.state.value
        val filter = binding.config["ssid"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        return snap.wifiConnected && (filter == null || snap.wifiSsid?.trim('"').equals(filter.trim('"'), ignoreCase = true))
    }

    private fun extractSsid(caps: NetworkCapabilities?): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = caps?.transportInfo as? WifiInfo
            val ssid = info?.ssid?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
            return ssid?.trim('"')
        }
        return null
    }

    companion object { const val TYPE_ID = "trigger.wifi" }
}

@Singleton
class WifiTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = WifiTriggerAdapter.TYPE_ID
    override val displayName = "Wi-Fi State / SSID"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Connectivity"
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) =
        config["ssid"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { "Wi-Fi: $it" } ?: "Wi-Fi changed"
}

@Singleton
class CellNetworkTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm == null) {
            awaitClose { }
            return@callbackFlow
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                    else -> "OTHER"
                }
                deviceStateCache.update { it.copy(networkType = type) }
                for (b in bindings) {
                    val expected = b.config["networkType"]?.jsonPrimitive?.contentOrNull?.uppercase()
                    trySend(
                        TriggerSignal(
                            triggerTypeId = TYPE_ID,
                            triggerId = b.triggerId,
                            automationIdHint = b.automationId,
                            timestampMs = clock.nowEpochMs(),
                            payload = mapOf("network_type" to VariableValue.Str(type)),
                            isStateActive = expected == null || expected == type
                        )
                    )
                }
            }

            override fun onLost(network: Network) {
                deviceStateCache.update { it.copy(networkType = "NONE") }
            }
        }
        cm.registerDefaultNetworkCallback(callback)
        awaitClose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }

    companion object { const val TYPE_ID = "trigger.network_type" }
}

@Singleton
class CellNetworkTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = CellNetworkTriggerAdapter.TYPE_ID
    override val displayName = "Network / Cell Type"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Connectivity"
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) =
        "Network: ${config["networkType"]?.jsonPrimitive?.contentOrNull ?: "any"}"
}

@Singleton
class BluetoothTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_CONNECTED_DEVICE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val connected = when (intent.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> true
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
                    else -> return
                }
                @Suppress("DEPRECATION")
                val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val address = dev?.address.orEmpty()
                val name = runCatching { dev?.name }.getOrNull().orEmpty()
                val token = name.ifBlank { address }

                deviceStateCache.update { snap ->
                    val next = if (connected && token.isNotBlank()) snap.bluetoothDevices + token
                    else snap.bluetoothDevices - token
                    snap.copy(bluetoothDevices = next)
                }

                for (b in bindings) {
                    val filter = b.config["device"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
                    val devMatch = filter == null || name.equals(filter, true) || address.equals(filter, true)
                    if (devMatch) {
                        trySend(
                            TriggerSignal(
                                triggerTypeId = TYPE_ID,
                                triggerId = b.triggerId,
                                automationIdHint = b.automationId,
                                timestampMs = clock.nowEpochMs(),
                                payload = mapOf(
                                    "connected" to VariableValue.Bool(connected),
                                    "name" to VariableValue.Str(name),
                                    "address" to VariableValue.Str(address)
                                ),
                                isStateActive = connected
                            )
                        )
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }

    override suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean {
        val filter = binding.config["device"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        val devices = deviceStateCache.state.value.bluetoothDevices
        return if (filter == null) devices.isNotEmpty() else devices.any { it.equals(filter, true) }
    }

    companion object { const val TYPE_ID = "trigger.bluetooth" }
}

@Singleton
class BluetoothTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = BluetoothTriggerAdapter.TYPE_ID
    override val displayName = "Bluetooth Device"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Connectivity"
    override val requiredCapabilities = setOf(SystemCapability.BLUETOOTH_CONNECT)
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_CONNECTED_DEVICE
    override val fgsDescription = "Bluetooth connection monitor"
    override fun summarize(config: JsonObject) =
        config["device"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { "BT: $it" } ?: "Bluetooth event"
}

@Singleton
class AirplaneModeTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_AIRPLANE_MODE_CHANGED) return
                val enabled = intent.getBooleanExtra("state", false)
                deviceStateCache.update { it.copy(airplaneMode = enabled) }
                for (b in bindings) {
                    val expect = b.config["enabled"]?.jsonPrimitive?.booleanOrNull
                    trySend(
                        TriggerSignal(
                            triggerTypeId = TYPE_ID,
                            triggerId = b.triggerId,
                            automationIdHint = b.automationId,
                            timestampMs = clock.nowEpochMs(),
                            payload = mapOf("enabled" to VariableValue.Bool(enabled)),
                            isStateActive = if (expect == null) enabled else enabled == expect
                        )
                    )
                }
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }

    companion object { const val TYPE_ID = "trigger.airplane_mode" }
}

@Singleton
class AirplaneModeTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = AirplaneModeTriggerAdapter.TYPE_ID
    override val displayName = "Airplane Mode"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Connectivity"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Airplane mode listener"
    override fun summarize(config: JsonObject) = "Airplane mode changed"
}

@Singleton
class NfcTriggerAdapter @Inject constructor(
    private val signalBus: TriggerSignalBus
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> =
        signalBus.signals.filter { it.triggerTypeId == TYPE_ID }

    companion object {
        const val TYPE_ID = "trigger.nfc"
        const val COMPONENT_CLASS = "com.meatproxy.autoflow.triggers.connectivity.NfcTriggerActivity"
    }
}

@Singleton
class NfcTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = NfcTriggerAdapter.TYPE_ID
    override val displayName = "NFC Tag Scanned"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Connectivity"
    override val requiredCapabilities = setOf(SystemCapability.NFC)
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER
    override val manifestComponentName = NfcTriggerAdapter.COMPONENT_CLASS
    override fun summarize(config: JsonObject) =
        config["tagId"]?.jsonPrimitive?.contentOrNull?.let { "NFC: $it" } ?: "Any NFC tag"
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface NfcTriggerEntryPoint {
    fun signalBus(): TriggerSignalBus
    fun clock(): Clock
}

/** Manifest-toggled translucent Activity receiving NFC tags only when an NFC macro is enabled. */
class NfcTriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(applicationContext, NfcTriggerEntryPoint::class.java)
        val tagBytes = intent.getByteArrayExtra(NfcAdapter.EXTRA_ID)
        val tagHex = tagBytes?.joinToString(":") { "%02X".format(it) }.orEmpty()
        ep.signalBus().tryEmit(
            TriggerSignal(
                triggerTypeId = NfcTriggerAdapter.TYPE_ID,
                timestampMs = ep.clock().nowEpochMs(),
                payload = mapOf("tag_id" to VariableValue.Str(tagHex))
            )
        )
        finish()
    }
}
