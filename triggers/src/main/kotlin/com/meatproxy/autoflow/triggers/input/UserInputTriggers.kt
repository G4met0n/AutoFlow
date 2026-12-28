package com.meatproxy.autoflow.triggers.input

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.IBinder
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageButton
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.Text
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.triggers.device.TriggerSignalBus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@AndroidEntryPoint
class AutoFlowTileService : TileService() {
    @Inject lateinit var signalBus: TriggerSignalBus
    @Inject lateinit var clock: Clock

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "AutoFlow"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        signalBus.tryEmit(
            TriggerSignal(
                triggerTypeId = QsTileTriggerAdapter.TYPE_ID,
                timestampMs = clock.nowEpochMs(),
                payload = mapOf("tile" to VariableValue.Str("primary"))
            )
        )
    }
}

class AutoFlowGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .clickable(actionRunCallback<RunWidgetMacroCallback>()),
                contentAlignment = Alignment.Center
            ) {
                Text("Run AutoFlow")
            }
        }
    }
}

class RunWidgetMacroCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.sendBroadcast(
            Intent("com.meatproxy.autoflow.ACTION_WIDGET_TRIGGER").apply { setPackage(context.packageName) }
        )
    }
}

class AutoFlowWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AutoFlowGlanceWidget()
}

@AndroidEntryPoint
class NotificationCallbackReceiver : BroadcastReceiver() {
    @Inject lateinit var signalBus: TriggerSignalBus
    @Inject lateinit var clock: Clock

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.meatproxy.autoflow.ACTION_NOTIFICATION_CALLBACK" -> {
                val macroId = intent.getStringExtra("extra_macro_id")
                val label = intent.getStringExtra("extra_button_label").orEmpty()
                signalBus.tryEmit(
                    TriggerSignal(
                        triggerTypeId = "trigger.manual",
                        automationIdHint = macroId,
                        timestampMs = clock.nowEpochMs(),
                        payload = mapOf("button_label" to VariableValue.Str(label))
                    )
                )
            }
            "com.meatproxy.autoflow.ACTION_WIDGET_TRIGGER" -> {
                signalBus.tryEmit(
                    TriggerSignal(triggerTypeId = WidgetTriggerAdapter.TYPE_ID, timestampMs = clock.nowEpochMs())
                )
            }
        }
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ShortcutTriggerEntryPoint {
    fun signalBus(): TriggerSignalBus
    fun clock(): Clock
}

class ShortcutTriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(applicationContext, ShortcutTriggerEntryPoint::class.java)
        val macroId = intent.getStringExtra("macro_id")
        ep.signalBus().tryEmit(
            TriggerSignal(
                triggerTypeId = ShortcutTriggerAdapter.TYPE_ID,
                automationIdHint = macroId,
                timestampMs = ep.clock().nowEpochMs()
            )
        )
        finish()
    }
}

@AndroidEntryPoint
class FloatingButtonService : Service() {
    @Inject lateinit var signalBus: TriggerSignalBus
    @Inject lateinit var clock: Clock

    private var windowManager: WindowManager? = null
    private var button: ImageButton? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        button = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_play)
            setOnClickListener {
                signalBus.tryEmit(
                    TriggerSignal(
                        triggerTypeId = FloatingButtonTriggerAdapter.TYPE_ID,
                        timestampMs = clock.nowEpochMs()
                    )
                )
            }
        }
        runCatching { windowManager?.addView(button, params) }
    }

    override fun onDestroy() {
        button?.let { runCatching { windowManager?.removeView(it) } }
        button = null
        super.onDestroy()
    }
}

@Singleton class QsTileTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.NONE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.qs_tile" }
}

@Singleton class WidgetTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.NONE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.widget" }
}

@Singleton class ShortcutTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.NONE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.shortcut" }
}

@Singleton class FloatingButtonTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.NONE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.floating_button" }
}

@Singleton class QsTileTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = QsTileTriggerAdapter.TYPE_ID
    override val displayName = "Quick Settings Tile"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "User Input"
    override fun summarize(config: JsonObject) = "QS Tile tapped"
}

@Singleton class WidgetTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = WidgetTriggerAdapter.TYPE_ID
    override val displayName = "Home Screen Widget"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "User Input"
    override fun summarize(config: JsonObject) = "Widget tapped"
}

@Singleton class ShortcutTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ShortcutTriggerAdapter.TYPE_ID
    override val displayName = "App Shortcut"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "User Input"
    override fun summarize(config: JsonObject) = "Shortcut: ${config["label"]?.jsonPrimitive?.contentOrNull ?: "run"}"
}

@Singleton class FloatingButtonTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = FloatingButtonTriggerAdapter.TYPE_ID
    override val displayName = "Floating Action Button"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "User Input"
    override val requiredCapabilities = setOf(SystemCapability.OVERLAY)
    override fun summarize(config: JsonObject) = "Floating button tapped"
}
