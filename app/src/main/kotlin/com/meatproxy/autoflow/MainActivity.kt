package com.meatproxy.autoflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.meatproxy.autoflow.ui.AutoFlowDashboardScreen
import com.meatproxy.autoflow.ui.theme.AutoFlowTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AutoFlowTheme {
                AutoFlowDashboardScreen(isDirectFlavor = BuildConfig.IS_DIRECT_FLAVOR)
            }
        }
    }
}
