package com.theremin.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.theremin.theme.LauncherAccent
import com.theremin.theme.ThereminTheme

/** One play screen and one settings sheet. */
@Composable
fun ThereminApp(vm: ThereminViewModel, startWithSettings: Boolean = false) {
    val saved by vm.state.collectAsState()
    val launcher by LauncherAccent.current.collectAsState()
    val s = saved.settings
    val accent = launcher?.takeIf { s.theme.matchLauncher } ?: Color(s.theme.accent)
    var showSettings by rememberSaveable { mutableStateOf(startWithSettings) }

    ThereminTheme(s.display.theme, accent) {
        PlayScreen(vm, s, onOpenSettings = { showSettings = true })
        if (showSettings) {
            SettingsSheet(vm, saved, launcher, onDismiss = { showSettings = false })
        }
    }
}
