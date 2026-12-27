package com.network.app.guard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.network.app.guard.GuardActivity
import com.network.app.guard.MainModel
import com.network.app.guard.Settings
import com.network.app.guard.core.AppGroup

/** One home page; data use, settings and each app open from it, and Back returns to it. */
@Composable
fun AppUi(model: MainModel, settings: Settings, activity: GuardActivity) {
    var page by rememberSaveable { mutableStateOf("home") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }          // an app's page, over whichever page it was opened from
    val saved = rememberSaveableStateHolder()
    val setAllowed: (AppGroup, Boolean) -> Unit = { g, allow -> model.setAllowed(listOf(g), allow) }
    val group = open?.let { key -> model.groups?.firstOrNull { it.key == key } }
    val back = { if (open != null) open = null else page = "home" }
    BackHandler(open != null || page != "home", back)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (open != null && (group != null || model.groups == null)) {
            if (group != null) DetailScreen(model, settings, activity, group, setAllowed, back)
        } else saved.SaveableStateProvider(page) {
            when (page) {
                "usage" -> UsageScreen(model, settings, activity, back) { open = it.key }
                "settings" -> SettingsScreen(model, settings, activity, back)
                else -> GuardScreen(model, settings, activity, setAllowed, { page = "usage" }, { page = "settings" }) { open = it.key }
            }
        }
    }
}
