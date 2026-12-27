package com.network.app.guard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.network.app.GroupTitle
import com.network.app.Header
import com.network.app.Track
import com.network.app.guard.Known
import com.network.app.guard.GuardActivity
import com.network.app.guard.MainModel
import com.network.app.guard.Net
import com.network.app.guard.Settings
import com.network.app.guard.core.Aggregate
import com.network.app.guard.core.AppGroup
import com.network.app.guard.core.Decision
import com.network.app.guard.core.Format
import com.network.app.guard.core.Period
import com.network.app.guard.core.Periods
import com.network.app.guard.core.Plan
import com.network.app.guard.core.Usage
import java.time.LocalDate

private const val MINUTE = 60_000L

@Composable
fun DetailScreen(model: MainModel, s: Settings, activity: GuardActivity, g: AppGroup, setAllowed: (AppGroup, Boolean) -> Unit, back: () -> Unit) {
    val now = rememberNow(model.visible)
    val over = Plan.overLimit(listOf(g), s.rules, model.cycleUse)
    val d = Plan.decide(g, s.rules, now, over, activity.packageName)
    val limit = Plan.limitOf(g, s.rules)
    var editLimit by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Header("", null, back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppHead(g.label, if (model.access) "${Format.bytes(model.cycleUse[g.uid]?.total ?: 0)} of mobile data this cycle" else decisionText(d, g, s.rules, now)) { AppIcon(g.key, it) }
            if (d == Decision.CORE || d == Decision.SELF) Panel { Muted(decisionText(d, g, s.rules, now)) }
            else {
                AllowOrBlock(!d.isBlocked, d != Decision.OVER_LIMIT) { setAllowed(g, it) }
                if (d.isBlocked) Panel {
                    Text(if (d == Decision.OVER_LIMIT) decisionText(d, g, s.rules, now) else "Need it for a moment?", style = MaterialTheme.typography.titleMedium)
                    Muted(if (d == Decision.OVER_LIMIT) "Allow it for a while, or change its limit below." else "Allow it for")
                    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, min) in listOf("15 min" to 15L, "1 hour" to 60L, "4 hours" to 240L)) FilledTonalButton({ model.allowFor(g, min * MINUTE) }) { Text(label) }
                    }
                }
                if (d == Decision.TEMP_ALLOWED) Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(decisionText(d, g, s.rules, now), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); TextButton({ model.endTemporary(g) }) { Text("End now") } }
                }
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Data limit", style = MaterialTheme.typography.titleMedium)
                            Muted(if (limit == null) "None" else "${Format.bytes(limit)} each billing cycle")
                        }
                        FilledTonalButton({ editLimit = true }) { Text(if (limit == null) "Set" else "Change") }
                    }
                    if (limit != null && model.access) Track((model.cycleUse[g.uid]?.total ?: 0L).toFloat() / limit, if (d == Decision.OVER_LIMIT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, Modifier.padding(top = 14.dp))
                    if (limit != null && !model.access) Text("Not working: Usage access is off.", Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Known.note(g.packages)?.let { Notice("Good to know", it) }
            if (model.access) UsagePart(model, s, g) else AskAccessCard { activity.openUsageAccess() }
            Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                if (g.apps.size > 1) Muted("These belong together, so Android can only block or allow them as one:")
                for (a in g.apps) Text(if (g.apps.size > 1) "${a.label} · ${a.pkg}" else a.pkg, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (editLimit) SizeDialog("Limit for ${g.label}", "Per billing cycle", limit, { editLimit = false }) { model.setLimit(g, it); editLimit = false }
}

private class AppReport(val mobile: Usage, val wifi: Usage, val net: Net, val daily: List<Pair<LocalDate, Usage>>)

@Composable
private fun UsagePart(model: MainModel, s: Settings, g: AppGroup) {
    var net by rememberSaveable { mutableStateOf(Net.MOBILE) }
    var period by rememberSaveable { mutableStateOf(Period.CYCLE) }
    var back by rememberSaveable { mutableIntStateOf(0) }
    val range = Periods.range(period, LocalDate.now(), s.billingDay, back)
    val load = rememberLoad(g.uid, net, range, model.refreshes) {
        fun of(n: Net) = model.repo.perUid(n, range)[g.uid] ?: Usage()
        AppReport(of(Net.MOBILE), of(Net.WIFI), net, if (range.days.size > 1) model.repo.dailyFor(net, g.uid, range) else emptyList())
    }
    GroupTitle("Data use", Modifier.padding(start = 4.dp, top = 12.dp))
    NetPicker(net) { net = it }
    PeriodPicker(period, back, range) { p, b -> period = p; back = b }
    when (load) {
        is Load.Busy -> CircularProgressIndicator()
        is Load.Failed -> Notice("Couldn't read data use", load.why, "Try again" to { model.refresh() })
        is Load.Ready -> Panel {
            val r = load.value
            val u = if (r.net == Net.MOBILE) r.mobile else r.wifi
            BigUse(u)
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Labelled("While you used it", Format.bytes(u.foreground))
                Labelled("In the background", Format.bytes(u.background))
            }
            if (r.daily.size > 1) DailyChart(r.daily)
        }
    }
}

/** Asks for an amount in MB or GB. */
@Composable
fun SizeDialog(title: String, about: String, current: Long?, close: () -> Unit, save: (Long?) -> Unit) {
    val startGb = current == null || current >= 1_000_000_000L
    var gb by remember { mutableStateOf(startGb) }
    var text by remember { mutableStateOf(current?.let { java.math.BigDecimal(it).divide(java.math.BigDecimal(if (startGb) 1_000_000_000L else 1_000_000L)).stripTrailingZeros().toPlainString() } ?: "") }
    val value = Format.parseSize(text, gb)
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(about)
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(text, { text = it }, Modifier.focusRequester(focus), singleLine = true, label = { Text("Amount") }, isError = text.isNotBlank() && value == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!gb, { gb = false }, { Text("MB") })
                    FilterChip(gb, { gb = true }, { Text("GB") })
                }
            }
        },
        confirmButton = { TextButton({ save(value) }, enabled = value != null) { Text("Save") } },
        dismissButton = {
            Row {
                if (current != null) TextButton({ save(null) }) { Text("Remove") }
                TextButton(close) { Text("Cancel") }
            }
        },
    )
}
