package com.network.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    fun summary() = when { !onlyChosen -> "All apps"; chosen.isEmpty() -> "None chosen yet"; else -> chosen.size.let { "Only $it you chose" } }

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

/** Picked the same way as in Send apps: tap the icons. */
@Composable fun SharedAppsScreen(back: () -> Unit) {
    val ctx = LocalContext.current; val S = SharedApps
    var apps by remember { mutableStateOf<List<AppGroup>?>(null) }
    var query by remember { mutableStateOf("") }; var system by remember { mutableStateOf(false) }
    BackHandler(onBack = back)
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            try { Catalog.load(ctx, labels = true).filter { g -> g.internet && !Plan.isCore(g.uid) && g.packages.none { it in S.never(ctx) } }.sortedBy { it.label.lowercase() } } catch (_: Exception) { emptyList() }
        }
    }
    fun on(g: AppGroup) = g.packages.any { it in S.chosen }
    val first = remember(apps) { apps.orEmpty().filter { on(it) }.map { it.uid }.toSet() }       // chosen ones on top, without icons jumping while you tap
    val q = query.trim()
    val shown = if (!S.onlyChosen) emptyList() else apps.orEmpty().filter { g -> (system || !g.system || q.isNotEmpty() || g.uid in first) && (q.isEmpty() || g.apps.any { it.label.contains(q, true) || it.pkg.contains(q, true) }) }.sortedByDescending { it.uid in first }
    Column(Modifier.fillMaxSize()) {
        Header("Apps on shared internet", null, back)
        AppGrid(emptyList(), shown.map { PickItem(it.key, it.label, 0) }, shown.filter { on(it) }.map { it.key }.toSet(), { key ->
            shown.firstOrNull { it.key == key }?.let { g -> S.set(apps = if (on(g)) S.chosen - g.packages.toSet() else S.chosen + g.packages) }
        }, Modifier.weight(1f), "", header = {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChoiceCard("Every app", "Uses the most data", !S.onlyChosen) { S.set(only = false) }
                ChoiceCard("Only apps I pick", "The rest use this phone's own internet", S.onlyChosen) { S.set(only = true) }
                if (S.onlyChosen) SearchPill(query, "Search apps", Modifier.padding(top = 6.dp, bottom = 6.dp)) { query = it }
            }
        }, footer = {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (S.onlyChosen) {
                    if (apps == null) CircularProgressIndicator() else if (shown.isEmpty()) Small("No apps here")
                    TextButton({ system = !system }) { Text(if (system) "Hide Android's own apps" else "Show Android's own apps") }
                }
            }
        }) { p, d -> AppIcon(p, d) }
    }
}
