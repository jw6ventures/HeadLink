package com.jw6ventures.headlink

/**
 * The JNI surface of `libwhisper_jni.so` (app/src/main/cpp/whisper_jni.cpp), whisper.cpp
 * built by tools/whisper-build.sh. Plain JVM, so the host test can load the x86_64 build.
 * Only [WhisperEngine] calls the `native*` functions; they are not thread-safe for one
 * handle, and [WhisperEngine] serialises them.
 *
 * Load the library through [loadError] only after [SpeechCpu.missing] found nothing missing:
 * the arm64 build uses Armv8.2-A half-precision and dot-product instructions, and the
 * x86_64 build (the emulator lab's) SSSE3, SSE4.1, SSE4.2 and POPCNT.
 */
object WhisperNative {
    /** Null once the library is loaded; otherwise why loading failed. Loads once. */
    val loadError: String? by lazy {
        try {
            System.loadLibrary("whisper_jni")
            nativeQuiet()
            null
        } catch (e: UnsatisfiedLinkError) {
            e.message ?: e.toString()
        }
    }

    /** whisper.cpp's version string, or null when the library is not loaded. */
    fun version(): String? = if (loadError == null) nativeVersion() else null

    @JvmStatic external fun nativeQuiet()

    /**
     * Reads a whole model from [fd], from its current position. Does not close [fd].
     * Returns a handle, or 0 when the file is not a whisper.cpp model it can load.
     */
    @JvmStatic external fun nativeLoad(fd: Int): Long

    /** `"<size> en"` or `"<size> multi"`; the size is whisper.cpp's name (tiny, base, small, ...). */
    @JvmStatic external fun nativeDescribe(handle: Long): String?

    /** The joined segments, or null on failure or cancel. */
    @JvmStatic external fun nativeTranscribe(
        handle: Long,
        samples: ShortArray,
        count: Int,
        prompt: String?,
        language: String,
        threads: Int,
    ): String?

    @JvmStatic external fun nativeCancel(handle: Long)

    @JvmStatic external fun nativeFree(handle: Long)

    @JvmStatic external fun nativeVersion(): String
}

/**
 * Whether this processor runs the build packaged for its architecture, read from
 * `/proc/cpuinfo` before the library is loaded, so an older core gets a message rather than
 * a crash. The arm64 build needs the `asimdhp` (FP16 arithmetic) and `asimddp` (dot product)
 * features, present on every core since Cortex-A55/A75. The x86_64 build, made only for the
 * emulator lab, needs `ssse3`, `sse4_1`, `sse4_2` and `popcnt` (x86-64-v2): the emulator's
 * CPU model hides AVX2 from its guest.
 */
object SpeechCpu {
    private val ARM64 = listOf("asimdhp", "asimddp")
    private val X86_64 = listOf("ssse3", "sse4_1", "sse4_2", "popcnt")

    /**
     * The features [arch] (`os.arch`: `aarch64` or `x86_64`) needs that are missing from
     * any core's feature line of [cpuinfo] (`Features` on arm64, `flags` on x86_64); empty
     * when supported. Any other architecture has no build, so it gets a non-empty list
     * naming it.
     */
    fun missing(cpuinfo: String, arch: String): List<String> {
        val (key, required) = when (arch) {
            "aarch64" -> "Features" to ARM64
            "x86_64" -> "flags" to X86_64
            else -> return listOf("arch:$arch")
        }
        val lines = cpuinfo.lineSequence()
            .filter { it.substringBefore(':').trim().equals(key, ignoreCase = true) }
            .map { it.substringAfter(':').trim().split(Regex("\\s+")).toSet() }
            .toList()
        if (lines.isEmpty()) return required
        // Every core must have them: a thread may run on any of them.
        return required.filter { feature -> lines.any { feature !in it } }
    }
}
