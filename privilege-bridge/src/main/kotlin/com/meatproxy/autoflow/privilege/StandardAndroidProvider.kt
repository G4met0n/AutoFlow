package com.meatproxy.autoflow.privilege

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.engine.spi.SettingTable
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Standard Android SDK provider supporting public APIs and WRITE_SECURE_SETTINGS
 * (when granted once via ADB/Shizuku, surviving reboots).
 */
@Singleton
class StandardAndroidProvider @Inject constructor(
    @ApplicationContext private val context: Context
) : PrivilegeProvider {

    override val tier: PrivilegeTier = PrivilegeTier.STANDARD_ANDROID

    override suspend fun isAvailable(): Boolean = true

    override fun supports(command: PrivilegedCommand): Boolean = when (command) {
        is PrivilegedCommand.WriteSystemSetting -> when (command.table) {
            SettingTable.SYSTEM -> Settings.System.canWrite(context)
            SettingTable.SECURE, SettingTable.GLOBAL -> hasWriteSecureSettings()
        }
        is PrivilegedCommand.SetLocationMode -> hasWriteSecureSettings()
        else -> false
    }

    override suspend fun execute(command: PrivilegedCommand): PrivilegeResult {
        return try {
            when (command) {
                is PrivilegedCommand.WriteSystemSetting -> {
                    val ok = when (command.table) {
                        SettingTable.SYSTEM -> Settings.System.putString(context.contentResolver, command.key, command.value)
                        SettingTable.SECURE -> Settings.Secure.putString(context.contentResolver, command.key, command.value)
                        SettingTable.GLOBAL -> Settings.Global.putString(context.contentResolver, command.key, command.value)
                    }
                    if (ok) PrivilegeResult.Success(tier)
                    else PrivilegeResult.Failure(tier, "WRITE_FAILED", "Failed to write ${command.table}.${command.key}")
                }
                is PrivilegedCommand.SetLocationMode -> {
                    val mode = if (command.enabled) Settings.Secure.LOCATION_MODE_HIGH_ACCURACY else Settings.Secure.LOCATION_MODE_OFF
                    val ok = Settings.Secure.putInt(context.contentResolver, "location_mode", mode)
                    if (ok) PrivilegeResult.Success(tier)
                    else PrivilegeResult.Failure(tier, "LOCATION_WRITE_FAILED", "Failed to set location_mode")
                }
                else -> PrivilegeResult.Failure(tier, "UNSUPPORTED", "Unsupported command for STANDARD_ANDROID")
            }
        } catch (e: SecurityException) {
            PrivilegeResult.Failure(tier, "SECURITY_EXCEPTION", e.message ?: "Permission denied")
        }
    }

    private fun hasWriteSecureSettings(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
}
