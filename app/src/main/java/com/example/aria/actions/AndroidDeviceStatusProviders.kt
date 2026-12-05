package com.example.aria.actions

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.time.LocalDate
import java.time.LocalTime

/** Android system-service adapters for the pure device-status ports. */
class AndroidBatteryProvider(context: Context) : BatteryProvider {
    private val appContext = context.applicationContext
    private val batteryManager = appContext.getSystemService(BatteryManager::class.java)
        ?: error("Battery service is unavailable")

    override fun level(): Int {
        val capacity = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (capacity in 0..100) return capacity

        // Some vendors do not implement BATTERY_PROPERTY_CAPACITY. The sticky
        // battery status intent is the public fallback and requires no permission.
        @Suppress("DEPRECATION")
        val status = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        check(level >= 0 && scale > 0) { "Battery level is unavailable" }
        return (level * 100 / scale).coerceIn(0, 100)
    }

    override fun isCharging(): Boolean = batteryManager.isCharging()
}

/**
 * Reads the default network. ACCESS_NETWORK_STATE is a normal install-time
 * permission; Android does not show a runtime permission dialog for it.
 */
class AndroidNetworkProvider(context: Context) : NetworkProvider {
    private val connectivityManager = context.applicationContext
        .getSystemService(ConnectivityManager::class.java)
        ?: error("Connectivity service is unavailable")

    override fun isConnected(): Boolean {
        val capabilities = activeCapabilities() ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override fun networkType(): String? {
        val capabilities = activeCapabilities() ?: return null
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
            else -> null
        }
    }

    private fun activeCapabilities(): NetworkCapabilities? =
        connectivityManager.activeNetwork?.let(connectivityManager::getNetworkCapabilities)
}

/** Uses the device's local time zone and locale-independent output formatting in the handler. */
class SystemClockProvider : ClockProvider {
    override fun currentTime(): LocalTime = LocalTime.now()
    override fun currentDate(): LocalDate = LocalDate.now()
}
