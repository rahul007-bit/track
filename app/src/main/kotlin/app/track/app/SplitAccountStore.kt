package app.track.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SplitAccount(
    val name: String,
    val phone: String,
    val userId: String,
    val token: String,
)

/** Account storage behind an interface so sync tests can use an in-memory fake. */
interface SplitAccountStore {
    fun load(): SplitAccount?
    fun save(account: SplitAccount)
    fun clear()
}

internal const val SPLIT_ACCOUNT_PREFS = "split_account"

/**
 * The account lives in its own prefs file (`shared_prefs/split_account.xml`), which is excluded
 * from track's backup zip and from Android backup; the token is AES-GCM sealed with a
 * non-exportable Android Keystore key. A new phone signs in again with phone + PIN.
 */
class KeystoreSplitAccountStore(context: Context) : SplitAccountStore {
    private val prefs = context.applicationContext.getSharedPreferences(SPLIT_ACCOUNT_PREFS, Context.MODE_PRIVATE)

    override fun load(): SplitAccount? {
        val name = prefs.getString(KEY_NAME, null) ?: return null
        val phone = prefs.getString(KEY_PHONE, null) ?: return null
        val userId = prefs.getString(KEY_USER_ID, null) ?: return null
        val sealed = prefs.getString(KEY_TOKEN, null) ?: return null
        val token = runCatching { open(sealed) }.getOrNull()
        if (token.isNullOrEmpty()) {
            clear()
            return null
        }
        return SplitAccount(name = name, phone = phone, userId = userId, token = token)
    }

    override fun save(account: SplitAccount) {
        prefs.edit()
            .putString(KEY_NAME, account.name)
            .putString(KEY_PHONE, account.phone)
            .putString(KEY_USER_ID, account.userId)
            .putString(KEY_TOKEN, seal(account.token))
            .commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
    }

    private fun seal(token: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun open(sealed: String): String {
        val combined = Base64.decode(sealed, Base64.NO_WRAP)
        require(combined.size > IV_BYTES) { "Short sealed token" }
        val iv = combined.copyOfRange(0, IV_BYTES)
        val encrypted = combined.copyOfRange(IV_BYTES, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "track_split_account_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_NAME = "name"
        const val KEY_PHONE = "phone"
        const val KEY_USER_ID = "userId"
        const val KEY_TOKEN = "token"
    }
}
