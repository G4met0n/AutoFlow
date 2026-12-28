package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.SystemClock
import com.meatproxy.autoflow.engine.spi.VariableReadView
import com.meatproxy.autoflow.engine.spi.VariableRepository

/**
 * Provides read-only OS facts exposed under `sys.*`.
 */
interface SystemFactsProvider {
    fun read(name: String): VariableValue
}

object DefaultSystemFactsProvider : SystemFactsProvider {
    override fun read(name: String): VariableValue = when (name) {
        "now_ms" -> VariableValue.IntVal(System.currentTimeMillis())
        else -> VariableValue.Null
    }
}

/**
 * Scoped variable store backing a single execution run (including subroutine call frames).
 *
 * Resolution order for bare identifier `x`: `local.x` -> `profile.x` -> `global.x` -> `null`.
 */
class ScopedVariableStore(
    private val automationId: String,
    private val variableRepository: VariableRepository,
    private val triggerPayload: Map<String, VariableValue> = emptyMap(),
    private val systemFacts: SystemFactsProvider = DefaultSystemFactsProvider,
    private val clock: Clock = SystemClock,
    initialLocals: Map<String, TrackedValue> = emptyMap(),
    private val initialProfile: Map<String, TrackedValue> = emptyMap(),
    private val initialGlobal: Map<String, TrackedValue> = emptyMap()
) : VariableReadView {

    private val locals = LinkedHashMap<String, TrackedValue>(initialLocals)
    private val profileCache = LinkedHashMap<String, TrackedValue>(initialProfile)
    private val globalCache = LinkedHashMap<String, TrackedValue>(initialGlobal)

    override fun readBare(name: String): TrackedValue =
        locals[name] ?: profileCache[name] ?: globalCache[name] ?: TrackedValue.NULL

    override fun readScoped(scope: String, name: String): TrackedValue = when (scope) {
        "local" -> locals[name] ?: TrackedValue.NULL
        "profile" -> profileCache[name] ?: TrackedValue.NULL
        "global" -> globalCache[name] ?: TrackedValue.NULL
        "trigger" -> TrackedValue(triggerPayload[name] ?: VariableValue.Null, isSecret = false)
        "sys" -> {
            val v = if (name == "now_ms") VariableValue.IntVal(clock.nowEpochMs()) else systemFacts.read(name)
            TrackedValue(v, isSecret = false)
        }
        else -> TrackedValue.NULL
    }

    override fun snapshotLocals(): Map<String, TrackedValue> = LinkedHashMap(locals)

    suspend fun write(scope: VariableScope, name: String, value: TrackedValue) {
        when (scope) {
            VariableScope.LOCAL -> locals[name] = value
            VariableScope.PROFILE -> {
                profileCache[name] = value
                variableRepository.putVariable(
                    VariableEntry(
                        scope = VariableScope.PROFILE,
                        ownerId = automationId,
                        name = name,
                        value = value.value,
                        isSecret = value.isSecret,
                        updatedAtMs = clock.nowEpochMs()
                    )
                )
            }
            VariableScope.GLOBAL -> {
                globalCache[name] = value
                variableRepository.putVariable(
                    VariableEntry(
                        scope = VariableScope.GLOBAL,
                        ownerId = GLOBAL_OWNER_ID,
                        name = name,
                        value = value.value,
                        isSecret = value.isSecret,
                        updatedAtMs = clock.nowEpochMs()
                    )
                )
            }
        }
    }

    companion object {
        const val GLOBAL_OWNER_ID = "__global__"

        suspend fun load(
            automationId: String,
            variableRepository: VariableRepository,
            triggerPayload: Map<String, VariableValue>,
            systemFacts: SystemFactsProvider,
            clock: Clock,
            initialLocals: Map<String, TrackedValue> = emptyMap()
        ): ScopedVariableStore {
            val profileVars = variableRepository.getAllForScope(VariableScope.PROFILE, automationId)
                .associate { it.name to TrackedValue(it.value, it.isSecret) }
            val globalVars = variableRepository.getAllForScope(VariableScope.GLOBAL, GLOBAL_OWNER_ID)
                .associate { it.name to TrackedValue(it.value, it.isSecret) }
            return ScopedVariableStore(
                automationId = automationId,
                variableRepository = variableRepository,
                triggerPayload = triggerPayload,
                systemFacts = systemFacts,
                clock = clock,
                initialLocals = initialLocals,
                initialProfile = profileVars,
                initialGlobal = globalVars
            )
        }
    }
}
