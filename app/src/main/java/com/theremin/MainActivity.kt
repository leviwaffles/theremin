package com.theremin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.theremin.theme.LauncherAccent
import com.theremin.ui.ThereminApp
import com.theremin.ui.ThereminViewModel

class MainActivity : ComponentActivity() {
    private val vm: ThereminViewModel by viewModels { ThereminViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LauncherAccent.observe(this)
        setContent { ThereminApp(vm) }
    }

    override fun onStart() {
        super.onStart()
        LauncherAccent.refresh(this)
        vm.onForeground()
    }

    override fun onStop() {
        // Rotating keeps the sound going; leaving the app pauses it.
        if (!isChangingConfigurations) vm.onBackground()
        super.onStop()
    }
}
