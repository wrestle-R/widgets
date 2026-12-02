package com.widgets.gallery

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdatesTest {
    @Test fun recognizesNewerStableVersions() {
        assertTrue(AppUpdates.isNewer("v0.0.10", "0.0.9"))
        assertTrue(AppUpdates.isNewer("v1.0.0", "0.99.99"))
    }

    @Test fun rejectsCurrentOlderAndInvalidVersions() {
        assertFalse(AppUpdates.isNewer("v0.0.6", "0.0.6"))
        assertFalse(AppUpdates.isNewer("v0.0.5", "0.0.6"))
        assertFalse(AppUpdates.isNewer("v0.0.7-beta", "0.0.6"))
        assertFalse(AppUpdates.isNewer("v0.0.9999999999", "0.0.6"))
    }
}
