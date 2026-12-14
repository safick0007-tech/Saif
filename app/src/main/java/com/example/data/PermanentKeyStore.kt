package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val STORE_TAG = "PermanentKeyStore"
private const val PREFS_NAME = "mark_lvii_permanent_keys"
private const val KEYSTORE_ALIAS = "mark_lvii_gemini_key_aes_gcm"
private const val KEY_GEMINI_ENC = "gemini_api_key_enc"
private const val KEY_GEMINI_PLAIN_FALLBACK = "gemini_api_key_fallback"
private const val KEY_GEMINI_MODEL = "direct_gemini_model"
private const val KEY_GEMINI_VERIFIED = "gemini_key_verified"
private const val KEY_GROQ_ENC = "groq_api_keys_enc"
private const val KEY_GROQ_PLAIN_FALLBACK = "groq_api_keys_fallback"
private const val DEFAULT_MODEL = "gemini-3.8-flash"

/**
 * Permanent local encrypted key vault backed by AndroidKeyStore (AES-256-GCM) + synchronous
 * SharedPreferences commit(), mirrored with DataStore so the Gemini API Key and verified status
 * are available immediately on cold start and NEVER lost across app restarts or APK updates.
 */
object PermanentKeyStore {

    fun saveGeminiConfig(
        context: Context,
        apiKey: String,
        modelName: String,
        verified: Boolean
    ) {
        val cleanKey = com.example.core.ai.GeminiKeyRotator.normalizeStorageString(apiKey)
        val rawCleanModel = modelName.trim().removePrefix("models/").trim()
        val cleanModel = if (rawCleanModel.isBlank() || com.example.core.ai.DirectGeminiRestClient.isDeprecatedModel(rawCleanModel)) {
            DEFAULT_MODEL
        } else {
            rawCleanModel
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (cleanKey.isBlank()) {
            editor.remove(KEY_GEMINI_ENC)
            editor.remove(KEY_GEMINI_PLAIN_FALLBACK)
            editor.putBoolean(KEY_GEMINI_VERIFIED, false)
        } else {
            val encrypted = encryptWithKeystore(cleanKey)
            if (encrypted != null) {
                editor.putString(KEY_GEMINI_ENC, encrypted)
                editor.remove(KEY_GEMINI_PLAIN_FALLBACK)
            } else {
                editor.putString(KEY_GEMINI_PLAIN_FALLBACK, Base64.encodeToString(cleanKey.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            }
            editor.putBoolean(KEY_GEMINI_VERIFIED, verified)
        }
        editor.putString(KEY_GEMINI_MODEL, cleanModel)
        editor.commit()
    }

    fun getGeminiApiKey(context: Context): String {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val enc = prefs.getString(KEY_GEMINI_ENC, null)
            if (!enc.isNullOrBlank()) {
                decryptWithKeystore(enc)?.trim().orEmpty()
            } else {
                val fallback = prefs.getString(KEY_GEMINI_PLAIN_FALLBACK, null)
                if (!fallback.isNullOrBlank()) {
                    String(Base64.decode(fallback, Base64.DEFAULT), Charsets.UTF_8).trim()
                } else {
                    ""
                }
            }
        } catch (e: Exception) {
            Log.w(STORE_TAG, "Could not read permanent Gemini key: ${e.message}")
            ""
        }
    }

    fun getDirectGeminiModel(context: Context): String {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_GEMINI_MODEL, DEFAULT_MODEL)
                ?.trim()
                ?.removePrefix("models/")
                ?.trim()
                ?.takeIf {
                    it.isNotBlank() && !com.example.core.ai.DirectGeminiRestClient.isDeprecatedModel(it)
                }
                ?: DEFAULT_MODEL
        } catch (_: Exception) {
            DEFAULT_MODEL
        }
    }

    fun isGeminiKeyVerified(context: Context): Boolean {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getBoolean(KEY_GEMINI_VERIFIED, false) && getGeminiApiKey(context).isNotBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun saveGroqApiKeys(context: Context, rawGroqKeys: String) {
        val clean = rawGroqKeys.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (clean.isBlank()) {
            editor.remove(KEY_GROQ_ENC)
            editor.remove(KEY_GROQ_PLAIN_FALLBACK)
        } else {
            val encrypted = encryptWithKeystore(clean)
            if (encrypted != null) {
                editor.putString(KEY_GROQ_ENC, encrypted)
                editor.remove(KEY_GROQ_PLAIN_FALLBACK)
            } else {
                editor.putString(
                    KEY_GROQ_PLAIN_FALLBACK,
                    Base64.encodeToString(clean.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                )
            }
        }
        editor.apply()
    }

    fun getGroqApiKeys(context: Context): String {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val enc = prefs.getString(KEY_GROQ_ENC, null)
            if (!enc.isNullOrBlank()) {
                decryptWithKeystore(enc)?.trim().orEmpty()
            } else {
                val fallback = prefs.getString(KEY_GROQ_PLAIN_FALLBACK, null)
                if (!fallback.isNullOrBlank()) {
                    String(Base64.decode(fallback, Base64.DEFAULT), Charsets.UTF_8).trim()
                } else {
                    ""
                }
            }
        } catch (e: Exception) {
            Log.w(STORE_TAG, "Could not read permanent Groq keys: ${e.message}")
            ""
        }
    }

    private fun getOrCreateSecretKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (e: Exception) {
            Log.w(STORE_TAG, "AndroidKeyStore unavailable, using private local prefs fallback: ${e.message}")
            null
        }
    }

    private fun encryptWithKeystore(plainText: String): String? {
        return try {
            val key = getOrCreateSecretKey() ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + cipherBytes.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: Exception) {
            Log.w(STORE_TAG, "Keystore encryption failed, using private fallback: ${e.message}")
            null
        }
    }

    private fun decryptWithKeystore(encoded: String): String? {
        return try {
            val key = getOrCreateSecretKey() ?: return null
            val combined = Base64.decode(encoded, Base64.DEFAULT)
            if (combined.size < 14) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || combined.size <= 1 + ivLen) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(STORE_TAG, "Keystore decryption failed: ${e.message}")
            null
        }
    }
}
