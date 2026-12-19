package com.n4r.earpilot.artwork

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

internal data class RusArtworkUrls(
    val colorId: Int,
    val left: String?,
    val right: String?,
    val case: String?,
    val device: String?,
)

@Singleton
class RealmeRusClient @Inject constructor() {
    internal fun fetch(deviceName: String, preferredColorId: Int? = null): Result<RusArtworkUrls?> = runCatching {
        val keyName = "rus_img_${deviceName.trim()}"
        val requestJson = JSONObject().apply {
            put("typeList", JSONArray().put(keyName))
            put("queryType", 1)
        }.toString()
        val sessionKey = ByteArray(32).also(SecureRandom()::nextBytes)
        val encryptedRequest = RealmeRusCrypto.encryptAesGcm(requestJson, sessionKey)
        val secureKey = RealmeRusCrypto.encryptSessionKey(sessionKey)
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Secure", "ECC")
            setRequestProperty("SecureKey", secureKey)
            setRequestProperty("client", "androidcn")
            setRequestProperty("region", "CN")
        }
        try {
            val body = encryptedRequest.toByteArray(StandardCharsets.US_ASCII)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            check(connection.responseCode in 200..299) { "RUS HTTP ${connection.responseCode}" }
            val encryptedResponse = connection.inputStream.use { it.readTextLimited(MAX_RESPONSE_BYTES) }
            val responseJson = if (encryptedResponse.trimStart().startsWith("{")) {
                encryptedResponse
            } else {
                RealmeRusCrypto.decryptAesGcm(encryptedResponse, sessionKey)
            }
            parseResponse(responseJson, keyName, preferredColorId)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Picks the colour variant: the one the headset reported, else black, else the first usable one.
     */
    internal fun parseResponse(responseJson: String, keyName: String, preferredColorId: Int? = null): RusArtworkUrls? {
        val root = JSONObject(responseJson)
        check(root.optInt("status") == 200) {
            root.optString("message").ifBlank { "RUS request failed" }
        }
        val config = root.optJSONObject("result")?.optJSONObject(keyName) ?: return null
        val identifiers = config.optJSONArray("imgIdentifiers") ?: return null
        val candidates = buildList {
            for (index in 0 until identifiers.length()) {
                identifiers.optString(index).toIntOrNull()?.let(::add)
            }
        }
        val selectedColor = candidates.firstOrNull { it == preferredColorId && config.hasUsableVariant(it) }
            ?: candidates.firstOrNull { it == COLOR_BLACK && config.hasUsableVariant(it) }
            ?: candidates.firstOrNull { config.hasUsableVariant(it) }
            ?: return null
        fun value(type: String): String? = config.optString("img_${selectedColor}_$type")
            .takeIf(String::isNotBlank)
            ?.takeIf(::isAllowedAssetUrl)
        val case = value("box")
        return RusArtworkUrls(
            colorId = selectedColor,
            left = value("left"),
            right = value("right"),
            case = case,
            device = value("device") ?: value("disconnect") ?: case,
        )
    }

    private fun JSONObject.hasUsableVariant(colorId: Int): Boolean =
        listOf("left", "right", "box", "device", "disconnect")
            .any { optString("img_${colorId}_$it").takeIf(String::isNotBlank)?.let(::isAllowedAssetUrl) == true }

    companion object {
        private const val ENDPOINT = "https://iot-cn-ota.realme.com/api/common/config/get"
        private const val COLOR_BLACK = 2
        private const val CONNECT_TIMEOUT_MILLIS = 15_000
        private const val READ_TIMEOUT_MILLIS = 30_000
        private const val MAX_RESPONSE_BYTES = 1024 * 1024

        fun isAllowedAssetUrl(value: String): Boolean = runCatching {
            val uri = URI(value)
            val host = uri.host.orEmpty().lowercase()
            uri.scheme.equals("https", ignoreCase = true) &&
                (host == "realme.net" || host.endsWith(".realme.net")) &&
                uri.userInfo == null && uri.fragment == null
        }.getOrDefault(false)
    }
}

internal object RealmeRusCrypto {
    private const val SERVER_PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEybZKYxj9SvlAjwLylCX518ed8VFZjX6N7LYiLQlQzJyQeVWGeXFhmsD05fbYtGATO1wm5CT1DU6HYQIiSEYFPQ=="

    fun encryptSessionKey(sessionKey: ByteArray): String {
        val encodedServerKey = Base64.getDecoder().decode(SERVER_PUBLIC_KEY)
        val serverKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(encodedServerKey)) as ECPublicKey
        val generator = KeyPairGenerator.getInstance("EC").apply {
            initialize(serverKey.params, SecureRandom())
        }
        val ephemeral = generator.generateKeyPair()
        val agreement = KeyAgreement.getInstance("ECDH").apply {
            init(ephemeral.private)
            doPhase(serverKey, true)
        }
        val sharedSecret = agreement.generateSecret()
        val ephemeralPoint = encodeUncompressed(ephemeral.public as ECPublicKey)
        val plaintext = sessionKey.toHex().toByteArray(StandardCharsets.UTF_8)
        val derived = kdf2Sha1(ephemeralPoint + sharedSecret, 16 + plaintext.size)
        val ciphertext = ByteArray(plaintext.size) { index ->
            (plaintext[index].toInt() xor derived[16 + index].toInt()).toByte()
        }
        val mac = Mac.getInstance("HmacSHA1").apply {
            init(SecretKeySpec(derived.copyOfRange(0, 16), "HmacSHA1"))
            update(ciphertext)
            update(ByteArray(8))
        }.doFinal()
        return Base64.getEncoder().encodeToString(ephemeralPoint + ciphertext + mac)
    }

    fun encryptAesGcm(plaintext: String, key: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val envelope = ByteBuffer.allocate(1 + cipher.iv.size + ciphertext.size)
            .put(cipher.iv.size.toByte())
            .put(cipher.iv)
            .put(ciphertext)
            .array()
        return envelope.toHex()
    }

    fun decryptAesGcm(encryptedHex: String, key: ByteArray): String {
        val envelope = ByteBuffer.wrap(encryptedHex.trim().hexToBytes())
        val iv = ByteArray(envelope.get().toInt() and 0xFF).also(envelope::get)
        val ciphertext = ByteArray(envelope.remaining()).also(envelope::get)
        val plaintext = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            doFinal(ciphertext)
        }
        return plaintext.toString(StandardCharsets.UTF_8)
    }

    private fun encodeUncompressed(publicKey: ECPublicKey): ByteArray {
        val coordinateSize = (publicKey.params.curve.field.fieldSize + 7) / 8
        return byteArrayOf(0x04) +
            publicKey.w.affineX.toByteArray().unsignedFixed(coordinateSize) +
            publicKey.w.affineY.toByteArray().unsignedFixed(coordinateSize)
    }

    private fun ByteArray.unsignedFixed(size: Int): ByteArray {
        val result = ByteArray(size)
        val sourceOffset = (this.size - size).coerceAtLeast(0)
        val copyLength = this.size.coerceAtMost(size)
        copyInto(result, destinationOffset = size - copyLength, startIndex = sourceOffset)
        return result
    }

    private fun kdf2Sha1(seed: ByteArray, outputLength: Int): ByteArray {
        val result = ByteArray(outputLength)
        var offset = 0
        var counter = 1
        while (offset < outputLength) {
            val block = MessageDigest.getInstance("SHA-1").run {
                update(seed)
                update(ByteBuffer.allocate(4).putInt(counter++).array())
                digest()
            }
            val copyLength = block.size.coerceAtMost(outputLength - offset)
            block.copyInto(result, destinationOffset = offset, endIndex = copyLength)
            offset += copyLength
        }
        return result
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }

    private fun String.hexToBytes(): ByteArray {
        require(length % 2 == 0) { "Invalid encrypted response" }
        return ByteArray(length / 2) { index -> substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }
}

private fun java.io.InputStream.readTextLimited(maxBytes: Int): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        total += read
        check(total <= maxBytes) { "RUS response is too large" }
        output.write(buffer, 0, read)
    }
    return output.toString(StandardCharsets.UTF_8.name())
}
