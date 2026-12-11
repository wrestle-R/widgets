package com.widgets.gallery

import org.junit.Assert.*
import org.junit.Test

class AppNavigationTest {
    @Test fun returnsThroughTheActualPagesWithHistoryAndScrollIntact() {
        val trail = PageHistory()
        val home = PageLocation(AppPage.Home, "Unlocks", scrollY = 160)
        val feature = PageLocation(AppPage.Dashboard, "Sleep", scrollY = 80)
        val history = PageLocation(AppPage.History, "Sleep", scrollY = 120, historyRange = 30, dayOffset = 9)
        trail.push(home)
        trail.push(feature)
        trail.push(history)
        assertEquals(history, trail.pop())
        assertEquals(feature, trail.pop())
        assertEquals(home, trail.pop())
        assertNull(trail.pop())
    }

    @Test fun recreationPreservesParentsAndExternalEntryHasNoInventedBackDestination() {
        val saved = PageHistory()
        assertNull(saved.parent)
        saved.push(PageLocation(AppPage.Home, "Unlocks", scrollY = 80))
        saved.push(PageLocation(AppPage.Widgets, "Unlocks", scrollY = 200))
        val restored = PageHistory(saved.entries)
        assertEquals(AppPage.Widgets, restored.pop()?.page)
        assertEquals(80, restored.pop()?.scrollY)
        restored.clear()
        assertNull(restored.parent)
    }
    @Test fun escapingWidgetModeSurvivesRecreationWithTheOriginalLaunchIntent() {
        val opened = resolveEntryMode(null, launcherConfig = false, widgetEdit = true)
        assertEquals(AppEntryMode.Widget, opened)
        val savedAfterEscape = AppEntryMode.App.name
        assertEquals(AppEntryMode.App, resolveEntryMode(savedAfterEscape, launcherConfig = false, widgetEdit = true))
        assertEquals(AppEntryMode.LauncherConfig, resolveEntryMode(null, launcherConfig = true, widgetEdit = false))
        assertEquals(AppEntryMode.App, resolveEntryMode(null, launcherConfig = false, widgetEdit = false))
    }
}
