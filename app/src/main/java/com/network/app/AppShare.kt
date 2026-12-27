package com.network.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.toBitmap
import com.network.app.guard.ui.AppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Sends installed apps to other people and installs the ones that arrive. The files travel with High speed transfer.
 *
 * Many apps are installed in several parts (a base and pieces for the phone's processor, screen and language), and the base alone won't install.
 * An app in one part is sent as "Name.apk". One in several parts is sent as "Name.apks": a plain zip with every part, info.json
 * and icon.png. Android's own installer can't open that, so [install] hands the parts to it together.
 */
object AppShare {
    class App(val pkg: String, val label: String, val version: String, val code: Long, val system: Boolean, val files: List<File>, val since: Long) { val size = files.sumOf { it.length() } }
    class Got(val file: File, val label: String, val pkg: String, val code: Long, val from: String, val icon: ImageBitmap?)

    /** What is happening before the transfer starts; empty when nothing is. */
    var preparing by mutableStateOf("")
    /** Who the running transfer goes to. */
    var toName by mutableStateOf("")
    /** The file being handed to Android's installer. */
    var installing by mutableStateOf<String?>(null)
    /** Apps arrived that haven't been looked at yet: the screen opens on them. */
    var fresh by mutableStateOf(false)
    var tick by mutableIntStateOf(0)
    private val h = Handler(Looper.getMainLooper())
    private val bundles get() = File(Net.app.cacheDir, "apps")

    fun isApp(name: String) = name.endsWith(".apk", true) || name.endsWith(".apks", true)
    fun arrived() { fresh = true; tick++ }

    /** Installed apps. Slow: never call on the main thread. */
    fun installed(c: Context): List<App> {
        val pm = c.packageManager
        @Suppress("DEPRECATION")
        return pm.getInstalledPackages(0).mapNotNull { p ->
            val a = p.applicationInfo ?: return@mapNotNull null
            val files = (listOf(a.sourceDir) + (a.splitSourceDirs?.toList() ?: emptyList())).filterNotNull().map { File(it) }
            if (files.isEmpty() || files.any { !it.canRead() }) return@mapNotNull null
            App(p.packageName, a.loadLabel(pm).toString().trim().ifEmpty { p.packageName }, p.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(p), a.flags and ApplicationInfo.FLAG_SYSTEM != 0, files, p.firstInstallTime)
        }.sortedBy { it.label.lowercase() }
    }

    fun send(to: String, apps: List<App>) {
        if (HighSpeed.busy || preparing.isNotEmpty() || apps.isEmpty()) return
        preparing = "Getting ready…"
        Thread {
            var why = ""
            val out = try {
                bundles.deleteRecursively(); bundles.mkdirs()
                if (apps.filter { it.files.size > 1 }.sumOf { it.size } + 50_000_000 > bundles.usableSpace) { why = "Not enough free space on this phone to get these ready"; emptyList() }
                else {
                    val used = HashSet<String>()
                    apps.map { a ->
                        h.post { preparing = "Getting ${a.label} ready…" }
                        var name = StudioServer.safeName(a.label).take(80); if (!used.add(name.lowercase())) { name += " (${a.pkg})"; used.add(name.lowercase()) }
                        if (a.files.size == 1) Triple(Uri.fromFile(a.files[0]), "$name.apk", a.size)
                        else bundle(a, File(bundles, "${a.pkg}.apks")).let { Triple(Uri.fromFile(it), "$name.apks", it.length()) }
                    }
                }
            } catch (e: Exception) { why = "Couldn't read those apps"; emptyList() }
            h.post { preparing = ""; if (out.isEmpty()) HighSpeed.status = why else HighSpeed.sendNamed(to, out) }
        }.start()
    }
    private fun bundle(a: App, f: File): File {
        ZipOutputStream(f.outputStream().buffered(1 shl 18)).use { z ->
            z.setLevel(0)                                     // APKs are compressed already
            fun put(name: String, write: () -> Unit) { z.putNextEntry(ZipEntry(name)); write(); z.closeEntry() }
            put("info.json") { z.write(JSONObject().put("package", a.pkg).put("label", a.label).put("version", a.version).put("versionCode", a.code).toString().toByteArray()) }
            try {
                val png = ByteArrayOutputStream().also { Net.app.packageManager.getApplicationIcon(a.pkg).toBitmap(144, 144).compress(Bitmap.CompressFormat.PNG, 100, it) }
                put("icon.png") { z.write(png.toByteArray()) }
            } catch (_: Exception) {}
            a.files.forEachIndexed { i, x -> put(if (i == 0) "base.apk" else "$i-${x.name}") { x.inputStream().use { it.copyTo(z, 1 shl 18) } } }
        }
        return f
    }

    /** Apps received from others that are still on this phone, newest first. Slow. */
    fun received(c: Context, records: List<JSONObject>): List<Got> = records.asReversed().filter { isApp(it.optString("name")) }.mapNotNull { r ->
        val f = File(r.optString("path")); if (!f.isFile) return@mapNotNull null
        val name = r.optString("name").substringBeforeLast('.'); val from = r.optString("from"); val pm = c.packageManager
        try {
            if (f.name.endsWith(".apks", true)) ZipFile(f).use { z ->
                val o = z.getEntry("info.json")?.let { e -> JSONObject(z.getInputStream(e).use { String(it.readBytes()) }) } ?: JSONObject()
                val icon = z.getEntry("icon.png")?.let { e -> z.getInputStream(e).use { BitmapFactory.decodeStream(it) } }?.asImageBitmap()
                Got(f, o.optString("label").ifEmpty { name }, o.optString("package"), o.optLong("versionCode"), from, icon)
            } else {
                val p = pm.getPackageArchiveInfo(f.path, 0) ?: return@mapNotNull Got(f, name, "", 0, from, null)
                val a = p.applicationInfo?.apply { sourceDir = f.path; publicSourceDir = f.path }
                Got(f, a?.loadLabel(pm)?.toString() ?: name, p.packageName, PackageInfoCompat.getLongVersionCode(p), from, a?.loadIcon(pm)?.toBitmap(144, 144)?.asImageBitmap())
            }
        } catch (_: Exception) { Got(f, name, "", 0, from, null) }
    }

    fun install(c: Context, f: File) {
        if (!f.name.endsWith(".apks", true)) { openFile(c, f.path); return }
        if (!c.packageManager.canRequestPackageInstalls()) {
            toast(c, "Allow Network to install apps, then try again")
            try { c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            return
        }
        if (installing != null) return
        installing = f.path; val app = c.applicationContext
        Thread {
            val pi = app.packageManager.packageInstaller; var id = -1
            try {
                ZipFile(f).use { z ->
                    val parts = z.entries().toList().filter { !it.isDirectory && it.name.endsWith(".apk", true) }
                    if (parts.isEmpty()) throw IllegalStateException("empty")
                    id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setSize(parts.sumOf { it.size }) })
                    pi.openSession(id).use { s ->
                        parts.forEachIndexed { i, e -> s.openWrite("$i.apk", 0, e.size).use { o -> z.getInputStream(e).use { it.copyTo(o, 1 shl 18) }; s.fsync(o) } }
                        // Android fills in its answer, so this one has to be changeable; it can only reach our own receiver
                        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                        s.commit(PendingIntent.getBroadcast(app, id, Intent(app, AppInstallResult::class.java), flags).intentSender)
                    }
                }
            } catch (_: Exception) {
                if (id >= 0) try { pi.abandonSession(id) } catch (_: Exception) {}
                h.post { installing = null; toast(app, "That app file is damaged or there isn't enough space") }
            }
        }.start()
    }
}

/** Android's answer about an install: first "ask the person", then how it went. */
class AppInstallResult : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(c: Context, i: Intent) {
        val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        AppShare.installing = null
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            try { i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } catch (_: Exception) {}
            return
        }
        AppShare.tick++
        when (s) {
            PackageInstaller.STATUS_SUCCESS -> toast(c, "Installed")
            PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> toast(c, "This app was made for a different kind of phone")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> toast(c, "A different version of this app is already installed")
            PackageInstaller.STATUS_FAILURE_STORAGE -> toast(c, "Not enough free space")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> toast(c, "Android blocked this install")
            else -> toast(c, "Couldn't install it. It may be made for a different kind of phone")
        }
    }
}

@Composable fun AppShareScreen(back: () -> Unit) {
    var got by remember { mutableStateOf(AppShare.fresh) }
    LaunchedEffect(got, AppShare.fresh) { if (got) AppShare.fresh = false }
    Column(Modifier.fillMaxSize()) {
        Header("Send apps", null, back)
        PillTabs(listOf("On this phone", if (AppShare.fresh) "Received •" else "Received"), if (got) 1 else 0, Modifier.padding(horizontal = 16.dp)) { got = it == 1 }
        if (got) ReceivedApps() else PickApps()
    }
}

/** The transfer that is running or has just ended. */
@Composable private fun Moving() {
    rv(); val who = AppShare.toName.ifEmpty { "them" }
    val x = Net.xfers.values.lastOrNull { it.optBoolean("hs") && it.optString("state") == "active" }
    val done = HighSpeed.status == "Transfer complete"
    when {
        AppShare.preparing.isNotEmpty() -> Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp); Text(AppShare.preparing, Modifier.padding(start = 14.dp), style = MaterialTheme.typography.titleMedium) }
        HighSpeed.busy -> MovingTray(x?.optString("name")?.substringBeforeLast('.') ?: HighSpeed.status, x?.optString("note") ?: "Keep the phones close", x?.let { it.optInt("pct") / 100f }, null, "Cancel") { HighSpeed.cancel() }
        else -> MovingTray(if (done) "All done" else "It didn't go through", if (done) "Transferred with $who" else HighSpeed.status, null, done, if (done) "Done" else "OK") { HighSpeed.status = "" }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ColumnScope.PickApps() {
    rv(); val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme; val gate = LocalNeeds.current
    var apps by remember { mutableStateOf<List<AppShare.App>?>(null) }
    var picked by remember { mutableStateOf(listOf<String>()) }          // in the order they were tapped
    var query by remember { mutableStateOf("") }; var system by remember { mutableStateOf(false) }; var who by remember { mutableStateOf(false) }
    LaunchedEffect(AppShare.tick) { apps = withContext(Dispatchers.IO) { try { AppShare.installed(ctx) } catch (_: Exception) { emptyList() } } }
    val q = query.trim(); val list = apps
    fun item(a: AppShare.App) = PickItem(a.pkg, a.label, a.size)
    val shown = remember(list, q, system) { list.orEmpty().filter { (system || !it.system || q.isNotEmpty()) && (q.isEmpty() || it.label.contains(q, true)) }.map(::item) }
    val recent = remember(list, q) { if (q.isNotEmpty()) emptyList() else list.orEmpty().filter { !it.system && it.pkg != ctx.packageName }.sortedByDescending { it.since }.take(4).map(::item) }
    val chosen = picked.mapNotNull { p -> list?.firstOrNull { it.pkg == p } }
    LaunchedEffect(Unit) { if (!HighSpeed.busy) HighSpeed.status = "" }       // how some earlier transfer went doesn't belong here
    val toggle = { p: String -> if (!HighSpeed.busy) HighSpeed.status = ""; picked = if (p in picked) picked - p else picked + p }
    SearchPill(query, "Search ${if (list == null) "" else "${shown.size} "}apps", Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { query = it }
    if (list == null) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { CircularProgressIndicator() }
    else AppGrid(recent, shown, picked.toSet(), toggle, Modifier.weight(1f), footer = {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (shown.isEmpty()) Small("No app matches \"$q\"")
            if (q.isEmpty()) TextButton({ system = !system }) { Text(if (system) "Hide Android's own apps" else "Show Android's own apps") }
        }
    }) { p, d -> AppIcon(p, d) }
    if (AppShare.preparing.isNotEmpty() || HighSpeed.busy || HighSpeed.status.isNotEmpty()) Moving()
    else if (chosen.isNotEmpty()) SendTray(chosen.map(::item), toggle, { picked = emptyList() }, { who = true }) { p, d -> AppIcon(p, d) }
    if (who) ModalBottomSheet({ who = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = cs.surface) {
        WhoSheet(if (chosen.size == 1) chosen[0].label else "these ${chosen.size} apps", Mesh.reachable().map { (id, p) -> Person(id, p.first, p.second <= 1) }) { p ->
            val l = chosen; who = false
            val run = { AppShare.toName = p.name; AppShare.send(p.id, l); picked = emptyList() }
            if (Net.near(p.id) && !wifiUsable(ctx)) run() else gate.ask(listOf(Need.WIFI), "Turn on Wi-Fi to send fast") { run() }
        }
    }
}

@Composable private fun ColumnScope.ReceivedApps() {
    rv(); val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme
    var list by remember { mutableStateOf<List<AppShare.Got>?>(null) }
    val count = Net.received.size
    LaunchedEffect(AppShare.tick, count, Needs.tick) { val r = Net.received.toList(); list = withContext(Dispatchers.IO) { AppShare.received(ctx, r) } }
    val l = list
    if (l == null) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { CircularProgressIndicator() }
    else if (l.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Empty(Icons.Filled.Apps, "No apps yet", null) }
    else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(l, key = { it.file.path }) { a ->
            // what is installed now: nothing, something older, or this version (or a newer one)
            val have = remember(a, AppShare.tick, Needs.tick) { if (a.pkg.isEmpty()) null else try { PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(a.pkg, 0)) } catch (_: Exception) { null } }
            val current = have != null && have >= a.code
            val open = if (current) ctx.packageManager.getLaunchIntentForPackage(a.pkg) else null
            GotCard(a.label, listOf(if (a.from.isEmpty()) "" else "From ${a.from}", sizeText(a.file.length())).filter { it.isNotEmpty() }.joinToString(" · "),
                if (current) (if (open != null) "Open" else null) else if (have != null) "Update" else "Install", !current, AppShare.installing == a.file.path, current || AppShare.installing == null,
                { if (current) try { ctx.startActivity(open) } catch (_: Exception) {} else AppShare.install(ctx, a.file) }) {
                if (a.icon != null) Image(a.icon, null, Modifier.size(56.dp)) else IconTile(Icons.Filled.Android, cs.primaryContainer, cs.primary, 56.dp)
            }
        }
    }
    if (HighSpeed.busy) Moving()
}
