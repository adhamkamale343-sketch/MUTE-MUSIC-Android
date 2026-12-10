package com.mutemusic.app

import android.content.Context
import android.util.Log

/**
 * Native streaming DeepFilterNet3 speech-isolation model.
 * 48 kHz mono input, 512 samples per frame (10.67 ms).
 *
 * The model reduces music/noise while preserving speech; it is not a perfect multi-stem music separator.
 */
class DeepFilterNet3(context: Context) : AutoCloseable {
    companion object {
        private const val TAG = "MUTE_MUSIC_DF3"
        const val SAMPLE_RATE = 48_000
        const val FRAME_SIZE = 512

        init {
            System.loadLibrary("mutemusic_native")
        }
    }

    private var handle: Long
    private val output = FloatArray(FRAME_SIZE)

    init {
        val weights = context.assets.open("df3.weights").use { it.readBytes() }
        handle = nativeCreate(weights)
        check(handle != 0L) { "DeepFilterNet3 weights do not match the native model." }
        Log.i(TAG, "DeepFilterNet3 loaded: ${weights.size / 1024} KB")
    }

    /** Processes one 512-sample mono frame; returned buffer is reused on the next call. */
    fun processFrame(input: FloatArray): FloatArray {
        check(handle != 0L) { "Model is closed." }
        require(input.size == FRAME_SIZE) { "Expected exactly $FRAME_SIZE samples." }
        nativeProcess(handle, input, output)
        return output
    }

    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    private external fun nativeCreate(weights: ByteArray): Long
    private external fun nativeProcess(handle: Long, input: FloatArray, output: FloatArray)
    private external fun nativeDestroy(handle: Long)
}
