package com.network.app.guard

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.network.app.guard.core.Plan
import kotlinx.coroutines.flow.MutableStateFlow

enum class Kind { OFF, STARTING, BLOCKING, STANDBY, NOTHING, OTHER_VPN, NO_CONSENT, ERROR }

data class Status(val kind: Kind, val title: String, val detail: String) {
    companion object {
        val off = Status(Kind.OFF, "Guard is off", "Every app can use mobile data.")
        val starting = Status(Kind.STARTING, "Guard is on", "Checking the connection…")
        fun blocking(n: Int) = Status(Kind.BLOCKING, "Blocking $n ${if (n == 1) "app" else "apps"}", "They can't use mobile data right now.")
        val wifi = Status(Kind.STANDBY, "Guard is on, standing by", "You're not on mobile data, so every app can connect.")
        val offline = Status(Kind.STANDBY, "Guard is on, standing by", "No connection. Blocking starts with mobile data.")
        val nothing = Status(Kind.NOTHING, "Guard is on", "No app is set to be blocked.")
        val otherVpn = Status(Kind.OTHER_VPN, "Not blocking: the VPN was taken over", "Another VPN started, or this one was disconnected in Android's settings. Open Data Guard to resume.")
        val noConsent = Status(Kind.NO_CONSENT, "Not blocking: permission needed", "Open Data Guard and allow the VPN connection.")
        /** Android has one VPN place, and Network's internet sharing needs it while it is used in other apps. */
        val sharing = Status(Kind.STANDBY, "Guard is on, paused", "Apps are using shared internet through Network. Blocking starts again when that ends.")
        fun error(why: String) = Status(Kind.ERROR, "Not blocking: something went wrong", why)
    }
}

/** What the service tells the screens, and how to start it. */
object Guard {
    const val TAG = "DataGuard"
    val status = MutableStateFlow(Status.off)
    /** "Block connections without VPN" is on in Android's settings: that cuts off exactly the apps the user allowed. */
    val lockdown = MutableStateFlow(false)
    @Volatile var running = false
    /** Held while either of Network's two VPNs (this guard, and NetVpn for internet sharing) opens or closes its tunnel, so they take turns. */
    val slot = Any()
    /** Set by the service while it runs: look at everything again. */
    @Volatile var kick: () -> Unit = {}
    /** UIDs over their own data limit, as the service last saw them. */
    @Volatile var over: Set<Int> = emptySet()
    private var ready = false

    /** Loads the settings. Safe to call again; everything that can be the first to run calls it. */
    @Synchronized fun init(c: Context) {
        if (ready) return
        ready = true
        Store.init(c.applicationContext)
        Notices.createChannels(c)
    }

    /** Packages that may not use mobile data right now; empty when the guard is off. Slow: never call on the main thread. */
    fun blockedPackages(c: Context): Set<String> {
        init(c)
        if (!Store.now.enabled || Store.now.yielded) return emptySet()
        return Plan.blockedGroups(Catalog.load(c, labels = false), Store.now.rules, System.currentTimeMillis(), over, c.packageName).flatMap { it.packages }.toSet()
    }

    fun start(c: Context) {
        try {
            ContextCompat.startForegroundService(c, Intent(c, GuardService::class.java))
        } catch (e: Exception) { // Android can refuse a start from the background; opening the app starts it again
            Log.w(TAG, "start refused", e)
        }
    }
}
