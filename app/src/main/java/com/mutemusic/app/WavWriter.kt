package com.mutemusic.app

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/** Writes mono PCM16 WAV output from normalized float samples. */
class WavWriter(private val file: File, private val sampleRate: Int) : AutoCloseable {
    private val stream = FileOutputStream(file)
    private var bytesWritten = 0L
    private var closed = false

    init {
        file.parentFile?.mkdirs()
        stream.write(ByteArray(44))
    }

    @Synchronized
    fun write(samples: FloatArray, count: Int) {
        check(!closed)
        val valid = count.coerceIn(0, samples.size)
        val bytes = ByteArray(valid * 2)
        for (i in 0 until valid) {
            val value = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            bytes[i * 2] = (value and 0xff).toByte()
            bytes[i * 2 + 1] = ((value ushr 8) and 0xff).toByte()
        }
        stream.write(bytes)
        bytesWritten += bytes.size
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        stream.flush()
        stream.close()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            writeInt(raf, (36L + bytesWritten).toInt())
            raf.writeBytes("WAVEfmt ")
            writeInt(raf, 16)
            writeShort(raf, 1)
            writeShort(raf, 1)
            writeInt(raf, sampleRate)
            writeInt(raf, sampleRate * 2)
            writeShort(raf, 2)
            writeShort(raf, 16)
            raf.writeBytes("data")
            writeInt(raf, bytesWritten.toInt())
        }
    }

    private fun writeInt(file: RandomAccessFile, value: Int) {
        repeat(4) { file.write(value ushr (8 * it) and 0xff) }
    }

    private fun writeShort(file: RandomAccessFile, value: Int) {
        repeat(2) { file.write(value ushr (8 * it) and 0xff) }
    }
}
