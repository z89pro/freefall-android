package dev.freefall.android.protocol

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Owner proof handshake matching `clients/core/src/owner.rs` and `server/__init__.py`:
 * - Client sends `HMAC-SHA256(token, "freefall owner app\n" + nonce)` as lowercase hex.
 * - Brain answers `HMAC-SHA256(token, "freefall owner brain\n" + nonce)` as lowercase hex.
 *
 * The token itself never crosses the WebSocket.
 */
object OwnerProof {
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val NONCE_BYTES = 32
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val random = SecureRandom()

    enum class Role(val label: String) {
        APP("freefall owner app\n"),
        BRAIN("freefall owner brain\n"),
    }

    /** Generates 32 random bytes encoded as 64 lowercase hex characters. */
    fun randomNonce(): String {
        val bytes = ByteArray(NONCE_BYTES)
        random.nextBytes(bytes)
        return toHex(bytes)
    }

    /** Computes lowercase hex `HMAC-SHA256(token, role.label + nonce)`. */
    fun proof(token: String, role: Role, nonce: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(token.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        val message = (role.label + nonce).toByteArray(Charsets.UTF_8)
        return toHex(mac.doFinal(message))
    }

    /** Constant-time equality check for hex proofs. */
    fun matches(a: String, b: String): Boolean {
        val ab = a.toByteArray(Charsets.UTF_8)
        val bb = b.toByteArray(Charsets.UTF_8)
        if (ab.size != bb.size) return false
        var diff = 0
        for (i in ab.indices) {
            diff = diff or (ab[i].toInt() xor bb[i].toInt())
        }
        return diff == 0
    }

    /** Checks whether a nonce matches the protocol pattern `^[A-Za-z0-9]{32,128}$`. */
    fun isValidNonce(nonce: String): Boolean =
        nonce.length in 32..128 && nonce.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }

    /** Checks whether a proof matches the protocol pattern `^[0-9a-f]{64}$`. */
    fun isValidProofHex(proof: String): Boolean =
        proof.length == 64 && proof.all { it in '0'..'9' || it in 'a'..'f' }

    private fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }
}
