package io.github.eltancex.ftsfilemanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe
import io.github.eltancex.ftsfilemanager.ui.explorer.Phase0ShellScreen
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val capabilities = NativeProbe.collect(applicationContext)

        setContent {
            val systemDark = isSystemInDarkTheme()
            var isDarkTheme by remember(systemDark) { mutableStateOf(systemDark) }
            FluentTheme(darkTheme = isDarkTheme) {
                Phase0ShellScreen(
                    capabilities = capabilities,
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = { isDarkTheme = !isDarkTheme },
                )
            }
        }
    }
}
