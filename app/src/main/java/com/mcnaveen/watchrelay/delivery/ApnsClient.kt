package com.mcnaveen.watchrelay.delivery

import com.mcnaveen.watchrelay.data.AppSettings
import com.mcnaveen.watchrelay.data.RelayMessage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Sends alert pushes straight to Apple's APNs from the phone (HTTP/2 + ES256 provider
 * token), the same approach used by WatchBridge. No relay server in between. Used only
 * when the watch app is closed, not subscribed over BLE, or does not confirm a BLE alert.
 */
object ApnsClient {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }
    private val jsonMedia = "application/json".toMediaType()
    private val sendLock = Mutex()

    private var jwtCache: Triple<String, Long, String>? = null // token, issuedAtSeconds, keyFingerprint
    private const val JWT_LIFETIME_S = 45 * 60L

    data class SendResult(val ok: Boolean, val detail: String)

    fun parseKey(pem: String): PrivateKey {
        val body = pem.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("-----") }
            .joinToString("")
        require(body.isNotBlank()) { "empty key" }
        val der = Base64.getDecoder().decode(body)
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(der))
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** DER SEQUENCE{INTEGER r, INTEGER s} -> raw 64-byte r||s, as JOSE ES256 requires. */
    fun derToJose(der: ByteArray): ByteArray {
        var i = 1
        val seqLen = der[i].toInt() and 0xff
        i += if (seqLen and 0x80 != 0) 1 + (seqLen and 0x7f) else 1
        fun readInt(): ByteArray {
            require(der[i] == 0x02.toByte()) { "bad DER signature" }
            val len = der[i + 1].toInt() and 0xff
            val v = der.copyOfRange(i + 2, i + 2 + len)
            i += 2 + len
            return v
        }
        val r = readInt()
        val s = readInt()
        val out = ByteArray(64)
        fun put(v: ByteArray, off: Int) {
            val t = if (v.size > 32) v.copyOfRange(v.size - 32, v.size) else v
            System.arraycopy(t, 0, out, off + 32 - t.size, t.size)
        }
        put(r, 0)
        put(s, 32)
        return out
    }

    /** Builds a fresh APNs provider JWT (ES256). Exposed for tests / callers without caching. */
    fun createProviderToken(teamId: String, keyId: String, pem: String, issuedAt: Long): String {
        val header = base64Url("""{"alg":"ES256","kid":"$keyId"}""".toByteArray(Charsets.UTF_8))
        val claims = base64Url("""{"iss":"$teamId","iat":$issuedAt}""".toByteArray(Charsets.UTF_8))
        val input = "$header.$claims"
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(parseKey(pem))
            update(input.toByteArray(Charsets.UTF_8))
            sign()
        }
        return "$input.${base64Url(derToJose(der))}"
    }

    @Synchronized
    private fun cachedToken(settings: AppSettings): String {
        val now = System.currentTimeMillis() / 1000
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(
            "${settings.apnsTeamId}|${settings.apnsKeyId}|${settings.apnsKeyPem}".toByteArray(),
        ).joinToString("") { "%02x".format(it) }
        jwtCache?.let { (tok, issued, fp) ->
            if (fp == fingerprint && now - issued < JWT_LIFETIME_S) return tok
        }
        val token = createProviderToken(settings.apnsTeamId.trim(), settings.apnsKeyId.trim(), settings.apnsKeyPem, now)
        jwtCache = Triple(token, now, fingerprint)
        return token
    }

    /**
     * Same identifier the watch app gives its own notification for this alert, so a late
     * Bluetooth copy replaces the push in Notification Center. APNs allows 64 bytes.
     */
    fun collapseId(messageId: String): String = "watchrelay-$messageId".take(64)

    suspend fun send(settings: AppSettings, message: RelayMessage): SendResult = sendLock.withLock {
        val token = settings.apnsToken.trim()
        if (!settings.apnsReady) {
            return SendResult(false, "APNs is not configured — import a key and let the watch app share its token")
        }
        val jwt = try {
            cachedToken(settings)
        } catch (e: Exception) {
            return SendResult(false, "APNs key couldn't be used: ${e.message ?: e.javaClass.simpleName}")
        }

        val isTest = message.source == "test"
        val alert = JSONObject().apply {
            put("title", message.title)
            if (!isTest && message.app.isNotBlank() && message.app != message.title) put("subtitle", message.app)
            put("body", message.text.take(1800))
        }
        val aps = JSONObject()
            .put("alert", alert)
            .put("sound", "default")
            .put("thread-id", message.source)
            .put("interruption-level", if (message.priority >= 4) "time-sensitive" else "active")
        val payload = JSONObject()
            .put("aps", aps)
            .put("app", message.app)
            .put("title", message.title)
            .put("text", message.text)
            .put("source", message.source)

        val host = if (settings.apnsSandbox) "https://api.sandbox.push.apple.com" else "https://api.push.apple.com"
        val request = Request.Builder()
            .url("$host/3/device/$token")
            .header("authorization", "bearer $jwt")
            .header("apns-topic", settings.apnsTopic.trim())
            .header("apns-push-type", "alert")
            .header("apns-priority", "10")
            .header("apns-collapse-id", collapseId(message.id))
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    SendResult(true, "Sent via Apple Push (APNs) · watch app can stay closed")
                } else {
                    val reason = runCatching { JSONObject(body).optString("reason") }.getOrNull().orEmpty()
                    SendResult(false, "APNs rejected (HTTP ${response.code}): ${reason.ifBlank { body.take(120) }}")
                }
            }
        } catch (e: Exception) {
            SendResult(false, "APNs network error: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
