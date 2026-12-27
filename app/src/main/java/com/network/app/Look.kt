package com.network.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Pieces shared by Send apps, Internet sharing and Data Guard. No Android classes in here, so these screens can be drawn on a computer too. */

/** Two or three choices in one pill, each with an optional count. */
@Composable fun PillTabs(labels: List<String>, picked: Int, modifier: Modifier = Modifier, counts: List<Int?> = emptyList(), pick: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme; val lit = if (cs.background.luminance() < 0.5f) cs.outline else cs.surface
    Row(modifier.fillMaxWidth().clip(CircleShape).background(cs.onSurface.copy(alpha = 0.06f)).padding(4.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == picked
            val bg by animateColorAsState(if (on) lit else lit.copy(alpha = 0f), label = "tab")
            Row(Modifier.weight(1f).height(40.dp).clip(CircleShape).background(bg).clickable(role = Role.Tab) { pick(i) }.semantics { selected = on },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text(l, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                counts.getOrNull(i)?.let { Text("$it", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge, color = if (on) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.7f)) }
            }
        }
    }
}

@Composable fun SearchPill(text: String, hint: String, modifier: Modifier = Modifier, set: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    BasicTextField(text, set, modifier.fillMaxWidth(), singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.primary)) { field ->
        Row(Modifier.height(48.dp).clip(CircleShape).background(cs.surface).border(1.dp, cs.outlineVariant, CircleShape).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(horizontal = 10.dp)) { if (text.isEmpty()) Text(hint, color = cs.onSurfaceVariant); field() }
            if (text.isNotEmpty()) IconButton({ set("") }, Modifier.size(40.dp)) { Icon(Icons.Filled.Close, "Clear search", Modifier.size(20.dp)) }
        }
    }
}

/** The one big card at the top of a screen that says how things stand. */
@Composable fun Hero(colors: List<Color>, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(colors)).padding(20.dp), content = content)

/** A plain white card with the same shape as [Hero]. */
@Composable fun SoftCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.surface).then(if (onClick != null) Modifier.clickable { onClick() } else Modifier).padding(20.dp), content = content)
}

/** A thin bar filled up to [part] (0 to 1). */
@Composable fun Track(part: Float, color: Color, modifier: Modifier = Modifier, back: Color = MaterialTheme.colorScheme.surfaceVariant, height: Dp = 8.dp) =
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(back)) {
        if (part > 0f) Box(Modifier.fillMaxWidth(part.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
    }

/** One app in a grid: tap to pick. */
@Composable fun AppTile(label: String, sub: String?, picked: Boolean, onClick: () -> Unit, icon: @Composable (Dp) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val size by animateFloatAsState(if (picked) 0.78f else 1f, label = "pick")
    Column(Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null, role = Role.Checkbox) { onClick() }.semantics { selected = picked }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
            if (picked) Box(Modifier.size(68.dp).clip(RoundedCornerShape(22.dp)).background(cs.primary.copy(alpha = 0.14f)).border(2.dp, cs.primary, RoundedCornerShape(22.dp)))
            Box(Modifier.scale(size)) { icon(60.dp) }
            if (picked) Box(Modifier.align(Alignment.TopEnd).size(24.dp).clip(CircleShape).background(cs.background).padding(2.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Check, "Chosen", Modifier.size(14.dp), tint = cs.onPrimary)
            }
        }
        Text(label, Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = cs.onSurface)
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
    }
}

/** One of a few big choices, with what it means. */
@Composable fun ChoiceCard(title: String, text: String, picked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick, modifier.fillMaxWidth().semantics { selected = picked }, shape = RoundedCornerShape(20.dp), color = if (picked) cs.primary.copy(alpha = 0.08f) else cs.surface,
        border = BorderStroke(if (picked) 2.dp else 1.dp, if (picked) cs.primary else cs.outlineVariant)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            Icon(if (picked) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null, tint = if (picked) cs.primary else cs.outline)
        }
    }
}

/** Rows in a long list that together look like one card. */
@Composable fun Modifier.cardRow(first: Boolean, last: Boolean): Modifier {
    val top = if (first) 24.dp else 0.dp; val end = if (last) 24.dp else 0.dp
    return clip(RoundedCornerShape(top, top, end, end)).background(MaterialTheme.colorScheme.surface)
}

@Composable fun GroupTitle(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
