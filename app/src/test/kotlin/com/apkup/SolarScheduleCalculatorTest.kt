package com.apkup

import com.apkup.util.SolarScheduleCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.TimeZone

class SolarScheduleCalculatorTest {

    private val utcZone = TimeZone.getTimeZone("UTC")
    private val berlinZone = TimeZone.getTimeZone("Europe/Berlin")

    private fun epochAtUtc(hour: Int, minute: Int, second: Int = 0): Long =
        ZonedDateTime.of(2026, 6, 15, hour, minute, second, 0, ZoneId.of("UTC"))
            .toInstant()
            .toEpochMilli()

    @Test
    fun `millisUntilNextTransition handles custom midnight-crossing window without skipping sunset or next-day sunset`() {
        // Custom wrap-around window: sunrise = 22:00 (1320m), sunset = 06:00 (360m)
        val sunrise = 22 * 60
        val sunset = 6 * 60

        // 1. At 01:00 UTC -> next transition MUST be 06:00 today (5 hours = 18_000_000 ms), NOT 22:00!
        val at0100 = SolarScheduleCalculator.millisUntilNextTransition(
            customSunriseMinutes = sunrise,
            customSunsetMinutes = sunset,
            timeZone = utcZone,
            epochMillis = epochAtUtc(1, 0, 0)
        )
        assertEquals(5L * 3600_000L, at0100)

        // 2. At 12:00 UTC -> next transition is 22:00 today (10 hours = 36_000_000 ms)
        val at1200 = SolarScheduleCalculator.millisUntilNextTransition(
            customSunriseMinutes = sunrise,
            customSunsetMinutes = sunset,
            timeZone = utcZone,
            epochMillis = epochAtUtc(12, 0, 0)
        )
        assertEquals(10L * 3600_000L, at1200)

        // 3. At 23:00 UTC (after both 06:00 and 22:00) -> next transition MUST be 06:00 tomorrow (7 hours = 25_200_000 ms)!
        val at2300 = SolarScheduleCalculator.millisUntilNextTransition(
            customSunriseMinutes = sunrise,
            customSunsetMinutes = sunset,
            timeZone = utcZone,
            epochMillis = epochAtUtc(23, 0, 0)
        )
        assertEquals(7L * 3600_000L, at2300)
    }

    @Test
    fun `millisUntilNextTransition and isDarkAt handle standard daytime windows, exact transition boundaries, and submodes`() {
        val sunrise = 7 * 60
        val sunset = 19 * 60

        // Standard daytime transitions
        assertEquals(
            2L * 3600_000L,
            SolarScheduleCalculator.millisUntilNextTransition(sunrise, sunset, utcZone, epochAtUtc(5, 0))
        )
        // Exact sunrise boundary (07:00:00) -> strictly greater -> picks sunset (19:00:00 = 12 hours)
        assertEquals(
            12L * 3600_000L,
            SolarScheduleCalculator.millisUntilNextTransition(sunrise, sunset, utcZone, epochAtUtc(7, 0, 0))
        )
        // After sunset (21:00:00) -> next day sunrise (07:00:00 = 10 hours)
        assertEquals(
            10L * 3600_000L,
            SolarScheduleCalculator.millisUntilNextTransition(sunrise, sunset, utcZone, epochAtUtc(21, 0, 0))
        )

        // Explicit AAA submode overrides
        assertFalse(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_LIGHT_AAA, sunrise, sunset, utcZone, epochAtUtc(2, 0)))
        assertTrue(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_DARK_AAA, sunrise, sunset, utcZone, epochAtUtc(12, 0)))

        // Auto-sun standard window
        assertTrue(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, sunrise, sunset, utcZone, epochAtUtc(6, 59)))
        assertFalse(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, sunrise, sunset, utcZone, epochAtUtc(7, 0)))
        assertTrue(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, sunrise, sunset, utcZone, epochAtUtc(19, 0)))

        // Auto-sun midnight-crossing window (light from 22:00..06:00, dark from 06:00..22:00)
        assertFalse(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, 22 * 60, 6 * 60, utcZone, epochAtUtc(1, 0)))
        assertTrue(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, 22 * 60, 6 * 60, utcZone, epochAtUtc(12, 0)))
        assertFalse(SolarScheduleCalculator.isDarkAt(SolarScheduleCalculator.SUBMODE_AUTO_SUN, 22 * 60, 6 * 60, utcZone, epochAtUtc(23, 0)))
    }

    @Test
    fun `resolveEffectiveWindow falls back to astronomical window on invalid or equal custom times and formats HHmm`() {
        val equalWindow = SolarScheduleCalculator.resolveEffectiveWindow(
            customSunriseMinutes = 480,
            customSunsetMinutes = 480,
            date = LocalDate.of(2026, 6, 21),
            timeZone = berlinZone,
            epochMillis = epochAtUtc(12, 0)
        )
        assertFalse(equalWindow.isCustom)
        assertTrue(equalWindow.sunriseMinutes < equalWindow.sunsetMinutes)

        assertEquals("00:00", SolarScheduleCalculator.formatMinutesHHmm(0))
        assertEquals("07:35", SolarScheduleCalculator.formatMinutesHHmm(7 * 60 + 35))
        assertEquals("23:59", SolarScheduleCalculator.formatMinutesHHmm(-1))
    }
}
