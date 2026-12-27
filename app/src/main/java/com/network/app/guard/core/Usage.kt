package com.network.app.guard.core

data class Usage(
    val rxFg: Long = 0, val txFg: Long = 0,
    val rxBg: Long = 0, val txBg: Long = 0,
) {
    val rx get() = rxFg + rxBg
    val tx get() = txFg + txBg
    val foreground get() = rxFg + txFg
    val background get() = rxBg + txBg
    val total get() = rx + tx
    operator fun plus(o: Usage) = Usage(rxFg + o.rxFg, txFg + o.txFg, rxBg + o.rxBg, txBg + o.txBg)
}

/** One row as Android's counters give it. */
data class RawBucket(val uid: Int, val foreground: Boolean, val rx: Long, val tx: Long, val startMs: Long = 0)

enum class RowKind { APP, SYSTEM, REMOVED, TETHERING, OTHER_USER, UNKNOWN }

data class UsageRow(val uid: Int, val kind: RowKind, val group: AppGroup?, val usage: Usage)

object Aggregate {
    const val UID_REMOVED = -4
    const val UID_TETHERING = -5
    private const val PER_USER = 100_000

    /** Privacy-sandbox processes run as uid + 10000 (20000..29999); their data belongs to the app. */
    fun owner(uid: Int): Int = if (uid >= 0 && uid % PER_USER in 20_000..29_999) uid - 10_000 else uid

    fun byUid(buckets: List<RawBucket>): Map<Int, Usage> {
        val m = HashMap<Int, Usage>()
        for (b in buckets) {
            val u = if (b.foreground) Usage(rxFg = b.rx, txFg = b.tx) else Usage(rxBg = b.rx, txBg = b.tx)
            m.merge(owner(b.uid), u, Usage::plus)
        }
        return m
    }

    fun kindOf(uid: Int, known: Boolean, myUser: Int): RowKind = when {
        uid == UID_REMOVED -> RowKind.REMOVED
        uid == UID_TETHERING -> RowKind.TETHERING
        uid < 0 -> RowKind.UNKNOWN
        uid % PER_USER < 10_000 -> RowKind.SYSTEM
        known -> RowKind.APP
        uid / PER_USER != myUser -> RowKind.OTHER_USER
        else -> RowKind.UNKNOWN
    }

    /**
     * Rows for the usage list, biggest first. All system UIDs become one row, other users' apps one row, and unknown UIDs (apps
     * removed so recently that Android has not moved their total yet) go under removed apps, so nothing is left out of the total.
     */
    fun rows(byUid: Map<Int, Usage>, groups: Map<Int, AppGroup>, myUser: Int): List<UsageRow> {
        val apps = ArrayList<UsageRow>()
        val merged = HashMap<RowKind, Usage>()
        for ((uid, u) in byUid) {
            if (u.total <= 0) continue
            val k = kindOf(uid, uid in groups, myUser)
            if (k == RowKind.APP) apps += UsageRow(uid, k, groups[uid], u)
            else merged.merge(if (k == RowKind.UNKNOWN) RowKind.REMOVED else k, u, Usage::plus)
        }
        // negative stand-in ids keep list keys unique
        return (apps + merged.map { (k, u) -> UsageRow(-100 - k.ordinal, k, null, u) }).sortedByDescending { it.usage.total }
    }

    fun sum(rows: Collection<Usage>): Usage = rows.fold(Usage()) { a, b -> a + b }
}
