package com.nexus.gamehub.data.repo

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.nexusDataStore by preferencesDataStore(name = "nexus_settings")

/**
 * Global settings (per-game overrides live in the Room DB). Everything is a StateFlow so both
 * UI and non-UI code can read synchronously (.value) or observe.
 */
class SettingsRepository(private val context: Context, private val scope: CoroutineScope) {

    private object Keys {
        val THEME = intPreferencesKey("theme") // 0 dark, 1 black AMOLED, 2 light
        val TREE_URI = stringPreferencesKey("library_tree_uri")
        val SHOW_FPS = booleanPreferencesKey("show_fps")
        val CYCLES = intPreferencesKey("cycles_per_frame")
        val AUDIO = booleanPreferencesKey("audio_enabled")
        val TOUCH_OPACITY = floatPreferencesKey("touch_opacity")
        val TOUCH_SCALE = floatPreferencesKey("touch_scale")
        val TOUCH_LAYOUT_STYLE = intPreferencesKey("touch_layout_style") // 0 grid, 1 gamepad-style
        val KEY_REMAPS = stringPreferencesKey("key_remaps") // "keyCode:chip8Key|..."
        val PERF_MODE = intPreferencesKey("perf_mode") // 0 low, 1 balanced, 2 quality
        val PC_PROFILES = stringPreferencesKey("pc_profiles") // "name|game|wine|dxvk|dynarec"
        val ANALOG_DEADZONE = intPreferencesKey("analog_deadzone") // percent, reserved for analog cores
    }

    val theme: StateFlow<Int> = flow(Keys.THEME, 0)
    val treeUri: StateFlow<String> = flow(Keys.TREE_URI, "")
    val showFps: StateFlow<Boolean> = flow(Keys.SHOW_FPS, true)
    val cyclesPerFrame: StateFlow<Int> = flow(Keys.CYCLES, 10)
    val audioEnabled: StateFlow<Boolean> = flow(Keys.AUDIO, true)
    val touchOpacity: StateFlow<Float> = flow(Keys.TOUCH_OPACITY, 0.55f)
    val touchScale: StateFlow<Float> = flow(Keys.TOUCH_SCALE, 1.0f)
    val touchLayoutStyle: StateFlow<Int> = flow(Keys.TOUCH_LAYOUT_STYLE, 0)
    val keyRemaps: StateFlow<String> = flow(Keys.KEY_REMAPS, "")
    val perfMode: StateFlow<Int> = flow(Keys.PERF_MODE, 1)
    val pcProfiles: StateFlow<String> = flow(Keys.PC_PROFILES, "")
    val analogDeadzone: StateFlow<Int> = flow(Keys.ANALOG_DEADZONE, 15)

    private fun <T> flow(key: androidx.datastore.preferences.core.Preferences.Key<T>, default: T): StateFlow<T> =
        context.nexusDataStore.data.map { it[key] ?: default }
            .stateIn(scope, SharingStarted.Eagerly, default)

    suspend fun setTheme(value: Int) = set(Keys.THEME, value)
    suspend fun setTreeUri(value: String) = set(Keys.TREE_URI, value)
    suspend fun setShowFps(value: Boolean) = set(Keys.SHOW_FPS, value)
    suspend fun setCyclesPerFrame(value: Int) = set(Keys.CYCLES, value)
    suspend fun setAudioEnabled(value: Boolean) = set(Keys.AUDIO, value)
    suspend fun setTouchOpacity(value: Float) = set(Keys.TOUCH_OPACITY, value)
    suspend fun setTouchScale(value: Float) = set(Keys.TOUCH_SCALE, value)
    suspend fun setTouchLayoutStyle(value: Int) = set(Keys.TOUCH_LAYOUT_STYLE, value)
    suspend fun setKeyRemaps(value: String) = set(Keys.KEY_REMAPS, value)
    suspend fun setPerfMode(value: Int) = set(Keys.PERF_MODE, value)
    suspend fun setPcProfiles(value: String) = set(Keys.PC_PROFILES, value)
    suspend fun setAnalogDeadzone(value: Int) = set(Keys.ANALOG_DEADZONE, value)

    private suspend fun <T> set(key: androidx.datastore.preferences.core.Preferences.Key<T>, value: T) {
        context.nexusDataStore.edit { it[key] = value }
    }

    companion object {
        fun parseRemaps(encoded: String): Map<Int, Int> =
            encoded.split("|")
                .filter { it.contains(':') }
                .mapNotNull { part ->
                    val (code, key) = part.split(':', limit = 2)
                    code.toIntOrNull()?.let { c -> key.toIntOrNull()?.let { k -> c to k } }
                }
                .toMap()

        fun encodeRemaps(map: Map<Int, Int>): String =
            map.entries.joinToString("|") { "${it.key}:${it.value}" }

        /** Default keyboard mapping: rows of the CHIP-8 keypad from 1234/QWER/ASDF/ZXCV. */
        fun defaultKeyboardMap(): Map<Int, Int> = mapOf(
            8 to 1, 9 to 2, 10 to 3, 11 to 12, // 1 2 3 4 -> 1 2 3 C
            45 to 4, 51 to 5, 33 to 6, 46 to 13, // Q W E R -> 4 5 6 D
            29 to 7, 47 to 8, 32 to 9, 34 to 14, // A S D F -> 7 8 9 E
            54 to 10, 52 to 0, 31 to 11, 50 to 15, // Z X C V -> A 0 B F
        )

        /** Default gamepad mapping. */
        fun defaultGamepadMap(): Map<Int, Int> = mapOf(
            19 to 2, 20 to 8, 21 to 4, 22 to 6, // dpad
            96 to 5, 97 to 6, 99 to 1, 100 to 3, // A B X Y
        )
    }
}
