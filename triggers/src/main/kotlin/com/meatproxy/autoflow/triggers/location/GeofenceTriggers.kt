package com.meatproxy.autoflow.triggers.location

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hardware-offloaded geofence trigger via Google Play Services `GeofencingClient`.
 * Zero foreground service and zero continuous GPS polling required.
 */
@Singleton
class GeofenceTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val signalBus: TriggerSignalBus
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK

    @SuppressLint("MissingPermission")
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val client = LocationServices.getGeofencingClient(context)
        val pi = PendingIntent.getBroadcast(
            context,
            9001,
            Intent(context, GeofenceBroadcastReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val fences = bindings.mapNotNull { b ->
            val lat = b.config["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lon = b.config["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val radius = (b.config["radiusMeters"]?.jsonPrimitive?.floatOrNull ?: 150f).coerceAtLeast(50f)
            val id = b.config["geofenceId"]?.jsonPrimitive?.contentOrNull ?: b.triggerId
            Geofence.Builder()
                .setRequestId(id)
                .setCircularRegion(lat, lon, radius)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(
                    Geofence.GEOFENCE_TRANSITION_ENTER or
                        Geofence.GEOFENCE_TRANSITION_EXIT or
                        Geofence.GEOFENCE_TRANSITION_DWELL
                )
                .setLoiteringDelay(60_000)
                .build()
        }

        if (fences.isNotEmpty()) {
            val req = GeofencingRequest.Builder()
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
                .addGeofences(fences)
                .build()
            runCatching { client.addGeofences(req, pi) }
        }

        awaitClose {
            if (fences.isNotEmpty()) {
                runCatching { client.removeGeofences(fences.map { it.requestId }) }
            }
        }
    }

    override suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean {
        val id = binding.config["geofenceId"]?.jsonPrimitive?.contentOrNull ?: binding.triggerId
        return id in deviceStateCache.state.value.activeGeofenceIds
    }

    companion object { const val TYPE_ID = "trigger.geofence" }
}

@Singleton
class GeofenceTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = GeofenceTriggerAdapter.TYPE_ID
    override val displayName = "Geofence Enter / Exit / Dwell"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Location"
    override val isGeofence = true
    override val requiredCapabilities = setOf(SystemCapability.LOCATION_FINE, SystemCapability.LOCATION_BACKGROUND)
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) =
        "Geofence: ${config["geofenceId"]?.jsonPrimitive?.contentOrNull ?: "unnamed"}"
}

@Singleton
class LowPowerLocationTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = "trigger.low_power_location"
    override val displayName = "Low-Power Area (Coarse + Wi-Fi)"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Location"
    override val isGeofence = true
    override val requiredCapabilities = setOf(SystemCapability.LOCATION_FINE)
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) =
        "Area: ${config["label"]?.jsonPrimitive?.contentOrNull ?: "coarse zone"}"
}

@AndroidEntryPoint
class GeofenceBroadcastReceiver : BroadcastReceiver() {
    @Inject lateinit var deviceStateCache: DeviceStateCachePort
    @Inject lateinit var signalBus: TriggerSignalBus
    @Inject lateinit var clock: Clock

    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val transition = event.geofenceTransition
        val isEnter = transition == Geofence.GEOFENCE_TRANSITION_ENTER ||
            transition == Geofence.GEOFENCE_TRANSITION_DWELL
        val transitionName = when (transition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "enter"
            Geofence.GEOFENCE_TRANSITION_DWELL -> "dwell"
            else -> "exit"
        }
        val ids = event.triggeringGeofences?.map { it.requestId }.orEmpty()
        deviceStateCache.update { snap ->
            val updated = if (isEnter) snap.activeGeofenceIds + ids else snap.activeGeofenceIds - ids.toSet()
            snap.copy(activeGeofenceIds = updated)
        }
        for (id in ids) {
            signalBus.tryEmit(
                TriggerSignal(
                    triggerTypeId = GeofenceTriggerAdapter.TYPE_ID,
                    timestampMs = clock.nowEpochMs(),
                    payload = mapOf(
                        "geofence_id" to VariableValue.Str(id),
                        "transition" to VariableValue.Str(transitionName)
                    ),
                    isStateActive = isEnter
                )
            )
        }
    }
}
