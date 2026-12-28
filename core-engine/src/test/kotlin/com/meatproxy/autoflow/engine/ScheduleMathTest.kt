package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.schedule.CronExpression
import com.meatproxy.autoflow.engine.schedule.SolarEphemeris
import com.meatproxy.autoflow.engine.schedule.SolarEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

class ScheduleMathTest {

    @Test
    fun `cron expression computes weekday 9am next firing accurately`() {
        val cron = CronExpression.parse("0 9 * * MON-FRI")
        // Friday 2026-12-25 10:30 UTC -> next should be Monday 2026-12-28 09:00 UTC
        val friday = ZonedDateTime.of(2026, 12, 25, 10, 30, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val next = cron.nextFireEpochMs(friday, ZoneOffset.UTC)
        assertNotNull(next)
        val dt = Instant.ofEpochMilli(next!!).atZone(ZoneOffset.UTC)
        assertEquals(2026, dt.year)
        assertEquals(12, dt.monthValue)
        assertEquals(28, dt.dayOfMonth)
        assertEquals(9, dt.hour)
        assertEquals(0, dt.minute)
    }

    @Test
    fun `cron step syntax and invalid expression validation`() {
        val cron = CronExpression.parse("*/15 * * * *")
        val t0 = ZonedDateTime.of(2026, 6, 1, 12, 2, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val next = Instant.ofEpochMilli(cron.nextFireEpochMs(t0, ZoneOffset.UTC)!!).atZone(ZoneOffset.UTC)
        assertEquals(15, next.minute)

        val impossible = CronExpression.parse("0 0 31 2 *")
        assertNull(impossible.nextFireEpochMs(t0, ZoneOffset.UTC))

        assertThrows(IllegalArgumentException::class.java) { CronExpression.parse("bad cron") }
    }

    @Test
    fun `solar ephemeris computes plausible sunrise and sunset for Prague`() {
        val date = LocalDate.of(2026, 6, 21) // summer solstice
        val times = SolarEphemeris.computeSunTimes(date, 50.0755, 14.4378, ZoneOffset.UTC)
        assertNotNull(times.sunriseEpochMs)
        assertNotNull(times.sunsetEpochMs)
        assertTrue(times.sunriseEpochMs!! < times.sunsetEpochMs!!)
        val riseHour = Instant.ofEpochMilli(times.sunriseEpochMs).atZone(ZoneOffset.UTC).hour
        val setHour = Instant.ofEpochMilli(times.sunsetEpochMs).atZone(ZoneOffset.UTC).hour
        assertTrue(riseHour in 2..4, "Expected Prague summer sunrise ~02:50 UTC, got hour $riseHour")
        assertTrue(setHour in 18..20, "Expected Prague summer sunset ~19:15 UTC, got hour $setHour")

        val nextSet = SolarEphemeris.nextSolarEventEpochMs(
            afterEpochMs = times.sunsetEpochMs,
            latitudeDeg = 50.0755,
            longitudeDeg = 14.4378,
            event = SolarEvent.SUNSET,
            offsetMinutes = -15,
            zoneId = ZoneOffset.UTC
        )
        assertNotNull(nextSet)
        assertTrue(nextSet!! > times.sunsetEpochMs)
    }
}
