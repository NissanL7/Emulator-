/*
 * Nexus libretro JNI shim (Phase 3, experimental).
 *
 * Compiled only with Gradle flag -PnexusNative=true, i.e. when a developer wires
 * app/src/main/cpp with CMake and the NDK. Default builds ship WITHOUT this library and
 * LibretroBridge.nativeAvailable stays false — libretro systems remain EXPERIMENTAL.
 *
 * This file contains no emulator code: it forwards libretro's public frontend API
 * (retro_init / retro_load_game / retro_run / retro_serialize) for user-supplied cores.
 * License note: keep any GPL core as a dynamically-loaded addon supplied by the user.
 */
#include <jni.h>
#include <string>
#include <dlfcn.h>

/* Minimal libretro API surface the shim must satisfy in Phase 3:
 *   unsigned (*retro_api_version)(void);
 *   void (*retro_init)(void);
 *   bool (*retro_load_game)(const struct retro_game_info *);
 *   void (*retro_run)(void);
 *   size_t (*retro_serialize_size)(void);
 *   bool (*retro_serialize)(void *, size_t);
 *   bool (*retro_unserialize)(const void *, size_t);
 *   void (*retro_set_environment)(retro_environment_t);
 *   void (*retro_set_video_refresh)(retro_video_refresh_t);
 *   void (*retro_set_audio_sample)(retro_audio_sample_t);
 *   void (*retro_set_audio_sample_batch)(retro_audio_sample_batch_t);
 *   void (*retro_set_input_poll)(retro_input_poll_t);
 *   void (*retro_set_input_state)(retro_input_state_t);
 *
 * The environment callback must answer GET_SYSTEM_DIRECTORY / GET_SAVE_DIRECTORY with
 * app-private paths and GET_LOG_INTERFACE. Video refresh should copy XRGB8888 into a
 * direct ByteBuffer handed to LibretroBridge.nativeGetVideo.
 */
extern "C" JNIEXPORT jlong JNICALL
Java_com_nexus_gamehub_core_libretro_LibretroBridge_nativeCreate(JNIEnv*, jobject, jstring) {
    // Phase 3: dlopen(corePath, RTLD_LAZY), resolve retro_* symbols, retro_init().
    return 0;
}
