package com.network.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How Internet sharing looks. What it does is in Tether and NetVpn. */
val Teal = Color(0xFF0F9488)
private val TealDeep = listOf(Color(0xFF0B7A72), Color(0xFF0A5562))
private val Quiet = listOf(Color(0xFF475569), Color(0xFF334155))
private val Soft = Color.White.copy(alpha = 0.8f)

fun speed(b: Long) = when { b < 1024 -> "$b B/s"; b < 1_048_576 -> "${b / 1024} KB/s"; else -> "%.1f MB/s".format(b / 1_048_576.0) }

/** Someone else's internet, while it is in use. */
@Composable fun UsingHero(name: String, via: String?, down: Long, up: Long, hist: List<Long>, used: Long, limit: Long, browse: () -> Unit, stop: () -> Unit) = Hero(if (via != null) TealDeep else Quiet) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, 40.dp); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("${name}'s internet", color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Small(if (via != null) "Connected over $via" else "Reconnecting…", color = Soft)
        }
        TextButton(stop) { Text("Stop", color = Color.White) }
    }
    Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.Bottom) {
        Text(speed(down), Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Icon(Icons.Filled.ArrowUpward, "Sending", Modifier.padding(bottom = 5.dp).size(16.dp), tint = Soft); Small(speed(up), Modifier.padding(start = 2.dp, bottom = 5.dp), color = Soft)
    }
    Spark(hist, Color.White, Modifier.fillMaxWidth().padding(top = 8.dp).height(56.dp))
    if (limit > 0) {
        Track(used.toFloat() / limit, Color.White, Modifier.padding(top = 14.dp), Color.White.copy(alpha = 0.25f))
        Small("${sizeText((limit - used).coerceAtLeast(0))} left of ${sizeText(limit)}", Modifier.padding(top = 6.dp), color = Soft)
    } else Small("${sizeText(used)} used since you connected", Modifier.padding(top = 10.dp), color = Soft)
    Button(browse, Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0A5562))) {
        Icon(Icons.Filled.Language, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Open browser")
    }
}

/** This phone's internet: whether people nearby may ask for it, and how much is going out. */
@Composable fun ShareHero(net: String?, open: Boolean, guests: Int, rate: Long, hist: List<Long>, set: (Boolean) -> Unit) = Hero(if (net != null && open) TealDeep else Quiet) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { Icon(if (net == null) Icons.Filled.CloudOff else Icons.Filled.WifiTethering, null, Modifier.size(28.dp), tint = Color.White) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(if (net == null) "You're offline" else if (open) "Ready to share" else "Not sharing", color = Color.White, style = MaterialTheme.typography.titleLarge)
            Small(if (net == null) "Connect to Wi-Fi or mobile data first" else if (open) "Your ${if (net == "Mobile data") "mobile data" else net}" else "Nobody can ask for your internet", color = Soft)
        }
        Switch(open, set, colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Teal, uncheckedTrackColor = Color.Transparent, uncheckedBorderColor = Soft, uncheckedThumbColor = Soft))
    }
    if (guests > 0) {
        Text(speed(rate), Modifier.padding(top = 18.dp), color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Small("going to $guests ${if (guests == 1) "device" else "devices"}", color = Soft)
        Spark(hist, Color.White, Modifier.fillMaxWidth().padding(top = 8.dp).height(56.dp))
    }
}

/** Someone nearby who is online. */
@Composable fun HostCard(name: String, sub: String, state: String?, open: Boolean, ask: () -> Unit) = SoftCard(Modifier.padding(bottom = 10.dp)) {
    val cs = MaterialTheme.colorScheme
    val no = when (state) { "declined" -> "Said no"; "busy" -> "Isn't sharing right now"; "offline" -> "Lost their internet"; else -> null }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, 52.dp, true)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(no ?: sub, style = MaterialTheme.typography.bodyMedium, color = if (no != null) cs.error else cs.onSurfaceVariant, maxLines = 2)
        }
        when {
            state == "asking" -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), Teal, 2.dp); Small("Asking…", Modifier.padding(start = 8.dp)) }
            !open -> Small("Not sharing")
            else -> Button(ask, colors = ButtonDefaults.buttonColors(containerColor = Teal)) { Text(if (state == null) "Connect" else "Try again") }
        }
    }
}

/** Someone using this phone's internet. */
@Composable fun GuestCard(name: String, via: String?, rate: Long, used: Long, limit: Long, stop: () -> Unit) = SoftCard(Modifier.padding(bottom = 10.dp)) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, 48.dp, via != null)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Small(if (via != null) "${speed(rate)} · $via" else "Out of reach", style = MaterialTheme.typography.bodyMedium)
        }
        FilledTonalButton(stop, colors = ButtonDefaults.filledTonalButtonColors(containerColor = cs.errorContainer, contentColor = cs.onErrorContainer)) { Text("Stop") }
    }
    if (limit > 0) Track(used.toFloat() / limit, Teal, Modifier.padding(top = 14.dp))
    Small(if (limit > 0) "${sizeText(used)} of ${sizeText(limit)}" else "${sizeText(used)} used", Modifier.padding(top = if (limit > 0) 6.dp else 10.dp))
}

/** A row that says which apps are in, with their icons. */
@Composable fun ChosenRow(title: String, sub: String, apps: List<String>, open: () -> Unit, icon: @Composable (String, Dp) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable { open() }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(Icons.Filled.Apps, Teal.copy(alpha = 0.12f), Teal, 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium); Small(sub) }
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) { apps.take(3).forEach { Box(Modifier.clip(RoundedCornerShape(10.dp)).background(cs.surface).padding(2.dp)) { icon(it, 26.dp) } } }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
    }
}

@Composable fun UsageStrip(title: String, today: Long, month: Long, all: Long) = SoftCard(Modifier.padding(top = 12.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        listOf("Today" to today, "This month" to month, "All time" to all).forEach { (l, v) ->
            Column(Modifier.weight(1f)) { Text(sizeText(v), style = MaterialTheme.typography.titleLarge); Small(l) }
        }
    }
}

/** The last minute as a line. */
@Composable fun Spark(values: List<Long>, color: Color, modifier: Modifier) = Canvas(modifier) {
    drawLine(color.copy(alpha = 0.25f), Offset(0f, size.height), Offset(size.width, size.height), 1f)
    if (values.size < 2) return@Canvas
    val n = 60; val peak = (values.maxOrNull() ?: 1L).coerceAtLeast(1024L).toFloat()
    val dx = size.width / (n - 1); val start = n - values.size
    val p = Path(); val fill = Path()
    values.forEachIndexed { i, v ->
        val x = (start + i) * dx; val y = size.height - (v / peak) * (size.height - 4f)
        if (i == 0) { p.moveTo(x, y); fill.moveTo(x, size.height); fill.lineTo(x, y) } else { p.lineTo(x, y); fill.lineTo(x, y) }
    }
    fill.lineTo((start + values.size - 1) * dx, size.height); fill.close()
    drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.32f), color.copy(alpha = 0f))))
    drawPath(p, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
}
