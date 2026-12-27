package com.network.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Whether this phone's own hotspot is on.
 *
 * Many phones can't run a hotspot and Wi-Fi Direct or Wi-Fi Aware together. Asking for those anyway makes newer Android versions show
 * "turn off your hotspot?" each time, and Network searches every few seconds. So while the hotspot is on, neither is touched: people on
 * the hotspot are reached over it, everyone else over Bluetooth. Nobody is ever asked to turn the hotspot off.
 */
object Hotspot {
    private const val CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    private const val ENABLING = 12
    private const val ENABLED = 13
    private lateinit var app: Context
    private var started = false
    private val h = Handler(Looper.getMainLooper())
    var on by mutableStateOf(false)
        private set

    fun start(c: Context) {
        if (started) return
        started = true; app = c.applicationContext
        val rx = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = set(read(i)) }
        // sticky: Android hands over the current state straight away
        val now = try { ContextCompat.registerReceiver(app, rx, IntentFilter(CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED) } catch (_: Exception) { null }
        on = read(now)
        h.postDelayed(object : Runnable { override fun run() { set(read(null)); h.postDelayed(this, 20_000) } }, 20_000)      // phones that don't send the broadcast
    }

    private fun read(i: Intent?): Boolean {
        val s = i?.getIntExtra("wifi_state", -1) ?: -1
        if (s == ENABLING || s == ENABLED) return true
        if (s >= 0) return false
        return asked() ?: (address() != null)
    }
    private fun asked(): Boolean? = try {
        val wm = app.getSystemService(WifiManager::class.java)
        wm.javaClass.getDeclaredMethod("isWifiApEnabled").apply { isAccessible = true }.invoke(wm) as Boolean
    } catch (_: Throwable) { null }

    /** This phone's address on its own hotspot. */
    fun address(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { n -> n.isUp && listOf("ap", "swlan", "softap").any { n.name.startsWith(it) } }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    } catch (_: Exception) { null }

    private fun set(v: Boolean) {
        if (v == on) return
        on = v
        NLog.add(if (v) "Hotspot is on: Wi-Fi Direct and Wi-Fi Aware wait" else "Hotspot is off: searching over Wi-Fi again")
        Needs.tick++
        Net.hotspotChanged()
    }
}
