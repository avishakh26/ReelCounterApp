package com.reelcounter.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EngagementTest {
    @Test
    fun `comments are trimmed`() = assertEquals("Nice one", normalizeComment("  Nice one \n"))

    @Test
    fun `blank comments are refused`() {
        assertNull(normalizeComment(""))
        assertNull(normalizeComment("   \n\t"))
    }

    @Test
    fun `comments over the limit are refused and the limit itself is allowed`() {
        assertEquals(1000, normalizeComment("x".repeat(1000))?.length)
        assertNull(normalizeComment("x".repeat(1001)))
    }

    @Test
    fun `padding does not count against the limit`() {
        assertEquals(1000, normalizeComment(" " + "x".repeat(1000) + " ")?.length)
    }
}
