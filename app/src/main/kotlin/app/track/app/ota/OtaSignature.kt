package app.track.app.ota

import java.io.File
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Detached manifest signature: ECDSA P-256 over the exact bytes of manifest.json,
 * SHA256withECDSA, signature stored base64 in manifest.sig.
 */
object OtaSignature {

    private val hexDigits = "0123456789abcdef".toCharArray()

    fun sha256Hex(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    private fun toHex(digest: ByteArray): String {
        val result = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val value = digest[i].toInt() and 0xff
            result[i * 2] = hexDigits[value ushr 4]
            result[i * 2 + 1] = hexDigits[value and 0x0f]
        }
        return String(result)
    }

    fun isSha256Hex(value: String): Boolean =
        value.length == 64 && value.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }

    fun matchesSha256(expectedHex: String, bytes: ByteArray): Boolean =
        isSha256Hex(expectedHex) && sha256Hex(bytes).equals(expectedHex, ignoreCase = true)

    fun matchesSha256(expectedHex: String, file: File): Boolean =
        isSha256Hex(expectedHex) && sha256Hex(file).equals(expectedHex, ignoreCase = true)

    /** False for a missing key, bad base64, wrong curve or a signature over other bytes. */
    fun verify(publicKeyBase64: String, payload: ByteArray, signatureBase64: String): Boolean {
        if (publicKeyBase64.isBlank() || signatureBase64.isBlank()) return false
        return runCatching {
            val keyBytes = Base64.getMimeDecoder().decode(publicKeyBase64.trim())
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(key)
            verifier.update(payload)
            verifier.verify(Base64.getMimeDecoder().decode(signatureBase64.trim()))
        }.getOrDefault(false)
    }
}
