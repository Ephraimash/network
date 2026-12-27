package com.network.app.guard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.network.app.guard.GuardActivity
import com.network.app.guard.MainModel
import com.network.app.guard.Settings
import com.network.app.guard.Store
import com.network.app.guard.core.Format

@Composable
fun SettingsScreen(model: MainModel, s: Settings, activity: GuardActivity) {
    var pickDay by remember { mutableStateOf(false) }
    var editPlan by remember { mutableStateOf(false) }
    val notifications = remember(model.refreshes) { activity.notificationsAllowed() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel {
            Text("Mobile data plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Line("Billing cycle starts on", "Day ${s.billingDay} of the month") { pickDay = true }
            Line("Data in your plan", if (s.planLimit > 0) "${Format.bytes(s.planLimit)}. You get a warning at 80% and at 100%." else "Not set. Set it to get a warning at 80% and at 100%.") { editPlan = true }
            if (s.planLimit > 0 && !s.enabled) Muted("Warnings come only while the guard is on.")
        }
        Panel {
            Text("Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Line("Usage access", if (model.access) "On" else "Off. Needed for data use and limits.") { activity.openUsageAccess() }
            Line("Notifications", if (notifications) "On" else "Off. Needed for warnings and new-app notices.") { activity.askNotifications() }
            Line("Always-on VPN", "Optional: Android then restarts the guard itself if it ever stops. Leave \"Block connections without VPN\" off, because that cuts off the apps you allow.") { activity.openVpnSettings() }
        }
        Panel {
            Text("Options", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) { Text("Tell me about new apps"); Muted("When a newly installed app starts out blocked") }
                Switch(s.notifyNewApps, { on -> Store.update { it.copy(notifyNewApps = on) } }, Modifier.semantics { contentDescription = "Tell me about new apps" })
            }
        }
        Panel {
            Text("What Data Guard can't do", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            for (t in listOf(
                "Android allows one VPN at a time. If another VPN app starts, blocking stops until you resume it here.",
                "Network itself is never blocked, so internet sharing with your PC and other phones keeps working.",
                "While apps use another phone's internet through Network, the guard pauses.",
                "Devices on this phone's hotspot or USB sharing aren't blocked.",
                "Android's own core parts keep working, and a few system apps with special rights can get past a VPN.",
                "While the guard is blocking an app, that app also can't reach devices near you, such as a printer.",
                "Apps in a work profile or another user on this phone aren't blocked.",
            )) Muted("•  $t", Modifier.padding(top = 6.dp))
            Muted("Data Guard has no servers and collects nothing.", Modifier.padding(top = 12.dp))
        }
    }

    if (pickDay) AlertDialog(
        onDismissRequest = { pickDay = false },
        title = { Text("Billing cycle starts on day") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in 1..31) FilterChip(s.billingDay == n, { Store.update { it.copy(billingDay = n) }; pickDay = false; model.refresh() }, { Text("$n") })
                }
                Muted("In shorter months, days 29 to 31 mean the last day.", Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton({ pickDay = false }) { Text("Close") } },
    )
    if (editPlan) SizeDialog("Data in your plan", "Per billing cycle. Data Guard only warns; it doesn't cut off allowed apps.", s.planLimit.takeIf { it > 0 }, { editPlan = false }) { v ->
        Store.update { it.copy(planLimit = v ?: 0) }; editPlan = false
    }
}

@Composable
private fun Line(title: String, detail: String, click: () -> Unit) =
    Column(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 52.dp).padding(vertical = 8.dp)) { Text(title); Muted(detail) }
