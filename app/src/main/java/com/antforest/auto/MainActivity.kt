package com.antforest.auto

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import com.antforest.auto.core.DeviceCtl
import com.antforest.auto.data.DailyStateStore
import com.antforest.auto.ui.DashboardScreen

class MainActivity : ComponentActivity() {
    private val unrestricted = mutableStateOf(false)
    private val secure = mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        unrestricted.value = DeviceCtl.isIgnoringBatteryOpt(this)
        secure.value = DeviceCtl.isDeviceSecure(this)
        DailyStateStore.init(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        KeepAliveService.start(this)
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme(
                primary = Color(0xFF90D9AF), onPrimary = Color(0xFF003921),
                secondaryContainer = Color(0xFF24553F), onSecondaryContainer = Color(0xFFD3F6BA),
                outline = Color(0xFF879D90), outlineVariant = Color(0xFF405549),
                background = Color(0xFF101B16), surface = Color(0xFF1B2922),
                surfaceVariant = Color(0xFF30453B), onSurfaceVariant = Color(0xFFBDCEC3)
            ) else lightColorScheme(
                primary = Color(0xFF126746), background = Color(0xFFF1F6F2),
                secondaryContainer = Color(0xFFD7F2E0), onSecondaryContainer = Color(0xFF10583F),
                outline = Color(0xFF73877A), outlineVariant = Color(0xFFD1DFD6),
                surface = Color.White, onSurface = Color(0xFF162F24),
                surfaceVariant = Color(0xFFE1F1E6), onSurfaceVariant = Color(0xFF496054)
            )
            MaterialTheme(colorScheme = colors) {
                DashboardScreen(unrestricted.value, secure.value)
            }
        }
    }
}
