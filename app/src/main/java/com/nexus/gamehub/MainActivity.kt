package com.nexus.gamehub

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nexus.gamehub.ui.AppRoot
import com.nexus.gamehub.ui.components.GlobalKeyInput
import com.nexus.gamehub.ui.theme.NexusTheme

class MainActivity : ComponentActivity() {

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        GlobalKeyInput.onKey(keyCode, true)
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        GlobalKeyInput.onKey(keyCode, false)
        return super.onKeyUp(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as NexusApp).container
        setContent {
            val theme by container.settings.theme.collectAsState()
            NexusTheme(themeMode = theme) {
                AppRoot(container = container, glassDark = theme != 2)
            }
        }
    }
}
