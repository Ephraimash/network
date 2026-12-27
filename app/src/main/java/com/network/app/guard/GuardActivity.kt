package com.network.app.guard

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.network.app.guard.core.AppGroup
import com.network.app.guard.core.Period
import com.network.app.guard.core.Periods
import com.network.app.guard.core.Plan
import com.network.app.guard.core.Usage
import com.network.app.guard.ui.AppUi
import com.network.app.guard.ui.DataGuardTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    val repo = UsageRepo(app)

    /** Null while loading for the first time. */
    var groups by mutableStateOf<List<AppGroup>?>(null)
    var loadError by mutableStateOf<String?>(null)
    var access by mutableStateOf(false)
    /** Mobile data per UID in the current billing cycle. */
    var cycleUse by mutableStateOf<Map<Int, Usage>>(emptyMap())
    var visible by mutableStateOf(false)
    /** Goes up on every return to the app, so screens reload their figures. */
    var refreshes by mutableStateOf(0)

    fun refresh() {
        access = repo.hasAccess()
        refreshes++
        job?.cancel()
        job = scope.launch {
            try {
                groups = withContext(Dispatchers.IO) { Catalog.load(getApplication(), labels = true).filter { it.internet } }
                loadError = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                loadError = e.message ?: e.javaClass.simpleName
            }
            cycleUse = if (!access) emptyMap() else try {
                withContext(Dispatchers.IO) { repo.perUid(Net.MOBILE, Periods.range(Period.CYCLE, LocalDate.now(), Store.now.billingDay)) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyMap()
            }
        }
    }

    fun setAllowed(groups: List<AppGroup>, allow: Boolean) = Store.rules { Plan.setAllowed(it, groups, allow) }

    fun allowFor(g: AppGroup, ms: Long) = Store.rules { r ->
        val until = System.currentTimeMillis() + ms
        r.copy(tempUntil = r.tempUntil + g.packages.map { it to until })
    }

    fun endTemporary(g: AppGroup) = Store.rules { it.copy(tempUntil = it.tempUntil - g.packages.toSet()) }

    fun setLimit(g: AppGroup, bytes: Long?) = Store.rules { r ->
        val without = r.limits - g.packages.toSet()
        r.copy(limits = if (bytes == null) without else without + (g.key to bytes))
    }

    override fun onCleared() = scope.cancel()
}

/** Data Guard: which apps may use mobile data, and where it goes. One of Network's extra apps, with its own screens. */
class GuardActivity : ComponentActivity() {
    companion object { fun open(c: Context) = c.startActivity(Intent(c, GuardActivity::class.java)) }

    private val model: MainModel by viewModels()

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) enable()
        else Toast.makeText(this, "Data Guard can't block without the VPN permission. If another VPN is set to \"always-on\" in Android's settings, turn that off first.", Toast.LENGTH_LONG).show()
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { model.refreshes++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        Guard.init(this)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val settings by Store.flow.collectAsState()
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.argb(120, 0, 0, 0))
                enableEdgeToEdge(style, style)
                onDispose {}
            }
            DataGuardTheme(dark) { AppUi(model, settings, this) }
        }
    }

    override fun onStart() {
        super.onStart()
        model.visible = true
        model.refresh()
        if (Store.now.enabled && !Guard.running) Guard.start(this)
    }

    override fun onStop() {
        model.visible = false
        super.onStop()
    }

    /** Turns the guard on, or resumes it. Android shows its VPN dialog the first time. This ends another app's VPN: the UI warns first. */
    fun turnOn() {
        try {
            val ask = VpnService.prepare(this)
            if (ask == null) enable() else consent.launch(ask)
        } catch (e: Exception) { // devices without the VPN dialog
            Toast.makeText(this, "This phone doesn't let apps open a VPN: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun enable() {
        Notices.cancel(this, Notices.TAKEN_OVER_ID)
        Store.update { it.copy(enabled = true, yielded = false) }
        Guard.start(this)
        if (!Store.now.askedNotifications) askNotifications()
    }

    fun turnOff() = Store.update { it.copy(enabled = false) } // the service watches this and stops itself

    fun notificationsAllowed() = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun askNotifications() {
        if (Build.VERSION.SDK_INT < 33 || notificationsAllowed()) return
        if (Store.now.askedNotifications && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            open(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
            return
        }
        Store.update { it.copy(askedNotifications = true) }
        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Opens this app's own switch where the phone supports that, or the list of apps. */
    fun openUsageAccess() {
        val list = Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)
        try { startActivity(Intent(list).setData(Uri.parse("package:$packageName"))) } catch (_: Exception) { open(list) }
    }

    fun openVpnSettings() = open(Intent(android.provider.Settings.ACTION_VPN_SETTINGS))

    private fun open(i: Intent) {
        try { startActivity(i) } catch (_: Exception) { Toast.makeText(this, "Couldn't open that page. Look for it in Android's settings.", Toast.LENGTH_LONG).show() }
    }
}
