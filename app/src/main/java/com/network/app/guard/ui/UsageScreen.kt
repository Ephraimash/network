package com.network.app.guard.ui

import android.net.TrafficStats
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.network.app.GroupTitle
import com.network.app.Header
import com.network.app.IconTile
import com.network.app.PillTabs
import com.network.app.cardRow
import com.network.app.guard.GuardActivity
import com.network.app.guard.MainModel
import com.network.app.guard.Net
import com.network.app.guard.Settings
import com.network.app.guard.core.Aggregate
import com.network.app.guard.core.AppGroup
import com.network.app.guard.core.DayRange
import com.network.app.guard.core.Format
import com.network.app.guard.core.Period
import com.network.app.guard.core.Periods
import com.network.app.guard.core.RowKind
import com.network.app.guard.core.Usage
import com.network.app.guard.core.UsageRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

sealed interface Load<out T> {
    data object Busy : Load<Nothing>
    data class Failed(val why: String) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

/** Runs [read] off the main thread whenever a key changes; keeps showing the old figures while new ones load. */
@Composable
fun <T> rememberLoad(vararg keys: Any?, read: () -> T): Load<T> {
    var state by remember { mutableStateOf<Load<T>>(Load.Busy) }
    LaunchedEffect(*keys) {
        state = try {
            Load.Ready(withContext(Dispatchers.IO) { read() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Failed(e.message ?: e.javaClass.simpleName)
        }
    }
    return state
}

private val shortDay = DateTimeFormatter.ofPattern("d MMM")
private val longDay: DateTimeFormatter get() = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

fun periodText(p: Period, r: DayRange, back: Int): String {
    val last = r.toExclusive.minusDays(1)
    return when {
        p == Period.TODAY && back == 0 -> "Today"
        p == Period.TODAY -> r.from.format(longDay)
        else -> "${r.from.format(shortDay)} – ${last.format(shortDay)}"
    }
}

private val periodNames = listOf(Period.TODAY to "Day", Period.WEEK to "7 days", Period.MONTH to "Month", Period.CYCLE to "Billing cycle")

/** One line: earlier, what is shown (tap to change its length), later. */
@Composable
fun PeriodPicker(period: Period, back: Int, range: DayRange, set: (Period, Int) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    var menu by remember { mutableStateOf(false) }
    IconButton({ set(period, back + 1) }, enabled = back < 24) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier") }
    Box(Modifier.weight(1f), Alignment.Center) {
        Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable { menu = true }.padding(horizontal = 14.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(periodNames.first { it.first == period }.second, style = MaterialTheme.typography.titleMedium); Icon(Icons.Filled.ArrowDropDown, "Change") }
            Text(periodText(period, range, back), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(menu, { menu = false }) { for ((p, l) in periodNames) DropdownMenuItem({ Text(l, fontWeight = if (p == period) FontWeight.Bold else FontWeight.Normal) }, { set(p, 0); menu = false }) }
    }
    IconButton({ set(period, back - 1) }, enabled = back > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later") }
}

@Composable
fun NetPicker(net: Net, set: (Net) -> Unit) = PillTabs(listOf("Mobile data", "Wi-Fi"), if (net == Net.MOBILE) 0 else 1) { set(if (it == 0) Net.MOBILE else Net.WIFI) }

private class Report(val net: Net, val range: DayRange, val rows: List<UsageRow>, val daily: List<Pair<LocalDate, Usage>>)

@Composable
fun UsageScreen(model: MainModel, s: Settings, activity: GuardActivity, leave: () -> Unit, open: (AppGroup) -> Unit) = Column(Modifier.fillMaxSize()) {
    Header("Data use", null, leave)
    if (!model.access) { AccessScreen(activity); return@Column }
    var net by rememberSaveable { mutableStateOf(Net.MOBILE) }
    var period by rememberSaveable { mutableStateOf(Period.CYCLE) }
    var back by rememberSaveable { mutableIntStateOf(0) }
    val range = Periods.range(period, LocalDate.now(), s.billingDay, back)
    val groups = model.groups
    val load = rememberLoad(net, range, groups, model.refreshes) {
        val known = groups.orEmpty().associateBy { it.uid }
        Report(net, range, Aggregate.rows(model.repo.perUid(net, range), known, android.os.Process.myUid() / 100_000), model.repo.dailyTotal(net, range))
    }

    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
        item("net") { NetPicker(net) { net = it } }
        item("period") { PeriodPicker(period, back, range) { p, b -> period = p; back = b } }
        when (load) {
            is Load.Busy -> item("busy") { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
            is Load.Failed -> item("failed") { Notice("Couldn't read data use", load.why, "Try again" to { model.refresh() }) }
            is Load.Ready -> {
                val r = load.value
                val total = Aggregate.sum(r.daily.map { it.second })
                item("total") {
                    Panel {
                        BigUse(total)
                        if (r.net == Net.MOBILE && s.planLimit > 0 && period == Period.CYCLE && back == 0) PlanBar(total.total, s.planLimit)
                        if (r.range.days.size > 1) DailyChart(r.daily)
                    }
                }
                item("speed") { Spacer(Modifier.height(12.dp)); SpeedPanel(model.visible, r.net) }
                item("by") { GroupTitle("Where it went", Modifier.padding(start = 4.dp, top = 24.dp, bottom = 10.dp)) }
                if (r.rows.isEmpty()) item("none") { Muted("No data used in this period.", Modifier.padding(vertical = 12.dp)) }
                val top = r.rows.firstOrNull()?.usage?.total ?: 1L
                itemsIndexed(r.rows, key = { _, it -> "row:${it.uid}" }) { i, it -> UsageLine(it, top, i == 0, i == r.rows.lastIndex, open) }
            }
        }
    }
}

@Composable
private fun AccessScreen(activity: GuardActivity) = Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
    Notice(
        "Usage access is needed", "Turn it on for Network.",
        "Open settings" to { activity.openUsageAccess() },
    )
}

@Composable
fun BigUse(u: Usage) {
    val x = LocalExtra.current
    Text(Format.bytes(u.total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(x.down); Muted("${Format.bytes(u.rx)} down", Modifier.padding(start = 6.dp, end = 16.dp)); Dot(x.up); Muted("${Format.bytes(u.tx)} up", Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun PlanBar(used: Long, plan: Long) = Column(Modifier.padding(top = 12.dp)) {
    val part = (used.toDouble() / plan).coerceIn(0.0, 1.0).toFloat()
    Bar(part, if (used >= plan) MaterialTheme.colorScheme.error else LocalExtra.current.down, 8)
    Muted(if (used >= plan) "Over your ${Format.bytes(plan)} plan" else "${Format.bytes(plan - used)} left of ${Format.bytes(plan)}", Modifier.padding(top = 4.dp))
}

@Composable
private fun Bar(part: Float, color: Color, height: Int) = Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(height.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
    if (part > 0) Box(Modifier.fillMaxWidth(part.coerceAtLeast(0.01f)).height(height.dp).clip(RoundedCornerShape(4.dp)).background(color))
}

private fun describe(k: RowKind) = when (k) {
    RowKind.SYSTEM -> "Android system" to "Built-in parts of Android. Can't be blocked."
    RowKind.REMOVED -> "Removed apps" to "Apps that are no longer installed."
    RowKind.TETHERING -> "Hotspot and USB sharing" to "Used by devices connected to this phone. Can't be blocked here."
    RowKind.OTHER_USER -> "Work profile and other users" to "Apps outside this user. Data Guard can't block them."
    else -> "Other" to ""
}

@Composable
private fun UsageLine(r: UsageRow, top: Long, first: Boolean, last: Boolean, open: (AppGroup) -> Unit) {
    val g = r.group; val cs = MaterialTheme.colorScheme
    val (name, about) = if (g != null) g.label to null else describe(r.kind)
    Row(Modifier.fillMaxWidth().cardRow(first, last).then(if (g != null) Modifier.clickable { open(g) } else Modifier).padding(start = 16.dp, end = 18.dp, top = if (first) 16.dp else 10.dp, bottom = if (last) 16.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (g != null) AppIcon(g.key, 44.dp) else IconTile(Icons.Filled.Android, cs.surfaceVariant, cs.onSurfaceVariant, 44.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f).padding(end = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(Format.bytes(r.usage.total), fontWeight = FontWeight.SemiBold)
            }
            Bar((r.usage.total.toDouble() / top.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f), LocalExtra.current.down, 6)
            val sub = about ?: if (r.usage.background * 2 > r.usage.total) "Mostly in the background" else null
            if (sub != null) Text(sub, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

/** Current speed of the whole phone. Android doesn't let apps see other apps' live speed. */
@Composable
private fun SpeedPanel(visible: Boolean, net: Net) {
    var mobile by remember { mutableStateOf(0L to 0L) }
    var other by remember { mutableStateOf(0L to 0L) }
    LaunchedEffect(visible) {
        fun read() = longArrayOf(TrafficStats.getMobileRxBytes(), TrafficStats.getMobileTxBytes(), TrafficStats.getTotalRxBytes(), TrafficStats.getTotalTxBytes())
        var last = read()
        var at = System.nanoTime()
        while (visible) {
            delay(1000)
            val now = read()
            val t = System.nanoTime()
            val sec = (t - at) / 1e9
            fun per(i: Int) = ((now[i] - last[i]).coerceAtLeast(0) / sec).toLong()
            mobile = per(0) to per(1)
            other = (per(2) - per(0)).coerceAtLeast(0) to (per(3) - per(1)).coerceAtLeast(0)
            last = now; at = t
        }
    }
    val v = if (net == Net.MOBILE) mobile else other
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Right now", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("↓ ${Format.rate(v.first)}", fontWeight = FontWeight.SemiBold); Muted("↑ ${Format.rate(v.second)}", Modifier.padding(start = 12.dp))
        }
    }
}

/** Download and upload per day, stacked. Tap a day for its figures; "Show as list" gives all of them as text. */
@Composable
fun DailyChart(days: List<Pair<LocalDate, Usage>>) {
    var picked by remember(days) { mutableStateOf<Int?>(null) }
    var table by rememberSaveable { mutableStateOf(false) }
    val peak = days.maxOf { it.second.total }
    if (peak <= 0) { Muted("Nothing used on any of these days.", Modifier.padding(top = 12.dp)); return }
    val top = Format.niceMax(peak)
    val x = LocalExtra.current
    val grid = MaterialTheme.colorScheme.outlineVariant
    val today = LocalDate.now()

    Column(Modifier.padding(top = 14.dp)) {
        val p = picked?.let { days.getOrNull(it) }
        Text(
            if (p == null) "Per day · tap a bar for details" else "${p.first.format(longDay)}: ${Format.bytes(p.second.total)} (down ${Format.bytes(p.second.rx)}, up ${Format.bytes(p.second.tx)})",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 2,
        )
        Text(Format.bytes(top), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(
            Modifier.fillMaxWidth().height(130.dp)
                .semantics { contentDescription = "Data per day. Highest day ${Format.bytes(peak)}. Use Show as list for all days." }
                .pointerInput(days) { detectTapGestures { o -> val i = (o.x / size.width * days.size).toInt().coerceIn(days.indices); picked = if (picked == i) null else i } }
        ) {
            for (f in listOf(0f, 0.5f, 1f)) drawLine(grid, Offset(0f, size.height * f), Offset(size.width, size.height * f), 1.dp.toPx())
            val slot = size.width / days.size
            val w = (slot - 2.dp.toPx()).coerceIn(1f, 28.dp.toPx())
            val gap = 1.5.dp.toPx()
            val round = CornerRadius(minOf(w / 2, 4.dp.toPx()))
            days.forEachIndexed { i, (_, u) ->
                val left = slot * i + (slot - w) / 2
                val dim = if (picked != null && picked != i) 0.35f else 1f
                val down = (size.height * (u.rx.toDouble() / top)).toFloat()
                val up = (size.height * (u.tx.toDouble() / top)).toFloat()
                if (down > 0) {
                    drawRoundRect(x.down, Offset(left, size.height - down), Size(w, down), if (up > gap) CornerRadius.Zero else round, alpha = dim)
                }
                if (up > gap) drawRoundRect(x.up, Offset(left, size.height - down - up), Size(w, up - gap), round, alpha = dim)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in listOf(0, days.lastIndex / 2, days.lastIndex)) Text(days[i].first.format(shortDay), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton({ table = !table }) { Text(if (table) "Hide list" else "Show as list") }
        if (table) for ((d, u) in days.filter { it.first <= today }.asReversed())
            Labelled(d.format(shortDay), "${Format.bytes(u.total)}  (↓ ${Format.bytes(u.rx)}  ↑ ${Format.bytes(u.tx)})")
    }
}
