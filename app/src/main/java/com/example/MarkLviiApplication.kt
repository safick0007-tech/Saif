package com.example

import android.app.Application
import android.util.Log
import com.example.core.ai.FirebaseSafeGuard
import com.google.firebase.FirebaseApp

/**
 * Application entry point for Mark-LVII (JARVIS).
 * Safely checks and initializes optional FirebaseApp inside a try-catch guard so
 * standalone APK builds (without google-services.json) start cleanly with zero errors.
 */
class MarkLviiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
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
