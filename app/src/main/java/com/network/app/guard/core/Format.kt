package com.network.app.guard.core

import java.util.Locale

/** Sizes with 1000-based units, the way phone companies and Android's own settings count. */
object Format {
    private val units = listOf("B", "kB", "MB", "GB", "TB", "PB")

    fun bytes(n: Long, locale: Locale = Locale.getDefault()): String {
        var v = n.coerceAtLeast(0).toDouble()
        var i = 0
        // 999.5 would print as "1000", so step up a unit there
        while (v >= 999.5 && i < units.lastIndex) { v /= 1000; i++ }
        val digits = when { i == 0 -> 0; v < 9.995 -> 2; v < 99.95 -> 1; else -> 0 }
        return String.format(locale, "%.${digits}f %s", v, units[i])
    }

    fun rate(bytesPerSecond: Long, locale: Locale = Locale.getDefault()) = bytes(bytesPerSecond, locale) + "/s"

    /** "12 min", "1 h 5 min"; rounds up, so a running allowance never shows 0. */
    fun remaining(ms: Long): String {
        val min = ((ms.coerceAtLeast(0) + 59_999) / 60_000).toInt()
        return when { min < 60 -> "$min min"; min % 60 == 0 -> "${min / 60} h"; else -> "${min / 60} h ${min % 60} min" }
    }

    /** Text field to bytes; accepts "1.5" and "1,5". Null if it isn't a positive number. */
    fun parseSize(text: String, gigabytes: Boolean): Long? {
        val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (v.isNaN() || v <= 0 || v > 1_000_000) return null
        return (v * if (gigabytes) 1e9 else 1e6).toLong()
    }

    /** A round number at or above [max] for the top of a chart. */
    fun niceMax(max: Long): Long {
        if (max <= 0) return 1
        var p = 1L
        while (p <= max / 10) p *= 10
        for (m in listOf(1L, 2L, 5L, 10L)) if (p * m >= max) return p * m
        return p * 10
    }
}
