/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import java.io.File
import java.io.RandomAccessFile

internal class Pcm16WavWriter(
    file: File,
    private val sampleRate: Int,
) : AutoCloseable {
    private val output = RandomAccessFile(file, "rw")
    private var dataBytes = 0L
    private var closed = false

    init {
        require(sampleRate > 0) { "sampleRate must be positive" }
        output.setLength(0L)
        writeHeader(0L)
    }

    fun write(bytes: ByteArray, offset: Int, length: Int) {
        check(!closed) { "WAV writer is closed" }
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length) {
            "invalid PCM byte range"
        }
        require(length % BYTES_PER_SAMPLE == 0) { "PCM16 byte count must be even" }
        output.write(bytes, offset, length)
        dataBytes += length.toLong()
    }

    fun dataByteCount(): Long = dataBytes

    override fun close() {
        if (closed) return
        closed = true
        try {
            output.seek(0L)
            writeHeader(dataBytes)
        } finally {
            output.close()
        }
    }

    private fun writeHeader(dataLength: Long) {
        require(dataLength <= Int.MAX_VALUE.toLong() - 36L) { "WAV capture is too large" }
        output.writeBytes("RIFF")
        writeIntLittleEndian((36L + dataLength).toInt())
        output.writeBytes("WAVE")
        output.writeBytes("fmt ")
        writeIntLittleEndian(16)
        writeShortLittleEndian(1)
        writeShortLittleEndian(CHANNELS)
        writeIntLittleEndian(sampleRate)
        writeIntLittleEndian(sampleRate * CHANNELS * BYTES_PER_SAMPLE)
        writeShortLittleEndian(CHANNELS * BYTES_PER_SAMPLE)
        writeShortLittleEndian(BITS_PER_SAMPLE)
        output.writeBytes("data")
        writeIntLittleEndian(dataLength.toInt())
    }

    private fun writeIntLittleEndian(value: Int) {
        output.write(value and 0xff)
        output.write(value ushr 8 and 0xff)
        output.write(value ushr 16 and 0xff)
        output.write(value ushr 24 and 0xff)
    }

    private fun writeShortLittleEndian(value: Int) {
        output.write(value and 0xff)
        output.write(value ushr 8 and 0xff)
    }

    private companion object {
        const val CHANNELS = 1
        const val BYTES_PER_SAMPLE = 2
        const val BITS_PER_SAMPLE = 16
    }
}
