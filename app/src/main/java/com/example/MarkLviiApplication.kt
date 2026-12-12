package com.example

import android.app.Application
import android.util.Log
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.media.DolbyCinemaIntroSoundEngine
import com.google.firebase.FirebaseApp

/**
 * Application entry point for Mark-LVII (JARVIS).
 * Safely checks and initializes optional FirebaseApp inside a try-catch guard so
 * standalone APK builds (without google-services.json) start cleanly with zero errors.
 */
class MarkLviiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Pre-warm the 44.1 kHz Stereo Dolby 3D launch sound off the main thread so it fires instantly
        DolbyCinemaIntroSoundEngine.prewarmAsync()
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseSafeGuard.safeInitialize(this)
            } else {
                FirebaseSafeGuard.isFirebaseAvailable(this)
            }
        } catch (t: Throwable) {
            Log.i("MarkLviiApp", "Optional Firebase init skipped on startup: ${t.message}")
        }
    }
}
