package com.reelcounter.feature.feed

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimeAgoTest {
    private val now = Instant.parse("2026-12-04T12:00:00Z")
    private fun ago(seconds: Long) = timeAgo(now.minusSeconds(seconds), now)

    @Test
    fun `under a minute and the future are just now`() {
        assertEquals(TimeAgo.JustNow, ago(30))
        assertEquals(TimeAgo.JustNow, ago(-120))
    }

    @Test
    fun `uses the largest whole unit`() {
        assertEquals(TimeAgo.Minutes(5), ago(5 * 60 + 20))
        assertEquals(TimeAgo.Hours(3), ago(3 * 3600 + 100))
        assertEquals(TimeAgo.Days(2), ago(2 * 86400 + 5))
        assertEquals(TimeAgo.Weeks(2), ago(15 * 86400))
        assertEquals(TimeAgo.Older, ago(400L * 86400))
    }

    @Test
    fun `parses server timestamps with offsets and rejects junk`() {
        assertEquals(Instant.parse("2026-12-04T10:00:00Z"), parseInstant("2026-12-04T10:00:00Z"))
        assertEquals(Instant.parse("2026-12-04T10:00:00Z"), parseInstant("2026-12-04T12:00:00+02:00"))
        assertNull(parseInstant("yesterday"))
    }
}
