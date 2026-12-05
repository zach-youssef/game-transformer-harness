package io.github.zoeyyoussef.gth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RewindLengthTest {
    @Test
    fun acceptsZeroToTheMaximumOnly() {
        assertEquals(0f, RewindLength.parse("0"))
        assertEquals(2.5f, RewindLength.parse(" 2.5 "))
        assertEquals(RewindLength.MAX_SECONDS, RewindLength.parse("600"))
        for (bad in listOf("", "-1", "600.5", "NaN", "Infinity", "ten")) {
            assertNull(bad, RewindLength.parse(bad))
        }
    }

    @Test
    fun describesWholeAndFractionalSeconds() {
        assertEquals("no rewinds", RewindLength.describe(0f))
        assertEquals("5 s", RewindLength.describe(5f))
        assertEquals("2.5 s", RewindLength.describe(2.5f))
    }
}
