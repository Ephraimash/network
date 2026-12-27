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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import com.network.app.Group
import com.network.app.Header
import com.network.app.RowDivider
import com.network.app.Section
import com.network.app.SettingRow
import com.network.app.guard.GuardActivity
import com.network.app.guard.MainModel
import com.network.app.guard.Settings
import com.network.app.guard.Store
import com.network.app.guard.core.Format

@Composable
fun SettingsScreen(model: MainModel, s: Settings, activity: GuardActivity, back: () -> Unit) {
    var pickDay by remember { mutableStateOf(false) }
    var editPlan by remember { mutableStateOf(false) }
    val notifications = remember(model.refreshes) { activity.notificationsAllowed() }

    var limits by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Header("Settings", null, back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            Section("Your data plan")
            Group {
                SettingRow(Icons.Filled.DataUsage, "Data in your plan", if (s.planLimit > 0) "${Format.bytes(s.planLimit)}" else "Not set", { editPlan = true })
                RowDivider()
                SettingRow(Icons.Filled.Event, "Billing cycle", "Starts on day ${s.billingDay} of the month", { pickDay = true })
            }
            Section("Alerts")
            Group {
                SettingRow(Icons.Filled.NewReleases, "New apps", "Tell me when one starts out blocked") { Switch(s.notifyNewApps, { on -> Store.update { it.copy(notifyNewApps = on) } }, Modifier.semantics { contentDescription = "Tell me about new apps" }) }
                RowDivider()
                SettingRow(Icons.Filled.Notifications, "Notifications", if (notifications) "On" else "Off", { activity.askNotifications() }) { State(notifications) }
            }
            Section("Android settings")
            Group {
                SettingRow(Icons.Filled.BarChart, "Usage access", if (model.access) "On" else "Needed for data use and limits", { activity.openUsageAccess() }) { State(model.access) }
                RowDivider()
                SettingRow(Icons.Filled.VpnKey, "Always-on VPN", "Optional", { activity.openVpnSettings() })
            }
            Section("About")
            Group { SettingRow(Icons.Filled.Info, "What it can't block", null, { limits = true }) }
        }
    }

    if (limits) AlertDialog({ limits = false }, { TextButton({ limits = false }) { Text("Close") } }, title = { Text("What it can't block") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (t in listOf(
                "Android allows one VPN at a time. If another VPN app starts, blocking stops until you resume it here.",
                "Network itself is never blocked, so internet sharing keeps working.",
                "While apps use another phone's internet through Network, the guard pauses.",
                "Devices on this phone's hotspot or USB sharing aren't blocked.",
                "Android's own core parts keep working, and a few system apps with special rights can get past a VPN.",
                "A blocked app also can't reach devices near you, such as a printer, while the guard is blocking.",
                "Apps in a work profile or another user on this phone aren't blocked.",
            )) Text("•  $t", Modifier.padding(vertical = 4.dp))
        }
    })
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
    if (editPlan) SizeDialog("Data in your plan", "Per billing cycle", s.planLimit.takeIf { it > 0 }, { editPlan = false }) { v ->
        Store.update { it.copy(planLimit = v ?: 0) }; editPlan = false
    }
}

@Composable
private fun State(ok: Boolean) = Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, if (ok) "On" else "Off", tint = if (ok) LocalExtra.current.good else MaterialTheme.colorScheme.error)
