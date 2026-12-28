package com.mcnaveen.watchrelay.delivery

import com.mcnaveen.watchrelay.data.RelayMessage
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Pairing-code helpers. The code is the shared secret between phone and watch. */
object Pairing {
    const val CODE_LENGTH = 8
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun generateCode(): String {
        val random = SecureRandom()
        return buildString(CODE_LENGTH) {
            repeat(CODE_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        }
    }

    fun normalize(code: String): String = code.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    fun format(code: String): String {
        val n = normalize(code)
        return if (n.length == CODE_LENGTH) n.substring(0, 4) + "-" + n.substring(4) else n
    }
}

/**
 * App-level encryption for notification payloads: PBKDF2-HMAC-SHA256 derives a
 * 256-bit key from the pairing code; AES-256-GCM seals each payload. Wire format
 * of the sealed blob is nonce(12) || ciphertext || tag(16) — the same layout as
 * CryptoKit's AES.GCM.SealedBox.combined, so the watch can open it directly.
 */
object Crypto {
    const val SALT = "WatchRelay/v1/pairing"
    const val ITERATIONS = 120_000
    const val KEY_BITS = 256
    const val NONCE_SIZE = 12
    const val TAG_BITS = 128

    fun deriveKey(pairingCode: String): ByteArray {
        val normalized = Pairing.normalize(pairingCode)
        require(normalized.isNotEmpty()) { "Pairing code is empty" }
        val spec = PBEKeySpec(normalized.toCharArray(), SALT.toByteArray(Charsets.UTF_8), ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun seal(plaintext: ByteArray, key: ByteArray, nonce: ByteArray? = null): ByteArray {
        val iv = nonce ?: ByteArray(NONCE_SIZE).also { SecureRandom().nextBytes(it) }
        require(iv.size == NONCE_SIZE) { "Nonce must be $NONCE_SIZE bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        return iv + cipher.doFinal(plaintext)
    }

    fun open(sealed: ByteArray, key: ByteArray): ByteArray? {
        if (sealed.size <= NONCE_SIZE) return null
        return try {
            val iv = sealed.copyOfRange(0, NONCE_SIZE)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(sealed, NONCE_SIZE, sealed.size - NONCE_SIZE)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * BLE wire protocol.
 * GATT service / characteristic UUIDs are defined on the Android side in BridgeManager;
 * payload bytes are sealed, then split into chunks: [flag byte][up to maxChunkSize-1 data bytes].
 * flag 0x01 = more chunks follow, 0x00 = last chunk.
 */
object Wire {
    const val FLAG_MORE: Byte = 0x01
    const val FLAG_LAST: Byte = 0x00
    const val PROTOCOL_VERSION = 1

    fun encodeMessage(message: RelayMessage): ByteArray = JSONObject()
        .put("v", PROTOCOL_VERSION)
        .put("id", message.id)
        .put("app", message.app)
        .put("title", message.title)
        .put("text", message.text)
        .put("ts", message.timestamp)
        .put("pr", message.priority)
        .toString()
        .toByteArray(Charsets.UTF_8)

    fun frame(sealed: ByteArray, maxChunkSize: Int): List<ByteArray> {
        require(maxChunkSize >= 2) { "maxChunkSize must be at least 2" }
        val dataPerChunk = maxChunkSize - 1
        val chunks = ArrayList<ByteArray>((sealed.size + dataPerChunk - 1) / dataPerChunk)
        var offset = 0
        while (offset < sealed.size) {
            val end = minOf(offset + dataPerChunk, sealed.size)
            val chunk = ByteArray(1 + (end - offset))
            chunk[0] = if (end < sealed.size) FLAG_MORE else FLAG_LAST
            System.arraycopy(sealed, offset, chunk, 1, end - offset)
            chunks += chunk
            offset = end
        }
        if (sealed.isEmpty()) chunks += byteArrayOf(FLAG_LAST)
        return chunks
    }

    /**
     * Empty last chunk. Ends an abandoned partial message on the receiver, which then
     * discards it because it does not decrypt. The next message starts clean.
     */
    fun flushFrame(): ByteArray = byteArrayOf(FLAG_LAST)

    /** Reassembles framed chunks into the original sealed blob. Returns null until the last chunk arrives. */
    class Reassembler {
        private val buffer = ByteArrayOutputStream()

        fun accept(chunk: ByteArray): ByteArray? {
            if (chunk.isEmpty()) return null
            buffer.write(chunk, 1, chunk.size - 1)
            return if (chunk[0] == FLAG_LAST) {
                val complete = buffer.toByteArray()
                buffer.reset()
                complete
            } else {
                null
            }
        }

        fun reset() {
            buffer.reset()
        }
    }
}
