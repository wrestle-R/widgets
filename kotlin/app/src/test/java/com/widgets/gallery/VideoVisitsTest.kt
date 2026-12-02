package com.widgets.gallery

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoVisitsTest {
    @Test
    fun pageThenCaptionCountsOneVisitPerPage() {
        val visits = VideoVisits()
        assertEquals(3, listOf(
            0 to "First", 1 to "First", null to "Second",
            1 to "Second", 2 to "Second", null to "Third",
        ).count { (page, caption) -> visits.observe(page, caption) })
    }

    @Test
    fun captionThenPageAndIdenticalCaptionsCountOneVisitPerPage() {
        val visits = VideoVisits()
        assertEquals(4, listOf(
            null to "First", 0 to "First", null to "Second",
            1 to "Second", 2 to "Second", 1 to "Second",
        ).count { (page, caption) -> visits.observe(page, caption) })
    }

    @Test
    fun captionOnlyViewerCountsChangesAndStartsFreshOnReset() {
        val visits = VideoVisits()
        assertEquals(2, listOf(null, "First", "First", null, "Second", "Second")
            .count { visits.observe(null, it) })
        visits.reset()
        assertEquals(1, listOf(null, "Second", "Second").count { visits.observe(null, it) })
    }

    @Test
    fun captionlessPagesCountAndDuplicateEventsDoNot() {
        val visits = VideoVisits()
        assertEquals(3, listOf(null, 0, 0, 1, 1, null, 2, 2).count { visits.observe(it, null) })
    }
}
