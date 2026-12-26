package com.widgets.gallery

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.time.LocalDate

internal enum class FeedSource(val app: String, val label: String, val ink: Int) {
    Reels("com.instagram.android", "Reels", 0xffffabd0.toInt()),
    Shorts("com.google.android.youtube", "Shorts", 0xffffb59d.toInt()),
    X("com.twitter.android", "X posts", 0xffb2d6ff.toInt()),
    Reddit("com.reddit.frontpage", "Reddit posts", 0xffffc191.toInt()),
    InstagramPosts("com.instagram.android", "Instagram posts", 0xffc6b7ff.toInt());

    val design get() = Design(name, label, "Today's $label", ink)
}

internal object FeedReadings {
    val combined = Design("feeds", "All feeds", "Items seen today", 0xffdedee8.toInt())
    val designs = listOf(combined) + FeedSource.entries.map { it.design }
    private fun prefs(context: Context) = context.getSharedPreferences("feed_counts", Context.MODE_PRIVATE)

    fun increment(context: Context, source: FeedSource, amount: Int) {
        val prefs = prefs(context)
        val today = LocalDate.now()
        val day = today.toString()
        val previousDay = prefs.getString("day", null)
        val edit = prefs.edit()
        val current = if (previousDay == day) {
            prefs.getInt(source.name, 0)
        } else {
            if (previousDay != null && prefs.contains(FeedSource.Reels.name)) {
                edit.putInt("reels.$previousDay", prefs.getInt(FeedSource.Reels.name, 0))
            }
            FeedSource.entries.forEach { edit.remove(it.name) }
            trimHistoryKeys(prefs.all.keys, today, "reels.").forEach(edit::remove)
            0
        }
        edit.putString("day", day).putInt(source.name, current + amount).apply()
        val ids = WidgetKind.Feed.ids(context)
        if (ids.isNotEmpty()) UnlockRefresh.enqueue(context, ids)
    }

    fun reelHistory(context: Context, today: LocalDate): Map<LocalDate, Int> =
        recordedReels(prefs(context).all, today, FeedCounter.connected)

    fun read(context: Context): Reading {
        return readFeedDay(prefs(context).all, LocalDate.now(), FeedCounter.connected)
    }
}

internal fun recordedReels(saved: Map<String, *>, today: LocalDate, tracking: Boolean): Map<LocalDate, Int> =
    buildMap {
        for (date in historyDates(today, HISTORY_DAYS)) {
            val count = if (saved["day"] == date.toString()) {
                saved[FeedSource.Reels.name] as? Int ?: if (date == today && tracking) 0 else null
            } else {
                saved["reels.$date"] as? Int ?: if (date == today && tracking) 0 else null
            }
            if (count != null) put(date, count)
        }
    }

// Read the date and counters from one snapshot, including during a midnight rollover.
internal fun readFeedDay(saved: Map<String, *>, date: LocalDate, tracking: Boolean): Reading {
    val today = saved["day"] == date.toString()
    val counts = FeedSource.entries.map { if (today) saved[it.name] as? Int ?: 0 else 0 }
    return Reading(if (today || tracking) counts.sum() else null, counts,
        if (tracking) "Today" else "Tracking off", isFeed = true)
}

internal const val TRACKING_STATE_CHANGED = "com.widgets.gallery.TRACKING_STATE_CHANGED"

internal fun trackingStateChanged(context: Context) {
    context.sendBroadcast(Intent(TRACKING_STATE_CHANGED).setPackage(context.packageName))
}

internal fun feedTrackingEnabled(context: Context): Boolean =
    context.getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { it.resolveInfo.serviceInfo.packageName == context.packageName && it.resolveInfo.serviceInfo.name == FeedCounter::class.java.name }

class FeedCounter : AccessibilityService() {
    companion object {
        @Volatile internal var connected = false
            private set

        private val upvotesRegex = Regex(", [0-9,]+ upvotes")
        private val redditPostTitleIds = setOf("post_title", "post_title_text")
        private val reelsPagerIds = setOf("clips_viewer_view_pager")
        private val shortsPagerIds = setOf("reel_recycler", "shorts_recycler")
        private val reelsTitleIds = setOf("clips_video_description")
        private val shortsTitleIds = setOf(
            "shorts_video_title", "reel_video_title", "shorts_title", "reel_title", "shorts_video_description"
        )
    }

    private var source: FeedSource? = null
    private val videos = VideoVisits()
    private var day = LocalDate.now()
    private val seen = LinkedHashSet<Pair<FeedSource, Int>>()

    override fun onServiceConnected() {
        connected = true
        trackingStateChanged(this)
        UnlockRefresh.enqueue(this, WidgetKind.Feed.ids(this))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        trackingStateChanged(this)
        UnlockRefresh.enqueue(this, WidgetKind.Feed.ids(this))
        return super.onUnbind(intent)
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val current = FeedSource.entries.firstOrNull { it.app == event.packageName?.toString() } ?: return
        val root = rootInActiveWindow ?: return
        if (root.packageName != event.packageName) return
        val date = LocalDate.now()
        if (date != day || source != current) {
            videos.reset()
            if (date != day) seen.clear()
            day = date
            source = current
        }
        val nodes = visibleNodes(root)
        if (current == FeedSource.Reels && nodes.any { resource(it) == "feed_tab" && it.isSelected }) {
            val fresh = nodes.count { node ->
                if (resource(node) != "row_feed_profile_header") return@count false
                val description = label(node)?.takeIf { " posted " in it } ?: return@count false
                seen.add(FeedSource.InstagramPosts to description.hashCode())
            }
            trimSeen()
            if (fresh > 0) FeedReadings.increment(this, FeedSource.InstagramPosts, fresh)
            videos.reset()
            return
        }
        if (current == FeedSource.X || current == FeedSource.Reddit) {
            val timeline = nodes.firstOrNull {
                val id = resource(it)
                if (current == FeedSource.X) id == "timeline" || id.startsWith("home_timeline") || id.startsWith("timeline_recycler") || id == "scaffold_home_tabbed"
                else id == "feed_lazy_column" || id == "feed_recycler_view"
            } ?: return
            val viewport = Rect().also(timeline::getBoundsInScreen)
            val feedNodes = visibleNodes(timeline)
            val useCards = feedNodes.any { resource(it) == if (current == FeedSource.X) "timeline_post" else "post_unit" }
            val fresh = feedNodes.count { node ->
                val id = resource(node)
                val text = when {
                    current == FeedSource.X && !useCards && id == "tweet_text" -> label(node)
                    current == FeedSource.X && id == "timeline_post" -> xPostKey(node)
                    current == FeedSource.Reddit && !useCards && id in redditPostTitleIds -> label(node)
                    current == FeedSource.Reddit && id == "post_unit" -> redditPostKey(node)
                    else -> null
                } ?: return@count false
                val bounds = Rect().also(node::getBoundsInScreen)
                viewport.contains(bounds.centerX(), bounds.centerY()) && seen.add(current to text.hashCode())
            }
            trimSeen()
            if (fresh > 0) FeedReadings.increment(this, current, fresh)
            return
        }

        val reels = current == FeedSource.Reels
        val pagerIds = if (reels) reelsPagerIds else shortsPagerIds
        val titleIds = if (reels) reelsTitleIds else shortsTitleIds
        val onFeed = nodes.any {
            val id = resource(it)
            id in pagerIds || id in titleIds ||
                (if (reels) id.startsWith("clips_viewer") else id.startsWith("reel_watch"))
        }
        if (!onFeed) {
            videos.reset()
            return
        }
        val center = Rect().also(root::getBoundsInScreen).centerY()
        val title = nodes.filter { resource(it) in titleIds }.minByOrNull {
            kotlin.math.abs(Rect().also(it::getBoundsInScreen).centerY() - center)
        }?.let { it.text ?: it.contentDescription }?.toString()?.takeIf { it.isNotBlank() }
        val caption = title ?: shortVideoCaption(nodes, reels)
        val index = event.fromIndex.takeIf { it >= 0 && event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED &&
            event.source?.let(::resource) in pagerIds }
        if (videos.observe(index, caption)) FeedReadings.increment(this, current, 1)
    }

    private fun trimSeen() {
        while (seen.size > 2048) seen.remove(seen.first())
    }

    private fun label(node: AccessibilityNodeInfo): String? =
        node.text?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ?: node.contentDescription?.toString()?.trim()?.takeIf(String::isNotEmpty)

    private fun xPostKey(header: AccessibilityNodeInfo): String? {
        val author = visibleNodes(header).firstNotNullOfOrNull { label(it)?.takeIf { name -> name.startsWith('@') } }
            ?: return null
        val card = header.parent ?: return null
        val text = (0 until card.childCount).asSequence().mapNotNull(card::getChild)
            .firstNotNullOfOrNull { child ->
                if (child.className?.toString() == "android.widget.TextView") label(child) else null
            } ?: return null
        return "$author/$text"
    }

    private fun redditPostKey(card: AccessibilityNodeInfo): String? {
        val summary = (0 until card.childCount).asSequence().mapNotNull(card::getChild)
            .firstNotNullOfOrNull { label(it)?.takeIf { text -> text.startsWith("From ") } }
            ?: return null
        val content = summary.substringAfter(", Posted ", "").substringAfter(", ", "")
            .substringBeforeLast(upvotesRegex.find(summary)?.value.orEmpty())
        return content.takeIf(String::isNotBlank)?.let { "${summary.substringBefore(", Posted ")}/$it" }
    }

    private fun shortVideoCaption(nodes: List<AccessibilityNodeInfo>, reels: Boolean): String? {
        val containerId = if (reels) "clips_caption_component" else "reel_player_footer_container"
        val container = nodes.firstOrNull { resource(it) == containerId } ?: return null
        return visibleNodes(container).firstNotNullOfOrNull { node ->
            if (!reels && (node.className?.toString() != "android.view.View" || resource(node).isNotEmpty())) {
                return@firstNotNullOfOrNull null
            }
            node.text?.toString()?.trim()?.takeIf(String::isNotEmpty)
                ?: node.contentDescription?.toString()?.trim()?.takeIf(String::isNotEmpty)
        }
    }

    private fun resource(node: AccessibilityNodeInfo) = node.viewIdResourceName?.substringAfterLast('/').orEmpty()

    private fun visibleNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visits = 0
        while (queue.isNotEmpty() && visits++ < 500) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) result.add(node)
            for (i in 0 until node.childCount) {
                if (queue.size + visits >= 500) break
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return result
    }
}
