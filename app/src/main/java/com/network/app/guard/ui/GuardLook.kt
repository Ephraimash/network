package com.network.app.guard.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.network.app.Hero
import com.network.app.SoftCard
import com.network.app.Track
import com.network.app.cardRow
import com.network.app.guard.core.Format

/** How Data Guard's home page looks: one card for the guard, one for the data used, then the apps. No Android classes, so it can be drawn on a computer too. */
enum class Mood { OFF, ON, REST, TROUBLE }

private fun colors(m: Mood) = when (m) {
    Mood.ON -> listOf(Color(0xFF2F5BE0), Color(0xFF1B348F))
    Mood.REST -> listOf(Color(0xFF3F5FA8), Color(0xFF2B4070))
    Mood.OFF -> listOf(Color(0xFF475569), Color(0xFF334155))
    Mood.TROUBLE -> listOf(Color(0xFFC2410C), Color(0xFF8A2A0B))
}

/** Is the guard working? One sentence, one switch, and one fix when something is in the way. */
@Composable fun GuardHero(mood: Mood, on: Boolean, title: String, detail: String, fix: String?, doFix: () -> Unit, set: (Boolean) -> Unit) = Hero(colors(mood)) {
    val soft = Color.White.copy(alpha = 0.82f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(when (mood) { Mood.TROUBLE -> Icons.Filled.PriorityHigh; Mood.OFF -> Icons.Filled.RemoveModerator; else -> Icons.Filled.Shield }, null, Modifier.size(30.dp), tint = Color.White)
        }
        Spacer(Modifier.weight(1f))
        if (on) Switch(on, set, Modifier.semantics { contentDescription = "Guard" }, colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = colors(mood)[0]))
    }
    Text(title, Modifier.padding(top = 16.dp), color = Color.White, style = MaterialTheme.typography.headlineSmall)
    Text(detail, Modifier.padding(top = 4.dp), color = soft, style = MaterialTheme.typography.bodyMedium)
    val label = if (!on) "Turn on" else fix
    if (label != null) Button({ if (on) doFix() else set(true) }, Modifier.fillMaxWidth().padding(top = 18.dp).height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = colors(mood)[1])) { Text(label) }
}

/** Data used this cycle, with one bar per day. */
@Composable fun CycleCard(used: Long, plan: Long, daysLeft: Int, days: List<Long>, open: () -> Unit) = SoftCard(onClick = open) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Mobile data used", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
        Text("Details", style = MaterialTheme.typography.labelLarge, color = cs.primary); Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = cs.primary)
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(Format.bytes(used), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            val left = "$daysLeft ${if (daysLeft == 1) "day" else "days"} left"
            Text(if (plan > 0) "of ${Format.bytes(plan)} · $left" else "this cycle · $left", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        val shown = days.takeLast(10); val top = (shown.maxOrNull() ?: 0L).coerceAtLeast(1L)
        Row(Modifier.height(56.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
            shown.forEachIndexed { i, v -> Box(Modifier.width(7.dp).height((4 + 52 * (v.toDouble() / top)).dp).clip(CircleShape).background(if (i == shown.lastIndex) cs.primary else cs.primary.copy(alpha = 0.28f))) }
        }
    }
    if (plan > 0) Track(used.toFloat() / plan, if (used >= plan) cs.error else if (used >= plan / 10.0 * 8) Color(0xFFD97706) else cs.primary, Modifier.padding(top = 16.dp))
}

/** Shown in place of [CycleCard] until Android lets us read the counters. */
@Composable fun AskAccessCard(open: () -> Unit) = SoftCard {
    Text("See where your data goes", style = MaterialTheme.typography.titleMedium)
    Text("Needs Usage access", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FilledTonalButton(open, Modifier.padding(top = 14.dp)) { Text("Allow") }
}

/** A quiet tip that can be put away. */
@Composable fun Tip(title: String, text: String, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit) = SoftCard {
    val cs = MaterialTheme.colorScheme
    Row { Icon(Icons.Filled.NotificationsOff, null, Modifier.padding(top = 2.dp).size(20.dp), tint = cs.tertiary); Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium) }
    Text(text, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilledTonalButton(onYes) { Text(yes) }; TextButton(onNo) { Text(no) } }
}

/** One app: its switch is on when it may use mobile data. */
@Composable fun GuardAppRow(label: String, sub: String, subColor: Color, allowed: Boolean, fixed: Boolean, first: Boolean, last: Boolean, open: () -> Unit, set: (Boolean) -> Unit, icon: @Composable (Dp) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().cardRow(first, last).clickable { open() }.padding(start = 16.dp, end = 14.dp, top = if (first) 14.dp else 9.dp, bottom = if (last) 14.dp else 9.dp), verticalAlignment = Alignment.CenterVertically) {
        icon(46.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (fixed) Text("Always on", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        else Switch(allowed, set, Modifier.semantics { contentDescription = "Let $label use mobile data" })
    }
}

/** Top of an app's own page. */
@Composable fun AppHead(label: String, sub: String, icon: @Composable (Dp) -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    icon(84.dp)
    Text(label, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(sub, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Two big buttons, one of them on. */
@Composable fun AllowOrBlock(allowed: Boolean, enabled: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    val cs = MaterialTheme.colorScheme; val x = LocalExtra.current
    @Composable fun half(on: Boolean, name: String, sub: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, go: () -> Unit) =
        Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(if (on) color else cs.surface).clickable(enabled) { go() }.padding(18.dp)) {
            Icon(icon, null, tint = if (on) Color.White else cs.onSurfaceVariant)
            Text(name, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = if (on) Color.White else cs.onSurface)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = if (on) Color.White.copy(alpha = 0.85f) else cs.onSurfaceVariant)
        }
    half(allowed, "Allowed", "Can use mobile data", Color(0xFF0B7A3B), Icons.Filled.Check) { set(true) }
    half(!allowed, "Blocked", "Only works on Wi-Fi", Color(0xFFB42318), Icons.Filled.Block) { set(false) }
}
