package com.subtitlemaker.app.audio

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 16kHz mono 16비트 little-endian 원시 PCM 파일. */
class PcmFile(val file: File) : PcmSource {
    override val sampleCount: Long get() = file.length() / 2

    override fun read(startSample: Long, count: Int): ShortArray {
        val from = startSample.coerceIn(0, sampleCount)
        val n = minOf(count.toLong(), sampleCount - from).toInt()
        if (n <= 0) return ShortArray(0)
        val bytes = ByteArray(n * 2)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(from * 2)
            raf.readFully(bytes)
        }
        val out = ShortArray(n)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
        return out
    }

    class Writer internal constructor(file: File) : Closeable {
        private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
        fun write(samples: ShortArray) {
            val b = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            b.asShortBuffer().put(samples)
            out.write(b.array())
        }
        override fun close() = out.close()
    }

    companion object {
        fun writer(file: File): Writer = Writer(file)
    }
}
