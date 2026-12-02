package com.pasq96.headunit.radio

/** Typed-frequency parsing for the numeric keypad. Valid ranges match the tuner ruler (FM 87.5-108 MHz, AM 522-1710 kHz). */
object FreqInput {
    private val FM = 87_500..108_000
    private val AM = 522..1_710

    /**
     * kHz for what the user typed, or null when it is no valid FM/AM frequency. A dot means MHz ("97.5"); bare digits
     * are read as FM ("975", "9750") or AM kHz ("1008"), and [preferAm] decides which wins when both are valid.
     */
    fun parse(text: String, preferAm: Boolean): Int? {
        val t = text.trim().replace(',', '.')
        val d = t.toDoubleOrNull() ?: return null
        val candidates = if (t.contains('.')) listOf(Math.round(d * 1000).toInt()) else {
            val i = d.toInt()
            val fm = when (i) { in 76..108 -> i * 1000; in 760..1_080 -> i * 100; in 7_600..10_800 -> i * 10; else -> -1 }
            if (preferAm) listOf(i, fm) else listOf(fm, i)
        }
        return candidates.firstOrNull { it in FM || it in AM }
    }
}
