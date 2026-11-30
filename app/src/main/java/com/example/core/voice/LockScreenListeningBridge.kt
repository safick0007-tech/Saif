package com.example.core.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class BackgroundListenStatus {
    OFF,
    STANDBY,
    RINGING_AWAITING_ANSWER,
    PROCESSING_COMMAND,
    SPEAKING_REPLY,
    PAUSED_CALL,
    PAUSED_OTHER_MIC_APP,
    PAUSED_IN_APP_MIC
}

data class LockScreenServiceUiState(
    val isServiceRunning: Boolean = false,
    val status: BackgroundListenStatus = BackgroundListenStatus.OFF,
    val statusMessage: String = "Lock-Screen Mode OFF",
    val isBatteryUnrestricted: Boolean = false,
    val isDeviceLocked: Boolean = false,
    val isPhoneRinging: Boolean = false,
    val lastDetectedPhrase: String = ""
)

object LockScreenListeningBridge {

    private val _state = MutableStateFlow(LockScreenServiceUiState())
    val state: StateFlow<LockScreenServiceUiState> = _state.asStateFlow()

    private val _inAppMicActive = MutableStateFlow(false)
    val inAppMicActive: StateFlow<Boolean> = _inAppMicActive.asStateFlow()

    fun setInAppMicActive(active: Boolean) {
        _inAppMicActive.value = active
    }

    fun updateState(transform: (LockScreenServiceUiState) -> LockScreenServiceUiState) {
        _state.update(transform)
    }

    fun refreshSystemChecks(context: Context) {
        val unrestricted = isIgnoringBatteryOptimizations(context)
        val locked = LockScreenSecurityGuard.isDeviceLocked(context)
        _state.update {
            it.copy(
                isBatteryUnrestricted = unrestricted,
                isDeviceLocked = locked
            )
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Opens Android's Unrestricted Battery dialog / settings page for Mark-LVII
     * so Android Doze does not terminate Lock-Screen wake-word standby.
     */
    @SuppressLint("BatteryLife")
    fun openUnrestrictedBatterySettings(context: Context): Boolean {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val startedDirect = runCatching {
            context.startActivity(directIntent)
            true
        }.getOrDefault(false)
        if (startedDirect) return true

        val fallbackList = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val startedFallback = runCatching {
            context.startActivity(fallbackList)
            true
        }.getOrDefault(false)
        if (startedFallback) return true

        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(appDetails)
            true
        }.getOrDefault(false)
    }

    fun startService(context: Context): Boolean {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) return false

        val intent = Intent(context, JarvisListeningService::class.java).apply {
            action = JarvisListeningService.ACTION_START
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
            true
        }.getOrDefault(false)
    }

    fun stopService(context: Context) {
        val intent = Intent(context, JarvisListeningService::class.java).apply {
            action = JarvisListeningService.ACTION_STOP
        }
        runCatching {
            context.stopService(intent)
        }
        _state.update {
            it.copy(
                isServiceRunning = false,
                status = BackgroundListenStatus.OFF,
                statusMessage = "Lock-Screen Mode OFF"
            )
        }
    }
}
