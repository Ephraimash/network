package com.network.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.network.app.guard.Catalog
import com.network.app.guard.Guard
import com.network.app.guard.core.AppGroup
import com.network.app.guard.core.Plan
import com.network.app.guard.ui.AppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which apps on this phone use another device's internet while "Use in other apps" is on. The tunnel itself is NetVpn. */
object SharedApps {
    private val prefs by lazy { Net.app.getSharedPreferences("sharedapps", 0) }
    private val state by lazy { mutableStateOf(prefs.getBoolean("only", false) to prefs.getStringSet("chosen", emptySet()).orEmpty().toSet()) }
    /** False: every app may use it. True: only [chosen]. */
    val onlyChosen get() = state.value.first
    /** Package names. */
    val chosen get() = state.value.second

    private val h = Handler(Looper.getMainLooper())
    private val apply = Runnable { Thread { NetVpn.recheck() }.start() }
    fun set(only: Boolean = onlyChosen, apps: Set<String> = chosen) {
        state.value = only to apps
        prefs.edit().putBoolean("only", only).putStringSet("chosen", apps).apply()
        h.removeCallbacks(apply); h.postDelayed(apply, 700)          // several taps in a row change the tunnel once
    }
    fun summary() = when { !onlyChosen -> "All apps"; chosen.isEmpty() -> "None chosen yet"; else -> "Only the apps you chose" }

    /** Never in the tunnel: Network itself, and Play services because Nearby links run inside it. */
    fun never(c: Context) = setOf(c.packageName, "com.google.android.gms")

    /** [chosen] is null for all apps. [refused]: left out here but blocked by Data Guard, so taken in and turned away. */
    data class Use(val chosen: Set<String>?, val refused: Set<String>, val refusedUids: Set<Int>)
    /** What the tunnel should hold right now. Slow: never call on the main thread. */
    fun now(c: Context): Use {
        if (!onlyChosen) return Use(null, emptySet(), emptySet())
        fun uid(p: String) = try { c.packageManager.getPackageUid(p, 0) } catch (_: Exception) { null }
        val mine = chosen - never(c); val mineUids = mine.mapNotNull { uid(it) }.toSet()
        val blocked = try { Guard.blockedPackages(c) } catch (_: Exception) { emptySet() }
        // telling apps apart inside the tunnel needs Android 10
        val refused = if (android.os.Build.VERSION.SDK_INT < 29) emptyMap() else (blocked - never(c)).mapNotNull { p -> uid(p)?.takeIf { it !in mineUids }?.let { p to it } }.toMap()
        return Use(mine, refused.keys.toSet(), refused.values.toSet())
    }
}

@Composable fun SharedAppsScreen(back: () -> Unit) {
    val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme; val S = SharedApps
    var apps by remember { mutableStateOf<List<AppGroup>?>(null) }
    var query by remember { mutableStateOf("") }; var system by remember { mutableStateOf(false) }
    BackHandler(onBack = back)
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            try { Catalog.load(ctx, labels = true).filter { g -> g.internet && !Plan.isCore(g.uid) && g.packages.none { it in S.never(ctx) } }.sortedBy { it.label.lowercase() } } catch (_: Exception) { emptyList() }
        }
    }
    fun on(g: AppGroup) = g.packages.any { it in S.chosen }
    val first = remember(apps) { apps.orEmpty().filter { on(it) }.map { it.uid }.toSet() }       // chosen ones on top, without rows jumping while you tap
    val q = query.trim()
    val shown = apps.orEmpty().filter { g -> (system || !g.system || q.isNotEmpty() || g.uid in first) && (q.isEmpty() || g.apps.any { it.label.contains(q, true) || it.pkg.contains(q, true) }) }.sortedByDescending { it.uid in first }
    Column(Modifier.fillMaxSize()) {
        Header("Apps that can use it", "While you use someone else's internet", back)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item("mode") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    SegmentedButton(!S.onlyChosen, { S.set(only = false) }, SegmentedButtonDefaults.itemShape(0, 2), icon = {}) { Text("All apps") }
                    SegmentedButton(S.onlyChosen, { S.set(only = true) }, SegmentedButtonDefaults.itemShape(1, 2), icon = {}) { Text("Only chosen") }
                }
                Small(if (S.onlyChosen) "Apps you don't choose stay on this phone's own connection, if it has one. Network's browser always works."
                    else "Every app uses the shared internet. Choose apps instead to save the other person's data.", Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
            }
            if (S.onlyChosen) {
                item("search") {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text("Search apps") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = if (query.isEmpty()) null else ({ IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Clear search") } }))
                    FilterChip(system, { system = !system }, { Text("System apps") }, Modifier.padding(vertical = 4.dp))
                }
                if (apps == null) item("busy") { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
                else if (shown.isEmpty()) item("none") { Small("No apps here", Modifier.padding(16.dp)) }
                items(shown, key = { it.uid }) { g ->
                    val flip = { S.set(apps = if (on(g)) S.chosen - g.packages.toSet() else S.chosen + g.packages) }
                    Row(Modifier.fillMaxWidth().clickable { flip() }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(g.key, 40.dp); Spacer(Modifier.width(14.dp))
                        Text(g.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                        Checkbox(on(g), { flip() })
                    }
                }
            }
        }
    }
}
