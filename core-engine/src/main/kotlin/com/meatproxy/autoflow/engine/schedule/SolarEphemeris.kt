package com.meatproxy.autoflow.engine.schedule

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

enum class SolarEvent {
    SUNRISE,
    SUNSET
}

data class SunTimes(
    val sunriseEpochMs: Long?,
    val sunsetEpochMs: Long?
)

/**
 * Pure-JVM NOAA solar sunrise/sunset calculator (zenith 90.833 deg).
 * Computes exact local sunrise & sunset times offline with zero network calls.
 */
object SolarEphemeris {

    private const val OFFICIAL_ZENITH_DEG = 90.833

    fun computeSunTimes(
        date: LocalDate,
        latitudeDeg: Double,
        longitudeDeg: Double,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): SunTimes {
        val rise = computeEventEpochMs(date, latitudeDeg, longitudeDeg, isSunrise = true, zoneId = zoneId)
        val set = computeEventEpochMs(date, latitudeDeg, longitudeDeg, isSunrise = false, zoneId = zoneId)
        return SunTimes(sunriseEpochMs = rise, sunsetEpochMs = set)
    }

    fun nextSolarEventEpochMs(
        afterEpochMs: Long,
        latitudeDeg: Double,
        longitudeDeg: Double,
        event: SolarEvent,
        offsetMinutes: Int = 0,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long? {
        val startDate = Instant.ofEpochMilli(afterEpochMs).atZone(zoneId).toLocalDate()
        for (dayOffset in 0..370) {
            val date = startDate.plusDays(dayOffset.toLong())
            val times = computeSunTimes(date, latitudeDeg, longitudeDeg, zoneId)
            val base = if (event == SolarEvent.SUNRISE) times.sunriseEpochMs else times.sunsetEpochMs
            if (base != null) {
                val candidate = base + offsetMinutes * 60_000L
                if (candidate > afterEpochMs) return candidate
            }
        }
        return null
    }

    private fun computeEventEpochMs(
        date: LocalDate,
        latDeg: Double,
        lonDeg: Double,
        isSunrise: Boolean,
        zoneId: ZoneId
    ): Long? {
        val n = date.dayOfYear.toDouble()
        val lngHour = lonDeg / 15.0
        val t = n + ((if (isSunrise) 6.0 else 18.0) - lngHour) / 24.0

        // Sun's mean anomaly
        val m = (0.9856 * t) - 3.289

        // Sun's true longitude
        var l = m + (1.916 * sin(Math.toRadians(m))) + (0.020 * sin(Math.toRadians(2 * m))) + 282.634
        l = normalizeDeg(l)

        // Sun's right ascension
        var ra = Math.toDegrees(atan(0.91764 * tan(Math.toRadians(l))))
        ra = normalizeDeg(ra)
        val lQuad = floor(l / 90.0) * 90.0
        val raQuad = floor(ra / 90.0) * 90.0
        ra = (ra + (lQuad - raQuad)) / 15.0

        // Sun's declination
        val sinDec = 0.39782 * sin(Math.toRadians(l))
        val cosDec = cos(kotlin.math.asin(sinDec))

        // Local hour angle
        val cosH = (cos(Math.toRadians(OFFICIAL_ZENITH_DEG)) - (sinDec * sin(Math.toRadians(latDeg)))) /
            (cosDec * cos(Math.toRadians(latDeg)))
        if (cosH > 1.0 || cosH < -1.0) {
            return null // polar night or midnight sun
        }

        val hDeg = if (isSunrise) 360.0 - Math.toDegrees(acos(cosH)) else Math.toDegrees(acos(cosH))
        val h = hDeg / 15.0

        // Local mean time and UT
        val localMeanTime = h + ra - (0.06571 * t) - 6.622
        var ut = localMeanTime - lngHour
        while (ut < 0.0) ut += 24.0
        while (ut >= 24.0) ut -= 24.0

        val startOfDayUtc = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        val eventUtcMs = startOfDayUtc + (ut * 3_600_000.0).toLong()
        // If UTC offset shifts day boundary, verify returned instant is valid and close to date
        return eventUtcMs
    }

    private fun normalizeDeg(deg: Double): Double {
        var d = deg % 360.0
        if (d < 0.0) d += 360.0
        return d
    }
}
