package app.track.app.ota

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OtaLogicTest {

    private val validRulesJson =
        """{"blacklist_regex":"(?i).*\botp\b.*","min_app_version":1,"version":"1","rules":[]}"""

    private fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

    private fun sign(payload: ByteArray, privateKey: PrivateKey): String {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(payload)
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    private fun publicKeyBase64(keyPair: KeyPair): String =
        Base64.getEncoder().encodeToString(keyPair.public.encoded)

    private fun manifest(
        versionCode: Int = 11,
        rulesRevision: Int = 12,
        minVersionCode: Int = 0,
    ) = OtaManifest(
        versionCode = versionCode,
        versionName = "0.2.9",
        apkUrl = "https://ota.test/apk/track-0.2.9.apk",
        apkSha256 = "a".repeat(64),
        apkSize = 3_145_728,
        releaseNotes = "Fixed the month rollover",
        rulesRevision = rulesRevision,
        rulesUrl = "https://ota.test/rules/our-rules.12.json",
        rulesSha256 = "b".repeat(64),
        minVersionCode = minVersionCode,
    )

    @Test
    fun `a correctly signed manifest verifies`() {
        val keyPair = newKeyPair()
        val payload = """{"versionCode":11,"versionName":"0.2.9"}""".toByteArray()
        val signature = sign(payload, keyPair.private)
        assertTrue(OtaSignature.verify(publicKeyBase64(keyPair), payload, signature))
    }

    @Test
    fun `a tampered manifest is rejected`() {
        val keyPair = newKeyPair()
        val payload = """{"versionCode":11,"versionName":"0.2.9"}""".toByteArray()
        val signature = sign(payload, keyPair.private)
        val tampered = payload.copyOf().apply { this[0] = 'x'.code.toByte() }
        assertFalse(OtaSignature.verify(publicKeyBase64(keyPair), tampered, signature))
    }

    @Test
    fun `a signature from another key is rejected`() {
        val keyPair = newKeyPair()
        val payload = "manifest bytes".toByteArray()
        val otherSignature = sign(payload, newKeyPair().private)
        assertFalse(OtaSignature.verify(publicKeyBase64(keyPair), payload, otherSignature))
    }

    @Test
    fun `a build without a public key trusts nothing`() {
        val keyPair = newKeyPair()
        val payload = "manifest bytes".toByteArray()
        assertFalse(OtaSignature.verify("", payload, sign(payload, keyPair.private)))
        assertFalse(OtaSignature.verify("not-base64", payload, "also-not-base64"))
    }

    @Test
    fun `sha256 checks reject any changed byte`() {
        val bytes = "track ota".toByteArray()
        val expected = OtaSignature.sha256Hex(bytes)
        assertTrue(OtaSignature.matchesSha256(expected, bytes))
        assertTrue(OtaSignature.matchesSha256(expected.uppercase(), bytes))
        assertFalse(OtaSignature.matchesSha256(expected, "track otb".toByteArray()))
        assertFalse(OtaSignature.matchesSha256("abc", bytes))
        assertFalse(OtaSignature.matchesSha256(expected.dropLast(1) + if (expected.last() == '0') '1' else '0', bytes))
    }

    @Test
    fun `app updates need a newer versionCode`() {
        val update = manifest(versionCode = 11)
        assertTrue(update.hasAppUpdate(10))
        assertFalse(update.hasAppUpdate(11))
        assertFalse(manifest(versionCode = 9).hasAppUpdate(10))
    }

    @Test
    fun `minVersionCode asks older installs to update by hand`() {
        val update = manifest(minVersionCode = 10)
        assertTrue(update.requiresManualInstall(9))
        assertFalse(update.requiresManualInstall(10))
        assertFalse(manifest(minVersionCode = 0).requiresManualInstall(1))
    }

    @Test
    fun `rules updates need a newer revision`() {
        assertTrue(manifest(rulesRevision = 12).hasRulesUpdate(11))
        assertFalse(manifest(rulesRevision = 11).hasRulesUpdate(11))
        assertFalse(manifest(rulesRevision = 5).hasRulesUpdate(11))
    }

    @Test
    fun `manifest validation rejects insecure or incomplete data`() {
        assertTrue(manifest().isWellFormed())
        assertFalse(manifest().copy(apkUrl = "http://ota.test/apk.apk").isWellFormed())
        assertFalse(manifest().copy(apkSha256 = "xyz").isWellFormed())
        assertFalse(manifest().copy(apkSize = 0).isWellFormed())
        assertFalse(manifest().copy(versionCode = 0).isWellFormed())
    }

    @Test
    fun `rules fallback keeps bundled rules when no download exists`() {
        val bundled = RulesPack(validRulesJson, 11)
        assertEquals(bundled, selectRules(bundled, null))
    }

    @Test
    fun `rules fallback keeps bundled rules when the download is older`() {
        val bundled = RulesPack(validRulesJson, 11)
        val older = RulesPack(validRulesJson, 10)
        assertEquals(bundled, selectRules(bundled, older))
    }

    @Test
    fun `rules fallback keeps bundled rules when the download has the same revision`() {
        val bundled = RulesPack(validRulesJson, 21)
        val sameRevision = RulesPack("""{"blacklist_regex":"old","min_app_version":1,"version":"1","rules":[]}""", 21)
        assertEquals(bundled, selectRules(bundled, sameRevision))
    }

    @Test
    fun `rules fallback keeps bundled rules when the download does not parse`() {
        val bundled = RulesPack(validRulesJson, 11)
        val corrupt = RulesPack("{ not a rules file", 12)
        assertEquals(bundled, selectRules(bundled, corrupt))
    }

    @Test
    fun `rules fallback adopts a newer valid download`() {
        val bundled = RulesPack("""{"blacklist_regex":"old","min_app_version":1,"version":"1","rules":[]}""", 11)
        val newer = RulesPack(validRulesJson, 12)
        assertEquals(newer, selectRules(bundled, newer))
    }

    @Test
    fun `rules validation accepts a minimal rules file and rejects junk`() {
        assertTrue(validatesAsRules(validRulesJson))
        assertFalse(validatesAsRules("{ not json at all"))
    }

    @Test
    fun `resume check runs when never checked`() {
        val now = 1_000_000_000_000L
        assertTrue(shouldRequestOtaResumeCheck(0L, 0L, now))
        assertTrue(shouldRequestOtaResumeCheck(0L, now - 60L * 60_000L, now), "only failures so far, last one an hour ago")
    }

    @Test
    fun `resume check waits while the last success is fresh`() {
        val now = 1_000_000_000_000L
        val success = now - 60L * 60_000L
        assertFalse(shouldRequestOtaResumeCheck(success, success, now))
        assertFalse(
            shouldRequestOtaResumeCheck(now - OTA_SUCCESS_FRESH_MS + 1L, now - OTA_SUCCESS_FRESH_MS + 1L, now),
            "one millisecond inside six hours is still fresh",
        )
    }

    @Test
    fun `resume check runs once the last success is six hours old`() {
        val now = 1_000_000_000_000L
        val success = now - OTA_SUCCESS_FRESH_MS
        assertTrue(shouldRequestOtaResumeCheck(success, success, now))
    }

    @Test
    fun `resume check waits after a recent failed attempt`() {
        val now = 1_000_000_000_000L
        val success = now - 7L * 60L * 60_000L
        assertFalse(shouldRequestOtaResumeCheck(success, now - 10L * 60_000L, now), "failed ten minutes ago")
        assertFalse(
            shouldRequestOtaResumeCheck(success, now - OTA_ATTEMPT_COOLDOWN_MS + 1L, now),
            "one millisecond inside the cooldown",
        )
        assertTrue(shouldRequestOtaResumeCheck(success, now - OTA_ATTEMPT_COOLDOWN_MS, now), "cooldown exactly met")
        assertTrue(shouldRequestOtaResumeCheck(success, now - 20L * 60_000L, now), "failed twenty minutes ago")
    }

    @Test
    fun `resume check waits when the clock moved backwards`() {
        val now = 1_000_000_000_000L
        assertFalse(shouldRequestOtaResumeCheck(now + 60L * 60_000L, now + 60L * 60_000L, now))
        assertFalse(
            shouldRequestOtaResumeCheck(now - 7L * 60L * 60_000L, now + 5L * 60_000L, now),
            "an attempt time in the future reads as just attempted",
        )
    }

    @Test
    fun `only transient failures retry, at most four attempts`() {
        assertTrue(otaShouldRetry(retryable = true, runAttemptCount = 0))
        assertTrue(otaShouldRetry(retryable = true, runAttemptCount = 1))
        assertTrue(otaShouldRetry(retryable = true, runAttemptCount = 2))
        assertFalse(otaShouldRetry(retryable = true, runAttemptCount = 3), "the fourth attempt ends the run")
        assertFalse(otaShouldRetry(retryable = true, runAttemptCount = 10))
        assertFalse(otaShouldRetry(retryable = false, runAttemptCount = 0), "permanent failures never retry")
        assertEquals(4, OTA_MAX_CHECK_ATTEMPTS)
    }
}
