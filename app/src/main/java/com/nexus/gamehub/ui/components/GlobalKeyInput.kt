package com.nexus.gamehub.ui.components

/**
 * Process-wide bridge for hardware key events. MainActivity forwards onKeyDown/onKeyUp here so
 * screens can observe controller/keyboard input without depending on Compose key-extension
 * APIs (which vary across Compose versions). All events arrive on the UI thread.
 */
object GlobalKeyInput {

    private var listener: ((keyCode: Int, pressed: Boolean) -> Unit)? = null

    fun setListener(l: ((keyCode: Int, pressed: Boolean) -> Unit)?) {
        listener = l
    }

    fun onKey(keyCode: Int, pressed: Boolean) {
        listener?.invoke(keyCode, pressed)
    }
}
