package com.meatproxy.autoflow.privilege

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.engine.spi.SettingTable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged uid=2000/0 process via Binder IPC.
 */
class ShizukuAutomationUserService : IShizukuAutomationService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun executeArgv(argv: Array<out String>, timeoutMs: Long): String {
        val process = ProcessBuilder(*argv).redirectErrorStream(false).start()
        return collectProcess(process, timeoutMs)
    }

    override fun executeShell(script: String, timeoutMs: Long): String {
        val process = ProcessBuilder("sh", "-c", script).redirectErrorStream(false).start()
        return collectProcess(process, timeoutMs)
    }

    private fun collectProcess(process: java.lang.Process, timeoutMs: Long): String {
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        val tOut = Thread { process.inputStream.copyTo(outBuf) }.apply { start() }
        val tErr = Thread { process.errorStream.copyTo(errBuf) }.apply { start() }
        val finished = process.waitFor(timeoutMs.coerceIn(500L, 60_000L), TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            return "124\u0000\u0000Timed out after ${timeoutMs}ms"
        }
        tOut.join(1_000L)
        tErr.join(1_000L)
        return "${process.exitValue()}\u0000${outBuf.toString("UTF-8")}\u0000${errBuf.toString("UTF-8")}"
    }
}

/**
 * Unified command-to-argv translator preventing shell injection across Root, Shizuku, and ADB.
 */
object PrivilegedCommandTranslator {
    fun toArgv(command: PrivilegedCommand, ownPackage: String): List<String>? = when (command) {
        is PrivilegedCommand.SetWifiEnabled -> listOf("cmd", "wifi", "set-wifi-enabled", if (command.enabled) "enabled" else "disabled")
        is PrivilegedCommand.SetMobileDataEnabled -> listOf("svc", "data", if (command.enabled) "enable" else "disable")
        is PrivilegedCommand.SetBluetoothEnabled -> listOf("cmd", "bluetooth_manager", if (command.enabled) "enable" else "disable")
        is PrivilegedCommand.SetAirplaneMode -> listOf("cmd", "connectivity", "airplane-mode", if (command.enabled) "enable" else "disable")
        is PrivilegedCommand.SetLocationMode -> listOf("settings", "put", "secure", "location_mode", if (command.enabled) "3" else "0")
        is PrivilegedCommand.ForceStopPackage -> listOf("am", "force-stop", command.packageName)
        is PrivilegedCommand.LockScreen -> listOf("input", "keyevent", "KEYCODE_SLEEP")
        is PrivilegedCommand.WriteSystemSetting -> listOf("settings", "put", command.table.name.lowercase(), command.key, command.value)
        is PrivilegedCommand.GrantSelfPermission -> listOf("pm", "grant", ownPackage, command.permission)
        is PrivilegedCommand.SetDarkMode -> listOf(
            "cmd", "uimode", "night",
            when (command.mode.lowercase()) {
                "on", "yes", "dark" -> "yes"
                "off", "no", "light" -> "no"
                else -> "auto"
            }
        )
        is PrivilegedCommand.SetNfcEnabled -> listOf("svc", "nfc", if (command.enabled) "enable" else "disable")
        is PrivilegedCommand.SetHotspotEnabled -> listOf("cmd", "wifi", if (command.enabled) "start-softap" else "stop-softap")
        is PrivilegedCommand.SetAppEnabled -> if (command.enabled) {
            listOf("pm", "enable", "--user", "0", command.packageName)
        } else {
            listOf("pm", "disable-user", "--user", "0", command.packageName)
        }
        is PrivilegedCommand.ExecuteArgv -> command.argv
        is PrivilegedCommand.ExecuteUserShell -> null
    }

    /** Safely quotes a single token for POSIX sh execution (prevents command injection). */
    fun quotePosixArg(arg: String): String =
        "'" + arg.replace("'", "'\"'\"'") + "'"

    fun parseFramedOutput(tier: PrivilegeTier, encoded: String): PrivilegeResult {
        val parts = encoded.split('\u0000', limit = 3)
        val exitCode = parts.getOrNull(0)?.toIntOrNull() ?: -1
        val stdout = parts.getOrNull(1).orEmpty().trim()
        val stderr = parts.getOrNull(2).orEmpty().trim()
        return if (exitCode == 0) {
            PrivilegeResult.Success(tier, stdout, exitCode)
        } else {
            PrivilegeResult.Failure(tier, "EXIT_$exitCode", stderr.ifBlank { stdout.ifBlank { "Exit code $exitCode" } }, stderr)
        }
    }
}

@Singleton
class ShizukuPrivilegeProvider @Inject constructor(
    @ApplicationContext private val context: Context
) : PrivilegeProvider {

    override val tier: PrivilegeTier = PrivilegeTier.SHIZUKU
    @Volatile private var boundService: IShizukuAutomationService? = null

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        boundService = null
    }

    init {
        runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
    }

    override suspend fun isAvailable(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestPermission(requestCode: Int = 1001) {
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            Shizuku.requestPermission(requestCode)
        }
    }

    override fun supports(command: PrivilegedCommand): Boolean = true

    override suspend fun execute(command: PrivilegedCommand): PrivilegeResult = withContext(Dispatchers.IO) {
        if (!isAvailable()) {
            return@withContext PrivilegeResult.Failure(tier, "UNAVAILABLE", "Shizuku not running or permission denied")
        }
        val svc = ensureServiceBound()
            ?: return@withContext PrivilegeResult.Failure(tier, "BIND_FAILED", "Unable to bind Shizuku UserService")
        return@withContext try {
            val encoded = if (command is PrivilegedCommand.ExecuteUserShell) {
                svc.executeShell(command.script, command.timeoutMs)
            } else {
                val argv = PrivilegedCommandTranslator.toArgv(command, context.packageName)
                    ?: return@withContext PrivilegeResult.Failure(tier, "UNSUPPORTED", "Unsupported command")
                val timeout = (command as? PrivilegedCommand.ExecuteArgv)?.timeoutMs ?: 10_000L
                svc.executeArgv(argv.toTypedArray(), timeout)
            }
            PrivilegedCommandTranslator.parseFramedOutput(tier, encoded)
        } catch (e: Exception) {
            boundService = null
            PrivilegeResult.Failure(tier, "IPC_ERROR", e.message ?: "Shizuku IPC failed")
        }
    }

    private suspend fun ensureServiceBound(): IShizukuAutomationService? {
        boundService?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        val deferred = CompletableDeferred<IShizukuAutomationService?>()
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShizukuAutomationUserService::class.java.name))
            .daemon(false)
            .processNameSuffix("shizuku_svc")
            .debuggable(false)
            .version(1)

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val iface = service?.let(IShizukuAutomationService.Stub::asInterface)
                boundService = iface
                deferred.complete(iface)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                boundService = null
                if (!deferred.isCompleted) deferred.complete(null)
            }
        }
        val bound = runCatching { Shizuku.bindUserService(args, conn); true }.getOrDefault(false)
        if (!bound) return null
        return withTimeoutOrNull(4_000L) { deferred.await() }
    }
}
