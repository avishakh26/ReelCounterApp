package com.reelcounter.core.ui.metric

import com.reelcounter.core.model.DailyPlatformActivity
import com.reelcounter.core.model.Platform
import com.reelcounter.core.model.PlatformMetric
import com.reelcounter.core.model.UnavailableReason
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class DaySummaryTest {

    private val day = LocalDate.parse("2026-10-28")
    private fun on(metric: PlatformMetric, id: String = "tiktok") = DailyPlatformActivity(Platform(id, id), day, metric)

    @Test
    fun `no platforms means no data, not zero`() {
        val summary = emptyList<DailyPlatformActivity>().summarize(day)
        assertNull(summary.count)
        assertNull(summary.countLow)
        assertNull(summary.countHigh)
        assertNull(summary.appTime)
        assertFalse(summary.hasData)
        assertFalse(summary.isEstimate)
    }

    @Test
    fun `unavailable platforms are skipped`() {
        val summary = listOf(on(PlatformMetric.Unavailable(UnavailableReason.APP_NOT_INSTALLED))).summarize(day)
        assertFalse(summary.hasData)
    }

    @Test
    fun `app time alone has data but no count`() {
        val summary = listOf(on(PlatformMetric.DurationOnly(15.minutes))).summarize(day)
        assertNull(summary.count)
        assertEquals(15.minutes, summary.appTime)
        assertTrue(summary.hasData)
    }

    @Test
    fun `estimates add up their ranges and are marked as estimates`() {
        val summary = listOf(
            on(PlatformMetric.Estimated(10.minutes, count = 30, low = 20, high = 40), "tiktok"),
            on(PlatformMetric.Estimated(5.minutes, count = 10, low = 5, high = 15), "instagram"),
        ).summarize(day)
        assertEquals(40, summary.count)
        assertEquals(25, summary.countLow)
        assertEquals(55, summary.countHigh)
        assertEquals(15.minutes, summary.appTime)
        assertTrue(summary.isEstimate)
    }

    @Test
    fun `counted and verified figures are exact and mix with estimates`() {
        val summary = listOf(
            on(PlatformMetric.Counted(count = 12, appTime = 6.minutes), "youtube"),
            on(PlatformMetric.Verified(count = 8, verifiedThrough = day), "facebook"),
            on(PlatformMetric.Estimated(4.minutes, count = 10, low = 8, high = 12), "tiktok"),
        ).summarize(day)
        assertEquals(30, summary.count)
        assertEquals(28, summary.countLow)
        assertEquals(32, summary.countHigh)
        assertEquals(10.minutes, summary.appTime, "verified without app time adds none")
        assertTrue(summary.isEstimate)
    }

    @Test
    fun `counted only is not an estimate`() {
        val summary = listOf(on(PlatformMetric.Counted(count = 3, appTime = 1.minutes))).summarize(day)
        assertFalse(summary.isEstimate)
        assertEquals(3, summary.countLow)
        assertEquals(3, summary.countHigh)
    }
}
