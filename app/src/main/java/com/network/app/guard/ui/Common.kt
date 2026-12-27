package com.network.app.guard.ui

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.network.app.NetTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Colours Material has no slot for. Chart colours are a colour-blind-safe pair, chosen separately for light and dark. */
data class Extra(val down: Color, val up: Color, val good: Color, val warnBg: Color, val warnText: Color)

val LocalExtra = staticCompositionLocalOf { Extra(Color.Blue, Color.Red, Color.Green, Color.Yellow, Color.Black) }

@Composable
fun DataGuardTheme(isDark: Boolean, content: @Composable () -> Unit) {
    val extra = if (isDark) Extra(Color(0xFF338CED), Color(0xFFE76624), Color(0xFF4CC764), Color(0xFF3B2E10), Color(0xFFF7DFA6))
    else Extra(Color(0xFF257DE0), Color(0xFFF47230), Color(0xFF0B7A1C), Color(0xFFFFF1CF), Color(0xFF4A3500))
    CompositionLocalProvider(LocalExtra provides extra) { NetTheme(content) }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurface),
    ) { Column(Modifier.padding(16.dp), content = content) }
}

@Composable
fun Notice(title: String, text: String, vararg actions: Pair<String, () -> Unit>) {
    val x = LocalExtra.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(x.warnBg).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = if (actions.isEmpty()) 14.dp else 4.dp)) {
        Text(title, color = x.warnText, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        Text(text, color = x.warnText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
        if (actions.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            for ((label, run) in actions) TextButton(onClick = run) { Text(label, color = x.warnText, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Dot(color: Color) = Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))

@Composable
fun Labelled(name: String, value: String, dot: Color? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (dot != null) Dot(dot)
        Muted(name, Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
    }
}

private val icons = LruCache<String, ImageBitmap>(300)

@Composable
fun AppIcon(pkg: String, size: Dp) {
    val c = LocalContext.current
    var icon by remember(pkg) { mutableStateOf(icons.get(pkg)) }
    LaunchedEffect(pkg) {
        if (icon == null) icon = withContext(Dispatchers.IO) {
            try { c.packageManager.getApplicationIcon(pkg).toBitmap(112, 112).asImageBitmap().also { icons.put(pkg, it) } } catch (_: Exception) { null }
        }
    }
    val i = icon
    if (i != null) Image(i, null, Modifier.size(size))
    else Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(MaterialTheme.colorScheme.surfaceVariant))
}
