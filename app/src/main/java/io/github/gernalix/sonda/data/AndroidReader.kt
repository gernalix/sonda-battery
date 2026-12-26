package io.github.gernalix.sonda.data

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import io.github.gernalix.sonda.core.*
import java.time.LocalTime

class AndroidReader(private val context: Context) {
    private inline fun <reified T : Any> service(): T? = context.getSystemService(T::class.java)

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun read(place: Place): Sample {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun field(key: String) = intent?.takeIf { it.hasExtra(key) }?.getIntExtra(key, Int.MIN_VALUE)
            ?.takeUnless { it == Int.MIN_VALUE }
        val battery = service<BatteryManager>()
        fun prop(key: Int) = runCatching { battery?.getIntProperty(key) }.getOrNull()
            ?.takeUnless { it == Int.MIN_VALUE || it == Int.MAX_VALUE }
        val power = service<PowerManager>()
        val network = runCatching {
            val cm = service<ConnectivityManager>() ?: return@runCatching Link.UNKNOWN
            val active = cm.activeNetwork ?: return@runCatching Link.OFFLINE
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching Link.UNKNOWN
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> Link.VPN
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Link.WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Link.CELL
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Link.ETHERNET
                else -> Link.OTHER
            }
        }.getOrDefault(Link.UNKNOWN)
        val wifi = if (network == Link.WIFI) runCatching {
            val rssi = context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.rssi
            rssi?.takeIf { it in -110..-1 }?.let { WifiManager.calculateSignalLevel(it, 5) }
        }.getOrNull() else null
        // Some Android builds restrict this API. Don't ask for phone identifiers or location.
        val signal = runCatching { service<TelephonyManager>()?.signalStrength?.level }.getOrNull()
        val scale = field(BatteryManager.EXTRA_SCALE)?.takeIf { it > 0 } ?: 100
        val level = field(BatteryManager.EXTRA_LEVEL)?.takeIf { it in 0..scale }?.let { it * 100 / scale }
            ?: prop(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val resolver = context.contentResolver
        return Sample(
            time = System.currentTimeMillis(),
            elapsed = SystemClock.elapsedRealtime(),
            uptime = SystemClock.uptimeMillis(),
            boot = runCatching { Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT) }.getOrNull(),
            level = level,
            chargeUah = prop(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                ?.takeIf { it in 1..100_000_000 }?.toLong(),
            currentUa = prop(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { it in -30_000_000..30_000_000 },
            voltageMv = field(BatteryManager.EXTRA_VOLTAGE)?.takeIf { it in 500..20000 },
            tempDeciC = field(BatteryManager.EXTRA_TEMPERATURE)?.takeIf { it in -500..1500 },
            plugged = field(BatteryManager.EXTRA_PLUGGED)?.let { it != 0 },
            screen = power?.isInteractive == true,
            link = network, cellSignal = signal?.takeIf { it in 0..4 }, wifiSignal = wifi,
            brightness = runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) }
                .getOrNull()?.takeIf { it in 0..255 }?.let { it * 100 / 255 },
            locationEnabled = runCatching { service<LocationManager>()?.isLocationEnabled }.getOrNull(),
            saver = power?.isPowerSaveMode == true,
            idle = power?.isDeviceIdleMode == true,
            place = place, night = LocalTime.now().hour !in 7..21,
            os = "${Build.VERSION.RELEASE} · ${Build.ID}"
        )
    }

    /** Enrich only local captures and only for an unambiguous single package in this Android user. */
    @Suppress("DEPRECATION")
    fun enrich(snapshot: Snapshot, sample: Sample): Snapshot {
        val pm = context.packageManager
        return snapshot.copy(
            consumers = snapshot.consumers.map { row ->
                val pkg = row.packages.singleOrNull()
                if (pkg == null) row else runCatching {
                    val info = pm.getPackageInfo(pkg, 0)
                    if (info.applicationInfo?.uid == row.uid) row.copy(version = info.longVersionCode.toString()) else row
                }.getOrDefault(row)
            }, context = sample.context, os = sample.os, observedEpochMs = sample.time,
        )
    }

    @Suppress("DEPRECATION")
    fun labels(packages: Set<String>): Map<String, String> {
        val pm = context.packageManager
        return packages.take(600).mapNotNull { name ->
            runCatching {
                val label = pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString().take(80)
                name to label
            }.getOrNull()
        }.toMap()
    }

    @Suppress("DEPRECATION")
    fun usageAllowed() = runCatching {
        val ops = service<AppOpsManager>() ?: return@runCatching false
        ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Only accumulate foreground time inside the selected window, without storing UsageEvents. */
    @Suppress("DEPRECATION")
    fun foreground(range: TimeRange): List<Foreground> {
        if (!usageAllowed()) return emptyList()
        return runCatching {
            val events = service<UsageStatsManager>()?.queryEvents(range.start - 6 * HOUR, range.end)
                ?: return@runCatching emptyList()
            val active = mutableMapOf<String, Long>()
            val totals = mutableMapOf<String, Long>()
            fun close(name: String, at: Long) {
                val from = active.remove(name) ?: return
                val ms = at.coerceAtMost(range.end) - from.coerceAtLeast(range.start)
                if (ms > 0) totals[name] = (totals[name] ?: 0L) + ms
            }
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                val pkg = e.packageName ?: continue
                when (e.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> active.putIfAbsent(pkg, e.timeStamp)
                    UsageEvents.Event.MOVE_TO_BACKGROUND, 23 /* ACTIVITY_STOPPED */ -> close(pkg, e.timeStamp)
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE, 26 /* DEVICE_SHUTDOWN */ ->
                        active.keys.toList().forEach { close(it, e.timeStamp) }
                }
            }
            active.keys.toList().forEach { close(it, range.end) }
            totals.map { Foreground(it.key, it.value) }.sortedByDescending { it.activeMs }.take(100)
        }.getOrDefault(emptyList())
    }
}
