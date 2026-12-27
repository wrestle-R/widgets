package com.widgets.gallery

import android.animation.ValueAnimator
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.RemoteViews
import java.time.LocalDate
import java.util.Locale

internal data class Water(val ml: Int, val goal: Int = 2000, val serving: Int = 250) {
    val fraction get() = (ml.toFloat() / goal).coerceIn(0f, 1f)
    val remaining get() = (goal - ml + serving - 1) / serving
    val status get() = when {
        ml >= goal -> "Goal reached"
        remaining == 1 -> "1 glass to go"
        else -> "$remaining glasses to go"
    }
    val litres get() = String.format(Locale.US, "%.2f", ml / 1000.0)
    fun reading() = Reading(ml, emptyList(), status, water = this)
}

internal data class Pour(val before: Water, val after: Water, val started: Long = SystemClock.uptimeMillis(),
                         val fromMl: Float = before.ml.toFloat()) {
    val undo = after.ml < before.ml
    val celebrate = before.ml < after.goal && after.ml >= after.goal
    val duration = if (celebrate) 3000 else if (undo) 1750 else 2350
    fun level(t: Float): Float {
        val u = ((t - if (undo) 0f else .09f) * 3.8f).coerceIn(0f, 1f)
        return fromMl + (after.ml - fromMl) * u
    }
    fun progress() = ((SystemClock.uptimeMillis() - started) / duration.toFloat()).coerceIn(0f, 1f)
}

// Store the actual servings. Changing the next glass size must never rewrite a previous drink.
internal object Drinks {
    fun nextMidnight(clock: java.time.Clock = java.time.Clock.systemDefaultZone()) =
        LocalDate.now(clock).plusDays(1).atStartOfDay(clock.zone).toInstant()

    val goals = listOf(1000, 1500, 2000, 2500, 3000, 3500, 4000)
    val servings = listOf(100, 150, 200, 250, 300, 350, 500)
    private fun prefs(context: Context) = context.getSharedPreferences("water", Context.MODE_PRIVATE)
    // Today and the history chart need only totals. Keep individual servings
    // when editing so Undo can remove the actual last serving.
    private fun totalMl(entries: String?, servings: MutableList<Int>? = null): Int {
        if (entries.isNullOrEmpty()) return 0
        var total = 0
        var start = 0
        while (start < entries.length) {
            val comma = entries.indexOf(',', start)
            val end = if (comma < 0) entries.length else comma
            entries.substring(start, end).toIntOrNull()?.let {
                total += it
                servings?.add(it)
            }
            start = end + 1
        }
        return total
    }

    private fun water(context: Context, date: LocalDate, servings: MutableList<Int>? = null): Water {
        val settings = prefs(context)
        return Water(totalMl(settings.getString("day.$date", null), servings),
            settings.getInt("goal", 2000), settings.getInt("serving", 250))
    }

    fun today(context: Context, date: LocalDate = LocalDate.now()) = water(context, date)

    fun log(context: Context, date: LocalDate): ActivityLog {
        val saved = prefs(context).all
        return ActivityLog(historyDates(date, HISTORY_DAYS).map { day ->
            val entries = saved["day.$day"] as? String
            LogDay(day, if (entries != null || day == date) totalMl(entries) else null)
        })
    }

    @Synchronized fun configure(context: Context, goal: Int, serving: Int) {
        require(goal in goals && serving in servings)
        prefs(context).edit().putInt("goal", goal).putInt("serving", serving).apply()
        active = null
        UnlockRefresh.enqueue(context, WidgetKind.Water.ids(context))
    }

    @Volatile private var active: Pair<LocalDate, Pour>? = null

    fun finishAnimation(pour: Pour, render: () -> Unit, complete: () -> Unit) {
        try {
            if (active?.second === pour) render()
        } finally {
            complete()
        }
    }

    @Synchronized fun change(context: Context, undo: Boolean, date: LocalDate = LocalDate.now(),
                             complete: () -> Unit = {}): Pour? {
        val list = mutableListOf<Int>()
        val before = water(context, date, list)
        if (undo && before.ml == 0) {
            complete()
            return null
        }
        val settings = prefs(context)
        val key = "day.$date"
        if (undo) list.removeAt(list.lastIndex) else list.add(before.serving)
        val edit = settings.edit().putString(key, list.joinToString(","))
        trimHistoryKeys(settings.all.keys, date, "day.").forEach(edit::remove)
        edit.apply()
        val previous = active?.takeIf { it.first == date && it.second.after == before }?.second
        val from = previous?.level(previous.progress()) ?: before.ml.toFloat()
        val pour = Pour(before, before.copy(ml = list.sum()), fromMl = from)
        active = date to pour
        val ids = WidgetKind.Water.ids(context)
        // Only the latest tap owns the animation. Always finish the receiver with a fresh static frame.
        if (ids.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()) {
            for (delay in 0 until pour.duration step 145) {
                UnlockRefresh.waterFrame(context, ids, pour, delay.toLong()) { active?.second === pour }
            }
            UnlockRefresh.finishWater(context, ids, pour, complete)
        } else if (ids.isNotEmpty()) UnlockRefresh.enqueue(context, ids) { complete() } else complete()
        return pour
    }
}

class WaterAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ADD && intent.action != UNDO) return
        val pending = goAsync()
        Drinks.change(context, intent.action == UNDO) { pending?.finish() }
    }

    companion object {
        private const val ADD = "com.widgets.gallery.ADD_DRINK"
        private const val UNDO = "com.widgets.gallery.UNDO_DRINK"
        internal fun bind(context: Context, views: RemoteViews, water: Water) {
            fun action(name: String) = PendingIntent.getBroadcast(context, 0,
                Intent(context, WaterAction::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.add_drink, action(ADD))
            views.setOnClickPendingIntent(R.id.undo_drink, action(UNDO))
            views.setContentDescription(R.id.add_drink, "Add ${water.serving} ml")
            views.setContentDescription(R.id.undo_drink, "Undo last drink")
            views.setBoolean(R.id.undo_drink, "setEnabled", water.ml > 0)
        }
    }
}
