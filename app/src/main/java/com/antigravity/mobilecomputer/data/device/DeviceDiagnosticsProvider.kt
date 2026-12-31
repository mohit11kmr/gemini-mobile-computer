package com.antigravity.mobilecomputer.data.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

data class DeviceHealthSnapshot(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val chargeSource: String,
    val temperatureCelsius: Float,
    val voltageMv: Int,
    val batteryHealth: String,
    val thermalStatus: String,
    val deviceModel: String,
    val androidVersion: String,
    val sdkInt: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("battery_percent", batteryPercent)
        put("is_charging", isCharging)
        put("charge_source", chargeSource)
        put("temperature_celsius", temperatureCelsius.toDouble())
        put("voltage_mv", voltageMv)
        put("battery_health", batteryHealth)
        put("thermal_status", thermalStatus)
        put("device_model", deviceModel)
        put("android_version", androidVersion)
        put("sdk_int", sdkInt)
    }
}

data class StorageRamSnapshot(
    val storageFreeMb: Long,
    val storageTotalMb: Long,
    val ramFreeMb: Long,
    val ramTotalMb: Long,
    val isLowMemory: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("storage_free_mb", storageFreeMb)
        put("storage_total_mb", storageTotalMb)
        put("storage_free_gb", "%.2f".format(storageFreeMb / 1024.0))
        put("storage_total_gb", "%.2f".format(storageTotalMb / 1024.0))
        put("ram_free_mb", ramFreeMb)
        put("ram_total_mb", ramTotalMb)
        put("ram_free_gb", "%.2f".format(ramFreeMb / 1024.0))
        put("ram_total_gb", "%.2f".format(ramTotalMb / 1024.0))
        put("is_low_memory", isLowMemory)
    }
}

data class NetworkSnapshot(
    val isConnected: Boolean,
    val hasValidatedInternet: Boolean,
    val transport: String,
    val downstreamKbps: Int,
    val upstreamKbps: Int,
    val isMetered: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("is_connected", isConnected)
        put("has_validated_internet", hasValidatedInternet)
        put("transport", transport)
        put("downstream_kbps", downstreamKbps)
        put("upstream_kbps", upstreamKbps)
        put("is_metered", isMetered)
    }
}

data class AppEntry(
    val appName: String,
    val packageName: String
)

interface DeviceToolsGateway {
    fun getDeviceHealth(): DeviceHealthSnapshot
    fun getStorageAndRam(): StorageRamSnapshot
    fun getNetworkStatus(): NetworkSnapshot
    fun listInstalledApps(filter: String? = null): List<AppEntry>
    fun findBestAppMatch(query: String): AppEntry?
    fun openApp(appNameOrPackage: String): Boolean
    fun openSettingsPage(page: String): Boolean
}

class DeviceDiagnosticsProvider(private val context: Context) : DeviceToolsGateway {

    private val appContext = context.applicationContext

    override fun getDeviceHealth(): DeviceHealthSnapshot {
        val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else -1

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargeSource = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC Adapter"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "Battery"
        }

        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10.0f
        val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val healthCode = batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
            ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val healthStr = when (healthCode) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }

        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermalStr = when (powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) {
            PowerManager.THERMAL_STATUS_NONE -> "Normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "Light Warmth"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate Heat"
            PowerManager.THERMAL_STATUS_SEVERE -> "Severe Heat"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical Heat"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency Heat"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown Risk"
            else -> "Normal"
        }

        return DeviceHealthSnapshot(
            batteryPercent = pct,
            isCharging = isCharging,
            chargeSource = chargeSource,
            temperatureCelsius = tempC,
            voltageMv = voltageMv,
            batteryHealth = healthStr,
            thermalStatus = thermalStr,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidVersion = Build.VERSION.RELEASE ?: "14",
            sdkInt = Build.VERSION.SDK_INT
        )
    }

    override fun getStorageAndRam(): StorageRamSnapshot {
        val stat = StatFs(Environment.getDataDirectory().path)
        val mb = 1024L * 1024L
        val freeStorageMb = stat.availableBytes / mb
        val totalStorageMb = stat.totalBytes / mb

        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        return StorageRamSnapshot(
            storageFreeMb = freeStorageMb,
            storageTotalMb = totalStorageMb,
            ramFreeMb = memInfo.availMem / mb,
            ramTotalMb = memInfo.totalMem / mb,
            isLowMemory = memInfo.lowMemory
        )
    }

    override fun getNetworkStatus(): NetworkSnapshot {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork
        val caps = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null

        if (caps == null) {
            return NetworkSnapshot(
                isConnected = false,
                hasValidatedInternet = false,
                transport = "Offline",
                downstreamKbps = 0,
                upstreamKbps = 0,
                isMetered = true
            )
        }

        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Other"
        }

        return NetworkSnapshot(
            isConnected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            hasValidatedInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            transport = transport,
            downstreamKbps = caps.linkDownstreamBandwidthKbps,
            upstreamKbps = caps.linkUpstreamBandwidthKbps,
            isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        )
    }

    override fun listInstalledApps(filter: String?): List<AppEntry> {
        val pm = appContext.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }

        val q = filter?.trim()?.lowercase().orEmpty()
        val seen = HashSet<String>()
        val apps = mutableListOf<AppEntry>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == appContext.packageName || !seen.add(pkg)) continue
            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
            if (q.isEmpty() || label.lowercase().contains(q) || pkg.lowercase().contains(q)) {
                apps.add(AppEntry(appName = label, packageName = pkg))
            }
        }
        return apps.sortedBy { it.appName.lowercase() }
    }

    override fun findBestAppMatch(query: String): AppEntry? {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return null
        val apps = listInstalledApps()
        return apps.firstOrNull { it.packageName.lowercase() == needle }
            ?: apps.firstOrNull { it.appName.lowercase() == needle }
            ?: apps.firstOrNull { it.appName.lowercase().startsWith(needle) }
            ?: apps.firstOrNull { it.appName.lowercase().contains(needle) || it.packageName.lowercase().contains(needle) }
    }

    override fun openApp(appNameOrPackage: String): Boolean {
        val match = findBestAppMatch(appNameOrPackage)
        val targetPackage = match?.packageName ?: appNameOrPackage.trim()
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(targetPackage)
            ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return try {
            appContext.startActivity(launchIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun openSettingsPage(page: String): Boolean {
        val action = when (page.trim().lowercase()) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "display", "screen" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "audio", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "network", "internet" -> Settings.ACTION_WIRELESS_SETTINGS
            "developer", "dev" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return launchSettingsIntent(action) || launchSettingsIntent(Settings.ACTION_SETTINGS)
    }

    private fun launchSettingsIntent(action: String): Boolean {
        return try {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        fun appsToJsonArray(apps: List<AppEntry>): JSONArray {
            val arr = JSONArray()
            for (app in apps) {
                arr.put(JSONObject().apply {
                    put("app_name", app.appName)
                    put("package_name", app.packageName)
                })
            }
            return arr
        }
    }
}
