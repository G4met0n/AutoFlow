package com.meatproxy.autoflow.triggers

import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Zero-overhead manual/dry-run trigger adapter used to execute macros on demand
 * from UI, shortcuts, or debugger sessions without keeping any OS listener alive.
 */
@Singleton
class ManualTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement: TriggerLifecycleRequirement = TriggerLifecycleRequirement.NONE

    private val _signals = MutableSharedFlow<TriggerSignal>(extraBufferCapacity = 32)

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> =
        _signals.asSharedFlow()

    suspend fun emit(signal: TriggerSignal) {
        _signals.emit(signal)
    }

    companion object {
        const val TYPE_ID = "trigger.manual"
    }
}

@Singleton
class ManualTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = ManualTriggerAdapter.TYPE_ID
    override val displayName: String = "Manual Trigger"
    override val kind: BlockKind = BlockKind.TRIGGER_EVENT
    override val category: String = "User Input"
    override val lifecycleRequirement: TriggerLifecycleRequirement = TriggerLifecycleRequirement.NONE

    override fun summarize(config: JsonObject): String = "Run manually"
}
