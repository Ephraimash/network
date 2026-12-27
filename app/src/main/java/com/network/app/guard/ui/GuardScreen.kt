package com.network.app.guard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.network.app.guard.Guard
import com.network.app.guard.Kind
import com.network.app.guard.Known
import com.network.app.guard.GuardActivity
import com.network.app.guard.MainModel
import com.network.app.guard.Settings
import com.network.app.guard.Status
import com.network.app.guard.Store
import com.network.app.guard.Vpns
import com.network.app.guard.core.AppGroup
import com.network.app.guard.core.Decision
import com.network.app.guard.core.Format
import com.network.app.guard.core.Mode
import com.network.app.guard.core.Plan
import com.network.app.guard.core.Rules
import kotlinx.coroutines.delay

private enum class Show(val label: String) { ALL("All"), ALLOWED("Allowed"), BLOCKED("Blocked") }
private enum class Order(val label: String) { USE("Most mobile data"), NAME("Name"), ALLOWED("Allowed first") }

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
    Decision.OVER_LIMIT -> "Blocked: limit of ${Format.bytes(Plan.limitOf(g, r) ?: 0)} reached"
}

@Composable
fun GuardScreen(model: MainModel, s: Settings, activity: GuardActivity, setAllowed: (AppGroup, Boolean) -> Unit, open: (AppGroup) -> Unit) {
    val status by Guard.status.collectAsState()
    val lockdown by Guard.lockdown.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    var order by rememberSaveable { mutableStateOf(Order.USE) }
    var bulk by remember { mutableStateOf<Boolean?>(null) }
    var warnVpn by remember { mutableStateOf(false) }
    val now = rememberNow(model.visible)

    val all = model.groups
    val over = remember(all, s.rules, model.cycleUse) { all?.let { Plan.overLimit(it, s.rules, model.cycleUse) }.orEmpty() }
    fun decision(g: AppGroup) = Plan.decide(g, s.rules, now, over, activity.packageName)

    val shown = remember(all, s.rules, s.showSystem, model.cycleUse, query, show, order, now) {
        val q = query.trim()
        all.orEmpty().asSequence()
            .filter { g -> decision(g) != Decision.SELF }
            // a search always looks through system apps too
            .filter { g -> s.showSystem || !g.system || q.isNotEmpty() }
            .filter { g -> q.isEmpty() || g.apps.any { it.label.contains(q, true) || it.pkg.contains(q, true) } }
            .filter { g -> show == Show.ALL || decision(g).isBlocked == (show == Show.BLOCKED) }
            .sortedWith(
                when (order) {
                    Order.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.label }
                    Order.USE -> compareByDescending<AppGroup> { model.cycleUse[it.uid]?.total ?: 0L }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
                    Order.ALLOWED -> compareBy<AppGroup> { decision(it).isBlocked }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
                }
            ).toList()
    }
    fun on() { if (status.kind != Kind.OTHER_VPN && Vpns.otherActive(activity)) warnVpn = true else activity.turnOn() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("status") { StatusPanel(s, status) { if (it) on() else activity.turnOff() } }

        if (s.enabled) when (status.kind) {
            Kind.OTHER_VPN -> item("vpn") {
                Notice("Blocking has stopped", "Android allows one VPN at a time, and Data Guard needs that place. Resuming disconnects the other VPN if it is still on.", "Resume" to { activity.turnOn() })
            }
            Kind.NO_CONSENT -> item("consent") { Notice("Android needs your OK", "Allow the VPN connection so Data Guard can block apps. It stays on this phone and sends nothing anywhere.", "Allow" to { on() }) }
            Kind.ERROR -> item("error") { Notice("Blocking may not work right now", "Data Guard keeps trying. If this stays, turn the switch off and on.") }
            else -> {}
        }
        if (s.enabled && lockdown) item("lockdown") {
            Notice(
                "\"Block connections without VPN\" is on", "This Android setting cuts off every app that Data Guard allows, on Wi-Fi too. Turn it off; you can leave Always-on VPN itself on.",
                "Open VPN settings" to { activity.openVpnSettings() },
            )
        }
        if (!model.access) item("access") {
            Notice("See how much each app uses", "Give Data Guard \"Usage access\" to show data use here and to make limits work. Blocking works without it.", "Open settings" to { activity.openUsageAccess() })
        }
        val push = all?.firstOrNull { Known.PLAY_SERVICES in it.packages }
        if (push != null && !s.pushHintDismissed && s.rules.mode == Mode.BLOCK_ALL && decision(push).isBlocked && (s.rules.allowed - Known.allowedAtStart).isNotEmpty()) item("push") {
            Notice(
                "Notifications may not arrive", "Most apps get their notifications through Google Play services, which is blocked. Allow it too if the apps you picked should notify you on mobile data.",
                "Not now" to { Store.update { it.copy(pushHintDismissed = true) } }, "Allow it" to { setAllowed(push, true) },
            )
        }

        item("mode") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(s.rules.mode == Mode.BLOCK_ALL, { Store.rules { it.copy(mode = Mode.BLOCK_ALL) } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Block all", maxLines = 1) }
                    SegmentedButton(s.rules.mode == Mode.BLOCK_PICKED, { Store.rules { it.copy(mode = Mode.BLOCK_PICKED) } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Block some", maxLines = 1) }
                }
                Muted(
                    if (s.rules.mode == Mode.BLOCK_ALL) "Every app is blocked on mobile data except the ones you switch on. New apps start blocked."
                    else "Every app can use mobile data except the ones you switch off. New apps start allowed."
                )
            }
        }
        item("tools") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        query, { query = it }, Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text("Search apps") },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = if (query.isEmpty()) null else ({ IconButton({ query = "" }) { Icon(Icons.Filled.Clear, "Clear search") } }),
                    )
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Sort and bulk actions") }
                        DropdownMenu(menu, { menu = false }) {
                            for (o in Order.entries) DropdownMenuItem({ Text("Sort: ${o.label}", fontWeight = if (o == order) FontWeight.Bold else FontWeight.Normal) }, { order = o; menu = false })
                            HorizontalDivider()
                            DropdownMenuItem({ Text(if (s.showSystem) "Hide system apps" else "Show system apps") }, { Store.update { it.copy(showSystem = !it.showSystem) }; menu = false })
                            HorizontalDivider()
                            DropdownMenuItem({ Text("Allow all in this list") }, { bulk = true; menu = false }, enabled = shown.isNotEmpty())
                            DropdownMenuItem({ Text("Block all in this list") }, { bulk = false; menu = false }, enabled = shown.isNotEmpty())
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (f in Show.entries) FilterChip(show == f, { show = f }, { Text(f.label) })
                    FilterChip(s.showSystem, { Store.update { it.copy(showSystem = !it.showSystem) } }, { Text("System apps") })
                }
            }
        }
        when {
            all == null && model.loadError != null -> item("failed") { Notice("Couldn't read the list of apps", model.loadError.orEmpty(), "Try again" to { model.refresh() }) }
            all == null -> item("loading") { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
            shown.isEmpty() -> item("empty") { Muted(if (query.isNotBlank()) "No app matches \"${query.trim()}\"." else "No apps here.", Modifier.padding(16.dp)) }
        }
        items(shown, key = { "app:${it.uid}" }) { g ->
            val d = decision(g)
            AppRow(g, decisionText(d, g, s.rules, now), d, if (model.access) model.cycleUse[g.uid]?.total ?: 0L else null, { open(g) }) { allow ->
                // the switch alone can't lift a limit; the app's page can
                if (allow && d == Decision.OVER_LIMIT) open(g) else setAllowed(g, allow)
            }
        }
    }

    bulk?.let { allow ->
        val targets = shown.filter { !Plan.isCore(it.uid) && (allow || it.packages.none { p -> p in Known.allowedAtStart }) }
        val kept = shown.filter { !allow && it.packages.any { p -> p in Known.allowedAtStart } }
        AlertDialog(
            onDismissRequest = { bulk = null },
            title = { Text(if (allow) "Allow ${targets.size} apps?" else "Block ${targets.size} apps?") },
            text = {
                Text(
                    "This changes the apps in the list as it is now, with your search and filters." +
                        if (kept.isEmpty()) "" else "\n\n${kept.joinToString { it.label }} is left as it is, because blocking it can cut off other devices or calls. You can still switch it off by itself."
                )
            },
            confirmButton = { TextButton({ model.setAllowed(targets, allow); bulk = null }) { Text(if (allow) "Allow" else "Block") } },
            dismissButton = { TextButton({ bulk = null }) { Text("Cancel") } },
        )
    }
    if (warnVpn) AlertDialog(
        onDismissRequest = { warnVpn = false },
        title = { Text("Disconnect the other VPN?") },
        text = { Text("Another VPN is connected. Android allows only one at a time, so turning on Data Guard disconnects it.") },
        confirmButton = { TextButton({ warnVpn = false; activity.turnOn() }) { Text("Turn on Data Guard") } },
        dismissButton = { TextButton({ warnVpn = false }) { Text("Cancel") } },
    )
}

@Composable
private fun StatusPanel(s: Settings, status: Status, toggle: (Boolean) -> Unit) = Panel {
    val trouble = status.kind in setOf(Kind.OTHER_VPN, Kind.NO_CONSENT, Kind.ERROR)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                status.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                color = if (trouble) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Muted(status.detail, Modifier.padding(top = 2.dp))
        }
        Switch(s.enabled, toggle, Modifier.semantics { contentDescription = "Guard" })
    }
    if (!s.enabled) Muted("When you turn it on, Android asks to allow a VPN connection. It is only used to block: your traffic doesn't go to any server.", Modifier.padding(top = 10.dp))
}

@Composable
private fun AppRow(g: AppGroup, state: String, d: Decision, used: Long?, open: () -> Unit, toggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 60.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(g.key, 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(g.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    color = when (d) {
                        Decision.ALLOWED, Decision.TEMP_ALLOWED -> LocalExtra.current.good
                        Decision.OVER_LIMIT -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (used != null && used > 0) Text("· ${Format.bytes(used)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            if (g.apps.size > 1) Text("+ ${g.apps.size - 1} linked to it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Switch(!d.isBlocked, toggle, Modifier.semantics { contentDescription = "Allow ${g.label}" }, enabled = d != Decision.CORE)
    }
}
