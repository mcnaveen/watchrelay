package com.mcnaveen.watchrelay

import com.mcnaveen.watchrelay.data.AppSettings
import com.mcnaveen.watchrelay.data.RelayMessage
import com.mcnaveen.watchrelay.delivery.ApnsClient
import com.mcnaveen.watchrelay.delivery.Crypto
import com.mcnaveen.watchrelay.delivery.DedupeCache
import com.mcnaveen.watchrelay.delivery.ForwardFilter
import com.mcnaveen.watchrelay.delivery.NotificationComposer
import com.mcnaveen.watchrelay.delivery.Pairing
import com.mcnaveen.watchrelay.delivery.Wire
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    private val hex = "0123456789abcdef"

    private fun toHex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun pbkdf2MatchesSharedVector() {
        // Vector computed independently with Python hashlib.pbkdf2_hmac and JCA; the watch uses the same vector.
        val key = Crypto.deriveKey("ABCD2345")
        assertEquals("4862c3b7a38d400dfd2d35fb6e22f5b67a0e4f0c5686edf14852d328634067ab", toHex(key))
        // Normalization: lowercase + dashes/spaces must derive the same key.
        assertEquals(toHex(key), toHex(Crypto.deriveKey("abcd-2345")))
    }

    @Test
    fun sealMatchesSharedVectorAndOpens() {
        val key = Crypto.deriveKey("ABCD2345")
        val nonce = ByteArray(12) { it.toByte() }
        val plaintext = """{"v":1,"id":"test-1","app":"WhatsApp","title":"WhatsApp","text":"Hi from Android","ts":1700000000000,"pr":3}"""
        val sealed = Crypto.seal(plaintext.toByteArray(Charsets.UTF_8), key, nonce)
        assertEquals(
            "000102030405060708090a0bf4fe2b74d00899b70d4a492818363a9258cf334f5ea356f0e287f4eb8c39bb385d98262ec941ba41532cc8d279da3a549b3480e689d5ee4c757f6195ef21c447208e5f01a0d907ba6d8f3ad276ebffeb2b13350e8b44068330d8983bf52824e823b0ff3d00b34d028d110380053bbb07a7637bb50d37a1dee0bea976",
            toHex(sealed),
        )
        assertArrayEquals(plaintext.toByteArray(Charsets.UTF_8), Crypto.open(sealed, key))
        // Wrong key and tampered ciphertext must fail.
        assertNull(Crypto.open(sealed, Crypto.deriveKey("ZZZZ9999")))
        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }
        assertNull(Crypto.open(tampered, key))
    }

    @Test
    fun framesSplitAndReassembleForAnyMtu() {
        val key = Crypto.deriveKey("ABCD2345")
        val message = RelayMessage(
            id = "abc-123",
            app = "WhatsApp",
            title = "WhatsApp",
            text = "A".repeat(700),
            timestamp = 1_700_000_000_000,
            priority = 4,
            source = "com.whatsapp",
        )
        val sealed = Crypto.seal(Wire.encodeMessage(message), key)
        for (maxChunk in listOf(20, 64, 181, 514)) {
            val frames = Wire.frame(sealed, maxChunk)
            assertTrue(frames.isNotEmpty())
            frames.forEach { assertTrue(it.size <= maxChunk) }
            frames.dropLast(1).forEach { assertEquals(Wire.FLAG_MORE, it[0]) }
            assertEquals(Wire.FLAG_LAST, frames.last()[0])

            val reassembler = Wire.Reassembler()
            var out: ByteArray? = null
            frames.forEach { frame ->
                out = reassembler.accept(frame) ?: out
            }
            assertNotNull(out)
            assertArrayEquals(sealed, out)
            val decoded = JSONObject(String(Crypto.open(out!!, key)!!, Charsets.UTF_8))
            assertEquals("abc-123", decoded.getString("id"))
            assertEquals("WhatsApp", decoded.getString("app"))
            assertEquals(4, decoded.getInt("pr"))
            assertEquals("A".repeat(700), decoded.getString("text"))
        }
    }

    @Test
    fun pairingCodeShape() {
        val code = Pairing.generateCode()
        assertEquals(8, code.length)
        assertTrue(code.all { it in "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" })
        assertEquals("ABCD-2345", Pairing.format("abcd2345"))
        assertEquals("ABCD2345", Pairing.normalize(" abcd-2345 "))
    }

    @Test
    fun composerShowsAppAndSender() {
        val out = NotificationComposer.composeForApp("WhatsApp", "Alice", "Dinner at 8?", true)
        assertEquals("WhatsApp", out.title)
        assertEquals("Alice: Dinner at 8?", out.message)

        val sameAsApp = NotificationComposer.composeForApp("Gmail", "Gmail", "1 new message", true)
        assertEquals("1 new message", sameAsApp.message)

        val noAppName = NotificationComposer.composeForApp("WhatsApp", "Alice", "Dinner at 8?", false)
        assertEquals("Alice", noAppName.title)
        assertEquals("Dinner at 8?", noAppName.message)

        assertEquals(4, NotificationComposer.mapPriority(2))
        assertEquals(2, NotificationComposer.mapPriority(-2))
        assertEquals(3, NotificationComposer.mapPriority(0))
    }

    @Test
    fun forwardFilterRespectsSettings() {
        val candidate = ForwardFilter.Candidate("com.whatsapp", isGroupSummary = false, isOngoing = false, title = "Alice", text = "Hi")
        val on = AppSettings(bridgeEnabled = true)
        assertTrue(ForwardFilter.shouldForward(candidate, on, "com.mcnaveen.watchrelay"))
        assertFalse(ForwardFilter.shouldForward(candidate, on.copy(bridgeEnabled = false), "com.mcnaveen.watchrelay"))
        assertFalse(ForwardFilter.shouldForward(candidate, on, "com.whatsapp"))
        assertFalse(ForwardFilter.shouldForward(candidate.copy(isGroupSummary = true), on, "com.mcnaveen.watchrelay"))
        assertFalse(ForwardFilter.shouldForward(candidate.copy(isOngoing = true), on, "com.mcnaveen.watchrelay"))
        assertTrue(ForwardFilter.shouldForward(candidate.copy(isOngoing = true), on.copy(forwardOngoing = true), "com.mcnaveen.watchrelay"))
        // A ringing call is often ongoing, but should always be forwarded.
        assertTrue(
            ForwardFilter.shouldForward(
                candidate.copy(packageName = "com.google.android.dialer", isOngoing = true, isIncomingCall = true),
                on,
                "com.mcnaveen.watchrelay",
            ),
        )
        val selected = on.copy(forwardAllApps = false, selectedPackages = setOf("com.whatsapp"))
        assertTrue(ForwardFilter.shouldForward(candidate, selected, "com.mcnaveen.watchrelay"))
        assertFalse(ForwardFilter.shouldForward(candidate.copy(packageName = "com.other"), selected, "com.mcnaveen.watchrelay"))
        assertFalse(ForwardFilter.shouldForward(candidate.copy(title = "", text = ""), on, "com.mcnaveen.watchrelay"))
    }

    @Test
    fun dedupeSuppressesRepeatsWithinWindow() {
        val cache = DedupeCache()
        assertFalse(cache.isDuplicate("k1", "sig", 1_000, 8_000))
        assertTrue(cache.isDuplicate("k1", "sig", 2_000, 8_000))
        // Content change is not a duplicate.
        assertFalse(cache.isDuplicate("k1", "sig2", 3_000, 8_000))
        // Expired window allows it again.
        assertFalse(cache.isDuplicate("k1", "sig2", 20_000, 8_000))
    }

    @Test
    fun flushFrameDiscardsAbandonedPartialMessage() {
        val key = Crypto.deriveKey("ABCD2345")
        val abandoned = Wire.frame(Crypto.seal(ByteArray(100) { 1 }, key), 20)
        val next = "next alert".toByteArray()
        val reassembler = Wire.Reassembler()

        assertNull(reassembler.accept(abandoned[0]))
        val partial = reassembler.accept(Wire.flushFrame())
        assertNull(Crypto.open(partial!!, key))

        val complete = Wire.frame(Crypto.seal(next, key), 20).firstNotNullOf { reassembler.accept(it) }
        assertArrayEquals(next, Crypto.open(complete, key))
    }

    @Test
    fun collapseIdMatchesWatchNotificationIdentifier() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        assertEquals("watchrelay-$id", ApnsClient.collapseId(id))
        assertTrue(ApnsClient.collapseId("x".repeat(200)).length <= 64)
    }
}
