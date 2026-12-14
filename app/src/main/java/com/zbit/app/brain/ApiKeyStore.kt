package com.zbit.app.brain

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.zbit.app.BuildConfig

class ApiKeyStore(private val context: Context) {

    private val prefs: SharedPreferences by lazy { createEncryptedPrefs() }

    private fun createEncryptedPrefs(): SharedPreferences {
        return try {
            buildEncryptedPrefs()
        } catch (_: Exception) {
            // Recuperación segura si la clave del Keystore quedó corrupta (ej. tras restaurar backup)
            runCatching { context.deleteSharedPreferences(PREFS_NAME) }
            try {
                buildEncryptedPrefs()
            } catch (_: Exception) {
                context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
        }
    }

    private fun buildEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun getStoredApiKey(): String =
        prefs.getString(KEY_API_KEY, "").orEmpty().trim()

    fun getEffectiveApiKey(): String {
        val stored = getStoredApiKey()
        if (stored.isNotBlank()) return stored
        return BuildConfig.GEMINI_API_KEY.trim()
    }

    fun hasEffectiveApiKey(): Boolean = getEffectiveApiKey().isNotBlank()

    fun getModel(): String {
        val stored = prefs.getString(KEY_MODEL, "").orEmpty().trim()
        return if (stored.isNotBlank()) stored else DEFAULT_MODEL
    }

    fun save(apiKey: String, model: String) {
        val cleanKey = apiKey.trim()
        val cleanModel = model.trim().ifBlank { DEFAULT_MODEL }
        prefs.edit()
            .putString(KEY_API_KEY, cleanKey)
            .putString(KEY_MODEL, cleanModel)
            .apply()
    }

    fun clearKey() {
        prefs.edit()
            .remove(KEY_API_KEY)
            .apply()
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        private const val PREFS_NAME = "zbit_secure_api_prefs"
        private const val FALLBACK_PREFS_NAME = "zbit_secure_api_prefs_fallback"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_MODEL = "gemini_model"
    }
}
