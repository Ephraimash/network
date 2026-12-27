package com.network.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.textclassifier.TextClassifier
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider

/**
 * Offers to download a video when its link is copied in any app. Needs only the "display over other apps" permission.
 *
 * Android lets an app read the clipboard while one of its windows has the focus, and doesn't tell it about copies made elsewhere. So a
 * 1-pixel overlay hears that the screen was touched (never where or what). Once the finger has been still for a moment it takes the
 * focus for an instant and checks whether something new was copied. If that is a video link, a floating card opens with the link in it.
 */
class CopyWatchService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private val wm get() = getSystemService(WindowManager::class.java)
    private var sensor: View? = null
    private var probe: View? = null
    private var card: View? = null
    private var lastStamp = 0L
    private var started = 0L
    private var asked = false
    private val check = Runnable { look() }
    private val dropProbe = Runnable { endProbe() }
    private val hideCard = Runnable { hide() }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try { ServiceCompat.startForeground(this, 7010, note(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) }
        catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        if (!CopyWatch.on || !CopyWatch.allowed(this)) { stopSelf(); return START_NOT_STICKY }
        if (sensor == null) { Net.init(this); SocialDownloader.load(this); started = System.currentTimeMillis(); listen() }
        if (i?.action == CHECK) { lastStamp = 0; started = 0; asked = true; h.postDelayed(check, 500) }                  // the notification was tapped: whatever is copied now
        return START_STICKY
    }
    override fun onDestroy() { h.removeCallbacksAndMessages(null); drop(sensor); drop(probe); drop(card); sensor = null; probe = null; card = null; super.onDestroy() }
    private fun drop(v: View?) { if (v != null) try { wm.removeViewImmediate(v) } catch (_: Exception) {} }

    private fun note(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("copy", "Copied links", NotificationManager.IMPORTANCE_MIN))
        val tap = PendingIntent.getService(this, 1, Intent(this, CopyWatchService::class.java).setAction(CHECK), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "copy").setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Watching for copied links").setContentText("Tap to check now")
            .setContentIntent(tap).setOngoing(true).setShowWhen(false).setPriority(NotificationCompat.PRIORITY_MIN).build()
    }

    private fun window(size: Int, flags: Int) = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }

    private fun listen() {
        val v = View(this)
        v.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) touched(); false }
        try {
            wm.addView(v, window(1, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)); sensor = v
        } catch (_: Exception) { stopSelf() }
    }
    private fun touched() {
        // sideways is where games and full-screen videos are, and some of those pause when they lose the focus
        if (Net.uiVisible || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) return
        h.removeCallbacks(check); h.postDelayed(check, 600); h.postDelayed(check, 2200)      // the second for apps that shorten the link online first
    }

    /** Takes the focus for an instant. The keyboard stays as it is, and touches go to the app underneath. */
    private fun look() {
        if (probe != null) return
        val v = object : View(this) {
            override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has && probe === this) h.post { attempt(this, 4) } }
        }
        val p = window(1, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        probe = v
        try { wm.addView(v, p); h.postDelayed(dropProbe, 700) } catch (_: Exception) { probe = null }
    }
    /** Android's clipboard can learn about the new focus a moment later than the window does. */
    private fun attempt(v: View, left: Int) { if (probe !== v) return; if (read() || left == 0) endProbe() else h.postDelayed({ attempt(v, left - 1) }, 50) }
    private fun endProbe() { h.removeCallbacks(dropProbe); drop(probe ?: return); probe = null }

    /** True once the clipboard could be looked at, whether or not it holds a new video link. */
    private fun read(): Boolean = try {
        val cm = getSystemService(ClipboardManager::class.java); val d = cm.primaryClipDescription
        if (d == null) false
        else if (d.timestamp == lastStamp || d.timestamp < started) true
        else {
            lastStamp = d.timestamp
            // The description can be read without Android's "pasted from your clipboard" message, so plain text and passwords are left alone here
            if (!secret(d) && mayHoldLink(d)) {
                val i = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val u = CopyWatch.videoLink((i?.text ?: i?.uri)?.toString().orEmpty().take(4000))
                if (u != null) h.post { offer(u) } else if (asked) h.post { toast(this, "No video link copied") }
            }
            asked = false
            true
        }
    } catch (_: Exception) { false }
    private fun secret(d: ClipDescription) = d.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
    private fun mayHoldLink(d: ClipDescription) = Build.VERSION.SDK_INT < 31 || d.classificationStatus != ClipDescription.CLASSIFICATION_COMPLETE || d.getConfidenceScore(TextClassifier.TYPE_URL) > 0f

    // ---------------------------------------------------------------- the question: a small card at the top that leaves by itself
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun offer(url: String) {
        h.removeCallbacks(hideCard); drop(card); card = null
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val ink = Color.parseColor(if (dark) "#E8ECF3" else "#0F172A"); val soft = Color.parseColor(if (dark) "#9AA6BA" else "#5F6B7E"); val blue = Color.parseColor(if (dark) "#8FAEFF" else "#2952CC")
        val title = TextView(this).apply { text = "Download from ${CopyWatch.site(url)}?"; setTextColor(ink); textSize = 15f; typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val field = TextView(this).apply { text = url.removePrefix("https://").removePrefix("http://").removePrefix("www."); setTextColor(soft); textSize = 13f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            background = round(Color.parseColor(if (dark) "#0F1420" else "#EEF0F4"), 12); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0) }
        val yes = TextView(this).apply { text = "Download"; setTextColor(if (dark) Color.parseColor("#0B1F55") else Color.WHITE); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = round(blue, 20); setPadding(dp(16), 0, dp(16), 0); minHeight = dp(40); isClickable = true }
        val no = ImageView(this).apply { setImageResource(android.R.drawable.ic_menu_close_clear_cancel); setColorFilter(soft); contentDescription = "Not now"; scaleType = ImageView.ScaleType.CENTER_INSIDE; setPadding(dp(10), dp(10), dp(10), dp(10)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(title, LinearLayout.LayoutParams(0, -2, 1f)); addView(no, LinearLayout.LayoutParams(dp(40), dp(40))) }
        val low = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(field, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(10) }); addView(yes, LinearLayout.LayoutParams(-2, dp(40))) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(Color.parseColor(if (dark) "#1C2333" else "#FFFFFF"), 22).apply { setStroke(dp(1), Color.parseColor(if (dark) "#3A4560" else "#C9CED8")) }
            elevation = dp(6).toFloat(); setPadding(dp(16), dp(6), dp(12), dp(14)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(top, LinearLayout.LayoutParams(-1, -2)); addView(low, LinearLayout.LayoutParams(-1, -2))
        }
        // room around the card for its shadow
        val box = LinearLayout(this).apply { setPadding(dp(12), dp(8), dp(12), dp(12)); clipToPadding = false; addView(row, LinearLayout.LayoutParams(-1, -2)) }
        no.setOnClickListener { hide() }
        yes.setOnClickListener {
            yes.isEnabled = false; CopyWatch.download(this, url)
            title.text = "Downloading…"; yes.visibility = View.GONE
            h.removeCallbacks(hideCard); h.postDelayed(hideCard, 1800)
        }
        val p = WindowManager.LayoutParams(minOf(resources.displayMetrics.widthPixels, dp(460)), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        try { wm.addView(box, p) } catch (_: Exception) { return }
        card = box; row.alpha = 0f; row.translationY = -dp(24).toFloat(); row.animate().alpha(1f).translationY(0f).setDuration(220).start()
        h.postDelayed(hideCard, 10_000)
    }
    private fun hide() {
        h.removeCallbacks(hideCard); val v = card ?: return; card = null
        (v as LinearLayout).getChildAt(0).animate().alpha(0f).translationY(-dp(24).toFloat()).setDuration(160).start()
        h.postDelayed({ drop(v) }, 180)
    }
}

private const val CHECK = "check"

object CopyWatch {
    var on by mutableStateOf(false)
        private set
    private var loaded = false
    private fun prefs(c: Context) = c.getSharedPreferences("copywatch", 0)
    fun allowed(c: Context) = Settings.canDrawOverlays(c)
    /** Remembers the switch and starts the service again if it should be running. */
    fun load(c: Context) { if (!loaded) { loaded = true; on = prefs(c).getBoolean("on", false) }; if (on && allowed(c)) start(c) }
    fun set(c: Context, v: Boolean) {
        loaded = true; on = v; prefs(c).edit().putBoolean("on", v).apply()
        if (v) start(c) else c.stopService(Intent(c, CopyWatchService::class.java))
    }
    private fun start(c: Context) { try { ContextCompat.startForegroundService(c, Intent(c, CopyWatchService::class.java)) } catch (_: Exception) {} }
    fun askPermission(c: Context) {
        val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (_: Exception) { toast(c, "Allow Network to display over other apps in settings") }
    }

    /** Site name, its addresses, and what the path of a single video or post looks like there (so home pages and profiles don't count). */
    private class Kind(val name: String, val hosts: List<String>, path: String) { val path = Regex(path, RegexOption.IGNORE_CASE) }
    private val kinds = listOf(
        Kind("YouTube", listOf("youtube.com"), "^/(watch\\?.*v=|shorts/.|live/.|embed/.|clip/.)"), Kind("YouTube", listOf("youtu.be"), "^/."),
        Kind("TikTok", listOf("vm.tiktok.com", "vt.tiktok.com"), "^/."), Kind("TikTok", listOf("tiktok.com"), "^/(t/.|.+/(video|photo)/\\d)"),
        Kind("Instagram", listOf("instagram.com"), "^/([^/]+/)?(p|reel|reels|tv|share)/.|^/stories/.+/."),
        Kind("X", listOf("x.com", "twitter.com"), "^/.+/status/\\d"),
        Kind("Facebook", listOf("facebook.com"), "^/(watch/?\\?.*v=|reel/.|share/.|story\\.php|video\\.php|permalink\\.php|.+/(videos|posts)/.)"), Kind("Facebook", listOf("fb.watch"), "^/."),
        Kind("Threads", listOf("threads.net", "threads.com"), "^/.+/post/."), Kind("Snapchat", listOf("snapchat.com"), "^/(spotlight|t)/."),
        Kind("Reddit", listOf("reddit.com"), "/(comments|s)/."), Kind("Reddit", listOf("v.redd.it", "redd.it"), "^/."),
        Kind("Pinterest", listOf("pin.it"), "^/."), Kind("Vimeo", listOf("vimeo.com"), "/\\d{5,}"),
        Kind("Dailymotion", listOf("dailymotion.com"), "^/video/."), Kind("Dailymotion", listOf("dai.ly"), "^/."),
        Kind("Twitch", listOf("clips.twitch.tv"), "^/."), Kind("Twitch", listOf("twitch.tv"), "^/(videos/\\d|.+/clip/.)"),
        Kind("SoundCloud", listOf("on.soundcloud.com"), "^/."), Kind("SoundCloud", listOf("soundcloud.com"), "^/[^/?]+/[^/?]+"),
        Kind("Bilibili", listOf("bilibili.com"), "^/video/."), Kind("Bilibili", listOf("b23.tv"), "^/."),
        Kind("Rumble", listOf("rumble.com"), "^/v[0-9a-z]+-"), Kind("Streamable", listOf("streamable.com"), "^/[0-9a-z]{4,}$"),
        Kind("Bluesky", listOf("bsky.app"), "^/profile/.+/post/."), Kind("LinkedIn", listOf("linkedin.com"), "^/(posts/.|feed/update/.)"),
        Kind("VK", listOf("vk.com", "vkvideo.ru"), "^/(video|clip)-?\\d"), Kind("TED", listOf("ted.com"), "^/talks/."))
    private val pinterest = Regex("(^|\\.)pinterest\\.[a-z.]{2,6}$"); private val media = Regex("\\.(mp4|webm|mkv|mov|m4v|m4a|mp3|m3u8)$", RegexOption.IGNORE_CASE)

    private fun match(url: String): String? {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return null; val host = u.host?.lowercase() ?: return null
        val path = u.encodedPath.orEmpty(); val full = path + (u.encodedQuery?.let { "?$it" } ?: "")
        kinds.firstOrNull { k -> k.hosts.any { host == it || host.endsWith(".$it") } && k.path.containsMatchIn(full) }?.let { return it.name }
        if (pinterest.containsMatchIn(host) && path.startsWith("/pin/")) return "Pinterest"
        return if (media.containsMatchIn(path)) host.removePrefix("www.") else null
    }
    fun site(url: String) = match(url).orEmpty()
    /** The first link in [text] that the downloader can probably save, without going online to find out. */
    fun videoLink(text: String): String? = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE).findAll(text).map { it.value.trimEnd('.', ',', ')', ']', '!', ';', '\'') }.firstOrNull { match(it) != null }

    fun download(c: Context, url: String) {
        SocialDownloader.load(c); SocialDownloader.add(url)
        SocialDownloader.jobs.firstOrNull { it.url == url && (it.state == "waiting" || it.state == "active") }?.let { it.fromCopy = true; tell(it) }
    }

    // ---------------------------------------------------------------- a quiet notification follows downloads started from the card
    private val shown = HashMap<String, Int>()
    fun tell(j: SocialDownloader.Job) {
        if (!j.fromCopy) return
        val c = Net.app; val nm = c.getSystemService(NotificationManager::class.java); val id = 0x40000000 or (j.id.hashCode() and 0xFFFFFFF); val pct = (j.part * 100).toInt()
        if (j.state == "active" || j.state == "waiting") { if (shown[j.id] == pct) return; shown[j.id] = pct } else shown.remove(j.id)
        if (j.state == "cancelled") { nm.cancel(id); return }
        nm.createNotificationChannel(NotificationChannel("dl", "Video downloads", NotificationManager.IMPORTANCE_LOW))
        val screen = Intent(c, MainActivity::class.java).setAction(Incoming.ACTION_OPEN_TOOL).putExtra("tool", "social").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val file = j.file?.takeIf { j.state == "done" }
        val tap = if (file == null) screen else Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", file), Net.mime(file.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val n = NotificationCompat.Builder(c, "dl").setContentIntent(PendingIntent.getActivity(c, id, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).setOnlyAlertOnce(true)
        val name = j.title.ifEmpty { site(j.url).ifEmpty { "Video" } }
        when (j.state) {
            "done" -> n.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Video saved").setContentText(name).setAutoCancel(true)
            "failed" -> n.setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle("Couldn't download the video").setContentText(j.msg).setAutoCancel(true)
            else -> n.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(name).setContentText("Downloading").setProgress(100, pct, pct == 0).setOngoing(true)
        }
        if (nm.areNotificationsEnabled()) nm.notify(id, n.build())
        else if (j.state == "done") toast(c, "Video saved") else if (j.state == "failed") toast(c, "Couldn't download the video")
    }
}
