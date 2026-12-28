package com.meatproxy.autoflow.triggers.network

import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.engine.spi.WebhookEndpointConfig
import com.meatproxy.autoflow.engine.spi.WebhookServerPort
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-demand embedded Ktor CIO local HTTP webhook server.
 * Starts ONLY when at least one `trigger.webhook` rule is active; shuts down cleanly when none remain.
 */
@Singleton
class LocalWebhookServerManager @Inject constructor(
    private val clock: Clock
) : WebhookServerPort {
    private val mutex = Mutex()
    private val servers = ConcurrentHashMap<Int, EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>>()
    private val _running = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _running.asStateFlow()

    private val _events = MutableSharedFlow<TriggerSignal>(extraBufferCapacity = 64)
    val events: Flow<TriggerSignal> = _events

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile private var activeEndpoints: List<WebhookEndpointConfig> = emptyList()

    override suspend fun reconcileEndpoints(endpoints: List<WebhookEndpointConfig>) {
        mutex.withLock {
            activeEndpoints = endpoints
            val neededPorts = endpoints.map { it.port }.toSet()

            // Stop servers on ports no longer referenced
            val stalePorts = servers.keys - neededPorts
            for (port in stalePorts) {
                servers.remove(port)?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000)
            }

            // Start servers on newly requested ports
            for (port in neededPorts) {
                if (servers.containsKey(port)) continue
                val server = embeddedServer(CIO, port = port, host = "0.0.0.0") {
                    routing {
                        route("{...}") {
                            handle {
                                val method = call.request.httpMethod.value.uppercase()
                                val reqPath = call.request.path()
                                val matching = activeEndpoints.filter { ep ->
                                    ep.port == port &&
                                        ep.path == reqPath &&
                                        (ep.method.equals("ANY", true) || ep.method.equals(method, true))
                                }
                                if (matching.isEmpty()) {
                                    call.respondText("Not Found", status = HttpStatusCode.NotFound)
                                    return@handle
                                }
                                val authHeader = call.request.headers["Authorization"]
                                val bodyText = runCatching { call.receiveText() }.getOrDefault("")
                                val parsedJson = runCatching {
                                    VariableValue.fromJsonElement(json.parseToJsonElement(bodyText))
                                }.getOrDefault(VariableValue.Null)

                                val queryObj = VariableValue.Obj(
                                    call.request.queryParameters.entries().associate { (k, v) ->
                                        k to VariableValue.Str(v.joinToString(","))
                                    }
                                )
                                var accepted = 0
                                for (ep in matching) {
                                    if (!ep.authToken.isNullOrBlank() && authHeader != "Bearer ${ep.authToken}") {
                                        continue
                                    }
                                    accepted++
                                    _events.tryEmit(
                                        TriggerSignal(
                                            triggerTypeId = WebhookTriggerAdapter.TYPE_ID,
                                            triggerId = ep.triggerId,
                                            automationIdHint = ep.automationId,
                                            timestampMs = clock.nowEpochMs(),
                                            payload = mapOf(
                                                "method" to VariableValue.Str(method),
                                                "path" to VariableValue.Str(reqPath),
                                                "body" to VariableValue.Str(bodyText),
                                                "json" to parsedJson,
                                                "query" to queryObj
                                            )
                                        )
                                    )
                                }
                                if (accepted == 0) {
                                    call.respondText("Unauthorized", status = HttpStatusCode.Unauthorized)
                                } else {
                                    call.respondText("""{"ok":true,"matched":$accepted}""", status = HttpStatusCode.OK)
                                }
                            }
                        }
                    }
                }
                server.start(wait = false)
                servers[port] = server
            }
            _running.value = servers.isNotEmpty()
        }
    }
}

@Singleton
class WebhookTriggerAdapter @Inject constructor(
    private val serverManager: LocalWebhookServerManager
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val configs = bindings.map { b ->
            WebhookEndpointConfig(
                automationId = b.automationId,
                triggerId = b.triggerId,
                port = b.config["port"]?.jsonPrimitive?.intOrNull ?: 8765,
                path = b.config["path"]?.jsonPrimitive?.contentOrNull?.ifBlank { "/hook" } ?: "/hook",
                method = b.config["method"]?.jsonPrimitive?.contentOrNull ?: "POST",
                authToken = b.config["authToken"]?.jsonPrimitive?.contentOrNull
            )
        }
        try {
            serverManager.reconcileEndpoints(configs)
            serverManager.events.collect { trySend(it) }
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                serverManager.reconcileEndpoints(emptyList())
            }
        }
        awaitClose { }
    }

    companion object { const val TYPE_ID = "trigger.webhook" }
}

@Singleton
class WebhookTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = WebhookTriggerAdapter.TYPE_ID
    override val displayName = "Local HTTP Webhook"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Networking"
    override val requiredCapabilities = setOf(SystemCapability.LOCAL_NETWORK)
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Local HTTP webhook server"
    override fun summarize(config: JsonObject) =
        ":${config["port"]?.jsonPrimitive?.intOrNull ?: 8765}${config["path"]?.jsonPrimitive?.contentOrNull ?: "/hook"}"
}

/**
 * Shared MQTT connection pool keyed by broker URI so multiple MQTT triggers reuse a single TCP socket.
 */
@Singleton
class MqttTriggerAdapter @Inject constructor(
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val byBroker = bindings.groupBy {
            it.config["brokerUri"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        }.filterKeys { it.isNotBlank() }

        val clients = mutableListOf<MqttClient>()
        for ((brokerUri, brokerBindings) in byBroker) {
            runCatching {
                val client = MqttClient(brokerUri, "autoflow_sub_${UUID.randomUUID().toString().take(8)}", MemoryPersistence())
                client.setCallback(object : MqttCallback {
                    override fun connectionLost(cause: Throwable?) = Unit
                    override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
                    override fun messageArrived(topic: String, message: MqttMessage) {
                        val payloadStr = String(message.payload, Charsets.UTF_8)
                        for (b in brokerBindings) {
                            val subscribed = b.config["topic"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (mqttTopicMatches(subscribed, topic)) {
                                trySend(
                                    TriggerSignal(
                                        triggerTypeId = TYPE_ID,
                                        triggerId = b.triggerId,
                                        automationIdHint = b.automationId,
                                        timestampMs = clock.nowEpochMs(),
                                        payload = mapOf(
                                            "topic" to VariableValue.Str(topic),
                                            "payload" to VariableValue.Str(payloadStr)
                                        )
                                    )
                                )
                            }
                        }
                    }
                })
                val opts = MqttConnectOptions().apply {
                    isAutomaticReconnect = true
                    isCleanSession = true
                    keepAliveInterval = 60
                }
                client.connect(opts)
                brokerBindings.mapNotNull { it.config["topic"]?.jsonPrimitive?.contentOrNull }.toSet().forEach { topic ->
                    client.subscribe(topic, 0)
                }
                clients.add(client)
            }
        }

        awaitClose {
            clients.forEach { c ->
                runCatching { c.disconnect(1_000L) }
                runCatching { c.close() }
            }
        }
    }

    companion object {
        const val TYPE_ID = "trigger.mqtt"

        fun mqttTopicMatches(filter: String, topic: String): Boolean {
            if (filter.isEmpty()) return false
            if (filter == "#") return true
            if (filter == topic) return true
            val filterLevels = filter.split('/')
            val topicLevels = topic.split('/')
            for (i in filterLevels.indices) {
                val f = filterLevels[i]
                if (f == "#") return true
                if (i >= topicLevels.size) return false
                if (f != "+" && f != topicLevels[i]) return false
            }
            return filterLevels.size == topicLevels.size
        }
    }
}

@Singleton
class MqttTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = MqttTriggerAdapter.TYPE_ID
    override val displayName = "MQTT Message"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "IoT"
    override val requiredCapabilities = setOf(SystemCapability.LOCAL_NETWORK)
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Shared MQTT subscriber socket"
    override fun summarize(config: JsonObject) =
        "MQTT: ${config["topic"]?.jsonPrimitive?.contentOrNull ?: "?"}"
}
