package com.widgets.gallery

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedDayTest {
    private val day = LocalDate.of(2026, 12, 2)
    private val saved = mapOf("day" to day.toString(), "Reels" to 5, "Shorts" to 3, "X" to 2, "Reddit" to 4)

    @Test
    fun combinedTotalMatchesIndividualSourcesIncludingMissingSource() {
        val reading = readFeedDay(saved, day, tracking = true)
        assertEquals(14, reading.countFor(FeedReadings.combined))
        assertEquals(listOf(5, 3, 2, 4, 0), FeedSource.entries.map { reading.countFor(it.design) })
    }

    @Test
    fun nextDayStartsAtZeroWithTrackingOnAndUnavailableWithTrackingOff() {
        val tomorrow = day.plusDays(1)
        assertEquals(0, readFeedDay(saved, tomorrow, tracking = true).count)
        assertNull(readFeedDay(saved, tomorrow, tracking = false).count)
    }

    @Test
    fun pausingTrackingKeepsTheCurrentDaysTotal() {
        assertEquals(14, readFeedDay(saved, day, tracking = false).count)
    }
}
