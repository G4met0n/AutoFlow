package com.meatproxy.autoflow.privilege

import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegeTier
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import javax.inject.Inject
import javax.inject.Singleton

data class ProviderDiagnostic(
    val tier: PrivilegeTier,
    val available: Boolean
)

/**
 * Capability-negotiating router that dispatches [PrivilegedCommand]s through the
 * highest-ranked available [PrivilegeProvider] that supports the command.
 */
@Singleton
class PrivilegeRouter @Inject constructor(
    providers: Set<@JvmSuppressWildcards PrivilegeProvider>
) {
    private val orderedProviders = providers.sortedByDescending { it.tier.rank }

    suspend fun activeTier(): PrivilegeTier {
        for (provider in orderedProviders) {
            if (provider.isAvailable()) return provider.tier
        }
        return PrivilegeTier.UNAVAILABLE
    }

    suspend fun diagnosticSnapshot(): List<ProviderDiagnostic> =
        orderedProviders.map { ProviderDiagnostic(tier = it.tier, available = it.isAvailable()) }

    suspend fun execute(command: PrivilegedCommand): PrivilegeResult {
        var lastError: PrivilegeResult.Failure? = null
        for (provider in orderedProviders) {
            if (!provider.supports(command)) continue
            if (!provider.isAvailable()) continue
            val result = provider.execute(command)
            if (result is PrivilegeResult.Success) return result
            lastError = result as PrivilegeResult.Failure
        }
        return lastError ?: PrivilegeResult.Failure(
            providerTier = PrivilegeTier.UNAVAILABLE,
            code = "NO_PROVIDER",
            message = "No available privilege provider supports ${command::class.simpleName}"
        )
    }
}
