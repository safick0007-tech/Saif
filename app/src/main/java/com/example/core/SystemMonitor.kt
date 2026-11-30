package com.example.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class SystemTelemetry(
    val batteryPercent: Int = 100,
    val batteryTempC: Float = 31.0f,
    val isCharging: Boolean = false,
    val ramUsedGb: Float = 0f,
    val ramTotalGb: Float = 8f,
    val storageFreeGb: Float = 0f,
    val storageTotalGb: Float = 64f,
    val networkLabel: String = "ONLINE",
    val clockTime: String = "12:00 AM",
    val dateEnglish: String = "",
    val dateBengali: String = "",
    val dayOfWeekEnglish: String = "",
    val dayOfWeekBengali: String = "",
    val greetingEnglish: String = "Good Day",
    val greetingBengali: String = "শুভ দিন",
    val cpuStatus: String = "ACTIVE"
) {
    val isOffline: Boolean
        get() = networkLabel.equals("OFFLINE", ignoreCase = true)

    val ramUsageFraction: Float
        get() = if (ramTotalGb > 0f) (ramUsedGb / ramTotalGb).coerceIn(0f, 1f) else 0f

    val storageUsedFraction: Float
        get() = if (storageTotalGb > 0f) ((storageTotalGb - storageFreeGb) / storageTotalGb).coerceIn(0f, 1f) else 0f

    fun toPromptSummary(): String =
        "Battery $batteryPercent% (${String.format(Locale.US, "%.1f", batteryTempC)}°C, ${if (isCharging) "Charging" else "Discharging"}), " +
            "RAM ${String.format(Locale.US, "%.1f", ramUsedGb)}/${String.format(Locale.US, "%.1f", ramTotalGb)}GB, " +
            "Storage ${String.format(Locale.US, "%.1f", storageFreeGb)}/${String.format(Locale.US, "%.1f", storageTotalGb)}GB free, Network $networkLabel, Local time $clockTime"
}

class SystemMonitor(private val context: Context) {

    fun captureTelemetry(): SystemTelemetry {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val rawTempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 310) ?: 310
        val batteryTempC = (rawTempTenths / 10f).coerceIn(0f, 95f)
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        actManager?.getMemoryInfo(memInfo)
        val totalRamGb = (memInfo.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)).toFloat().coerceAtLeast(1f)
        val availRamGb = (memInfo.availMem.toDouble() / (1024.0 * 1024.0 * 1024.0)).toFloat().coerceAtLeast(0f)
        val usedRamGb = (totalRamGb - availRamGb).coerceAtLeast(0.1f)

        val stat = StatFs(Environment.getDataDirectory().path)
        val totalStorageGb = (stat.totalBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)).toFloat().coerceAtLeast(1f)
        val freeStorageGb = (stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)).toFloat().coerceAtLeast(0f)

        val networkStatus = readNetworkStatus()
        val now = Date()
        val clock = SimpleDateFormat("h:mm a", Locale.US).format(now)
        val dateEn = SimpleDateFormat("EEEE, MMM d, yyyy", Locale.US).format(now)
        val dateBn = formatBengaliDate(now)
        val dayEn = SimpleDateFormat("EEEE", Locale.US).format(now)
        val dayBn = formatBengaliWeekday(now)

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val (greetEn, greetBn) = when (hour) {
            in 5..11 -> "Good Morning" to "শুভ সকাল"
            in 12..16 -> "Good Afternoon" to "শুভ দুপুর"
            in 17..20 -> "Good Evening" to "শুভ সন্ধ্যা"
            else -> "Good Night" to "শুভ রাত্রি"
        }

        return SystemTelemetry(
            batteryPercent = batteryPct,
            batteryTempC = batteryTempC,
            isCharging = isCharging,
            ramUsedGb = usedRamGb,
            ramTotalGb = totalRamGb,
            storageFreeGb = freeStorageGb,
            storageTotalGb = totalStorageGb,
            networkLabel = networkStatus,
            clockTime = clock,
            dateEnglish = dateEn,
            dateBengali = dateBn,
            dayOfWeekEnglish = dayEn,
            dayOfWeekBengali = dayBn,
            greetingEnglish = greetEn,
            greetingBengali = greetBn,
            cpuStatus = if (memInfo.lowMemory) "ELEVATED" else "ACTIVE"
        )
    }

    private fun readNetworkStatus(): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "UNKNOWN"
            val network = cm.activeNetwork ?: return "OFFLINE"
            val caps = cm.getNetworkCapabilities(network) ?: return "OFFLINE"
            val hasVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            val base = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WI-FI"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "5G/LTE"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
                else -> "ONLINE"
            }
            if (hasVpn) "$base (VPN)" else base
        } catch (_: Exception) {
            "ONLINE"
        }
    }

    private fun formatBengaliDate(date: Date): String {
        val cal = Calendar.getInstance().apply { time = date }
        val day = toBengaliDigits(cal.get(Calendar.DAY_OF_MONTH).toString())
        val year = toBengaliDigits(cal.get(Calendar.YEAR).toString())
        val months = listOf(
            "জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন",
            "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর"
        )
        val monthName = months[cal.get(Calendar.MONTH).coerceIn(0, 11)]
        return "$day $monthName, $year"
    }

    private fun formatBengaliWeekday(date: Date): String {
        val cal = Calendar.getInstance().apply { time = date }
        return when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "রবিবার"
            Calendar.MONDAY -> "সোমবার"
            Calendar.TUESDAY -> "মঙ্গলবার"
            Calendar.WEDNESDAY -> "বুধবার"
            Calendar.THURSDAY -> "বৃহস্পতিবার"
            Calendar.FRIDAY -> "শুক্রবার"
            Calendar.SATURDAY -> "শনিবার"
            else -> ""
        }
    }

    companion object {
        fun toBengaliDigits(input: String): String {
            val bn = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')
            return buildString {
                input.forEach { ch ->
                    if (ch in '0'..'9') append(bn[ch - '0']) else append(ch)
                }
            }
        }
    }
}
