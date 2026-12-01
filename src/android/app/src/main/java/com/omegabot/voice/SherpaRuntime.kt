package com.omegabot.voice

import android.os.Build
import android.util.Log

/**
 * [omega-voice] Loads libsherpa-onnx-jni.so once and remembers why it failed, so
 * the UI can show an honest error instead of crashing. The sherpa Kotlin classes
 * call System.loadLibrary in their companion init; touching them when the .so is
 * missing throws UnsatisfiedLinkError (an Error, not an Exception), so every
 * entry point goes through [ensureLoaded] first.
 *
 * We ship the static-link-onnxruntime AAR: libsherpa-onnx-jni.so has onnxruntime
 * linked in, so it does not clash with the libonnxruntime.so (ORT 1.20.0) that
 * the app's RealTimeCutVAD dependency already packages.
 */
object SherpaRuntime {
    private const val TAG = "OmegaVoice"
    @Volatile private var loaded: Boolean? = null
    @Volatile var loadError: String? = null
        private set

    fun ensureLoaded(): Boolean {
        loaded?.let { return it }
        synchronized(this) {
            loaded?.let { return it }
            val ok = try {
                // Primary ABI must be arm64: on x86_64 emulators arm64 libs run under native-bridge
                // translation, and sherpa-onnx crashes (SIGSEGV) there instead of throwing.
                if (Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a") {
                    loadError = "这台设备不是 arm64，离线语音不可用"
                    false
                } else {
                    System.loadLibrary("sherpa-onnx-jni")
                    true
                }
            } catch (t: Throwable) {
                Log.e(TAG, "load sherpa-onnx-jni failed", t)
                loadError = "离线语音组件加载失败：${t.message ?: t.javaClass.simpleName}"
                false
            }
            loaded = ok
            return ok
        }
    }

    /** Cores to give each model: half the big cores, at least 1, at most 4. */
    val threads: Int get() = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
}
