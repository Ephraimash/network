package com.network.app.guard.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class Period { TODAY, WEEK, MONTH, CYCLE }

/** Whole days, [from] to [toExclusive]. */
data class DayRange(val from: LocalDate, val toExclusive: LocalDate) {
    val days: List<LocalDate> get() = generateSequence(from) { it.plusDays(1) }.takeWhile { it < toExclusive }.toList()
    fun startMs(z: ZoneId): Long = from.atStartOfDay(z).toInstant().toEpochMilli()
    fun endMs(z: ZoneId): Long = toExclusive.atStartOfDay(z).toInstant().toEpochMilli()
}

object Periods {
    /** The billing day in this month; day 31 means the last day in shorter months. */
    private fun billingDay(month: LocalDate, day: Int): LocalDate = month.withDayOfMonth(day.coerceIn(1, month.lengthOfMonth()))

    fun cycleStart(today: LocalDate, day: Int): LocalDate {
        val here = billingDay(today, day)
        return if (!today.isBefore(here)) here else billingDay(today.withDayOfMonth(1).minusMonths(1), day)
    }

    fun nextCycleStart(start: LocalDate, day: Int): LocalDate = billingDay(start.withDayOfMonth(1).plusMonths(1), day)

    /** [back] = 0 is the current period, 1 the one before, and so on. The current one runs to the end of its last day. */
    fun range(p: Period, today: LocalDate, billingDay: Int, back: Int = 0): DayRange = when (p) {
        Period.TODAY -> today.minusDays(back.toLong()).let { DayRange(it, it.plusDays(1)) }
        Period.WEEK -> today.plusDays(1).minusDays(7L * back).let { DayRange(it.minusDays(7), it) }
        Period.MONTH -> today.withDayOfMonth(1).minusMonths(back.toLong()).let { DayRange(it, it.plusMonths(1)) }
        Period.CYCLE -> {
            var s = cycleStart(today, billingDay)
            repeat(back) { s = cycleStart(s.minusDays(1), billingDay) }
            DayRange(s, nextCycleStart(s, billingDay))
        }
    }

    fun dayOf(ms: Long, z: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(z).toLocalDate()

    /** Buckets to per-day totals, with a zero for every day without data. */
    fun daily(buckets: List<RawBucket>, r: DayRange, z: ZoneId): List<Pair<LocalDate, Usage>> {
        val by = buckets.groupBy { dayOf(it.startMs, z) }
        return r.days.map { d -> d to Aggregate.sum(by[d].orEmpty().map { b -> Usage(rxBg = b.rx, txBg = b.tx) }) }
    }
}
