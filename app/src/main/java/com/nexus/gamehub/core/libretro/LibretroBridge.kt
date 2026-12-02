package com.nexus.gamehub.core.libretro

/**
 * Experimental libretro bridge (Phase 3). The JNI shim lives under /native in the repository and
 * is compiled ONLY when the Gradle flag `-PnexusNative=true` is set; the default APK ships
 * without it, so libretro systems stay honestly labelled EXPERIMENTAL in the UI.
 *
 * The shim links libretro's frontend API and loads a user-supplied core `.so` — nothing
 * copyrighted is ever bundled with Nexus.
 */
object LibretroBridge {

    /** False in default builds (no native library packaged). */
    var nativeAvailable: Boolean = false
        private set

    var loadError: String? = null
        private set

    /** Attempt to load the native shim. Never throws. */
    fun tryLoad(): Boolean {
        if (nativeAvailable) return true
        return runCatching {
            System.loadLibrary("nexus_libretro")
            nativeAvailable = true
            true
        }.getOrElse {
            loadError = it.message ?: "libnexus_libretro.so not packaged in this build"
            false
        }
    }

    // ---- Native surface (valid only when the shim is compiled in) ----

    /** Instantiate a libretro core from a user-supplied .so path. Returns an opaque handle. */
    external fun nativeCreate(corePath: String): Long

    external fun nativeDestroy(handle: Long)

    /** Load game content; returns false if the core rejected it. */
    external fun nativeLoadGame(handle: Long, path: String): Boolean

    external fun nativeRunFrame(handle: Long)

    /** Pixels for the current video frame (XRGB8888), or null when unavailable. */
    external fun nativeGetVideo(handle: Long): IntArray?

    external fun nativeSetInput(handle: Long, port: Int, button: Int, pressed: Boolean)

    external fun nativeSerializeSize(handle: Long): Int

    external fun nativeSerialize(handle: Long): ByteArray?

    external fun nativeUnserialize(handle: Long, data: ByteArray): Boolean
}
