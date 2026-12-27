package com.network.app.guard

import android.content.Context
import android.content.SharedPreferences
import com.network.app.guard.core.Mode
import com.network.app.guard.core.Rules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class Settings(
    /** The master switch. */
    val enabled: Boolean = false,
    /** Another VPN took over (or Android ended ours): stay off until the user resumes, instead of fighting over the VPN slot. */
    val yielded: Boolean = false,
    val rules: Rules = Rules(allowed = Known.allowedAtStart),
    val billingDay: Int = 1,
    /** Mobile data in the plan per billing cycle in bytes; 0 = not set. Only warns. */
    val planLimit: Long = 0,
    /** Warnings already shown, as "cycleStart|what", so each comes once per cycle. */
    val warned: Set<String> = emptySet(),
    val notifyNewApps: Boolean = true,
    val showSystem: Boolean = false,
    val pushHintDismissed: Boolean = false,
    val askedNotifications: Boolean = false,
)

object Known {
    const val PLAY_SERVICES = "com.google.android.gms"

    /** Internet calling (VoLTE / Wi-Fi calling) services of the big phone makers. */
    private val calling = setOf("com.sec.imsservice", "com.shannon.imsservice", "org.codeaurora.ims", "com.mediatek.ims", "vendor.qti.imsrcs")
    val allowedAtStart = calling

    fun note(packages: List<String>): String? = when {
        PLAY_SERVICES in packages -> "Delivers notifications for most apps. While it is blocked, apps you allow may get their notifications late or not at all."
        packages.any { it in calling } -> "Handles calls over the mobile network. Blocking it can break calling."
        "com.android.providers.downloads" in packages -> "Downloads files for other apps, including ones you allow."
        "com.android.vending" in packages -> "Installs and updates apps."
        else -> null
    }
}

/** All settings, in one JSON value. The service and the screens run in the same process and both watch [flow]. */
object Store {
    private lateinit var prefs: SharedPreferences
    private val state = MutableStateFlow(Settings())
    val flow: StateFlow<Settings> get() = state
    val now: Settings get() = state.value

    fun init(c: Context) {
        prefs = c.getSharedPreferences("guard", Context.MODE_PRIVATE)
        prefs.getString("settings", null)?.let { text ->
            try { state.value = read(JSONObject(text)) } catch (_: Exception) { /* unreadable: start with defaults */ }
        }
    }

    @Synchronized
    fun update(f: (Settings) -> Settings) {
        val old = state.value
        val new = f(old)
        if (new == old) return
        state.value = new
        prefs.edit().putString("settings", write(new).toString()).apply()
    }

    fun rules(f: (Rules) -> Rules) = update { it.copy(rules = f(it.rules)) }

    private fun write(s: Settings) = JSONObject().apply {
        put("enabled", s.enabled); put("yielded", s.yielded); put("mode", s.rules.mode.name)
        put("allowed", JSONArray(s.rules.allowed)); put("blocked", JSONArray(s.rules.blocked))
        put("temp", JSONObject(s.rules.tempUntil)); put("limits", JSONObject(s.rules.limits))
        put("billingDay", s.billingDay); put("planLimit", s.planLimit); put("warned", JSONArray(s.warned))
        put("notifyNewApps", s.notifyNewApps); put("showSystem", s.showSystem)
        put("pushHintDismissed", s.pushHintDismissed); put("askedNotifications", s.askedNotifications)
    }

    private fun read(j: JSONObject): Settings {
        val d = Settings()
        fun strings(k: String): Set<String> = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
        fun longs(k: String): Map<String, Long> = j.optJSONObject(k)?.let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } ?: emptyMap()
        return Settings(
            enabled = j.optBoolean("enabled"), yielded = j.optBoolean("yielded"),
            rules = Rules(
                mode = Mode.entries.firstOrNull { it.name == j.optString("mode") } ?: Mode.BLOCK_ALL,
                allowed = strings("allowed"), blocked = strings("blocked"), tempUntil = longs("temp"), limits = longs("limits"),
            ),
            billingDay = j.optInt("billingDay", 1).coerceIn(1, 31), planLimit = j.optLong("planLimit"), warned = strings("warned"),
            notifyNewApps = j.optBoolean("notifyNewApps", d.notifyNewApps), showSystem = j.optBoolean("showSystem"),
            pushHintDismissed = j.optBoolean("pushHintDismissed"), askedNotifications = j.optBoolean("askedNotifications"),
        )
    }
}
