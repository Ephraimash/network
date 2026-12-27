package com.network.app.guard

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.network.app.NetVpn
import com.network.app.guard.core.AppGroup
import com.network.app.guard.core.Decision
import com.network.app.guard.core.Format
import com.network.app.guard.core.Link
import com.network.app.guard.core.Links
import com.network.app.guard.core.Mode
import com.network.app.guard.core.NetInfo
import com.network.app.guard.core.Period
import com.network.app.guard.core.Periods
import com.network.app.guard.core.Plan
import com.network.app.guard.core.Aggregate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * The blocker. While the phone is on mobile data it opens a local VPN that contains ONLY the blocked apps. Nothing ever reads the
 * tunnel, so the kernel throws their packets away once its small queue is full: no copying, no CPU or battery cost, and closing the
 * tunnel takes effect at once (a thread blocked in read() would keep the interface alive). Allowed apps are not in the VPN at all.
 *
 * Everything that changes the tunnel happens in [evaluate], which runs on one coroutine, or under [lock].
 */
class GuardService : VpnService() {
    companion object {
        const val ACTION_OFF = "com.network.app.guard.OFF"
        private const val ACTION_TICK = "com.network.app.guard.TICK"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    private val lock = Guard.slot
    private var tunnel: ParcelFileDescriptor? = null
    private var tunnelUids: Set<Int> = emptySet()
    private var destroyed = false
    @Volatile private var link = Link.NONE
    @Volatile private var behindVpn = false
    @Volatile private var lastStartId = 0

    @Volatile private var catalogVersion = 0
    @Volatile private var catalog: List<AppGroup>? = null
    private val newPackages = HashSet<String>()
    private var over: Set<Int> = emptySet()
    private var expiryJob: Job? = null
    private lateinit var usage: UsageRepo

    // Both callbacks run on the main thread.
    private var defaultNet: NetInfo? = null
    private val physical = HashMap<Network, NetInfo>()

    /** The default network of this app: the real one, our own VPN, or another app's VPN. */
    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { defaultNet = info(caps); networksChanged() }
        override fun onLost(network: Network) { defaultNet = null; networksChanged() }
    }

    /** Every network that isn't a VPN. */
    private val physicalCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { physical[network] = info(caps); networksChanged() }
        override fun onLost(network: Network) { physical.remove(network); networksChanged() }
    }

    private fun info(c: NetworkCapabilities) = NetInfo(
        vpn = c.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        cellular = c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        other = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        validated = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
    )

    private fun networksChanged() {
        val l = Links.of(defaultNet, physical.values)
        val v = defaultNet?.vpn == true
        if (l == link && v == behindVpn) return
        Log.i(Guard.TAG, "link $link -> $l, vpn $v")
        link = l
        behindVpn = v
        kick()
    }

    private val packages = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val replacing = i.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            val pkg = i.data?.schemeSpecificPart
            if (i.action == Intent.ACTION_PACKAGE_ADDED && !replacing && pkg != null) synchronized(newPackages) { newPackages += pkg }
            catalogVersion++
            catalog = null
            kick()
        }
    }

    private val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = kick()
    }

    private fun kick() { kicks.trySend(Unit) }

    override fun onCreate() {
        super.onCreate()
        Guard.init(this)
        Guard.kick = ::kick
        usage = UsageRepo(this)
        Guard.running = true
        ContextCompat.registerReceiver(this, packages, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(this, tick, IntentFilter(ACTION_TICK), ContextCompat.RECEIVER_NOT_EXPORTED)
        val main = Handler(Looper.getMainLooper())
        getSystemService(ConnectivityManager::class.java).run {
            registerDefaultNetworkCallback(defaultCallback, main)
            registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),
                physicalCallback, main,
            )
        }

        scope.launch {
            for (k in kicks) {
                try {
                    evaluate()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { // the tunnel that is already up stays up
                    Log.e(Guard.TAG, "evaluate", e)
                    show(Status.error(e.message ?: e.javaClass.simpleName))
                    scope.launch { delay(10_000); kick() }
                }
            }
        }
        scope.launch {
            Store.flow.map { listOf(it.enabled, it.yielded, it.rules, it.billingDay, it.planLimit) }.distinctUntilChanged().collect { kick() }
        }
        scope.launch { // limits are checked every minute while mobile data is in use
            while (isActive) { delay(60_000); if (link == Link.CELLULAR && needsUsage()) kick() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // Always first: Android ends the app if a service started for the foreground doesn't do this quickly.
        try {
            ServiceCompat.startForeground(
                this, Notices.GUARD_ID, Notices.guard(this, if (Guard.status.value.kind == Kind.OFF) Status.starting else Guard.status.value),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: Exception) { // refused on a background restart; an open VPN keeps the service alive by itself
            Log.w(Guard.TAG, "startForeground refused", e)
        }
        if (intent?.action == ACTION_OFF) Store.update { it.copy(enabled = false) }
        if (!Store.now.enabled) {
            shutdown()
            return START_NOT_STICKY
        }
        if (Guard.status.value.kind == Kind.OFF) Guard.status.value = Status.starting
        kick()
        return START_STICKY
    }

    /** Another VPN app took over, or the user disconnected ours in Android's settings. Taking it back unasked would start a fight. */
    override fun onRevoke() {
        Log.i(Guard.TAG, "revoked")
        closeTunnel()
        giveUp()
    }

    override fun onDestroy() {
        synchronized(lock) { destroyed = true }
        closeTunnel()
        scope.cancel()
        for (cb in listOf(defaultCallback, physicalCallback)) try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } catch (_: Exception) {}
        try { unregisterReceiver(packages) } catch (_: Exception) {}
        try { unregisterReceiver(tick) } catch (_: Exception) {}
        Guard.running = false
        Guard.kick = {}
        Guard.status.value = if (Store.now.enabled) Status.starting else Status.off
        super.onDestroy()
    }

    /** Main thread. */
    private fun shutdown() {
        closeTunnel()
        Guard.status.value = Status.off
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelfResult(lastStartId) // not stopSelf(): that would also swallow a start that is already on its way, which crashes the app
    }

    private fun closeTunnel() = synchronized(lock) {
        tunnel?.let { try { it.close() } catch (_: Exception) {}; Log.i(Guard.TAG, "tunnel closed") }
        tunnel = null
        tunnelUids = emptySet()
    }

    private fun giveUp() {
        if (!Store.now.enabled || Store.now.yielded) return
        Store.update { it.copy(yielded = true) }
        show(Status.otherVpn)
        Notices.alert(this, Notices.TAKEN_OVER_ID, "Data Guard stopped blocking", Status.otherVpn.detail)
    }

    private fun show(s: Status) {
        if (destroyedNow() || !Store.now.enabled || Guard.status.value == s) return
        Log.i(Guard.TAG, "status ${s.kind}: ${s.title}")
        Guard.status.value = s
        Notices.post(this, Notices.GUARD_ID, Notices.guard(this, s))
    }

    private fun destroyedNow() = synchronized(lock) { destroyed }
    private fun tunnelUp() = synchronized(lock) { tunnel != null }
    private fun needsUsage() = Store.now.rules.limits.isNotEmpty() || Store.now.planLimit > 0

    private suspend fun evaluate() {
        val now = System.currentTimeMillis()
        if (!Store.now.enabled) { withContext(Dispatchers.Main) { if (!Store.now.enabled) shutdown() }; return }
        Store.rules { Plan.dropExpired(it, now) }
        if (Build.VERSION.SDK_INT >= 29) Guard.lockdown.value = try { isLockdownEnabled } catch (_: Exception) { false }

        if (NetVpn.holding) { // internet sharing has the VPN place; it keeps the blocked apps in mind itself
            closeTunnel(); show(Status.sharing); NetVpn.recheck()
            return
        }
        if (Store.now.yielded) { closeTunnel(); show(Status.otherVpn); return }
        // Only without a tunnel of our own. With one we hold Android's single VPN place, and Android calls onRevoke when that ends. Any
        // other VPN we could see then is a leftover, or belongs to a work profile or second user: no reason to stop.
        if (behindVpn && !tunnelUp() && Vpns.otherActive(this)) {
            // Right after a VPN ends its network lingers for a moment, so look again before giving up.
            delay(2500)
            if (Vpns.otherActive(this)) giveUp() else kick()
            return
        }
        when (link) {
            Link.OTHER -> { closeTunnel(); show(Status.wifi); announceNew(groups(), now); return }
            Link.NONE -> if (!tunnelUp()) { show(Status.offline); return } // a short gap in coverage keeps the tunnel
            Link.CELLULAR -> {}
        }

        val groups = groups()
        // Block first with the limits known so far, then look up usage (slower) and correct.
        apply(groups, now)
        if (needsUsage()) {
            val fresh = checkLimits(groups)
            if (fresh != over) { over = fresh; Guard.over = fresh; apply(groups, now) }
        } else if (over.isNotEmpty()) { over = emptySet(); Guard.over = over; apply(groups, now) }
        announceNew(groups, now)
        scheduleExpiry(now)
    }

    private fun groups(): List<AppGroup> {
        catalog?.let { return it }
        val v = catalogVersion
        val g = Catalog.load(this, labels = false)
        if (v == catalogVersion) catalog = g
        return g
    }

    private fun apply(groups: List<AppGroup>, now: Long) {
        val blocked = Plan.blockedGroups(groups, Store.now.rules, now, over, packageName)
        val uids = blocked.map { it.uid }.toSet()
        val result: Status = synchronized(lock) {
            if (destroyed || !Store.now.enabled || Store.now.yielded || NetVpn.holding) return
            when {
                uids.isEmpty() -> { closeTunnel(); Status.nothing }
                tunnel != null && uids == tunnelUids -> Status.blocking(uids.size)
                else -> establish(blocked, uids)
            }
        }
        show(result)
    }

    /** Under [lock]. The new interface replaces the old one without a gap; only then is the old one closed. */
    private fun establish(blocked: List<AppGroup>, uids: Set<Int>): Status {
        val fresh: ParcelFileDescriptor? = try {
            val builder = builderFor(blocked, ipv6 = true) ?: run { closeTunnel(); return Status.nothing }
            builder.establish() ?: run {
                // Null: we are not the VPN app right now. After a restart of the phone nobody is, and prepare() gives us the slot if the
                // user agreed before. But prepare() also throws out another app's VPN, so only call it when none is connected.
                if (Vpns.otherActive(this)) null
                else if (prepare(this) != null) null
                else builderFor(blocked, ipv6 = true)?.establish()
            }
        } catch (e: IllegalStateException) { // some systems have IPv6 switched off; Android then blocks IPv6 for these apps by itself
            Log.w(Guard.TAG, "no IPv6 tunnel", e)
            builderFor(blocked, ipv6 = false)?.establish()
        } catch (e: IllegalArgumentException) {
            Log.w(Guard.TAG, "no IPv6 tunnel", e)
            builderFor(blocked, ipv6 = false)?.establish()
        }
        if (fresh == null) {
            closeTunnel()
            return if (Vpns.otherActive(this)) { giveUp(); Status.otherVpn } else Status.noConsent
        }
        val old = tunnel
        tunnel = fresh
        tunnelUids = uids
        try { old?.close() } catch (_: Exception) {}
        Log.i(Guard.TAG, "tunnel up for ${uids.size} uids")
        return Status.blocking(uids.size)
    }

    /** Null if no blocked app could be added: a VPN without an app list would take in every app on the phone. */
    private fun builderFor(blocked: List<AppGroup>, ipv6: Boolean): Builder? {
        val b = Builder().setSession("Data Guard").setMtu(1500).setConfigureIntent(Notices.open(this))
            .addAddress(Vpns.ADDRESS, 30).addRoute("0.0.0.0", 0)
            .addDnsServer("10.215.173.2") // without one, Android would look names up outside the tunnel for blocked apps
        if (ipv6) b.addAddress("fd00:da7a:6a2d::1", 126).addRoute("::", 0)
        var added = 0
        for (g in blocked) for (p in g.packages) {
            if (p == packageName) continue
            try { b.addAllowedApplication(p); added++ } catch (_: PackageManager.NameNotFoundException) { /* just uninstalled */ }
        }
        return if (added == 0) null else b
    }

    /** Which apps are over their own limit, plus the warnings that go with limits. */
    private fun checkLimits(groups: List<AppGroup>): Set<Int> {
        val s = Store.now
        if (!usage.hasAccess()) return emptySet()
        val cycle = Periods.range(Period.CYCLE, LocalDate.now(), s.billingDay)
        val used = try { usage.perUid(Net.MOBILE, cycle) } catch (e: Exception) { Log.w(Guard.TAG, "usage", e); return over }
        val result = Plan.overLimit(groups, s.rules, used)

        val fresh = LinkedHashSet<String>()
        fun once(what: String, show: () -> Unit) {
            val key = "${cycle.from}|$what"
            if (key !in s.warned) { fresh += key; show() }
        }
        for (g in groups) if (Plan.decide(g, s.rules, System.currentTimeMillis(), result, packageName) == Decision.OVER_LIMIT) {
            val limit = Plan.limitOf(g, s.rules) ?: continue
            once("${g.key}|$limit") {
                Notices.alert(this, Notices.APP_ID + g.uid, "${label(g)} reached its data limit", "It used ${Format.bytes(limit)} of mobile data and is blocked until ${cycle.toExclusive}.")
            }
        }
        val total = Aggregate.sum(used.values).total
        when (Plan.warnLevel(total, s.planLimit)) {
            100 -> once("plan100|${s.planLimit}") { Notices.alert(this, Notices.PLAN_ID, "Mobile data plan used up", "This phone used ${Format.bytes(total)} of ${Format.bytes(s.planLimit)}. Data Guard only warns; it doesn't cut off allowed apps.") }
            80 -> once("plan80|${s.planLimit}") { Notices.alert(this, Notices.PLAN_ID, "80% of your mobile data is used", "${Format.bytes(total)} of ${Format.bytes(s.planLimit)} since ${cycle.from}.") }
        }
        if (fresh.isNotEmpty()) Store.update { st -> st.copy(warned = st.warned.filter { it.startsWith("${cycle.from}|") }.toSet() + fresh) }
        return result
    }

    private fun label(g: AppGroup): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(g.key, 0)).toString()
    } catch (_: Exception) { g.key }

    private fun announceNew(groups: List<AppGroup>, now: Long) {
        val fresh = synchronized(newPackages) { newPackages.toList().also { newPackages.clear() } }
        val s = Store.now
        if (!s.notifyNewApps || s.rules.mode != Mode.BLOCK_ALL) return
        for (p in fresh) {
            val g = groups.firstOrNull { p in it.packages } ?: continue
            if (g.internet && Plan.decide(g, s.rules, now, over, packageName) == Decision.BLOCKED)
                Notices.alert(this, Notices.APP_ID + g.uid, "${label(g)} was installed", "It can't use mobile data. Open Data Guard to allow it.")
        }
    }

    /** Ends temporary allowances on time: a timer while the phone is awake, and an alarm for when it sleeps. */
    private fun scheduleExpiry(now: Long) {
        expiryJob?.cancel()
        val at = Plan.nextExpiry(Store.now.rules, now) ?: return
        expiryJob = scope.launch { delay(at - now + 50); kick() }
        val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION_TICK).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try { getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at + 100, pi) } catch (_: Exception) {}
    }
}
