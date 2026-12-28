package com.meatproxy.autoflow.engine.schedule

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure-JVM 5-field cron expression parser and next-occurrence calculator:
 * `minute hour dayOfMonth month dayOfWeek`
 *
 * Supports `*`, step values (`0-59/step`), `a-b`, `a-b/step`, comma lists, `JAN-DEC`, and `SUN-SAT` (0 or 7 = Sunday).
 */
class CronExpression private constructor(
    val raw: String,
    private val minutes: BooleanArray,     // 0..59
    private val hours: BooleanArray,       // 0..23
    private val daysOfMonth: BooleanArray, // 1..31
    private val months: BooleanArray,      // 1..12
    private val daysOfWeek: BooleanArray,  // 0..6 (0 = Sunday .. 6 = Saturday)
    private val domWildcard: Boolean,
    private val dowWildcard: Boolean
) {
    /**
     * Computes the earliest epoch millisecond strictly after [afterEpochMs] that satisfies this cron,
     * searching up to 4 years ahead. Returns `null` if no match exists (e.g. Feb 31).
     */
    fun nextFireEpochMs(afterEpochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long? {
        var dt: ZonedDateTime = Instant.ofEpochMilli(afterEpochMs)
            .atZone(zoneId)
            .withSecond(0)
            .withNano(0)
            .plusMinutes(1)

        val maxYear = dt.year + 4
        while (dt.year <= maxYear) {
            if (!months[dt.monthValue]) {
                dt = dt.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0)
                continue
            }
            if (!matchesDay(dt)) {
                dt = dt.plusDays(1).withHour(0).withMinute(0)
                continue
            }
            if (!hours[dt.hour]) {
                dt = dt.plusHours(1).withMinute(0)
                continue
            }
            if (!minutes[dt.minute]) {
                dt = dt.plusMinutes(1)
                continue
            }
            return dt.toInstant().toEpochMilli()
        }
        return null
    }

    private fun matchesDay(dt: ZonedDateTime): Boolean {
        val domMatch = daysOfMonth[dt.dayOfMonth]
        // java.time DayOfWeek: MONDAY=1 .. SUNDAY=7 -> map SUNDAY to 0
        val dowIndex = if (dt.dayOfWeek.value == 7) 0 else dt.dayOfWeek.value
        val dowMatch = daysOfWeek[dowIndex]
        return when {
            domWildcard && dowWildcard -> true
            domWildcard -> dowMatch
            dowWildcard -> domMatch
            else -> domMatch || dowMatch // standard Vixie cron OR semantics
        }
    }

    companion object {
        private val MONTH_NAMES = mapOf(
            "JAN" to 1, "FEB" to 2, "MAR" to 3, "APR" to 4, "MAY" to 5, "JUN" to 6,
            "JUL" to 7, "AUG" to 8, "SEP" to 9, "OCT" to 10, "NOV" to 11, "DEC" to 12
        )
        private val DOW_NAMES = mapOf(
            "SUN" to 0, "MON" to 1, "TUE" to 2, "WED" to 3, "THU" to 4, "FRI" to 5, "SAT" to 6
        )

        fun parse(expression: String): CronExpression {
            val trimmed = expression.trim()
            val parts = trimmed.split(Regex("\\s+"))
            require(parts.size == 5) {
                "Cron expression must have 5 fields (min hour dom mon dow), got ${parts.size}: '$expression'"
            }
            val minutes = parseField(parts[0], 0, 59, emptyMap(), allowSevenAsZero = false)
            val hours = parseField(parts[1], 0, 23, emptyMap(), allowSevenAsZero = false)
            val dom = parseField(parts[2], 1, 31, emptyMap(), allowSevenAsZero = false)
            val months = parseField(parts[3], 1, 12, MONTH_NAMES, allowSevenAsZero = false)
            val dow = parseField(parts[4], 0, 6, DOW_NAMES, allowSevenAsZero = true)

            return CronExpression(
                raw = trimmed,
                minutes = minutes,
                hours = hours,
                daysOfMonth = dom,
                months = months,
                daysOfWeek = dow,
                domWildcard = parts[2] == "*",
                dowWildcard = parts[4] == "*"
            )
        }

        private fun parseField(
            field: String,
            min: Int,
            max: Int,
            names: Map<String, Int>,
            allowSevenAsZero: Boolean
        ): BooleanArray {
            val result = BooleanArray(max + 1)
            for (part in field.uppercase().split(',')) {
                val p = part.trim()
                require(p.isNotEmpty()) { "Empty token in cron field '$field'" }

                val slashIdx = p.indexOf('/')
                val rangePart = if (slashIdx >= 0) p.substring(0, slashIdx) else p
                val step = if (slashIdx >= 0) {
                    p.substring(slashIdx + 1).toIntOrNull()?.takeIf { it > 0 }
                        ?: throw IllegalArgumentException("Invalid step in cron field '$field'")
                } else {
                    1
                }

                val (start, end) = when {
                    rangePart == "*" -> min to max
                    rangePart.contains('-') -> {
                        val bounds = rangePart.split('-', limit = 2)
                        val a = parseValue(bounds[0], min, max, names, allowSevenAsZero)
                        val b = parseValue(bounds[1], min, max, names, allowSevenAsZero)
                        require(a <= b) { "Inverted range in cron field '$field'" }
                        a to b
                    }
                    else -> {
                        val v = parseValue(rangePart, min, max, names, allowSevenAsZero)
                        if (slashIdx >= 0) v to max else v to v
                    }
                }

                var i = start
                while (i <= end) {
                    result[i] = true
                    i += step
                }
            }
            return result
        }

        private fun parseValue(
            token: String,
            min: Int,
            max: Int,
            names: Map<String, Int>,
            allowSevenAsZero: Boolean
        ): Int {
            val numeric = names[token] ?: token.toIntOrNull()
                ?: throw IllegalArgumentException("Invalid cron token '$token'")
            val normalized = if (allowSevenAsZero && numeric == 7) 0 else numeric
            require(normalized in min..max) { "Cron value $numeric out of range $min..$max" }
            return normalized
        }
    }
}
