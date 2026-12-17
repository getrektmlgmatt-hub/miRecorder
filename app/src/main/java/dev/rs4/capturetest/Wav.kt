package dev.rs4.capturetest

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10

object Wav {
    /** Writes a mono 16-bit WAV. */
    fun write(out: OutputStream, pcm: ByteArray, rate: Int) {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
        h.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
        h.putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size)
        out.write(h.array())
        out.write(pcm)
    }

    /** Peak level and share of samples that are not near-silent. */
    fun describe(pcm: ByteArray): String {
        if (pcm.size < 2) return "NO DATA"
        val s = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var peak = 0
        var loud = 0
        for (i in 0 until s.limit()) {
            val v = abs(s.get(i).toInt())
            if (v > peak) peak = v
            if (v > 100) loud++
        }
        if (peak == 0) return "COMPLETE SILENCE"
        val db = 20 * log10(peak / 32768.0)
        return "peak %.0f dB, sound in %d%% of it".format(db, loud * 100L / s.limit())
    }
}
