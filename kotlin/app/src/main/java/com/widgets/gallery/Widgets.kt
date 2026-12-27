package com.widgets.gallery

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Application
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserManager
import android.util.SizeF
import android.widget.RemoteViews
import org.json.JSONArray
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class Design(val id: String, val title: String, val description: String, val accent: Int)

internal object Catalog {
    @Volatile private var cached: List<Design>? = null

    fun designs(context: Context): List<Design> = cached ?: synchronized(this) {
        cached ?: context.assets.open("widgets.json").bufferedReader().use { input ->
            val json = JSONArray(input.readText())
            List(json.length()) { index ->
                val row = json.getJSONObject(index)
                Design(row.getString("id"), row.getString("title"),
                    row.getString("description"), Color.parseColor(row.getString("color")))
            }
        }.also { cached = it }
    }

    fun design(context: Context, id: String): Design {
        val list = designs(context)
        return list.firstOrNull { it.id == id } ?: list.first()
    }
}

internal data class Reading(
    val count: Int?, val buckets: List<Int?>, val label: String,
    val dailyUnlocks: Map<LocalDate, Int> = emptyMap(),
    val sleep: SleepEstimate? = null, val isSleep: Boolean = false, val isFeed: Boolean = false,
    val water: Water? = null, val away: AwayDay? = null, val isAway: Boolean = false,
) {
    val value: String get() = away?.duration ?: sleep?.duration ?: count?.toString() ?: "—"
    val accessibilityLabel: String
        get() = if (water != null) "Water Drink. ${water.ml} of ${water.goal} ml. $label" else if (isAway && away?.minutes == 0) "Away. No qualifying periods. $label" else if (isAway) "Away. $value. $label" else if (isFeed) "${count ?: "—"} feed items. $label" else if (isSleep) sleep?.let { "Sleep estimate: ${it.duration}, ${it.interval}" }
            ?: "Sleep. $label" else if (count == null) "Phone unlocks. $label" else "$count phone unlocks today. Past seven days, oldest first: ${buckets.joinToString { it?.toString() ?: "no data" }}"

    companion object {
        val sample = Reading(85, listOf(62, 94, 71, 103, 58, 76, 85), "Unlocks today")
    }
}

internal object Readings {
    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean =
        context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
        ) == AppOpsManager.MODE_ALLOWED

    fun read(
        context: Context,
        day: LocalDate = LocalDate.now(),
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        historyDays: Int = 1,
    ): Reading {
        if (!hasUsageAccess(context)) return Reading(null, emptyList(), "Enable Usage Access")
        val start = day.minusDays((historyDays.coerceIn(1, 7) - 1).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(now.toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        if (end == start) {
            val totals = DailyHistory.weeklyUnlockTotals(context, day)
            totals[day] = 0
            return Reading(0, weeklyUnlocks(day, totals, 0), "Unlocks today", dailyUnlocks = totals)
        }
        val events = usageEvents(context, start, end, intArrayOf(UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.KEYGUARD_HIDDEN))
            ?: return Reading(null, emptyList(), "Unlock count unavailable")
        val samples = sequence {
            val event = UsageEvents.Event()
            while (events.getNextEvent(event)) {
                when (event.eventType) {
                    UsageEvents.Event.KEYGUARD_SHOWN -> yield(UnlockEvent(event.timeStamp, true))
                    UsageEvents.Event.KEYGUARD_HIDDEN -> yield(UnlockEvent(event.timeStamp, false))
                }
            }
        }
        val totals = DailyHistory.weeklyUnlockTotals(context, day)
        for ((date, total) in dailyUnlockTotals(samples, zone)) {
            // Retained OS events may cover only part of the oldest available day.
            totals[date] = maxOf(total, totals[date] ?: 0)
        }
        val count = totals[day] ?: 0
        totals[day] = count
        return Reading(count, weeklyUnlocks(day, totals, count), "Unlocks today", dailyUnlocks = totals)
    }
}

// Callers supply UsageEvents.Event constants from their respective event filters.
@SuppressLint("WrongConstant")
internal fun usageEvents(context: Context, start: Long, end: Long, types: IntArray): UsageEvents? {
    if (end <= start) return null
    val stats = context.getSystemService(UsageStatsManager::class.java)
    return try {
        if (Build.VERSION.SDK_INT >= 35) {
            stats.queryEvents(android.app.usage.UsageEventsQuery.Builder(start, end)
                .setEventTypes(*types).build())
        } else stats.queryEvents(start, end)
    } catch (_: SecurityException) {
        null
    }
}

internal const val PIN_UNLOCKS_WIDGET = "com.widgets.gallery.PIN_UNLOCKS_WIDGET"
internal const val EDIT_WIDGET = "com.widgets.gallery.EDIT_WIDGET"
internal const val EXTRA_DESIGN = "design"
internal const val EXTRA_LIGHT = "light"
internal const val EXTRA_OPACITY = "opacity"
internal const val EXTRA_COLOR = "color"
internal const val EXTRA_MINIMAL = "minimal"
internal const val EXTRA_PIN_TOKEN = "pin_token"
internal const val WIDGET_PIN_CONFIRMED = "com.widgets.gallery.WIDGET_PIN_CONFIRMED"

class WaterWidget : GalleryWidget()
class UnlocksWidget : GalleryWidget()
class AwayWidget : GalleryWidget()
class SleepWidget : GalleryWidget()
class FeedWidget : GalleryWidget()

abstract class GalleryWidget : AppWidgetProvider() {
    private val kind get() = WidgetKind.entries.first { it.provider == javaClass }
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PIN_UNLOCKS_WIDGET) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val design = kind.design(context, intent.getStringExtra(EXTRA_DESIGN).orEmpty())
            val pending = goAsync()
            val saved = WidgetAppearance.save(context, id,
                Appearance(light = intent.getBooleanExtra(EXTRA_LIGHT, false), design = design.id,
                    opacity = intent.getIntExtra(EXTRA_OPACITY, 100).coerceIn(0, 100),
                    color = WidgetColor.fromId(intent.getStringExtra(EXTRA_COLOR)), minimal = intent.getBooleanExtra(EXTRA_MINIMAL, false),
                    custom = intent.getIntExtra("custom", 0).takeUnless { it == 0 }),
            ) { pending.finish() }
            if (saved) {
                // Appearance is already saved; acknowledge before queued history/bitmap work finishes.
                intent.getStringExtra(EXTRA_PIN_TOKEN)?.let { token ->
                    context.getSharedPreferences("widget_pin_results", Context.MODE_PRIVATE).edit().putInt(token, id).apply()
                    context.sendBroadcast(Intent(WIDGET_PIN_CONFIRMED).setPackage(context.packageName))
                }
            } else pending.finish()
        } else {
            super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        UnlockRefresh.schedule(context)
        if (kind == WidgetKind.Unlocks) LiveUnlockService.ensureStarted(context)
        refresh(context, ids)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        refresh(context, intArrayOf(id))
    }

    private fun refresh(context: Context, targets: IntArray?) {
        val pending = goAsync()
        UnlockRefresh.enqueue(context, targets) { pending?.finish() }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        WidgetAppearance.remove(context, ids)
    }

    override fun onDisabled(context: Context) {
        if (kind == WidgetKind.Unlocks) LiveUnlockService.stop(context)
        if (UnlockRefresh.ids(context).isEmpty() && !Readings.hasUsageAccess(context)) {
            context.getSystemService(JobScheduler::class.java).cancel(UnlockRefresh.JOB_ID)
        }
    }
}

internal enum class WidgetKind(val title: String, val provider: Class<out GalleryWidget>) {
    Unlocks("App Unlocks", UnlocksWidget::class.java),
    Away("Away", AwayWidget::class.java),
    Sleep("Sleep", SleepWidget::class.java),
    Feed("Feed Activity", FeedWidget::class.java),
    Water("Water Drink", WaterWidget::class.java);

    fun component(context: Context) = ComponentName(context, provider)
    fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(component(context))
    fun designs(context: Context): List<Design> = when (this) {
        Away -> listOf(awayDesign, Design("horizon", "Horizon", "Your waking hours", 0xffffab67.toInt()))
        Sleep -> listOf(sleepDesign, Design("trails", "Star trails", "Your sleep periods", 0xffc9bcff.toInt()))
        Feed -> FeedReadings.designs + Design("equalizer", "Equalizer", "All feeds by source", 0xff80ddcd.toInt())
        Unlocks -> Catalog.designs(context) + Design("city", "Pixel City", "Seven days of unlocks", 0xffffd686.toInt())
        Water -> listOf("ocean" to "Pixel Ocean", "minimal" to "Minimal", "liquid" to "Liquid",
            "glasses" to "Glasses", "waterOrbit" to "Orbit").map { (id, title) ->
            Design(id, title, "Water today", 0xff60bbff.toInt())
        }
    }

    fun design(context: Context, id: String): Design = designs(context).let { list ->
        list.firstOrNull { it.id == id } ?: list.first()
    }

    fun read(context: Context): Reading =
        when (this) {
            Water -> Drinks.today(context).reading()
            Away -> AwayReadings.read(context)
            Sleep -> SleepReadings.read(context)
            Feed -> FeedReadings.read(context)
            Unlocks -> Readings.read(context)
        }

    companion object {
        private val awayDesign = Design("away", "Away", "Screen off since waking", 0xff4d94e7.toInt())
        private val sleepDesign = Design("sleep", "Sleep", "Estimated overnight sleep", 0xffd9c6ff.toInt())
    }
}

internal object UnlockRefresh {
    const val JOB_ID = 85
    private val executor = Executors.newSingleThreadScheduledExecutor()

    fun schedule(context: Context) {
        if (WidgetKind.Water.ids(context).isNotEmpty()) {
            // DATE_CHANGED delivery is restricted on some Android versions. Use an inexact
            // non-waking alarm as a fallback without requesting exact alarm access.
            val midnight = Drinks.nextMidnight()
            val tick = PendingIntent.getBroadcast(context, 0,
                Intent(context, UnlockDateReceiver::class.java).setAction(Intent.ACTION_DATE_CHANGED),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            context.getSystemService(android.app.AlarmManager::class.java)
                .set(android.app.AlarmManager.RTC, midnight.toEpochMilli(), tick)
        }
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_ID) == null && (ids(context).isNotEmpty() || Readings.hasUsageAccess(context))) {
            scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, UnlockRefreshJob::class.java))
                .setPeriodic(TimeUnit.MINUTES.toMillis(15))
                .setPersisted(true)
                .build())
        }
    }

    fun enqueue(
        context: Context,
        targets: IntArray? = null,
        delayMillis: Long = 0,
        complete: (DailyHistory.Snapshot?) -> Unit = {},
    ) = executor.schedule({
        var snapshot: DailyHistory.Snapshot? = null
        try {
            snapshot = refresh(context.applicationContext, targets)
        } finally {
            complete(snapshot)
        }
    }, delayMillis, TimeUnit.MILLISECONDS)

    fun ids(context: Context): IntArray = WidgetKind.entries.flatMap { it.ids(context).asList() }.toIntArray()

    private data class Frame(val reading: Reading, val appearance: Appearance, val options: Map<String, Any?>, val sleepInterval: String?)
    private val frames = mutableMapOf<Int, Frame>()

    fun finishWater(context: Context, ids: IntArray, pour: Pour, complete: () -> Unit) =
        executor.schedule({
            Drinks.finishAnimation(pour, { refresh(context.applicationContext, ids) }, complete)
        }, pour.duration.toLong(), TimeUnit.MILLISECONDS)

    fun waterFrame(context: Context, ids: IntArray, pour: Pour, delay: Long, current: () -> Boolean) =
        executor.schedule({
            if (current() && pour.progress() < 1f && Drinks.today(context) == pour.after) {
                refresh(context.applicationContext, ids, pour)
            }
        }, delay, TimeUnit.MILLISECONDS)

    private fun refresh(context: Context, targets: IntArray?, pour: Pour? = null): DailyHistory.Snapshot? {
        val manager = AppWidgetManager.getInstance(context)
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) return null
        val history = if (targets == null && Readings.hasUsageAccess(context)) DailyHistory.capture(context) else null
        val widgets = WidgetKind.entries.associateWith { it.ids(context) }
        frames.keys.retainAll(widgets.values.flatMap { it.asList() }.toSet())
        for ((kind, ids) in widgets) {
            val updates = if (targets == null) ids.asList() else ids.filter(targets::contains)
            if (updates.isEmpty()) continue
            val renderBatch = if (pour == null && updates.size > 1) UnlockArt.RefreshBatch() else null
            val reading = when (kind) {
                WidgetKind.Unlocks -> history?.unlocks
                WidgetKind.Sleep -> history?.sleep
                WidgetKind.Away -> history?.away
                WidgetKind.Feed, WidgetKind.Water -> null
            } ?: kind.read(context)
            var frameReading = reading
            for (id in updates) {
                val appearance = WidgetAppearance.read(context, id)
                val options = manager.getAppWidgetOptions(id)
                @Suppress("DEPRECATION")
                val frame = Frame(frameReading, appearance, options.keySet().associateWith { options.get(it) }, reading.sleep?.interval)
                val previous = frames[id]
                if (pour == null && previous == frame) {
                    // Siblings often share the previous snapshot. Reuse it after an exact
                    // match so their frame checks can skip comparing the whole history.
                    frameReading = previous.reading
                    continue
                }
                val click = PendingIntent.getActivity(context, id,
                    Intent(context, MainActivity::class.java).setAction(EDIT_WIDGET)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val design = kind.design(context, appearance.design)
                val sizes = if (Build.VERSION.SDK_INT >= 31) sizes(options) else emptyList()
                fun render(size: SizeF) = previewWidget(
                    context, design, reading, appearance, size, pour,
                    renderBatch?.render(size, design, reading, appearance, pour, sizes),
                ).apply {
                    setOnClickPendingIntent(R.id.widget_art, click)
                }
                val views = if (Build.VERSION.SDK_INT >= 31 && sizes.isNotEmpty()) {
                    RemoteViews(sizes.associateWith(::render))
                } else {
                    orientationViews(options, ::render)
                }
                manager.updateAppWidget(id, views)
                if (pour == null) frames[id] = frame else frames.remove(id)
            }
        }
        return history
    }

    @android.annotation.TargetApi(31)
    @Suppress("DEPRECATION")
    private fun sizes(options: Bundle): List<SizeF> =
        options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            .orEmpty().filter { it.width > 0 && it.height > 0 }.distinct().take(16)
}

class UnlockRefreshJob : JobService() {
    private var work: java.util.concurrent.Future<*>? = null
    private var active: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        active = params
        work = UnlockRefresh.enqueue(this) {
            mainExecutor.execute {
                if (active === params) {
                    active = null
                    work = null
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active = null
        work?.cancel(false)
        work = null
        return true
    }
}

class UnlockDateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }
        UpdateChecks.schedule(context)
        LiveUnlockService.ensureStarted(context)
        val pending = goAsync()
        UnlockRefresh.schedule(context)
        UnlockRefresh.enqueue(context) { pending.finish() }
    }
}

class WidgetsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_USER_PRESENT) return
                if (LiveUnlockService.running && !Readings.hasUsageAccess(context)) LiveUnlockService.stop(context)
                val pending = goAsync()
                UnlockRefresh.enqueue(context)
                // Some devices publish KEYGUARD_HIDDEN after USER_PRESENT.
                val unlocks = WidgetKind.Unlocks.ids(context)
                if (unlocks.isEmpty()) {
                    pending.finish()
                } else {
                    UnlockRefresh.enqueue(context, unlocks, delayMillis = 1500)
                    UnlockRefresh.enqueue(context, unlocks, delayMillis = 4000) { pending.finish() }
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        // USER_PRESENT is protected and can come from System UI's own UID.
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(receiver, filter)
    }
}

internal fun orientationViews(options: Bundle, render: (SizeF) -> RemoteViews): RemoteViews {
    val portrait = SizeF(
        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 64).coerceAtLeast(32).toFloat(),
        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 64).coerceAtLeast(32).toFloat(),
    )
    val landscape = SizeF(
        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 64).coerceAtLeast(32).toFloat(),
        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 64).coerceAtLeast(32).toFloat(),
    )
    if (portrait == landscape) return render(portrait)
    return RemoteViews(render(landscape), render(portrait))
}

internal fun previewWidget(
    context: Context,
    design: Design,
    reading: Reading,
    appearance: Appearance,
    size: SizeF = SizeF(100f, 100f),
    pour: Pour? = null,
    bitmap: Bitmap? = null,
): RemoteViews = RemoteViews(context.packageName, if (reading.water != null) R.layout.water_widget else R.layout.widget).apply {
    reading.water?.let { WaterAction.bind(context, this, it) }
    setImageViewBitmap(R.id.widget_art, bitmap ?: UnlockArt.bitmap(size, design, reading, appearance, pour))
    setContentDescription(R.id.widget_art, reading.descriptionFor(design))
}


internal fun Reading.countFor(design: Design): Int? {
    val source = FeedSource.entries.firstOrNull { it.name == design.id }
    return if (isFeed && count != null && source != null) buckets.getOrNull(source.ordinal) else count
}

internal fun Reading.descriptionFor(design: Design): String =
    if (isFeed) "${design.title}, ${countFor(design) ?: "—"}. $label" else accessibilityLabel
