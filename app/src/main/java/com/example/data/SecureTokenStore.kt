package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "SecureTokenStore"
private const val KEY_ALIAS = "sketch_to_image_cf_aes_key"
private const val PREFS_NAME = "cloudflare_secure_prefs"
private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_BITS = 128

private const val KEY_ACCESS_TOKEN = "cf_access_token"
private const val KEY_REFRESH_TOKEN = "cf_refresh_token"
private const val KEY_EXPIRES_AT = "cf_expires_at"
private const val KEY_ACCOUNT_ID = "cf_account_id"
private const val KEY_ACCOUNT_NAME = "cf_account_name"
private const val KEY_ACCOUNTS_JSON = "cf_accounts_json"
private const val KEY_PENDING_STATE = "cf_pending_state"
private const val KEY_PENDING_VERIFIER = "cf_pending_verifier"

data class CloudflareAccount(
    val id: String,
    val name: String
)

data class CloudflareSession(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtEpochMs: Long,
    val accountId: String,
    val accountName: String,
    val availableAccounts: List<CloudflareAccount>
)

/**
 * Encrypts Cloudflare OAuth tokens and PKCE session state at rest using an
 * AES-256-GCM key stored inside the hardware-backed Android Keystore.
 */
class SecureTokenStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrBlank()) return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) return null
            val ivSize = combined[0].toInt() and 0xFF
            if (combined.size <= 1 + ivSize) return null
            val iv = combined.copyOfRange(1, 1 + ivSize)
            val cipherText = combined.copyOfRange(1 + ivSize, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decrypt stored credential", e)
            null
        }
    }

    fun savePendingPkce(state: String, codeVerifier: String) {
        prefs.edit()
            .putString(KEY_PENDING_STATE, encrypt(state))
            .putString(KEY_PENDING_VERIFIER, encrypt(codeVerifier))
            .commit()
    }

    fun consumePendingPkce(): Pair<String, String>? {
        val state = decrypt(prefs.getString(KEY_PENDING_STATE, null))
        val verifier = decrypt(prefs.getString(KEY_PENDING_VERIFIER, null))
        prefs.edit()
            .remove(KEY_PENDING_STATE)
            .remove(KEY_PENDING_VERIFIER)
            .commit()
        return if (!state.isNullOrBlank() && !verifier.isNullOrBlank()) state to verifier else null
    }

    fun saveSession(session: CloudflareSession) {
        val accountsArray = JSONArray().apply {
            session.availableAccounts.forEach { account ->
                put(JSONObject().apply {
                    put("id", account.id)
                    put("name", account.name)
                })
            }
        }
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, encrypt(session.accessToken))
            .apply {
                if (!session.refreshToken.isNullOrBlank()) {
                    putString(KEY_REFRESH_TOKEN, encrypt(session.refreshToken))
                } else {
                    remove(KEY_REFRESH_TOKEN)
                }
            }
            .putLong(KEY_EXPIRES_AT, session.expiresAtEpochMs)
            .putString(KEY_ACCOUNT_ID, encrypt(session.accountId))
            .putString(KEY_ACCOUNT_NAME, encrypt(session.accountName))
            .putString(KEY_ACCOUNTS_JSON, encrypt(accountsArray.toString()))
            .commit()
    }

    fun loadSession(): CloudflareSession? {
        val accessToken = decrypt(prefs.getString(KEY_ACCESS_TOKEN, null)) ?: return null
        val accountId = decrypt(prefs.getString(KEY_ACCOUNT_ID, null)) ?: return null
        val accountName = decrypt(prefs.getString(KEY_ACCOUNT_NAME, null)) ?: accountId
        val refreshToken = decrypt(prefs.getString(KEY_REFRESH_TOKEN, null))
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        val accountsJson = decrypt(prefs.getString(KEY_ACCOUNTS_JSON, null))
        val accounts = parseAccounts(accountsJson).ifEmpty {
            listOf(CloudflareAccount(accountId, accountName))
        }
        return CloudflareSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtEpochMs = expiresAt,
            accountId = accountId,
            accountName = accountName,
            availableAccounts = accounts
        )
    }

    fun switchAccount(account: CloudflareAccount): CloudflareSession? {
        val current = loadSession() ?: return null
        val updated = current.copy(accountId = account.id, accountName = account.name)
        saveSession(updated)
        return updated
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    private fun parseAccounts(raw: String?): List<CloudflareAccount> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { idx ->
                val obj = array.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("id")
                val name = obj.optString("name").ifBlank { id }
                if (id.isNotBlank()) CloudflareAccount(id, name) else null
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
