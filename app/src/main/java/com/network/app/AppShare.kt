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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    class App(val pkg: String, val label: String, val version: String, val code: Long, val system: Boolean, val files: List<File>) { val size = files.sumOf { it.length() } }
    class Got(val file: File, val label: String, val pkg: String, val code: Long, val from: String, val icon: ImageBitmap?)

    /** What is happening before the transfer starts; empty when nothing is. */
    var preparing by mutableStateOf("")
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
            App(p.packageName, a.loadLabel(pm).toString().trim().ifEmpty { p.packageName }, p.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(p), a.flags and ApplicationInfo.FLAG_SYSTEM != 0, files)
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
        Header("Send apps", "To anyone connected to you", back)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            SegmentedButton(!got, { got = false }, SegmentedButtonDefaults.itemShape(0, 2), icon = {}) { Text("On this phone") }
            SegmentedButton(got, { got = true }, SegmentedButtonDefaults.itemShape(1, 2), icon = {}) { Text("Received"); if (AppShare.fresh) { Spacer(Modifier.width(6.dp)); Badge() } }
        }
        HighSpeedCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (got) ReceivedApps() else PickApps()
    }
}

@Composable private fun ColumnScope.PickApps() {
    rv(); val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme; val gate = LocalNeeds.current
    var apps by remember { mutableStateOf<List<AppShare.App>?>(null) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var query by remember { mutableStateOf("") }; var system by remember { mutableStateOf(false) }; var who by remember { mutableStateOf(false) }
    LaunchedEffect(AppShare.tick) { apps = withContext(Dispatchers.IO) { try { AppShare.installed(ctx) } catch (_: Exception) { emptyList() } } }
    val q = query.trim()
    val shown = apps.orEmpty().filter { (system || !it.system || q.isNotEmpty()) && (q.isEmpty() || it.label.contains(q, true)) }
    val chosen = apps.orEmpty().filter { it.pkg in picked }
    val note = AppShare.preparing.ifEmpty { if (HighSpeed.busy) "" else HighSpeed.status }
    if (note.isNotEmpty()) Small(note, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text("Search apps") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = if (query.isEmpty()) null else ({ IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Clear search") } }))
        Spacer(Modifier.width(8.dp)); FilterChip(system, { system = !system }, { Text("System") })
    }
    if (apps == null) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { CircularProgressIndicator() }
    else LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(shown, key = { it.pkg }) { a ->
            val on = a.pkg in picked
            Column(Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) cs.primaryContainer else cs.background).clickable { picked = if (on) picked - a.pkg else picked + a.pkg }.padding(horizontal = 4.dp, vertical = 10.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp)) {
                    Box(Modifier.align(Alignment.Center)) { AppIcon(a.pkg, 54.dp) }
                    if (on) Icon(Icons.Filled.CheckCircle, "Chosen", Modifier.align(Alignment.TopEnd).size(22.dp).clip(CircleShape).background(cs.surface), tint = cs.primary)
                }
                Text(a.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text(sizeText(a.size), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
    Surface(color = cs.surface) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (chosen.isEmpty()) "Tap the apps to send" else "${chosen.size} app${if (chosen.size == 1) "" else "s"}", fontWeight = FontWeight.SemiBold)
                if (chosen.isNotEmpty()) Small(sizeText(chosen.sumOf { it.size }))
            }
            if (chosen.isNotEmpty()) TextButton({ picked = emptySet() }) { Text("Clear") }
            Button({ who = true }, Modifier.height(48.dp), enabled = chosen.isNotEmpty() && !HighSpeed.busy && AppShare.preparing.isEmpty()) { Icon(Icons.Filled.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Send") }
        }
    }
    if (who) {
        val people = Mesh.reachable()
        fun go(id: String) { val l = chosen; who = false; val run = { AppShare.send(id, l); picked = emptySet() }; if (!wifiOn(ctx) && Net.near(id)) run() else gate.ask(listOf(Need.WIFI), "Turn on Wi-Fi to send fast") { run() } }
        AlertDialog(onDismissRequest = { who = false }, title = { Text("Send to") }, text = {
            if (people.isEmpty()) Text("Nobody is connected. People show up here when they're nearby with Network open.")
            else LazyColumn { items(people.entries.toList(), key = { it.key }) { (id, p) -> ListRow(p.first, if (p.second <= 1) "Nearby" else "Through others", { go(id) }, leading = { Avatar(p.first, 40.dp, true) }) } }
        }, confirmButton = {}, dismissButton = { TextButton({ who = false }) { Text("Cancel") } })
    }
}

@Composable private fun ColumnScope.ReceivedApps() {
    rv(); val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme
    var list by remember { mutableStateOf<List<AppShare.Got>?>(null) }
    val count = Net.received.size
    LaunchedEffect(AppShare.tick, count, Needs.tick) { val r = Net.received.toList(); list = withContext(Dispatchers.IO) { AppShare.received(ctx, r) } }
    val l = list
    if (l == null) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { CircularProgressIndicator() }
    else if (l.isEmpty()) Empty(Icons.Filled.Apps, "No apps yet", "Apps people send you show up here, ready to install.")
    else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(l, key = { it.file.path }) { a ->
            // what is installed now: nothing, something older, or this version (or a newer one)
            val have = remember(a, AppShare.tick, Needs.tick) { if (a.pkg.isEmpty()) null else try { PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(a.pkg, 0)) } catch (_: Exception) { null } }
            val open = if (have != null && have >= a.code) ctx.packageManager.getLaunchIntentForPackage(a.pkg) else null
            ListRow(a.label, listOf(sizeText(a.file.length()), if (a.from.isEmpty()) "" else "from ${a.from}").filter { it.isNotEmpty() }.joinToString(" · "), leading = {
                if (a.icon != null) Image(a.icon, null, Modifier.size(46.dp)) else IconTile(Icons.Filled.Android, cs.primaryContainer, cs.primary, 46.dp)
            }) {
                when {
                    AppShare.installing == a.file.path -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    have != null && have >= a.code -> if (open != null) OutlinedButton({ try { ctx.startActivity(open) } catch (_: Exception) {} }) { Text("Open") } else Small("Installed")
                    else -> Button({ AppShare.install(ctx, a.file) }, enabled = AppShare.installing == null) { Text(if (have != null) "Update" else "Install") }
                }
            }
        }
    }
}
