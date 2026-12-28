package com.meatproxy.autoflow.privilege

import android.content.Context
import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persistent `su` shell provider with UUID sentinel framing and safe POSIX argument quoting.
 * Zero JitPack dependency; recovers cleanly if `su` exits.
 */
@Singleton
class RootPrivilegeProvider @Inject constructor(
    @ApplicationContext private val context: Context
) : PrivilegeProvider {

    override val tier: PrivilegeTier = PrivilegeTier.ROOT
    private val mutex = Mutex()
    private var cachedSuAvailable: Boolean? = null
    private var suProcess: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        cachedSuAvailable?.let { return@withContext it }
        val exists = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
            .any { File(it).canExecute() }
        cachedSuAvailable = exists
        exists
    }

    override fun supports(command: PrivilegedCommand): Boolean = true

    override suspend fun execute(command: PrivilegedCommand): PrivilegeResult = withContext(Dispatchers.IO) {
        if (!isAvailable()) {
            return@withContext PrivilegeResult.Failure(tier, "NO_ROOT", "su binary not found")
        }
        val script = when (command) {
            is PrivilegedCommand.ExecuteUserShell -> command.script
            else -> {
                val argv = PrivilegedCommandTranslator.toArgv(command, context.packageName)
                    ?: return@withContext PrivilegeResult.Failure(tier, "UNSUPPORTED", "Unsupported command")
                argv.joinToString(" ") { PrivilegedCommandTranslator.quotePosixArg(it) }
            }
        }
        val timeoutMs = when (command) {
            is PrivilegedCommand.ExecuteArgv -> command.timeoutMs
            is PrivilegedCommand.ExecuteUserShell -> command.timeoutMs
            else -> 10_000L
        }.coerceIn(500L, 60_000L)

        mutex.withLock {
            try {
                ensureSession()
                val sentinel = "__AF_${UUID.randomUUID().toString().replace("-", "")}__"
                val w = writer ?: return@withLock PrivilegeResult.Failure(tier, "SU_DEAD", "Root writer unavailable")
                val r = reader ?: return@withLock PrivilegeResult.Failure(tier, "SU_DEAD", "Root reader unavailable")

                w.write(script)
                w.newLine()
                w.write("echo \"$sentinel:\$?\"")
                w.newLine()
                w.flush()

                val output = StringBuilder()
                var exitCode = -1
                val ok = withTimeoutOrNull(timeoutMs) {
                    var line = r.readLine()
                    while (line != null) {
                        if (line.startsWith("$sentinel:")) {
                            exitCode = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            break
                        }
                        if (output.isNotEmpty()) output.append('\n')
                        output.append(line)
                        line = r.readLine()
                    }
                    true
                } ?: false

                if (!ok) {
                    destroySession()
                    PrivilegeResult.Failure(tier, "TIMEOUT", "Root command timed out after ${timeoutMs}ms")
                } else if (exitCode == 0) {
                    PrivilegeResult.Success(tier, output.toString(), 0)
                } else {
                    PrivilegeResult.Failure(tier, "EXIT_$exitCode", output.toString().ifBlank { "Exit code $exitCode" })
                }
            } catch (e: Exception) {
                destroySession()
                PrivilegeResult.Failure(tier, "SU_ERROR", e.message ?: "Root execution failed")
            }
        }
    }

    private fun ensureSession() {
        if (suProcess?.isAlive == true && writer != null && reader != null) return
        destroySession()
        val proc = ProcessBuilder("su").redirectErrorStream(true).start()
        suProcess = proc
        writer = BufferedWriter(OutputStreamWriter(proc.outputStream))
        reader = BufferedReader(InputStreamReader(proc.inputStream))
    }

    private fun destroySession() {
        runCatching { writer?.close() }
        runCatching { reader?.close() }
        runCatching { suProcess?.destroyForcibly() }
        writer = null
        reader = null
        suProcess = null
    }
}
