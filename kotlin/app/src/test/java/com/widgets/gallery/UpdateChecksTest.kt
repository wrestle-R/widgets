package com.widgets.gallery

import android.Manifest
import android.app.NotificationManager
import android.app.job.JobScheduler
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateChecksTest {
    @Test fun deniedPermissionRetainsBannerAndGrantNotifiesOncePerVersion() {
        val app = RuntimeEnvironment.getApplication()
        val notifications = app.getSystemService(NotificationManager::class.java)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        UpdateChecks.record(app, "v9.1.0")
        assertEquals("v9.1.0", UpdateChecks.pending(app))
        assertEquals(0, notifications.activeNotifications.size)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        UpdateChecks.notifyIfNeeded(app)
        assertEquals(1, notifications.activeNotifications.size)
        notifications.cancelAll()
        UpdateChecks.record(app, "v9.1.0")
        assertEquals(0, notifications.activeNotifications.size)
        UpdateChecks.record(app, "v9.2.0")
        assertEquals(1, notifications.activeNotifications.size)
        UpdateChecks.record(app, null)
        assertNull(UpdateChecks.pending(app))
        assertEquals(0, notifications.activeNotifications.size)
        repeat(2) { UpdateChecks.schedule(app) }
        val jobs = app.getSystemService(JobScheduler::class.java).allPendingJobs
        assertEquals(1, jobs.count { it.isPeriodic && it.service.className == UpdateCheckJob::class.java.name })
    }
}
