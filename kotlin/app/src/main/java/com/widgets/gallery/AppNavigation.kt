package com.widgets.gallery

internal enum class AppPage { Home, Dashboard, History, Widgets, Preview, WidgetSettings, FeatureSettings, Settings }

internal data class PageLocation(
    val page: AppPage,
    val feature: String,
    val scrollY: Int = 0,
    val historyRange: Int = 7,
    val dayOffset: Int = 0,
)

// Every push stores the actual page state so Up and Back return to the same place.
internal class PageHistory(saved: List<PageLocation> = emptyList()) {
    private val trail = saved.toMutableList()
    val entries: List<PageLocation> get() = trail.toList()
    val parent: PageLocation? get() = trail.lastOrNull()
    fun push(location: PageLocation) { trail.add(location) }
    fun pop(): PageLocation? = if (trail.isEmpty()) null else trail.removeAt(trail.lastIndex)
    fun clear() = trail.clear()
}
