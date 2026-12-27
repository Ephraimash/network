package com.network.app.guard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.network.app.guard.GuardActivity
import com.network.app.guard.MainModel
import com.network.app.R
import com.network.app.guard.Settings
import com.network.app.guard.core.AppGroup

@Composable
fun AppUi(model: MainModel, settings: Settings, activity: GuardActivity) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val saved = rememberSaveableStateHolder()

    val setAllowed: (AppGroup, Boolean) -> Unit = { g, allow -> model.setAllowed(listOf(g), allow) }

    val group = open?.let { key -> model.groups?.firstOrNull { it.key == key } }
    BackHandler(open != null || tab != 0) { if (open != null) open = null else tab = 0 }

    if (open != null && (group != null || model.groups == null)) {
        if (group != null) DetailScreen(model, settings, activity, group, setAllowed) { open = null }
    } else Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { TopAppBar({ Text("Data Guard") }, navigationIcon = { IconButton({ activity.finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Network") } }) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(painterResource(R.drawable.ic_shield), null) }, label = { Text("Guard") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(painterResource(R.drawable.ic_chart), null) }, label = { Text("Usage") })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.Settings, null) }, label = { Text("Settings") })
            }
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            saved.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> GuardScreen(model, settings, activity, setAllowed) { open = it.key }
                    1 -> UsageScreen(model, settings, activity) { open = it.key }
                    else -> SettingsScreen(model, settings, activity)
                }
            }
        }
    }
}
