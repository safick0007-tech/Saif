package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val GEMINI_KEY_PLACEHOLDER = "GEMINI_API_KEY_DEFAULT_VALUE"

/**
 * Central zero-crash guard for optional Firebase initialization and direct Gemini API key resolution.
 *
 * When the APK is built standalone (e.g., via GitHub/Codemagic without a matching
 * google-services.json), FirebaseApp.initializeApp(context) returns null and leaves
 * FirebaseApp.getApps(context) empty. This guard ensures we NEVER throw
 * "Default FirebaseApp is not initialized" and silently skip optional Firebase features.
 */
object FirebaseSafeGuard {
    private val initializedFlag = AtomicBoolean(false)

    /**
     * Safely checks and attempts to initialize the default FirebaseApp once.
     * Returns true ONLY if a valid default FirebaseApp is actually initialized.
     */
    fun safeInitialize(context: Context): Boolean {
        return try {
            val appContext = context.applicationContext ?: context
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            val ready = FirebaseApp.getApps(appContext).isNotEmpty()
            initializedFlag.set(ready)
            if (!ready) {
                Log.i(TAG, "Firebase config not present for ${appContext.packageName}; running in Direct REST mode.")
            }
            ready
        } catch (t: Throwable) {
            initializedFlag.set(false)
            Log.i(TAG, "Optional Firebase initialization skipped safely: ${t.message}")
            false
        }
    }

    /**
     * Non-throwing check for whether a default FirebaseApp is available in this process.
     */
    fun isFirebaseAvailable(context: Context? = null): Boolean {
        return try {
            if (context != null) {
                val appContext = context.applicationContext ?: context
                val ready = FirebaseApp.getApps(appContext).isNotEmpty()
                initializedFlag.set(ready)
                ready
            } else {
                if (!initializedFlag.get()) {
                    return false
                }
                FirebaseApp.getInstance()
                true
            }
        } catch (_: Throwable) {
            initializedFlag.set(false)
            false
        }
    }

    /**
     * Resolves all configured direct Gemini API keys (user-saved multi-key list or build-time fallback)
     * and keeps the centralized GeminiKeyRotator pool synchronized.
     */
    fun resolveDirectGeminiApiKeys(userSavedKeys: String? = null): List<String> {
        return GeminiKeyRotator.syncFromRaw(userSavedKeys, includeBuildFallback = true)
    }

    /**
     * Resolves a SINGLE active direct Gemini API key (never a comma/newline-joined blob):
     * 1) Syncs user-saved key(s) from in-app Control settings into GeminiKeyRotator (highest priority)
     * 2) Falls back to optional build-time BuildConfig.GEMINI_API_KEY (from Secrets / Codemagic env)
     */
    fun resolveDirectGeminiApiKey(userSavedKey: String? = null): String {
        return GeminiKeyRotator.peekActiveKey(userSavedKey, includeBuildFallback = true)
    }

    /**
     * Returns true if a build-time GEMINI_API_KEY was injected via Secrets or CI.
     */
    fun hasBuildConfigGeminiKey(): Boolean {
        return GeminiKeyRotator.parseBuildConfigKeys().isNotEmpty()
    }
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        // Safely initialize FirebaseApp first; if missing/mismatched google-services.json, skip silently!
        if (!FirebaseSafeGuard.safeInitialize(context)) {
            Log.i(TAG, "Skipping optional Firebase App Check — FirebaseApp is not configured in this build.")
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)

            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit() ensures the secret is written before DebugAppCheckProviderFactory reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.d(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val resId = context.resources.getIdentifier(
                RECAPTCHA_SITE_KEY_RES,
                "string",
                context.packageName
            )
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    Log.i(TAG, "recaptcha_site_key resource string is blank; skipping App Check.")
                }
            } else {
                Log.i(TAG, "recaptcha_site_key string resource not found; skipping App Check.")
            }
        }
    } catch (t: Throwable) {
        Log.i(TAG, "Optional Firebase App Check skipped safely: ${t.message}")
    }
}
