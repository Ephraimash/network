package com.network.app.guard.core

/** Pure rules: which apps may use mobile data. No Android classes here, so all of it is unit tested. */

enum class Mode { BLOCK_ALL, BLOCK_PICKED }

data class InstalledApp(
    val pkg: String,
    val uid: Int,
    val label: String,
    val system: Boolean,
    val internet: Boolean,
)

/**
 * Android controls the network per UID, not per app. Apps that share a UID can only be blocked or allowed together, so they are one
 * row in the list and one unit here.
 */
data class AppGroup(val uid: Int, val apps: List<InstalledApp>) {
    val main: InstalledApp = apps.minWith(compareBy({ it.system }, { !it.internet }, { it.pkg.length }, { it.pkg }))
    val key: String get() = main.pkg
    val label: String get() = main.label
    val packages: List<String> get() = apps.map { it.pkg }
    val system: Boolean = apps.all { it.system }
    val internet: Boolean = apps.any { it.internet }
}

data class Rules(
    val mode: Mode = Mode.BLOCK_ALL,
    /** Exceptions in BLOCK_ALL mode. */
    val allowed: Set<String> = emptySet(),
    /** Picked apps in BLOCK_PICKED mode. */
    val blocked: Set<String> = emptySet(),
    /** Package to the time (epoch ms) its temporary allowance ends. */
    val tempUntil: Map<String, Long> = emptyMap(),
    /** Package to its mobile data limit per billing cycle, in bytes. */
    val limits: Map<String, Long> = emptyMap(),
)

enum class Decision(val isBlocked: Boolean) {
    /** Android itself (UID below 10000: system, phone, network stack). Never blocked. */
    CORE(false),
    SELF(false),
    ALLOWED(false),
    TEMP_ALLOWED(false),
    BLOCKED(true),
    OVER_LIMIT(true),
}

object Plan {
    private const val PER_USER = 100_000
    private const val FIRST_APP_UID = 10_000
    const val MAX_TEMP_MS = 24 * 60 * 60 * 1000L

    fun isCore(uid: Int) = uid % PER_USER < FIRST_APP_UID

    fun group(apps: List<InstalledApp>): List<AppGroup> = apps.groupBy { it.uid }.map { (uid, l) -> AppGroup(uid, l) }

    /** An end time further away than the longest allowance we hand out means the clock was moved back: treat it as over. */
    fun isTempActive(until: Long, now: Long) = until > now && until - now <= MAX_TEMP_MS

    fun decide(g: AppGroup, r: Rules, now: Long, overLimit: Set<Int>, self: String): Decision = when {
        g.packages.any { it == self } -> Decision.SELF
        isCore(g.uid) -> Decision.CORE
        g.packages.any { p -> r.tempUntil[p]?.let { isTempActive(it, now) } == true } -> Decision.TEMP_ALLOWED
        blockedByRule(g, r) -> Decision.BLOCKED
        g.uid in overLimit -> Decision.OVER_LIMIT
        else -> Decision.ALLOWED
    }

    private fun blockedByRule(g: AppGroup, r: Rules) = when (r.mode) {
        Mode.BLOCK_ALL -> g.packages.none { it in r.allowed }
        Mode.BLOCK_PICKED -> g.packages.any { it in r.blocked }
    }

    /** The groups to capture in the VPN. Empty means: do not start a VPN at all (an empty VPN app list would capture every app). */
    fun blockedGroups(groups: List<AppGroup>, r: Rules, now: Long, overLimit: Set<Int>, self: String): List<AppGroup> =
        groups.filter { it.internet && decide(it, r, now, overLimit, self).isBlocked }

    /** Allow or block these groups permanently in the current mode. Any temporary allowance on them ends. */
    fun setAllowed(r: Rules, groups: List<AppGroup>, allow: Boolean): Rules {
        val p = groups.flatMap { it.packages }.toSet()
        val temp = r.tempUntil - p
        return when (r.mode) {
            Mode.BLOCK_ALL -> r.copy(allowed = if (allow) r.allowed + p else r.allowed - p, tempUntil = temp)
            Mode.BLOCK_PICKED -> r.copy(blocked = if (allow) r.blocked - p else r.blocked + p, tempUntil = temp)
        }
    }

    fun dropExpired(r: Rules, now: Long): Rules {
        val keep = r.tempUntil.filterValues { isTempActive(it, now) }
        return if (keep.size == r.tempUntil.size) r else r.copy(tempUntil = keep)
    }

    fun nextExpiry(r: Rules, now: Long): Long? = r.tempUntil.values.filter { isTempActive(it, now) }.minOrNull()

    fun limitOf(g: AppGroup, r: Rules): Long? = g.packages.mapNotNull { r.limits[it] }.filter { it > 0 }.minOrNull()

    fun overLimit(groups: List<AppGroup>, r: Rules, usedByUid: Map<Int, Usage>): Set<Int> =
        groups.filter { g -> limitOf(g, r)?.let { (usedByUid[g.uid]?.total ?: 0L) >= it } == true }.map { it.uid }.toSet()

    /** 0 = fine, 80 = most of the limit is used, 100 = reached. */
    fun warnLevel(used: Long, limit: Long): Int = when {
        limit <= 0 -> 0
        used >= limit -> 100
        used >= limit / 10.0 * 8 -> 80
        else -> 0
    }
}
