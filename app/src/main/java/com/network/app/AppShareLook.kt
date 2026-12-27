package com.network.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How Send apps looks. What it does is in AppShare. */
class PickItem(val pkg: String, val label: String, val size: Long)

/** Every app as a big icon, the newest ones first in a row of their own. Also used to choose apps for internet sharing. */
@Composable fun AppGrid(recent: List<PickItem>, all: List<PickItem>, picked: Set<String>, toggle: (String) -> Unit, modifier: Modifier = Modifier, allTitle: String = "All apps",
                        header: (@Composable () -> Unit)? = null, footer: (@Composable () -> Unit)? = null, icon: @Composable (String, Dp) -> Unit) {
    val wide = { n: Int -> GridItemSpan(n) }
    LazyVerticalGrid(GridCells.Adaptive(80.dp), modifier, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp)) {
        if (header != null) item("head", { wide(maxLineSpan) }) { header() }
        if (recent.isNotEmpty()) {
            item("recent", { wide(maxLineSpan) }) { GroupTitle("Newest", Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)) }
            items(recent, key = { "new:${it.pkg}" }) { a -> AppTile(a.label, if (a.size > 0) sizeText(a.size) else null, a.pkg in picked, { toggle(a.pkg) }) { icon(a.pkg, it) } }
        }
        if (all.isNotEmpty() && allTitle.isNotEmpty()) item("all", { wide(maxLineSpan) }) { GroupTitle(allTitle, Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)) }
        items(all, key = { it.pkg }) { a -> AppTile(a.label, if (a.size > 0) sizeText(a.size) else null, a.pkg in picked, { toggle(a.pkg) }) { icon(a.pkg, it) } }
        if (footer != null) item("foot", { wide(maxLineSpan) }) { footer() }
    }
}

@Composable private fun Tray(content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 16.dp) {
    Column(Modifier.navigationBarsPadding().padding(top = 16.dp, bottom = 16.dp), content = content)
}

/** What will be sent: every picked app (tap one to take it out), how big it is together, and Send. */
@Composable fun SendTray(chosen: List<PickItem>, drop: (String) -> Unit, clear: () -> Unit, send: () -> Unit, icon: @Composable (String, Dp) -> Unit) = Tray {
    val cs = MaterialTheme.colorScheme
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(chosen, key = { it.pkg }) { a ->
            Box(Modifier.size(52.dp).clickable(onClickLabel = "Take out ${a.label}") { drop(a.pkg) }) {
                Box(Modifier.align(Alignment.BottomStart)) { icon(a.pkg, 46.dp) }
                Box(Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(cs.surface).padding(2.dp).clip(CircleShape).background(cs.onSurfaceVariant), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, null, Modifier.size(12.dp), tint = cs.surface) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${chosen.size} app${if (chosen.size == 1) "" else "s"}", style = MaterialTheme.typography.titleMedium)
            Small(sizeText(chosen.sumOf { it.size }))
        }
        TextButton(clear) { Text("Clear") }
        Spacer(Modifier.width(4.dp))
        Button(send, Modifier.height(52.dp), contentPadding = PaddingValues(horizontal = 26.dp)) { Text("Send", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.width(10.dp)); Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(20.dp)) }
    }
}

/** A transfer that is running ([part] is null until it moves) or has ended ([ended]: worked or not). */
@Composable fun MovingTray(title: String, sub: String, part: Float?, ended: Boolean?, button: String, act: () -> Unit) = Tray {
    val cs = MaterialTheme.colorScheme
    val color = when (ended) { null -> cs.primary; true -> cs.secondary; false -> cs.error }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (ended == null) {
                if (part == null) CircularProgressIndicator(Modifier.fillMaxSize(), color, 4.dp) else CircularProgressIndicator({ part }, Modifier.fillMaxSize(), color, 4.dp, cs.surfaceVariant)
                if (part != null) Text("${(part * 100).toInt()}", style = MaterialTheme.typography.labelLarge)
            } else Box(Modifier.fillMaxSize().clip(CircleShape).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(if (ended) Icons.Filled.Check else Icons.Filled.PriorityHigh, null, tint = color) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Small(sub)
        }
        if (ended == null) TextButton(act) { Text(button, color = cs.error) } else FilledTonalButton(act) { Text(button) }
    }
}

class Person(val id: String, val name: String, val near: Boolean)

/** The people an app can go to, as faces. */
@Composable fun WhoSheet(what: String, people: List<Person>, pick: (Person) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val cs = MaterialTheme.colorScheme
    Text("Who gets ${what}?", style = MaterialTheme.typography.titleLarge)
    if (people.isEmpty()) Empty(Icons.Filled.People, "Nobody is connected", "Open Network on the other phone.")
    else {
        Spacer(Modifier.height(12.dp))
        people.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { p ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable { pick(p) }.padding(vertical = 14.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Avatar(p.name, 68.dp, true)
                        Text(p.name, Modifier.padding(top = 10.dp), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        Small(if (p.near) "Nearby" else "Through others", color = cs.onSurfaceVariant)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** An app that arrived, with the one thing to do with it. */
@Composable fun GotCard(label: String, sub: String, action: String?, strong: Boolean, busy: Boolean, enabled: Boolean, act: () -> Unit, icon: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        icon()
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            busy -> CircularProgressIndicator(Modifier.padding(end = 12.dp).size(24.dp), strokeWidth = 3.dp)
            action == null -> Small("Installed", Modifier.padding(end = 8.dp))
            strong -> Button(act, enabled = enabled) { Text(action) }
            else -> FilledTonalButton(act, colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)) { Text(action) }
        }
    }
