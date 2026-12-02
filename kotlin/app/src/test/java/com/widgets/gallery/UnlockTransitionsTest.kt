package com.widgets.gallery

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockTransitionsTest {
    @Test
    fun countsOneUnlockPerLockEvenWithRepeatedEvents() {
        val transitions = UnlockTransitions()
        assertTrue(transitions.unlocked())
        repeat(400) { assertFalse(transitions.unlocked()) }
        repeat(3) {
            transitions.locked()
            transitions.locked()
            assertTrue(transitions.unlocked())
            assertFalse(transitions.unlocked())
        }
    }
}
