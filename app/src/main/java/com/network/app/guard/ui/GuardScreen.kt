package com.network.app.guard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.network.app.ChoiceCard
import com.network.app.GroupTitle
import com.network.app.Header
import com.network.app.PillTabs
import com.network.app.SearchPill
import com.network.app.guard.Guard
import com.network.app.guard.GuardActivity
import com.network.app.guard.Kind
import com.network.app.guard.Known
import com.network.app.guard.MainModel
import com.network.app.guard.Net
import com.network.app.guard.Settings
import com.network.app.guard.Store
import com.network.app.guard.Vpns
import com.network.app.guard.core.*
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private enum class Order(val label: String) { USE("Most data first"), NAME("By name") }

/** The clock for "12 min left" texts and expiry, ticking only while the app is on screen. */
@Composable
fun rememberNow(visible: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(visible) { while (visible) { now = System.currentTimeMillis(); delay(5_000) } }
    return now
}

fun decisionText(d: Decision, g: AppGroup, r: Rules, now: Long): String = when (d) {
    Decision.CORE -> "Part of Android, always allowed"
    Decision.SELF -> "This app"
    Decision.ALLOWED -> "Allowed"
    Decision.TEMP_ALLOWED -> "Allowed for " + Format.remaining((g.packages.mapNotNull { r.tempUntil[it] }.maxOrNull() ?: now) - now)
    Decision.BLOCKED -> "Blocked"
    Decision.OVER_LIMIT -> "Limit of ${Format.bytes(Plan.limitOf(g, r) ?: 0)} reached"
}

/** Everything on one page: is it working, how much is used, and which apps may use it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuardScreen(model: MainModel, s: Settings, activity: GuardActivity, setAllowed: (AppGroup, Boolean) -> Unit, usage: () -> Unit, settings: () -> Unit, open: (AppGroup) -> Unit) {
    val status by Guard.status.collectAsState()
    val lockdown by Guard.lockdown.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var show by rememberSaveable { mutableIntStateOf(0) }                 // 0 all, 1 allowed, 2 blocked
    var order by rememberSaveable { mutableStateOf(Order.USE) }
    var bulk by remember { mutableStateOf<Boolean?>(null) }
    var warnVpn by remember { mutableStateOf(false) }
    var modes by remember { mutableStateOf(false) }
    val now = rememberNow(model.visible)
    val x = LocalExtra.current; val cs = MaterialTheme.colorScheme

    val all = model.groups
    val over = remember(all, s.rules, model.cycleUse) { all?.let { Plan.overLimit(it, s.rules, model.cycleUse) }.orEmpty() }
    fun decision(g: AppGroup) = Plan.decide(g, s.rules, now, over, activity.packageName)

    val found = remember(all, s.showSystem, model.cycleUse, query, order) {
        val q = query.trim()
        all.orEmpty().asSequence()
            .filter { g -> activity.packageName !in g.packages }
            .filter { g -> s.showSystem || !g.system || q.isNotEmpty() }          // a search always looks through system apps too
            .filter { g -> q.isEmpty() || g.apps.any { it.label.contains(q, true) || it.pkg.contains(q, true) } }
            .sortedWith(if (order == Order.NAME) compareBy(String.CASE_INSENSITIVE_ORDER) { it.label }
                else compareByDescending<AppGroup> { model.cycleUse[it.uid]?.total ?: 0L }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            .toList()
    }
    val blocked = found.count { decision(it).isBlocked }
    val shown = when (show) { 0 -> found; else -> found.filter { decision(it).isBlocked == (show == 2) } }
    fun on() { if (status.kind != Kind.OTHER_VPN && Vpns.otherActive(activity)) warnVpn = true else activity.turnOn() }

    val cycle = Periods.range(Period.CYCLE, LocalDate.now(), s.billingDay)
    val daily = rememberLoad(cycle, model.access, model.refreshes) { if (model.access) model.repo.dailyTotal(Net.MOBILE, cycle) else emptyList() }

    Column(Modifier.fillMaxSize()) {
        Header("Data Guard", null, { activity.finish() }) { IconButton(settings) { Icon(Icons.Filled.Settings, "Settings") } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp)) {
            item("hero") {
                val sad = status.kind in setOf(Kind.OTHER_VPN, Kind.NO_CONSENT, Kind.ERROR)
                when {
                    !s.enabled -> GuardHero(Mood.OFF, false, "Your data isn't guarded", "Only apps you choose will use mobile data.", null, {}) { on() }
                    status.kind == Kind.OTHER_VPN -> GuardHero(Mood.TROUBLE, true, "Blocking has stopped", "Another VPN took over.", "Take it back", { activity.turnOn() }) { activity.turnOff() }
                    status.kind == Kind.NO_CONSENT -> GuardHero(Mood.TROUBLE, true, "Android needs your OK", "Allow the VPN connection to start blocking.", "Allow", { on() }) { activity.turnOff() }
                    lockdown -> GuardHero(Mood.TROUBLE, true, "Allowed apps are cut off too", "Turn off \"Block connections without VPN\".", "Open VPN settings", { activity.openVpnSettings() }) { activity.turnOff() }
                    else -> GuardHero(if (sad) Mood.TROUBLE else if (status.kind == Kind.STANDBY) Mood.REST else Mood.ON, true, status.title, status.detail, null, {}) { activity.turnOff() }
                }
            }
            item("use") {
                Box(Modifier.padding(top = 12.dp)) {
                    if (!model.access) AskAccessCard { activity.openUsageAccess() }
                    else {
                        val days = (daily as? Load.Ready)?.value.orEmpty().filter { it.first <= LocalDate.now() }
                        CycleCard(Aggregate.sum(days.map { it.second }).total, s.planLimit, ChronoUnit.DAYS.between(LocalDate.now(), cycle.toExclusive).toInt(), days.map { it.second.total }, usage)
                    }
                }
            }
            val push = all?.firstOrNull { Known.PLAY_SERVICES in it.packages }
            if (push != null && s.enabled && !s.pushHintDismissed && s.rules.mode == Mode.BLOCK_ALL && decision(push).isBlocked && (s.rules.allowed - Known.allowedAtStart).isNotEmpty()) item("push") {
                Box(Modifier.padding(top = 12.dp)) {
                    Tip("Notifications may not arrive", "Google Play services is blocked.", "Allow it", "Not now",
                        { setAllowed(push, true) }) { Store.update { it.copy(pushHintDismissed = true) } }
                }
            }
            item("apps") {
                Column(Modifier.padding(top = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            GroupTitle("Who can use mobile data")
                            Row(Modifier.clickable { modes = true }.padding(vertical = 4.dp)) {
                                Muted(if (s.rules.mode == Mode.BLOCK_ALL) "New apps start blocked · " else "New apps start allowed · ")
                                Text("Change", color = cs.primary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            IconButton({ menu = true }) { Icon(Icons.Filled.Tune, "Sort and more") }
                            DropdownMenu(menu, { menu = false }) {
                                for (o in Order.entries) DropdownMenuItem({ Text(o.label, fontWeight = if (o == order) FontWeight.Bold else FontWeight.Normal) }, { order = o; menu = false })
                                DropdownMenuItem({ Text(if (s.showSystem) "Hide system apps" else "Show system apps") }, { Store.update { it.copy(showSystem = !it.showSystem) }; menu = false })
                                HorizontalDivider()
                                DropdownMenuItem({ Text("Allow all in this list") }, { bulk = true; menu = false }, enabled = shown.isNotEmpty())
                                DropdownMenuItem({ Text("Block all in this list") }, { bulk = false; menu = false }, enabled = shown.isNotEmpty())
                            }
                        }
                    }
                    SearchPill(query, "Search apps", Modifier.padding(top = 8.dp)) { query = it }
                    PillTabs(listOf("All", "Allowed", "Blocked"), show, Modifier.padding(top = 10.dp, bottom = 12.dp), listOf(null, found.size - blocked, blocked)) { show = it }
                }
            }
            when {
                all == null && model.loadError != null -> item("failed") { Notice("Couldn't read the list of apps", model.loadError.orEmpty(), "Try again" to { model.refresh() }) }
                all == null -> item("loading") { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
                shown.isEmpty() -> item("empty") { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { Muted(if (query.isNotBlank()) "No app matches \"${query.trim()}\"" else if (show == 1) "No app is allowed yet" else "No app is blocked") } }
            }
            itemsIndexed(shown, key = { _, g -> "app:${g.uid}" }) { i, g ->
                val d = decision(g)
                val used = if (model.access) model.cycleUse[g.uid]?.total ?: 0L else null
                val sub = when {
                    d == Decision.TEMP_ALLOWED || d == Decision.OVER_LIMIT || used == null -> decisionText(d, g, s.rules, now)
                    used > 0 -> Format.bytes(used) + " this cycle"
                    else -> "No data used"
                }
                GuardAppRow(g.label, sub, when (d) { Decision.TEMP_ALLOWED -> x.good; Decision.OVER_LIMIT -> cs.error; else -> cs.onSurfaceVariant }, !d.isBlocked, d == Decision.CORE, i == 0, i == shown.lastIndex, { open(g) },
                    // the switch alone can't lift a limit; the app's page can
                    { allow -> if (allow && d == Decision.OVER_LIMIT) open(g) else setAllowed(g, allow) }) { AppIcon(g.key, it) }
            }
        }
    }

    if (modes) ModalBottomSheet({ modes = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = cs.background) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("How should it block?", style = MaterialTheme.typography.titleLarge)
            ChoiceCard("Block everything, allow a few", "New apps start blocked", s.rules.mode == Mode.BLOCK_ALL) { Store.rules { it.copy(mode = Mode.BLOCK_ALL) }; modes = false }
            ChoiceCard("Allow everything, block a few", "New apps start allowed", s.rules.mode == Mode.BLOCK_PICKED) { Store.rules { it.copy(mode = Mode.BLOCK_PICKED) }; modes = false }
        }
    }
    bulk?.let { allow ->
        val targets = shown.filter { !Plan.isCore(it.uid) && (allow || it.packages.none { p -> p in Known.allowedAtStart }) }
        val kept = shown.filter { !allow && it.packages.any { p -> p in Known.allowedAtStart } }
        AlertDialog(
            onDismissRequest = { bulk = null },
            title = { Text(if (allow) "Allow ${targets.size} apps?" else "Block ${targets.size} apps?") },
            text = {
                Text(if (kept.isEmpty()) "Only the apps in this list." else "Only the apps in this list. ${kept.joinToString { it.label }} stays allowed so calls keep working.")
            },
            confirmButton = { TextButton({ model.setAllowed(targets, allow); bulk = null }) { Text(if (allow) "Allow" else "Block") } },
            dismissButton = { TextButton({ bulk = null }) { Text("Cancel") } },
        )
    }
    if (warnVpn) AlertDialog(
        onDismissRequest = { warnVpn = false },
        title = { Text("Disconnect the other VPN?") },
        text = { Text("Android allows only one at a time.") },
        confirmButton = { TextButton({ warnVpn = false; activity.turnOn() }) { Text("Turn on Data Guard") } },
        dismissButton = { TextButton({ warnVpn = false }) { Text("Cancel") } },
    )
}
