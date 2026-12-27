package com.network.app.guard

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Process
import com.network.app.NetVpn
import com.network.app.guard.core.Aggregate
import com.network.app.guard.core.AppGroup
import com.network.app.guard.core.DayRange
import com.network.app.guard.core.InstalledApp
import com.network.app.guard.core.Periods
import com.network.app.guard.core.Plan
import com.network.app.guard.core.RawBucket
import com.network.app.guard.core.Usage
import java.time.LocalDate
import java.time.ZoneId

/** Installed apps. Slow (many system calls): never call on the main thread. */
object Catalog {
    @SuppressLint("QueryPermissionsNeeded") // QUERY_ALL_PACKAGES is declared
    fun load(c: Context, labels: Boolean): List<AppGroup> {
        val pm = c.packageManager
        val list = if (Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        else pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        return Plan.group(list.mapNotNull { p ->
            val ai = p.applicationInfo ?: return@mapNotNull null
            InstalledApp(
                pkg = p.packageName,
                uid = ai.uid,
                label = if (labels) try { ai.loadLabel(pm).toString().trim().ifEmpty { p.packageName } } catch (_: Exception) { p.packageName } else p.packageName,
                system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                internet = p.requestedPermissions?.contains(android.Manifest.permission.INTERNET) == true,
            )
        })
    }
}

object Vpns {
    /** Address of our own tunnel, to tell it from other apps' VPNs. */
    const val ADDRESS = "10.215.173.1"
    /** True for the address of a tunnel that Network itself opened: this guard's, or the one for internet sharing. */
    fun isOurs(address: String?) = address == ADDRESS || address == NetVpn.ADDR

    /** True if another app's VPN is connected. Looks at all networks, because a VPN that skips this app isn't in callbacks. */
    fun otherActive(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        return try {
            @Suppress("DEPRECATION")
            cm.allNetworks.any { n ->
                cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
                    cm.getLinkProperties(n)?.linkAddresses?.none { isOurs(it.address.hostAddress) } == true // null: just gone
            }
        } catch (_: Exception) { false }
    }
}

enum class Net(@Suppress("DEPRECATION") val type: Int) {
    MOBILE(@Suppress("DEPRECATION") ConnectivityManager.TYPE_MOBILE),
    WIFI(@Suppress("DEPRECATION") ConnectivityManager.TYPE_WIFI),
}

/** Android's own data counters. Needs Usage access. Slow: never call on the main thread. Every call can throw. */
class UsageRepo(private val c: Context) {
    private val stats = c.getSystemService(NetworkStatsManager::class.java)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun hasAccess(): Boolean {
        val ops = c.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    // The null subscriber id means "all SIM cards"; apps cannot read the real id since Android 10.
    fun perUid(net: Net, r: DayRange): Map<Int, Usage> =
        Aggregate.byUid(read(stats.querySummary(net.type, null, r.startMs(zone), r.endMs(zone))))

    /** Whole-device total for each day. Android's device counter also covers traffic that belongs to no app. */
    fun dailyTotal(net: Net, r: DayRange): List<Pair<LocalDate, Usage>> {
        val today = LocalDate.now(zone)
        return r.days.map { d ->
            if (d > today) return@map d to Usage()
            val one = DayRange(d, d.plusDays(1))
            val b: NetworkStats.Bucket? = stats.querySummaryForDevice(net.type, null, one.startMs(zone), one.endMs(zone))
            d to Usage(rxBg = b?.rxBytes ?: 0, txBg = b?.txBytes ?: 0)
        }
    }

    /** One app's total for each day. Android stores two-hour blocks, so use around midnight can land on the neighbouring day. */
    fun dailyFor(net: Net, uid: Int, r: DayRange): List<Pair<LocalDate, Usage>> =
        Periods.daily(read(stats.queryDetailsForUid(net.type, null, r.startMs(zone), r.endMs(zone), uid)), r, zone)

    private fun read(s: NetworkStats?): List<RawBucket> {
        if (s == null) return emptyList()
        return s.use {
            val out = ArrayList<RawBucket>()
            val b = NetworkStats.Bucket()
            while (it.hasNextBucket()) {
                if (!it.getNextBucket(b)) break
                out += RawBucket(b.uid, b.state == NetworkStats.Bucket.STATE_FOREGROUND, b.rxBytes, b.txBytes, b.startTimeStamp)
            }
            out
        }
    }
}
