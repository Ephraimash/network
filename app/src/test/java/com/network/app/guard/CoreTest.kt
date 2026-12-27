package com.network.app.guard

import com.network.app.guard.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

private const val SELF = "com.network.app.guard"

class PlanTest {
    private fun app(p: String, uid: Int, sys: Boolean = false, net: Boolean = true) = InstalledApp(p, uid, p, sys, net)
    private val groups = Plan.group(
        listOf(
            app(SELF, 10001), app("a", 10002), app("b", 10003), app("offline", 10004, net = false),
            app("s1", 10010), app("s2", 10010), app("android", 1000, sys = true), app("phone", 1001, sys = true),
        )
    )
    private fun blocked(r: Rules, now: Long = 0, over: Set<Int> = emptySet()) =
        Plan.blockedGroups(groups, r, now, over, SELF).flatMap { it.packages }.toSet()
    private fun g(uid: Int) = groups.first { it.uid == uid }

    @Test fun blockAllBlocksEverythingExceptSelfCoreAndOffline() = assertEquals(setOf("a", "b", "s1", "s2"), blocked(Rules()))

    @Test fun allowedAppsAreNotCaptured() = assertEquals(setOf("b", "s1", "s2"), blocked(Rules(allowed = setOf("a"))))

    @Test fun selfAndCoreNeverBlockedEvenIfPicked() =
        assertEquals(emptySet<String>(), blocked(Rules(Mode.BLOCK_PICKED, blocked = setOf(SELF, "android", "phone"))))

    @Test fun coreIsRecognisedForOtherUsers() {
        assertTrue(Plan.isCore(1_001_000)); assertFalse(Plan.isCore(1_010_002)); assertFalse(Plan.isCore(10_000))
    }

    @Test fun sharedUidIsAllOrNothing() {
        assertEquals(setOf("a", "b"), blocked(Rules(allowed = setOf("s2"))))
        assertEquals(setOf("s1", "s2"), blocked(Rules(Mode.BLOCK_PICKED, blocked = setOf("s1"))))
        // blocking the row again must clear every package of the UID
        val r = Plan.setAllowed(Plan.setAllowed(Rules(), listOf(g(10010)), true), listOf(g(10010)), false)
        assertEquals(emptySet<String>(), r.allowed)
    }

    @Test fun newAppIsBlockedInBlockAllAndFreeInPicked() {
        val more = groups + Plan.group(listOf(app("new", 10099)))
        fun has(r: Rules) = Plan.blockedGroups(more, r, 0, emptySet(), SELF).any { it.key == "new" }
        assertTrue(has(Rules())); assertFalse(has(Rules(Mode.BLOCK_PICKED, blocked = setOf("a"))))
    }

    @Test fun pickedModeWithNothingPickedIsEmpty() = assertEquals(emptySet<String>(), blocked(Rules(Mode.BLOCK_PICKED)))

    @Test fun modesKeepTheirOwnLists() {
        var r = Plan.setAllowed(Rules(), listOf(g(10002)), true)
        r = Plan.setAllowed(r.copy(mode = Mode.BLOCK_PICKED), listOf(g(10003)), false)
        assertEquals(setOf("b"), blocked(r))
        assertEquals(setOf("b", "s1", "s2"), blocked(r.copy(mode = Mode.BLOCK_ALL)))
    }

    @Test fun temporaryAllowEnds() {
        val r = Rules(tempUntil = mapOf("a" to 1000L))
        assertFalse("a" in blocked(r, 999)); assertTrue("a" in blocked(r, 1000))
        assertEquals(1000L, Plan.nextExpiry(r, 999)); assertNull(Plan.nextExpiry(r, 1000))
        assertTrue(Plan.dropExpired(r, 1000).tempUntil.isEmpty())
        assertSame(r, Plan.dropExpired(r, 999))
    }

    @Test fun temporaryAllowIsVoidWhenClockMovedBack() =
        assertTrue("a" in blocked(Rules(tempUntil = mapOf("a" to 3 * Plan.MAX_TEMP_MS)), 0))

    @Test fun limits() {
        val r = Rules(allowed = setOf("a", "s1"), limits = mapOf("a" to 100L, "s1" to 500L, "s2" to 50L))
        val over = Plan.overLimit(groups, r, mapOf(10002 to Usage(rxFg = 99), 10010 to Usage(rxBg = 25, txFg = 25)))
        assertEquals(setOf(10010), over)
        assertTrue("s1" in blocked(r, over = over)); assertFalse("a" in blocked(r, over = over))
        assertEquals(Decision.OVER_LIMIT, Plan.decide(g(10010), r, 0, over, SELF))
        assertEquals(Decision.TEMP_ALLOWED, Plan.decide(g(10010), r.copy(tempUntil = mapOf("s1" to 5L)), 0, over, SELF))
    }

    @Test fun warnLevels() {
        assertEquals(0, Plan.warnLevel(79, 100)); assertEquals(80, Plan.warnLevel(80, 100))
        assertEquals(100, Plan.warnLevel(100, 100)); assertEquals(0, Plan.warnLevel(5, 0))
    }
}

class LinksTest {
    private val cell = NetInfo(vpn = false, cellular = true, other = false)
    private val wifi = NetInfo(vpn = false, cellular = false, other = true)
    private val vpn = NetInfo(vpn = true, cellular = false, other = false)

    @Test fun withoutVpn() {
        assertEquals(Link.NONE, Links.of(null, emptyList()))
        assertEquals(Link.CELLULAR, Links.of(cell, listOf(cell, wifi))) // Wi-Fi without internet: Android stays on mobile data
        assertEquals(Link.OTHER, Links.of(wifi, listOf(cell, wifi)))
        assertEquals(Link.OTHER, Links.of(NetInfo(false, false, false), emptyList()))
    }

    @Test fun ownVpnShowsTheNetworkBelow() {
        assertEquals(Link.CELLULAR, Links.of(vpn.copy(cellular = true), listOf(cell)))
        assertEquals(Link.OTHER, Links.of(vpn.copy(other = true), listOf(cell, wifi)))
    }

    @Test fun ownVpnWithoutTransportsOnAndroid8() {
        assertEquals(Link.CELLULAR, Links.of(vpn, listOf(cell)))
        assertEquals(Link.OTHER, Links.of(vpn, listOf(cell, wifi)))
        assertEquals(Link.CELLULAR, Links.of(vpn, listOf(cell, wifi.copy(validated = false))))
        assertEquals(Link.OTHER, Links.of(vpn, listOf(wifi.copy(validated = false))))
        assertEquals(Link.NONE, Links.of(vpn, emptyList()))
    }
}

class PeriodsTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun r(a: String, b: String) = DayRange(d(a), d(b))

    @Test fun cycle() {
        assertEquals(d("2026-12-15"), Periods.cycleStart(d("2026-12-15"), 15))
        assertEquals(d("2026-11-15"), Periods.cycleStart(d("2026-12-14"), 15))
        assertEquals(d("2025-12-20"), Periods.cycleStart(d("2026-01-03"), 20))
    }

    @Test fun cycleDay31UsesLastDayOfShortMonths() {
        assertEquals(d("2026-02-28"), Periods.cycleStart(d("2026-02-28"), 31))
        assertEquals(d("2026-01-31"), Periods.cycleStart(d("2026-02-27"), 31))
        assertEquals(r("2026-02-28", "2026-03-31"), Periods.range(Period.CYCLE, d("2026-03-30"), 31))
        assertEquals(r("2026-01-31", "2026-02-28"), Periods.range(Period.CYCLE, d("2026-03-30"), 31, 1))
        assertEquals(d("2028-02-29"), Periods.cycleStart(d("2028-03-01"), 30))
    }

    @Test fun cyclesHaveNoGapsOrOverlaps() {
        for (day in 1..31) for (back in 0..24) {
            val a = Periods.range(Period.CYCLE, d("2028-03-30"), day, back)
            val b = Periods.range(Period.CYCLE, d("2028-03-30"), day, back + 1)
            assertEquals("day $day back $back", a.from, b.toExclusive)
        }
    }

    @Test fun otherPeriods() {
        val t = d("2026-12-27")
        assertEquals(r("2026-12-27", "2026-12-28"), Periods.range(Period.TODAY, t, 1))
        assertEquals(r("2026-12-21", "2026-12-28"), Periods.range(Period.WEEK, t, 1))
        assertEquals(r("2026-12-14", "2026-12-21"), Periods.range(Period.WEEK, t, 1, 1))
        assertEquals(r("2026-12-01", "2027-01-01"), Periods.range(Period.MONTH, t, 1))
        assertEquals(r("2026-02-01", "2026-03-01"), Periods.range(Period.MONTH, d("2026-03-31"), 1, 1))
        assertEquals(7, Periods.range(Period.WEEK, t, 1).days.size)
    }

    @Test fun dailySplitsByLocalDayAndFillsGaps() {
        val z = ZoneId.of("Africa/Lagos")
        val range = r("2026-12-01", "2026-12-04")
        val s = range.startMs(z)
        val h = 3_600_000L
        val out = Periods.daily(
            listOf(RawBucket(1, false, 5, 1, s), RawBucket(1, false, 5, 1, s + 23 * h), RawBucket(1, false, 7, 0, s + 48 * h), RawBucket(1, false, 99, 0, s - h)),
            range, z,
        )
        assertEquals(listOf(12L, 0L, 7L), out.map { it.second.total })
    }
}

class AggregateTest {
    @Test fun mergesStatesAndSandbox() {
        val m = Aggregate.byUid(listOf(RawBucket(10005, true, 10, 1), RawBucket(10005, false, 20, 2), RawBucket(20005, false, 5, 0)))
        assertEquals(mapOf(10005 to Usage(10, 1, 25, 2)), m)
        val u = m.getValue(10005)
        assertEquals(35, u.rx); assertEquals(3, u.tx); assertEquals(11, u.foreground); assertEquals(27, u.background); assertEquals(38, u.total)
    }

    @Test fun rowsKeepEveryByte() {
        val g = Plan.group(listOf(InstalledApp("a", 10005, "A", false, true))).associateBy { it.uid }
        val by = mapOf(
            10005 to Usage(rxFg = 1), Aggregate.UID_REMOVED to Usage(rxFg = 2), Aggregate.UID_TETHERING to Usage(rxFg = 400),
            0 to Usage(rxFg = 8), 1000 to Usage(rxFg = 16), 1_010_005 to Usage(rxFg = 32), 10_077 to Usage(rxFg = 64), 10_078 to Usage(),
        )
        val rows = Aggregate.rows(by, g, 0)
        assertEquals(Aggregate.sum(by.values), Aggregate.sum(rows.map { it.usage }))
        fun of(k: RowKind) = rows.single { it.kind == k }.usage.total
        assertEquals(RowKind.TETHERING, rows.first().kind)
        assertEquals(24, of(RowKind.SYSTEM)); assertEquals(66, of(RowKind.REMOVED)); assertEquals(32, of(RowKind.OTHER_USER)); assertEquals(1, of(RowKind.APP))
        assertEquals(rows.size, rows.map { it.uid }.toSet().size)
    }
}

class FormatTest {
    private fun b(n: Long) = Format.bytes(n, Locale.US)

    @Test fun bytes() {
        assertEquals("0 B", b(0)); assertEquals("0 B", b(-5)); assertEquals("999 B", b(999)); assertEquals("1.00 kB", b(1000))
        assertEquals("1.23 MB", b(1_234_567)); assertEquals("12.3 MB", b(12_345_678)); assertEquals("123 MB", b(123_456_789))
        assertEquals("10.0 kB", b(9_999)); assertEquals("100 kB", b(99_960)); assertEquals("1.00 MB", b(999_600)); assertEquals("5.00 GB", b(5_000_000_000))
        assertEquals("1,50 kB", Format.bytes(1500, Locale.GERMANY))
    }

    @Test fun remaining() {
        assertEquals("1 min", Format.remaining(1)); assertEquals("15 min", Format.remaining(900_000))
        assertEquals("1 h", Format.remaining(3_600_000)); assertEquals("1 h 5 min", Format.remaining(3_900_000))
    }

    @Test fun parse() {
        assertEquals(1_500_000_000L, Format.parseSize("1,5", true)); assertEquals(200_000_000L, Format.parseSize(" 200 ", false))
        for (bad in listOf("", "x", "0", "-1", "NaN")) assertNull(bad, Format.parseSize(bad, true))
    }

    @Test fun niceMax() {
        assertEquals(1, Format.niceMax(0)); assertEquals(200, Format.niceMax(150)); assertEquals(500, Format.niceMax(201))
        assertEquals(1000, Format.niceMax(501)); assertEquals(1000, Format.niceMax(1000))
    }
}
