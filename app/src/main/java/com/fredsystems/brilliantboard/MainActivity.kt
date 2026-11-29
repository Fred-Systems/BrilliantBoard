package com.fredsystems.brilliantboard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.fredsystems.brilliantboard.ui.SettingsViewModel
import com.fredsystems.brilliantboard.ui.navigation.AppNavHost
import com.fredsystems.brilliantboard.ui.theme.AccentThemes
import com.fredsystems.brilliantboard.ui.theme.BrilliantBoardTheme
import org.koin.androidx.compose.koinViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val settingsViewModel: SettingsViewModel = koinViewModel()
            val settings by settingsViewModel.state.collectAsState()
            BrilliantBoardTheme(
                dynamicColor = settings.settings.dynamicColor,
                accent = AccentThemes.byId(settings.settings.accentTheme).color,
            ) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density.density * settings.settings.uiDensity.coerceIn(0.5f, 3f),
                        density.fontScale,
                    ),
                ) {
                    AppNavHost()
                }
            }
        }
    }
}
