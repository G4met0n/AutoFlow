package com.meatproxy.autoflow.actions

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.meatproxy.autoflow.engine.expr.BuiltinFunctions
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HttpRequestActionExecutor @Inject constructor() : ActionExecutor {
    override val typeId: String = TYPE_ID

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult = withContext(Dispatchers.IO) {
        val method = (config["method"]?.jsonPrimitive?.contentOrNull ?: "GET").uppercase()
        val urlInterp = ctx.interpolate(config["url"]?.jsonPrimitive?.contentOrNull.orEmpty())
        if (urlInterp.text.isBlank()) return@withContext ActionResult.Failure("BAD_CONFIG", "Missing 'url'")

        val bodyRaw = config["body"]?.jsonPrimitive?.contentOrNull
        val bodyInterp = bodyRaw?.let(ctx::interpolate)
        val contentType = config["contentType"]?.jsonPrimitive?.contentOrNull ?: "application/json"
        var hasSecret = urlInterp.containsSecret || (bodyInterp?.containsSecret == true)

        if (ctx.isDryRun) return@withContext ActionResult.Success(summary = "dry-run $method ${urlInterp.text}", containsSecret = hasSecret)

        return@withContext try {
            val reqBody = when (method) {
                "GET", "HEAD" -> null
                else -> (bodyInterp?.text.orEmpty()).toRequestBody(contentType.toMediaTypeOrNull())
            }
            val builder = Request.Builder().url(urlInterp.text).method(method, reqBody)
            config["headers"]?.jsonObject?.forEach { (k, v) ->
                val hv = ctx.interpolate(v.jsonPrimitive.content)
                if (hv.containsSecret) hasSecret = true
                builder.addHeader(k, hv.text)
            }
            client.newCall(builder.build()).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                val parsedJson = runCatching {
                    VariableValue.fromJsonElement(json.parseToJsonElement(respBody))
                }.getOrDefault(VariableValue.Null)

                val extractPath = config["jsonPath"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
                val extracted = if (extractPath != null && parsedJson !is VariableValue.Null) {
                    BuiltinFunctions.evaluateJsonPath(parsedJson, extractPath)
                } else {
                    VariableValue.Null
                }

                val headersMap = resp.headers.toMultimap().mapValues { (_, list) ->
                    VariableValue.Str(list.joinToString(", "))
                }
                val resultObj = VariableValue.Obj(
                    mapOf(
                        "status" to VariableValue.IntVal(resp.code.toLong()),
                        "ok" to VariableValue.Bool(resp.isSuccessful),
                        "body" to VariableValue.Str(respBody),
                        "json" to parsedJson,
                        "extracted" to extracted,
                        "headers" to VariableValue.Obj(headersMap)
                    )
                )
                ActionResult.Success(resultObj, "HTTP $method -> ${resp.code}", containsSecret = hasSecret)
            }
        } catch (e: Exception) {
            ActionResult.Failure("HTTP_ERROR", e.message ?: "HTTP request failed")
        }
    }

    companion object { const val TYPE_ID = "action.http" }
}

@Singleton class HttpRequestDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = HttpRequestActionExecutor.TYPE_ID
    override val displayName = "HTTP / REST Request"
    override val kind = BlockKind.ACTION
    override val category = "Networking"
    override fun summarize(config: JsonObject) =
        "${config["method"]?.jsonPrimitive?.contentOrNull ?: "GET"} ${config["url"]?.jsonPrimitive?.contentOrNull?.take(28) ?: "?"}"
}

@Singleton
class MqttPublishActionExecutor @Inject constructor() : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult = withContext(Dispatchers.IO) {
        val broker = ctx.interpolate(config["brokerUri"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val topic = ctx.interpolate(config["topic"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val payload = ctx.interpolate(config["payload"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val usernameInterp = config["username"]?.jsonPrimitive?.contentOrNull?.let(ctx::interpolate)
        val passwordInterp = config["password"]?.jsonPrimitive?.contentOrNull?.let(ctx::interpolate)
        val hasSecret = broker.containsSecret || topic.containsSecret || payload.containsSecret ||
            (usernameInterp?.containsSecret == true) || (passwordInterp?.containsSecret == true)
        val qos = (config["qos"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 2)
        if (broker.text.isBlank() || topic.text.isBlank()) {
            return@withContext ActionResult.Failure("BAD_CONFIG", "Missing brokerUri or topic")
        }
        if (ctx.isDryRun) return@withContext ActionResult.Success(summary = "dry-run mqtt publish ${topic.text}", containsSecret = hasSecret)

        return@withContext try {
            val client = MqttClient(broker.text, "autoflow_pub_${UUID.randomUUID().toString().take(8)}", MemoryPersistence())
            val opts = MqttConnectOptions().apply {
                isCleanSession = true
                connectionTimeout = 10
                usernameInterp?.let { userName = it.text }
                passwordInterp?.let { password = it.text.toCharArray() }
            }
            client.connect(opts)
            try {
                client.publish(topic.text, MqttMessage(payload.text.toByteArray()).apply { this.qos = qos })
            } finally {
                runCatching { client.disconnect(2_000L) }
                runCatching { client.close() }
            }
            ActionResult.Success(VariableValue.Bool(true), "Published to ${topic.text}", containsSecret = hasSecret)
        } catch (e: Exception) {
            ActionResult.Failure("MQTT_ERROR", e.message ?: "MQTT publish failed")
        }
    }

    companion object { const val TYPE_ID = "action.mqtt_publish" }
}

@Singleton class MqttPublishDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = MqttPublishActionExecutor.TYPE_ID
    override val displayName = "MQTT Publish"
    override val kind = BlockKind.ACTION
    override val category = "IoT"
    override val requiredCapabilities = setOf(SystemCapability.LOCAL_NETWORK)
    override fun summarize(config: JsonObject) = "MQTT -> ${config["topic"]?.jsonPrimitive?.contentOrNull ?: "?"}"
}

@Singleton
class SshCommandActionExecutor @Inject constructor() : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult = withContext(Dispatchers.IO) {
        val host = ctx.interpolate(config["host"]?.jsonPrimitive?.contentOrNull.orEmpty()).text
        val port = config["port"]?.jsonPrimitive?.intOrNull ?: 22
        val username = ctx.interpolate(config["username"]?.jsonPrimitive?.contentOrNull.orEmpty()).text
        val passwordInterp = config["password"]?.jsonPrimitive?.contentOrNull?.let(ctx::interpolate)
        val privateKeyInterp = config["privateKey"]?.jsonPrimitive?.contentOrNull?.let(ctx::interpolate)
        val command = ctx.interpolate(config["command"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val hasSecret = command.containsSecret ||
            (passwordInterp?.containsSecret == true) ||
            (privateKeyInterp?.containsSecret == true)
        val timeoutMs = (config["timeoutMs"]?.jsonPrimitive?.longOrNull ?: 15_000L).toInt()

        if (host.isBlank() || username.isBlank() || command.text.isBlank()) {
            return@withContext ActionResult.Failure("BAD_CONFIG", "Missing host, username, or command")
        }
        if (ctx.isDryRun) return@withContext ActionResult.Success(summary = "dry-run ssh $host", containsSecret = hasSecret)

        val jsch = JSch()
        if (privateKeyInterp != null && privateKeyInterp.text.isNotBlank()) {
            jsch.addIdentity("autoflow_key", privateKeyInterp.text.toByteArray(), null, null)
        }
        val session = jsch.getSession(username, host, port)
        return@withContext try {
            if (passwordInterp != null && passwordInterp.text.isNotBlank()) session.setPassword(passwordInterp.text)
            session.setConfig("StrictHostKeyChecking", "no")
            session.connect(timeoutMs)
            val channel = session.openChannel("exec") as ChannelExec
            channel.setCommand(command.text)
            val outBuf = ByteArrayOutputStream()
            val errBuf = ByteArrayOutputStream()
            channel.outputStream = null
            channel.setErrStream(errBuf)
            val inp = channel.inputStream
            channel.connect(timeoutMs)
            inp.copyTo(outBuf)
            val exitStatus = channel.exitStatus
            channel.disconnect()
            ActionResult.Success(
                output = VariableValue.Obj(
                    mapOf(
                        "stdout" to VariableValue.Str(outBuf.toString("UTF-8").trim()),
                        "stderr" to VariableValue.Str(errBuf.toString("UTF-8").trim()),
                        "exitCode" to VariableValue.IntVal(exitStatus.toLong())
                    )
                ),
                summary = "SSH $host exit=$exitStatus",
                containsSecret = hasSecret
            )
        } catch (e: Exception) {
            ActionResult.Failure("SSH_ERROR", e.message ?: "SSH execution failed")
        } finally {
            runCatching { session.disconnect() }
        }
    }

    companion object { const val TYPE_ID = "action.ssh" }
}

@Singleton class SshCommandDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = SshCommandActionExecutor.TYPE_ID
    override val displayName = "SSH Command"
    override val kind = BlockKind.ACTION
    override val category = "Networking"
    override val requiredCapabilities = setOf(SystemCapability.LOCAL_NETWORK)
    override fun summarize(config: JsonObject) = "SSH ${config["host"]?.jsonPrimitive?.contentOrNull ?: "?"}"
}

@Singleton
class WakeOnLanActionExecutor @Inject constructor() : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult = withContext(Dispatchers.IO) {
        val macStr = ctx.interpolate(config["mac"]?.jsonPrimitive?.contentOrNull.orEmpty()).text
        val broadcastIp = config["broadcast"]?.jsonPrimitive?.contentOrNull ?: "255.255.255.255"
        val port = config["port"]?.jsonPrimitive?.intOrNull ?: 9
        val packetBytes = try {
            buildMagicPacket(macStr)
        } catch (e: IllegalArgumentException) {
            return@withContext ActionResult.Failure("BAD_MAC", e.message ?: "Invalid MAC address")
        }
        if (ctx.isDryRun) return@withContext ActionResult.Success(summary = "dry-run WoL $macStr")
        return@withContext try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val packet = DatagramPacket(packetBytes, packetBytes.size, InetAddress.getByName(broadcastIp), port)
                socket.send(packet)
            }
            ActionResult.Success(VariableValue.Bool(true), "Sent WoL packet to $macStr")
        } catch (e: Exception) {
            ActionResult.Failure("WOL_ERROR", e.message ?: "WoL send failed")
        }
    }

    companion object {
        const val TYPE_ID = "action.wol"

        fun buildMagicPacket(macAddress: String): ByteArray {
            val clean = macAddress.trim().replace(":", "").replace("-", "").replace(".", "")
            require(clean.length == 12 && clean.all { it.digitToIntOrNull(16) != null }) {
                "Invalid MAC address '$macAddress'"
            }
            val macBytes = ByteArray(6) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            val packet = ByteArray(6 + 16 * 6)
            for (i in 0 until 6) packet[i] = 0xFF.toByte()
            for (rep in 0 until 16) {
                System.arraycopy(macBytes, 0, packet, 6 + rep * 6, 6)
            }
            return packet
        }
    }
}

@Singleton class WakeOnLanDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = WakeOnLanActionExecutor.TYPE_ID
    override val displayName = "Wake-on-LAN"
    override val kind = BlockKind.ACTION
    override val category = "IoT"
    override val requiredCapabilities = setOf(SystemCapability.LOCAL_NETWORK)
    override fun summarize(config: JsonObject) = "WoL ${config["mac"]?.jsonPrimitive?.contentOrNull ?: "?"}"
}
