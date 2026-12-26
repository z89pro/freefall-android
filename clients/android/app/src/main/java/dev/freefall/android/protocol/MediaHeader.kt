package dev.freefall.android.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Binary media frame kinds matching `x-media.kinds` in `protocol/freefall-protocol.v1.json`.
 */
enum class MediaKind(val wireByte: Byte) {
    /** Client -> brain JPEG screen frame. */
    SCREEN_FRAME(1),

    /** Client -> brain PCM16 24 kHz mono audio. */
    AUDIO_IN(2),

    /** Brain -> client PCM16 24 kHz mono agent voice. */
    VOICE_OUT(3),
    ;

    companion object {
        fun fromByte(value: Byte): MediaKind? = entries.firstOrNull { it.wireByte == value }
    }
}

/**
 * Decoded binary media frame: 13-byte big-endian header (`>BdI`) followed by raw payload.
 */
data class MediaFrame(
    val kind: MediaKind,
    val ts: Double,
    val seq: Long,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediaFrame) return false
        return kind == other.kind && ts == other.ts && seq == other.seq && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + ts.hashCode()
        result = 31 * result + seq.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/**
 * Encoder/decoder for the 13-byte big-endian binary media header:
 * `[1 byte kind: uint8][8 bytes ts: float64][4 bytes seq: uint32][payload]`.
 */
object MediaHeader {
    const val HEADER_BYTES: Int = 13
    const val MAX_UINT32: Long = 0xFFFF_FFFFL

    fun encode(kind: MediaKind, ts: Double, seq: Long, payload: ByteArray): ByteArray {
        require(ts.isFinite() && ts >= 0.0) { "Invalid media timestamp: $ts" }
        require(seq in 0..MAX_UINT32) { "Media sequence out of uint32 range: $seq" }

        val buffer = ByteBuffer.allocate(HEADER_BYTES + payload.size).order(ByteOrder.BIG_ENDIAN)
        buffer.put(kind.wireByte)
        buffer.putDouble(ts)
        buffer.putInt(seq.toInt())
        buffer.put(payload)
        return buffer.array()
    }

    fun encodeHeader(kind: MediaKind, ts: Double, seq: Long): ByteArray =
        encode(kind, ts, seq, ByteArray(0))

    fun decode(frame: ByteArray): MediaFrame {
        if (frame.size < HEADER_BYTES) {
            throw IllegalArgumentException("Short media frame: expected at least $HEADER_BYTES bytes, got ${frame.size}")
        }
        val buffer = ByteBuffer.wrap(frame, 0, HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
        val kindByte = buffer.get()
        val kind = MediaKind.fromByte(kindByte)
            ?: throw IllegalArgumentException("Unknown media kind: ${kindByte.toInt() and 0xFF}")
        val ts = buffer.getDouble()
        if (!ts.isFinite() || ts < 0.0) {
            throw IllegalArgumentException("Invalid media timestamp: $ts")
        }
        val seq = buffer.getInt().toLong() and MAX_UINT32
        val payload = frame.copyOfRange(HEADER_BYTES, frame.size)
        return MediaFrame(kind = kind, ts = ts, seq = seq, payload = payload)
    }
}
