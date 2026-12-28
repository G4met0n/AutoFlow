package com.meatproxy.autoflow.triggers.system

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import com.meatproxy.autoflow.engine.spi.UiAutomationPort
import com.meatproxy.autoflow.engine.spi.UiNodeInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight floating overlay that lets users capture interactive UI elements
 * (`viewId`, `text`, `contentDescription`) on any screen via [UiAutomationPort.readScreenHierarchy].
 * Removes itself cleanly on capture or cancel so zero overlay overhead remains when idle.
 */
@Singleton
class UiElementPickerOverlay @Inject constructor(
    @ApplicationContext private val context: Context,
    private val uiAutomationPort: UiAutomationPort
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _capturedNodes = MutableStateFlow<List<UiNodeInfo>>(emptyList())
    val capturedNodes: StateFlow<List<UiNodeInfo>> = _capturedNodes.asStateFlow()

    private val _isShowing = MutableStateFlow(false)
    val isShowing: StateFlow<Boolean> = _isShowing.asStateFlow()

    private var overlayView: LinearLayout? = null
    private var windowManager: WindowManager? = null

    fun canShowOverlay(): Boolean = Settings.canDrawOverlays(context)

    fun show(): Boolean {
        if (!canShowOverlay() || overlayView != null) return false
        val wm = context.getSystemService(WindowManager::class.java) ?: return false

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#DD1B1B1F"))
            setPadding(24, 16, 24, 16)
        }

        val captureBtn = Button(context).apply {
            text = "Capture UI Element"
            setOnClickListener {
                scope.launch {
                    val tree = uiAutomationPort.readScreenHierarchy()
                    _capturedNodes.value = tree?.let(::flattenInteractiveNodes).orEmpty()
                    dismiss()
                }
            }
        }

        val cancelBtn = Button(context).apply {
            text = "Cancel"
            setOnClickListener { dismiss() }
        }

        container.addView(captureBtn)
        container.addView(cancelBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 120
        }

        return runCatching {
            wm.addView(container, params)
            windowManager = wm
            overlayView = container
            _isShowing.value = true
            true
        }.getOrElse {
            overlayView = null
            windowManager = null
            _isShowing.value = false
            false
        }
    }

    fun dismiss() {
        val view = overlayView ?: return
        runCatching { windowManager?.removeView(view) }
        overlayView = null
        windowManager = null
        _isShowing.value = false
    }

    fun clearCaptured() {
        _capturedNodes.value = emptyList()
    }

    companion object {
        fun flattenInteractiveNodes(root: UiNodeInfo): List<UiNodeInfo> {
            val out = mutableListOf<UiNodeInfo>()
            fun visit(node: UiNodeInfo) {
                val hasIdentifier = !node.viewId.isNullOrBlank() ||
                    !node.text.isNullOrBlank() ||
                    !node.contentDescription.isNullOrBlank()
                if (hasIdentifier && (node.clickable || node.editable)) {
                    out.add(node.copy(children = emptyList()))
                }
                node.children.forEach(::visit)
            }
            visit(root)
            return out
        }
    }
}
