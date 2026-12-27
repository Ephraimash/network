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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar({ Text(g.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(g.key, 48.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("Mobile data", fontWeight = FontWeight.SemiBold)
                        Muted(decisionText(d, g, s.rules, now))
                    }
                    Switch(!d.isBlocked, { setAllowed(g, it) }, Modifier.semantics { contentDescription = "Allow ${g.label}" }, enabled = d != Decision.CORE && d != Decision.SELF && d != Decision.OVER_LIMIT)
                }
                Known.note(g.packages)?.let { Muted(it, Modifier.padding(top = 10.dp)) }
                if (d == Decision.OVER_LIMIT) Muted("To use it again before the next billing cycle, allow it for a while or change its limit below.", Modifier.padding(top = 10.dp))
                if (d.isBlocked) {
                    Text("Allow for a while", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, min) in listOf("15 min" to 15L, "1 hour" to 60L, "4 hours" to 240L)) OutlinedButton({ model.allowFor(g, min * MINUTE) }) { Text(label) }
                    }
                }
                if (d == Decision.TEMP_ALLOWED) TextButton({ model.endTemporary(g) }) { Text("End now") }
            }
            if (d != Decision.CORE && d != Decision.SELF) Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Mobile data limit", fontWeight = FontWeight.SemiBold)
                        Muted(if (limit == null) "None. Set one to block the app once it has used that much in a billing cycle." else "${Format.bytes(model.cycleUse[g.uid]?.total ?: 0)} of ${Format.bytes(limit)} used this billing cycle")
                        if (limit != null && !model.access) Text("Not working: Usage access is off.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton({ editLimit = true }) { Text(if (limit == null) "Set" else "Change") }
                }
            }
            if (model.access) UsagePart(model, s, g)
            else Notice("Usage access is needed", "Switch it on for Data Guard to see this app's data use.", "Open settings" to { activity.openUsageAccess() })
            Panel {
                Text(if (g.apps.size > 1) "These share one identity, so Android can only block or allow them together" else "Package", style = MaterialTheme.typography.titleSmall)
                for (a in g.apps) Muted(if (g.apps.size > 1) "${a.label} (${a.pkg})" else a.pkg, Modifier.padding(top = 4.dp))
            }
        }
    }
    if (editLimit) SizeDialog("Limit for ${g.label}", "Counts mobile data in the current billing cycle, including what is already used.", limit, { editLimit = false }) { model.setLimit(g, it); editLimit = false }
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
    PeriodPicker(period, back, range) { p, b -> period = p; back = b }
    NetPicker(net) { net = it }
    when (load) {
        is Load.Busy -> CircularProgressIndicator()
        is Load.Failed -> Notice("Couldn't read data use", load.why, "Try again" to { model.refresh() })
        is Load.Ready -> Panel {
            val r = load.value
            val u = if (r.net == Net.MOBILE) r.mobile else r.wifi
            Text(Format.bytes(u.total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Muted(if (r.net == Net.MOBILE) "of mobile data · ${Format.bytes(r.wifi.total)} over Wi-Fi" else "over Wi-Fi · ${Format.bytes(r.mobile.total)} of mobile data")
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Labelled("Downloaded", Format.bytes(u.rx), LocalExtra.current.down)
                Labelled("Uploaded", Format.bytes(u.tx), LocalExtra.current.up)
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
