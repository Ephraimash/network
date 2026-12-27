package com.network.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun InternetSharingScreen(back: () -> Unit) {
    var browsing by remember { mutableStateOf(false) }
    if (browsing && Tether.using != null) { SharedBrowser { browsing = false }; return }
    var choosing by remember { mutableStateOf(false) }
    if (choosing) { SharedAppsScreen { choosing = false }; return }
    val online = remember { Tether.internet() != null }
    var share by rememberSaveableBool(online && Tether.using == null)
    Column(Modifier.fillMaxSize()) {
        Header("Internet sharing", null, back)
        PillTabs(listOf("Use someone's", "Share mine"), if (share) 1 else 0, Modifier.padding(horizontal = 16.dp), listOf(null, Tether.guests.size.takeIf { it > 0 })) { share = it == 1 }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            if (share) ShareSide() else UseSide({ choosing = true }) { browsing = true }
        }
    }
}

@Composable private fun rememberSaveableBool(initial: Boolean) = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initial) }

// ------------------------------------------------------------ using someone's internet
@Composable private fun UseSide(chooseApps: () -> Unit, openBrowser: () -> Unit) {
    val using = Tether.using
    LaunchedEffect(using) { while (using == null) { Tether.query(); delay(4000) } }
    Spacer(Modifier.height(12.dp))
    if (Tether.ended.isNotEmpty()) SoftCard(Modifier.padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(Tether.ended, Modifier.weight(1f)); TextButton({ Tether.ended = "" }) { Text("OK") } }
    }
    if (using != null) {
        Tether.tick
        val link = Tether.bestLink(using)
        UsingHero(Tether.usingName, link?.let { Tether.via(it) }, Tether.rateDown, Tether.rateUp, Tether.history, Tether.sesDown.get() + Tether.sesUp.get(), Tether.limit, openBrowser) { Tether.stopUsing() }
        Spacer(Modifier.height(12.dp))
        val ctx = LocalContext.current
        val vpnAsk = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == android.app.Activity.RESULT_OK) NetVpn.start(ctx)
        }
        Group {
            SettingRow(Icons.Filled.PhoneAndroid, "Use it in my other apps", if (NetVpn.running) "On" else "Off", iconTint = Teal) {
                Switch(NetVpn.running, { on ->
                    if (!on) NetVpn.stop(ctx)
                    else if (SharedApps.onlyChosen && SharedApps.chosen.isEmpty()) { toast(ctx, "Choose at least one app first"); chooseApps() }
                    else { val i = NetVpn.permission(ctx); if (i == null) NetVpn.start(ctx) else vpnAsk.launch(i) }
                })
            }
            RowDivider()
            AllowedAppsRow(chooseApps)
            RowDivider()
            SettingRow(Icons.Filled.DataSaverOn, "Data saver", null, iconTint = Teal) { Switch(Tether.dataSaver, { Tether.setSaver(it) }) }
        }
    } else {
        val list = Tether.hosts.values.sortedByDescending { it.seen }
        if (list.isEmpty()) SoftCard { Empty(Icons.Filled.TravelExplore, "Looking for internet nearby", null) }
        else {
            GroupTitle("Online near you", Modifier.padding(start = 4.dp, top = 8.dp, bottom = 10.dp))
            list.forEach { h -> HostCard(h.name, listOfNotNull(h.net, Tether.bestLink(h.id)?.let { "over ${Tether.via(it)}" }).joinToString(" · "), Tether.asks[h.id], h.open) { Tether.ask(h.id) } }
        }
        Spacer(Modifier.height(12.dp))
        Group { AllowedAppsRow(chooseApps) }
    }
    UsageStrip("Data you've used", Tether.usedToday(), Tether.usedMonth(), Tether.usedAll())
}

@Composable private fun AllowedAppsRow(open: () -> Unit) = ChosenRow("Which apps can use it", SharedApps.summary(), if (SharedApps.onlyChosen) SharedApps.chosen.toList() else emptyList(), open) { p, d -> com.network.app.guard.ui.AppIcon(p, d) }

// ------------------------------------------------------------ sharing this phone's internet
@Composable private fun ShareSide() {
    Tether.tick
    var net by remember { mutableStateOf(Tether.internet()) }
    LaunchedEffect(Unit) { while (true) { net = Tether.internet(); delay(3000) } }
    Spacer(Modifier.height(12.dp))
    ShareHero(net, Tether.allowRequests, Tether.guests.size, Tether.rateShared, Tether.sharedHistory) { Tether.setAllow(it) }
    if (Tether.guests.isNotEmpty()) {
        GroupTitle("Using your internet", Modifier.padding(start = 4.dp, top = 24.dp, bottom = 10.dp))
        Tether.guests.values.toList().forEach { g -> GuestCard(g.name, Tether.bestLink(g.id)?.let { Tether.via(it) }, g.rate, g.used(), g.limit) { Tether.stopGuest(g.id) } }
    }
    Spacer(Modifier.height(12.dp))
    val ctx = LocalContext.current
    Group { SettingRow(Icons.Filled.Shield, "Keep my own apps from using data", null, { com.network.app.guard.GuardActivity.open(ctx) }, iconTint = Teal) }
    UsageStrip("Data you've shared", Tether.sharedToday(), Tether.sharedMonth(), Tether.sharedAll())
}

/** Shown anywhere in the app when someone asks to use this phone's internet. */
@Composable fun InternetSharePrompt() {
    val r = Tether.requests.firstOrNull() ?: return
    var limit by remember(r) { mutableLongStateOf(0L) }
    AlertDialog(onDismissRequest = {}, icon = { Icon(Icons.Filled.Language, null, tint = Teal) },
        title = { Text("${r.name} wants to use your internet") },
        text = {
            Column {
                Text("They'll browse through this phone${Tether.internet()?.let { " ($it)" } ?: ""}. You can stop it any time.")
                Text("Data limit", Modifier.padding(top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0L to "None", 100L shl 20 to "100 MB", 500L shl 20 to "500 MB", 1L shl 30 to "1 GB").forEach { (v, l) ->
                        FilterChip(limit == v, { limit = v }, label = { Text(l) })
                    }
                }
            }
        },
        confirmButton = { TextButton({ Tether.allow(r, limit) }) { Text("Allow") } },
        dismissButton = { TextButton({ Tether.decline(r) }) { Text("Decline") } })
}

// ------------------------------------------------------------ the browser
@SuppressLint("SetJavaScriptEnabled")
@Composable private fun SharedBrowser(close: () -> Unit) {
    val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme; val focus = LocalFocusManager.current
    val supported = remember { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }
    var proxied by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var address by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }; var canFwd by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // every page this browser loads goes through the proxy, and from there through the other device's internet
    DisposableEffect(Unit) {
        val port = Tether.startProxy()
        if (supported) ProxyController.getInstance().setProxyOverride(ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").build(), { it.run() }) { proxied = true }
        onDispose { if (supported) ProxyController.getInstance().clearProxyOverride({ it.run() }) {} ; web?.destroy() }
    }
    LaunchedEffect(Tether.using) { if (Tether.using == null) close() }
    BackHandler { if (web?.canGoBack() == true) web?.goBack() else close() }
    LaunchedEffect(Tether.dataSaver) { web?.settings?.blockNetworkImage = Tether.dataSaver }
    fun go(t: String) {
        val s = t.trim(); if (s.isEmpty()) return
        val url = when {
            s.startsWith("http://") || s.startsWith("https://") -> s
            !s.contains(' ') && s.contains('.') -> "https://$s"
            else -> "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(s, "UTF-8")
        }
        web?.loadUrl(url); focus.clearFocus()
    }
    Column(Modifier.fillMaxSize()) {
        Surface(color = cs.surface) {
            Column {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.Filled.Close, "Close browser") }
                    TextField(address, { address = it }, Modifier.weight(1f).heightIn(min = 46.dp), singleLine = true, shape = CircleShape,
                        placeholder = { Text("Search or type an address") },
                        leadingIcon = { Icon(if (address.startsWith("https://")) Icons.Filled.Lock else Icons.Filled.Search, null, Modifier.size(18.dp)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go(address) }),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, focusedContainerColor = cs.surfaceVariant, unfocusedContainerColor = cs.surfaceVariant))
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Back") }, { web?.goBack(); menu = false }, enabled = canBack, leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) })
                            DropdownMenuItem({ Text("Forward") }, { web?.goForward(); menu = false }, enabled = canFwd, leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) })
                            DropdownMenuItem({ Text("Reload") }, { web?.reload(); menu = false }, leadingIcon = { Icon(Icons.Filled.Refresh, null) })
                            DropdownMenuItem({ Text(if (Tether.dataSaver) "Data saver: on" else "Data saver: off") }, { Tether.setSaver(!Tether.dataSaver); menu = false }, leadingIcon = { Icon(Icons.Filled.DataSaverOn, null) })
                            DropdownMenuItem({ Text("Stop using ${Tether.usingName}'s internet") }, { menu = false; Tether.stopUsing() }, leadingIcon = { Icon(Icons.Filled.LinkOff, null) })
                        }
                    }
                }
                if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth().height(2.dp), color = Teal, trackColor = Color.Transparent, drawStopIndicator = {})
                else HorizontalDivider(color = cs.outlineVariant)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !supported -> Empty(Icons.Filled.SystemUpdate, "Update Android System WebView", "The browser needs a newer version from the Play Store.")
                !proxied -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Teal)
                else -> AndroidView(factory = { c ->
                    WebView(c).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.loadWithOverviewMode = true; settings.useWideViewPort = true
                        settings.builtInZoomControls = true; settings.displayZoomControls = false; settings.blockNetworkImage = Tether.dataSaver
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(v: WebView, url: String?, f: Bitmap?) { address = url ?: ""; canBack = v.canGoBack(); canFwd = v.canGoForward() }
                            override fun onPageFinished(v: WebView, url: String?) { address = url ?: ""; canBack = v.canGoBack(); canFwd = v.canGoForward() }
                        }
                        webChromeClient = object : WebChromeClient() { override fun onProgressChanged(v: WebView, p: Int) { progress = p } }
                        setDownloadListener { url, ua, cd, mime, _ -> download(c, url, ua, cd, mime) }
                        loadUrl("https://duckduckgo.com/"); web = this
                    }
                }, modifier = Modifier.fillMaxSize())
            }
        }
        // live data use, always in view
        Tether.tick
        Surface(color = cs.surface) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.ArrowDownward, null, Modifier.size(14.dp), tint = Teal); Small(speed(Tether.rateDown), Modifier.padding(end = 10.dp))
                Icon(Icons.Filled.ArrowUpward, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant); Small(speed(Tether.rateUp))
                Spacer(Modifier.weight(1f))
                val link = Tether.using?.let { Tether.bestLink(it) }
                Small("${sizeText(Tether.sesDown.get() + Tether.sesUp.get())} · ${Tether.usingName}${link?.let { " · ${Tether.via(it)}" } ?: " · reconnecting"}", maxLines1 = true)
            }
        }
    }
}

@Composable private fun Small(text: String, modifier: Modifier = Modifier, maxLines1: Boolean) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (maxLines1) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)

/** Downloads go through the same shared connection and are saved in Networkapp/Downloads. */
private fun download(c: android.content.Context, url: String, ua: String?, cd: String?, mime: String?) {
    val name = URLUtil.guessFileName(url, cd, mime)
    toast(c, "Downloading $name")
    Thread {
        val msg = try {
            val conn = URL(url).openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", Tether.startProxy()))) as HttpURLConnection
            ua?.let { conn.setRequestProperty("User-Agent", it) }
            CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            conn.connectTimeout = 30_000; conn.readTimeout = 60_000
            val f = File(c.cacheDir, "dl_$name")
            conn.inputStream.use { i -> f.outputStream().use { i.copyTo(it, 65536) } }
            val pub = Net.publicCopy(f, name, "", "Downloads"); f.delete()
            if (pub.isNotEmpty()) "Saved $name" else "Couldn't save $name"
        } catch (_: Exception) { "Download failed" }
        android.os.Handler(android.os.Looper.getMainLooper()).post { toast(c, msg) }
    }.start()
}
