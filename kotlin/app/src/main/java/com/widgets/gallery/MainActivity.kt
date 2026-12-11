package com.widgets.gallery

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.WindowInsets
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt
import com.widgets.gallery.AppPage as Screen

class MainActivity : Activity() {
    private val ui by lazy { GalleryStyle(this) }
    private val updates by lazy { UpdatePrompt(this, ::showPicker) }
    private val manager by lazy { AppWidgetManager.getInstance(this) }
    private lateinit var scroll: ScrollView
    private lateinit var headerRegion: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var body: LinearLayout
    private var kind = WidgetKind.Unlocks
    private var sleepReading = Reading(null, emptyList(), "No estimate yet", isSleep = true)
    private var designId = "classic"
    private var columns = 2
    private var rows = 2
    private var reading = Reading(null, emptyList(), "Loading")
    private var feedReading = Reading(null, emptyList(), "Loading", isFeed = true)
    private var history = emptyList<HistoryDay>()
    private var loadingReadings = true
    private var readingError = false
    private var readingGeneration = 0
    private val previewSize: SizeF
        get() = SizeF(columns * 62f, rows * 62f)
    private var navigation = PageHistory()
    private var renderGeneration = 0
    private var discardPrompt: AlertDialog? = null

    private var screen = Screen.Home
    private var entryMode = AppEntryMode.App
    private val widgetEntry get() = entryMode != AppEntryMode.App
    private val historyRanges = listOf(7, 30, HISTORY_DAYS)
    private var historyRange = historyRanges.first()
    private var selectedDayOffset = 0
    private var backRegistered = false
    private val backCallback by lazy { OnBackInvokedCallback { goBack() } }
    private var selectedId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var draft: Appearance? = null
    private var newWidgetBase: Appearance? = null
    private var advancedAppearance = false
    private var updateEditorReading: (() -> Unit)? = null
    private var updateFeatureStatus: (() -> Unit)? = null
    private var lastPreviewNote: String? = null
    private var pendingPinToken: String? = null
    private var pinAwaitingReturn = false
    private var pinPending = false
    private var pinBaseline = emptySet<Int>()
    private var restoredScroll: Int? = null
    private val launcherConfig get() = entryMode == AppEntryMode.LauncherConfig
    private val liveUnlockPermission = 86
    private val trackingObserver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == WIDGET_PIN_CONFIRMED) {
                checkPinResult()
                return
            }
            refreshHistory()
            if (screen == Screen.FeatureSettings || screen == Screen.Dashboard || screen == Screen.Home) render(preserveScroll = true)
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(TRACKING_STATE_CHANGED).apply { addAction(WIDGET_PIN_CONFIRMED) }
        androidx.core.content.ContextCompat.registerReceiver(this, trackingObserver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(trackingObserver)
        super.onStop()
    }

    override fun attachBaseContext(base: Context) {
        val mode = base.getSharedPreferences("app_appearance", MODE_PRIVATE)
            .getInt("night_mode", Configuration.UI_MODE_NIGHT_UNDEFINED)
        if (mode == Configuration.UI_MODE_NIGHT_UNDEFINED) {
            super.attachBaseContext(base)
            return
        }
        val configuration = Configuration().apply { uiMode = mode }
        super.attachBaseContext(base.createConfigurationContext(configuration))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        entryMode = resolveEntryMode(savedInstanceState?.getString("entryMode"),
            intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE, intent.action == EDIT_WIDGET)
        pinBaseline = savedInstanceState?.getIntArray("pinBaseline")?.toSet().orEmpty()
        updates.restore(savedInstanceState)
        advancedAppearance = savedInstanceState?.getBoolean("advancedAppearance") ?: false
        pendingPinToken = savedInstanceState?.getString("pendingPinToken")
        pinPending = savedInstanceState?.getBoolean("pinPending") ?: false
        pinAwaitingReturn = savedInstanceState?.getBoolean("pinAwaitingReturn") ?: false
        newWidgetBase = savedInstanceState?.getBundle("newWidgetBase")?.let(::readAppearance)
        restoredScroll = savedInstanceState?.getInt("scrollY")
        designId = savedInstanceState?.getString("designId") ?: "classic"
        columns = savedInstanceState?.getInt("columns", 2)?.coerceIn(1, 4) ?: 2
        rows = savedInstanceState?.getInt("rows", 2)?.coerceIn(1, 4) ?: 2
        val intentKind = WidgetKind.entries.firstOrNull { it.name == intent.action }
        screen = Screen.entries.firstOrNull { it.name == savedInstanceState?.getString("screen") }
            ?: when {
                widgetEntry -> Screen.WidgetSettings
                intentKind != null -> Screen.Dashboard
                else -> Screen.Home
            }
        historyRange = savedInstanceState?.getInt("historyRange")?.takeIf { it in historyRanges } ?: 7
        selectedDayOffset = (savedInstanceState?.getInt("selectedDayOffset") ?: 0).coerceIn(0, historyRange - 1)
        selectedId = savedInstanceState?.getInt("selectedId")
            ?: intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val placedKind = if (widgetEntry) WidgetKind.entries.firstOrNull { selectedId in it.ids(this) } else null
        kind = placedKind ?: WidgetKind.entries.firstOrNull { it.name == savedInstanceState?.getString("kind") }
            ?: intentKind ?: WidgetKind.Unlocks
        if (savedInstanceState?.containsKey("opacity") == true) {
            draft = Appearance(savedInstanceState.getInt("opacity"), savedInstanceState.getBoolean("light"),
                savedInstanceState.getString("draftDesign") ?: "classic",
                WidgetColor.fromId(savedInstanceState.getString("draftColor")),
                savedInstanceState.getBoolean("draftMinimal"))
        }

        @Suppress("DEPRECATION")
        val savedTrail = savedInstanceState?.getParcelableArrayList<Bundle>("pageTrail").orEmpty()
        navigation = PageHistory(savedTrail.mapNotNull { entry ->
            val page = Screen.entries.firstOrNull { it.name == entry.getString("page") } ?: return@mapNotNull null
            PageLocation(page, entry.getString("feature") ?: kind.name, entry.getInt("y"),
                entry.getInt("range", 7), entry.getInt("day"))
        })
        if (launcherConfig) setResult(RESULT_CANCELED)

        headerRegion = ui.column().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(6)) }
        content = ui.column().apply { setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(18)) }
        footer = ui.column().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(12)) }
        scroll = ScrollView(this).apply {
            addView(content)
        }
        val page = ui.column().apply {
            addView(headerRegion, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(footer, LinearLayout.LayoutParams(-1, -2))
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(ui.background)
            val width = ui.dp(min(resources.configuration.screenWidthDp, 520))
            addView(page, FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                page.layoutParams = (page.layoutParams as FrameLayout.LayoutParams).apply {
                    width = min(ui.dp(resources.configuration.screenWidthDp) - bars.left - bars.right, ui.dp(520))
                        .coerceAtLeast(1)
                }
                insets
            }
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        checkPinResult()
        if (pinPending && pinAwaitingReturn) {
            // A new registered placement means confirmation is still completing; keep Add disabled.
            pinPending = kind.ids(this).any { it !in pinBaseline }
            pinAwaitingReturn = false
        }
        if (LiveUnlockService.running && !Readings.hasUsageAccess(this)) LiveUnlockService.stop(this)
        LiveUnlockService.ensureStarted(this)
        UnlockRefresh.schedule(this)
        refreshHistory()
        render(preserveScroll = true)
    }

    override fun onPause() {
        if (pinPending) pinAwaitingReturn = true
        super.onPause()
    }

    private fun appearanceBundle(value: Appearance) = Bundle().apply {
        putInt("opacity", value.opacity)
        putBoolean("light", value.light)
        putString("design", value.design)
        putString("color", value.color.name)
        putBoolean("minimal", value.minimal)
    }

    private fun readAppearance(value: Bundle) = Appearance(value.getInt("opacity", 100), value.getBoolean("light"),
        value.getString("design") ?: "classic", WidgetColor.fromId(value.getString("color")), value.getBoolean("minimal"))

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == liveUnlockPermission && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            enableLiveUnlocks()
        } else if (requestCode == liveUnlockPermission) {
            Toast.makeText(this, "Notifications are off. Allow them in Android settings to enable live updates.", Toast.LENGTH_LONG).show()
            render(preserveScroll = true)
        }
    }

    private fun enableLiveUnlocks() {
        if (!Readings.hasUsageAccess(this)) {
            askForUsageAccess()
            return
        }
        if (WidgetKind.Unlocks.ids(this).isEmpty()) {
            Toast.makeText(this, "Add an App Unlocks widget to use live updates.", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            val prefs = getSharedPreferences("unlock_updates", MODE_PRIVATE)
            if (prefs.getBoolean("asked_notifications", false) && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                openAndroidSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                    "Allow Widgets notifications in Android settings, then try live updates again.")
            } else {
                prefs.edit().putBoolean("asked_notifications", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), liveUnlockPermission)
            }
            return
        }
        LiveUnlockService.setEnabled(this, true)
        if (!LiveUnlockService.start(this)) {
            Toast.makeText(this, "Could not start live unlock updates", Toast.LENGTH_SHORT).show()
        }
        render(preserveScroll = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        updates.save(outState)
        outState.putString("entryMode", entryMode.name)
        outState.putIntArray("pinBaseline", pinBaseline.toIntArray())
        outState.putBoolean("advancedAppearance", advancedAppearance)
        outState.putString("pendingPinToken", pendingPinToken)
        outState.putBoolean("pinPending", pinPending)
        outState.putBoolean("pinAwaitingReturn", pinAwaitingReturn)
        newWidgetBase?.let { outState.putBundle("newWidgetBase", appearanceBundle(it)) }
        outState.putString("kind", kind.name)
        outState.putString("designId", designId)
        outState.putInt("columns", columns)
        outState.putInt("rows", rows)
        outState.putString("screen", screen.name)
        outState.putInt("historyRange", historyRange)
        outState.putInt("selectedDayOffset", selectedDayOffset)
        outState.putInt("scrollY", restoredScroll ?: scroll.scrollY)
        outState.putInt("selectedId", selectedId)
        outState.putParcelableArrayList("pageTrail", ArrayList(navigation.entries.map { entry ->
            Bundle().apply {
                putString("page", entry.page.name)
                putString("feature", entry.feature)
                putInt("y", entry.scrollY)
                putInt("range", entry.historyRange)
                putInt("day", entry.dayOffset)
            }
        }))
        draft?.let {
            outState.putInt("opacity", it.opacity)
            outState.putBoolean("light", it.light)
            outState.putString("draftDesign", it.design)
            outState.putString("draftColor", it.color.name)
            outState.putBoolean("draftMinimal", it.minimal)
        }
    }

    private fun accessibilityFocus(view: View): Int? {
        if (view.isAccessibilityFocused && view.id != View.NO_ID) return view.id
        if (view is ViewGroup) for (index in 0 until view.childCount) accessibilityFocus(view.getChildAt(index))?.let { return it }
        return null
    }

    private fun render(preserveScroll: Boolean = false) {
        val offset = restoredScroll ?: if (preserveScroll) scroll.scrollY else 0
        val focused = if (preserveScroll) currentFocus?.id?.takeIf { it != View.NO_ID } else null
        val spokenFocus = if (preserveScroll) accessibilityFocus(window.decorView) else null
        restoredScroll = offset
        val generation = ++renderGeneration
        updateEditorReading = null
        updateFeatureStatus = null
        headerRegion.removeAllViews()
        content.removeAllViews()
        footer.removeAllViews()
        with(ui) { headerRegion.place(header()) }
        body = content
        when (screen) {
            Screen.Home -> renderHome()
            Screen.Dashboard -> renderDashboard()
            Screen.Preview -> renderDetails()
            Screen.WidgetSettings -> renderWidgetSettings()
            Screen.History -> renderHistoryPage()
            Screen.Widgets -> renderWidgetsPage()
            Screen.FeatureSettings -> renderFeatureSettings()
            Screen.Settings -> renderAppSettings()
        }
        footer.visibility = if (footer.childCount == 0) View.GONE else View.VISIBLE
        val canGoBack = screen != Screen.Home
        if (Build.VERSION.SDK_INT >= 33 && backRegistered != canGoBack) {
            if (canGoBack) {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
            } else {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
            }
            backRegistered = canGoBack
        }
        scroll.post {
            if (generation == renderGeneration) {
                scroll.scrollTo(0, offset)
                restoredScroll = null
                focused?.let { window.decorView.findViewById<View>(it)?.requestFocus() }
                spokenFocus?.let { window.decorView.findViewById<View>(it)?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
            }
        }
    }

    private fun pageTitle(page: Screen): String = when (page) {
        Screen.Home -> "Today"
        Screen.Dashboard -> kind.title
        Screen.History -> "History"
        Screen.Widgets -> "Widgets"
        Screen.Preview -> "Add widget"
        Screen.WidgetSettings -> "Edit widget"
        Screen.FeatureSettings -> if (kind == WidgetKind.Sleep) "Sleep schedule" else "Tracking"
        Screen.Settings -> "App settings"
    }

    private fun header() = with(ui) {
        LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (screen == Screen.Home) {
                addView(text("Widgets", 26, heading = true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(button("Settings", quiet = true) { navigate(Screen.Settings) }, LinearLayout.LayoutParams(-2, -2))
            } else {
                val parent = navigation.parent
                val label = when {
                    parent != null -> pageTitle(parent.page)
                    launcherConfig -> "Cancel"
                    widgetEntry -> "Close"
                    else -> "Today"
                }
                addView(button(label, quiet = true) { goBack() }.apply {
                    decorate(this, R.drawable.ic_arrow_left, 18, accent)
                    contentDescription = if (parent != null) "Back to $label" else label
                }, LinearLayout.LayoutParams(-2, -2))
                addView(text(pageTitle(screen), 15, muted).apply { gravity = Gravity.END },
                    LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
    }

    private fun toggleTheme() {
        val mode = if (ui.dark) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
        getSharedPreferences("app_appearance", MODE_PRIVATE).edit().putInt("night_mode", mode).apply()
        recreate()
    }

    private fun currentLocation() = PageLocation(screen, kind.name, restoredScroll ?: scroll.scrollY, historyRange, selectedDayOffset)

    private fun navigate(destination: Screen) {
        navigation.push(currentLocation())
        screen = destination
        restoredScroll = 0
        render()
    }

    private fun savedAppearance(id: Int): Appearance = WidgetAppearance.read(this, id).let {
        it.copy(design = kind.design(this, it.design).id)
    }

    private fun hasUnsavedAppearance(): Boolean = screen == Screen.WidgetSettings && selectedId in kind.ids(this) && draft?.let {
        it != savedAppearance(selectedId)
    } == true

    private fun confirmLeaving(action: () -> Unit) {
        if (!hasUnsavedAppearance()) { action(); return }
        if (discardPrompt?.isShowing == true) return
        discardPrompt = showPicker(AlertDialog.Builder(this).setTitle("Discard changes?")
            .setMessage("Your widget still has unsaved changes.")
            .setNegativeButton("Keep editing", null)
            .setPositiveButton("Discard") { _, _ -> draft = null; action() })
    }

    private fun goBack() = confirmLeaving { leavePage() }

    private fun resetEditorSession() {
        draft = null
        newWidgetBase = null
        advancedAppearance = false
        pendingPinToken = null
        pinPending = false
        pinAwaitingReturn = false
        pinBaseline = emptySet()
        lastPreviewNote = null
    }

    private fun leavePage() {
        resetEditorSession()
        val parent = navigation.pop()
        if (parent != null) {
            screen = parent.page
            kind = WidgetKind.entries.firstOrNull { it.name == parent.feature } ?: kind
            historyRange = parent.historyRange
            selectedDayOffset = parent.dayOffset
            restoredScroll = parent.scrollY
            render()
        } else if (widgetEntry || WidgetKind.entries.any { it.name == intent.action }) finish()
        else if (screen != Screen.Home) {
            screen = Screen.Home
            restoredScroll = 0
            render()
        }
    }

    private fun showDashboard(feature: WidgetKind) {
        navigation.push(currentLocation())
        kind = feature
        screen = Screen.Dashboard
        historyRange = historyRanges.first()
        selectedDayOffset = 0
        restoredScroll = 0
        render()
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        discardPrompt?.dismiss()
        discardPrompt = null
        if (newIntent.action == Intent.ACTION_MAIN) {
            if (widgetEntry) confirmLeaving {
                intent = newIntent
                entryMode = AppEntryMode.App
                navigation.clear()
                resetEditorSession()
                selectedId = AppWidgetManager.INVALID_APPWIDGET_ID
                screen = Screen.Home
                restoredScroll = 0
                render()
            }
            return
        }
        confirmLeaving {
            intent = newIntent
            entryMode = resolveEntryMode(null, newIntent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE, newIntent.action == EDIT_WIDGET)
            resetEditorSession()
            selectedId = newIntent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            kind = WidgetKind.entries.firstOrNull { selectedId in it.ids(this) }
                ?: WidgetKind.entries.firstOrNull { it.name == newIntent.action } ?: WidgetKind.Unlocks
            navigation.clear()
            draft = null
            screen = if (widgetEntry) Screen.WidgetSettings else Screen.Dashboard
            if (launcherConfig) setResult(RESULT_CANCELED)
            restoredScroll = 0
            render()
        }
    }

    private fun refreshHistory() {
        val generation = ++readingGeneration
        loadingReadings = true
        readingError = false
        if (!Readings.hasUsageAccess(this)) {
            reading = Reading(null, emptyList(), "Enable Usage Access")
            sleepReading = Reading(null, emptyList(), "Enable Usage Access", isSleep = true)
        }
        // The worker also saves history. Phone-event queries never block navigation or taps.
        UnlockRefresh.enqueue(this) {
            val snapshot = runCatching {
                val context = applicationContext
                ReadingSnapshot(Readings.read(context), SleepReadings.read(context), FeedReadings.read(context),
                    DailyHistory.read(context, LocalDate.now(), HISTORY_DAYS))
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || generation != readingGeneration) return@runOnUiThread
                val wasLoading = loadingReadings
                loadingReadings = false
                snapshot.fold({ next ->
                    val savedSleep = if (next.sleep.sleep == null && next.sleep.label == "No estimate yet" && Readings.hasUsageAccess(this))
                        recentSavedSleep(next.history, LocalDate.now())?.sleep else null
                    val resolvedSleep = if (savedSleep != null) next.sleep.copy(sleep = savedSleep, label = "Saved estimate") else next.sleep
                    val changed = reading != next.unlocks || sleepReading != resolvedSleep ||
                        feedReading != next.feed || history != next.history
                    reading = next.unlocks
                    sleepReading = resolvedSleep
                    feedReading = next.feed
                    history = next.history
                    updateFeatureStatus?.invoke()
                    if (screen == Screen.Preview || screen == Screen.WidgetSettings) updateEditorReading?.invoke()
                    else if ((changed || wasLoading) && !hasUnsavedAppearance() && discardPrompt?.isShowing != true &&
                        screen != Screen.FeatureSettings && screen != Screen.Settings) render(preserveScroll = true)
                }, {
                    readingError = true
                    updateFeatureStatus?.invoke()
                    if (screen == Screen.Preview || screen == Screen.WidgetSettings) updateEditorReading?.invoke()
                    else if (!hasUnsavedAppearance()) render(preserveScroll = true)
                })
            }
        }
    }

    private data class ReadingSnapshot(val unlocks: Reading, val sleep: Reading, val feed: Reading, val history: List<HistoryDay>)

    private fun readingAvailable(feature: WidgetKind): Boolean = currentReading(feature).let { it.count != null || it.sleep != null }

    private fun emptyReadingLabel(feature: WidgetKind): String = when {
        (feature == WidgetKind.Feed && !feedTrackingEnabled(this)) ||
            (feature != WidgetKind.Feed && !Readings.hasUsageAccess(this)) -> if (feature == WidgetKind.Feed) "Tracking off" else "Set up tracking"
        feature == WidgetKind.Feed && !FeedCounter.connected && feedTrackingEnabled(this) -> "Connecting…"
        loadingReadings -> "Loading…"
        readingError || (feature == WidgetKind.Unlocks && reading.count == null) ||
            (feature == WidgetKind.Sleep && sleepReading.label == "Sleep unavailable") -> "Reading unavailable"
        feature == WidgetKind.Sleep -> "No estimate yet"
        else -> "No reading yet"
    }

    private fun retryReadings() {
        refreshHistory()
        render(preserveScroll = true)
    }

    private fun renderDashboard() = with(ui) {
        body.place(text(kind.title, 28, heading = true))
        val current = currentReading(kind)
        val allowed = if (kind == WidgetKind.Feed) feedTrackingEnabled(this@MainActivity) else Readings.hasUsageAccess(this@MainActivity)
        val label = when (kind) {
            WidgetKind.Unlocks -> "Phone unlocks today"
            WidgetKind.Sleep -> current.sleep?.let { "Night ending ${wakeDate(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))} · estimated" }
                ?: "Overnight sleep · estimated"
            WidgetKind.Feed -> "Items seen today across all feeds"
        }
        body.place(text(label, 14, muted), top = 8)
        body.place(text(current.sleep?.duration ?: current.count?.let(NumberFormat.getIntegerInstance()::format)
            ?: emptyReadingLabel(kind), if (current.count != null || current.sleep != null) 48 else 26,
            heading = true).apply { fontFeatureSettings = "tnum" }, top = 12)
        if (kind == WidgetKind.Sleep && current.sleep != null) {
            showSleepPeriods(body, current.sleep)
            if (current.label == "Saved estimate") body.place(text("Saved estimate. The latest night has no new estimate yet.", 13, muted), top = 8)
        }
        if (kind == WidgetKind.Sleep && allowed && current.sleep == null) {
            val schedule = SleepReadings.schedule(this@MainActivity)
            body.place(text("Usual schedule · ${scheduleTimes(schedule)}", 14, muted), top = 12)
        }
        if (allowed && readingError && readingAvailable(kind)) {
            body.place(text("Couldn't refresh. Showing the last reading.", 14, muted), top = 12)
            body.place(button("Try again", quiet = true) { retryReadings() }, top = 8)
        }
        if (allowed && !loadingReadings && !readingAvailable(kind)) {
            body.place(text(if (kind == WidgetKind.Sleep && !readingError && sleepReading.label != "Sleep unavailable")
                "Your first estimate appears after a night of phone inactivity. Check that your usual sleep times are correct."
            else "We couldn't read this activity. Try refreshing it.", 14, muted), top = 12)
            body.place(button("Refresh reading", quiet = true) { retryReadings() }, top = 8)
        }
        if (kind == WidgetKind.Feed && !feedTrackingEnabled(this@MainActivity) && current.count != null) {
            body.place(text("Tracking paused. This total includes only items counted before it stopped.", 14, muted), top = 8)
        }
        if (!allowed) {
            if (kind == WidgetKind.Feed) feedControls()
            else usageAccessControl(if (kind == WidgetKind.Sleep) "Allow Usage Access to estimate sleep from phone activity."
                else "Allow Usage Access to count phone unlocks. Your counts stay on this phone.")
        }
        if (kind == WidgetKind.Feed && current.count != null) {
            body.place(text("By feed", 16, heading = true), top = 20)
            FeedSource.entries.forEach { source ->
                body.place(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                    addView(text(source.label, 14, muted), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text(current.countFor(source.design)?.let(NumberFormat.getIntegerInstance()::format) ?: "—", 16).apply {
                        fontFeatureSettings = "tnum"
                    }, LinearLayout.LayoutParams(-2, -2))
                }, top = 2)
            }
        }
        body.place(actionRow("History", if (kind == WidgetKind.Feed) "Daily Instagram Reels totals" else "Daily totals over 7, 30 or 90 days") {
            selectedDayOffset = 0
            if (kind == WidgetKind.Sleep) {
                val date = current.sleep?.let { java.time.Instant.ofEpochMilli(it.wakeTime).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
                selectedDayOffset = date?.let { java.time.temporal.ChronoUnit.DAYS.between(it, LocalDate.now()).toInt().coerceIn(0, 6) } ?: 0
            }
            navigate(Screen.History)
        }, top = 24)
        val count = kind.ids(this@MainActivity).size
        body.place(actionRow("Home screen widgets", if (count == 0) "Add your first widget" else "$count ${if (count == 1) "widget" else "widgets"} · add or customize") {
            navigate(Screen.Widgets)
        }, top = 8)
        body.place(actionRow(if (kind == WidgetKind.Sleep) "Sleep schedule" else "Tracking settings",
            when (kind) {
                WidgetKind.Sleep -> "Your usual bedtime and wake time"
                WidgetKind.Unlocks -> "Usage Access and live widget updates"
                WidgetKind.Feed -> if (FeedCounter.connected) "Feed tracking is on" else if (feedTrackingEnabled(this@MainActivity)) "Feed tracking is connecting" else "Feed tracking is off"
            }) { navigate(Screen.FeatureSettings) }, top = 8)
    }

    private fun wakeDate(sleep: SleepEstimate): LocalDate = java.time.Instant.ofEpochMilli(sleep.wakeTime)
        .atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    private fun showSleepPeriods(container: LinearLayout, sleep: SleepEstimate) = with(ui) {
        sleep.periods.forEachIndexed { index, period ->
            container.place(text("${if (sleep.periods.size > 1) "Period ${index + 1} · " else ""}${period.interval}", 14), top = 12)
            if (sleep.periods.size > 1) container.place(text(period.duration, 13, muted), top = 3)
        }
        if (sleep.awakeMinutes > 0) container.place(text("${sleep.awakeMinutes} min awake, excluded from sleep.", 13, muted), top = 10)
    }

    private fun renderHistoryPage() = with(ui) {
        body.place(text("${kind.title} history", 28, heading = true))
        val today = LocalDate.now()
        val days = history.takeIf { it.lastOrNull()?.date == today } ?: historyDates(today, HISTORY_DAYS).map { HistoryDay(it, null, null, null) }
        when (kind) {
            WidgetKind.Unlocks -> showHistory("Daily phone unlocks", days,
                days.map { if (it.date == today) reading.count ?: it.unlocks else it.unlocks }, format = NumberFormat.getIntegerInstance()::format)
            WidgetKind.Sleep -> {
                val live = sleepReading.sleep
                val date = live?.let { java.time.Instant.ofEpochMilli(it.wakeTime).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
                val estimates = days.map { if (it.date == date) live else it.sleep }
                showHistory("Estimated sleep", days, days.mapIndexed { index, day -> estimates[index]?.minutes ?: day.sleepMinutes }, estimates) {
                    "${it / 60}h ${it % 60}m"
                }
            }
            WidgetKind.Feed -> {
                body.place(text("Instagram Reels only. All-feed totals are available on the activity page.", 14, muted), top = 8)
                showHistory("Instagram Reels", days, days.map { it.reels }, format = NumberFormat.getIntegerInstance()::format)
            }
        }
    }

    private fun startNewWidget() {
        resetEditorSession()
        selectedId = AppWidgetManager.INVALID_APPWIDGET_ID
        designId = kind.design(this, "").id
        newWidgetBase = Appearance(light = !ui.dark, design = designId)
        advancedAppearance = false
        pendingPinToken = null
        pinPending = false
        columns = 2
        rows = 2
        navigate(Screen.Preview)
    }

    private fun renderWidgetsPage() = with(ui) {
        body.place(text("${kind.title} widgets", 28, heading = true))
        val ids = kind.ids(this@MainActivity).sorted()
        if (ids.isEmpty()) {
            body.place(text("No widgets on your home screen yet.", 16, muted), top = 12)
            body.place(text("Preview a widget, then add it to your home screen.", 14, muted), top = 8)
        } else {
            body.place(text("Choose a widget to change its appearance.", 14, muted), top = 8)
            ids.forEachIndexed { index, id ->
                val appearance = WidgetAppearance.read(this@MainActivity, id)
                val design = kind.design(this@MainActivity, appearance.design)
                body.place(widgetChoice("${design.title} · ${index + 1}", appearance, design) {
                    selectedId = id
                    draft = null
                    advancedAppearance = false
                    columns = 2
                    rows = 2
                    navigate(Screen.WidgetSettings)
                }, top = 12)
            }
        }
        footer.place(button("Add widget", primary = true) { startNewWidget() })
    }

    private fun renderFeatureSettings() = with(ui) {
        body.place(text(if (kind == WidgetKind.Sleep) "Sleep schedule" else "${kind.title} tracking", 28, heading = true))
        if (kind == WidgetKind.Feed) {
            body.place(text(if (FeedCounter.connected) "Tracking is on" else if (feedTrackingEnabled(this@MainActivity)) "Connecting to feed tracking…" else "Tracking is off", 18), top = 16)
            body.place(text("Counts visible items in Instagram, YouTube, X and Reddit. Only totals are saved on this phone.", 14, muted), top = 8)
            body.place(text("In Android Accessibility, open downloaded apps and turn on Feed Activity. If Android blocks it, open Widgets in App info and choose Allow restricted settings first.", 14, muted), top = 12)
            body.place(button("Open feed tracking settings") { openFeedSettings() }, top = 16)
        } else {
            body.place(actionRow("Usage Access", if (Readings.hasUsageAccess(this@MainActivity)) "Allowed · tap to manage" else "Not allowed · tap to enable") {
                askForUsageAccess()
            }, top = 16)
            if (kind == WidgetKind.Sleep) {
                body.place(text("Your usual times help find overnight sleep. A brief phone check separates sleep into periods.", 14, muted), top = 20)
                sleepControls()
                val status = text("", 14, muted)
                body.place(status, top = 20)
                updateFeatureStatus = {
                    status.text = when {
                        loadingReadings -> "Checking your latest estimate…"
                        !Readings.hasUsageAccess(this@MainActivity) -> "Allow Usage Access to find sleep around these times."
                        sleepReading.sleep != null -> "${if (sleepReading.label == "Saved estimate") "Saved" else "Latest"} estimate · night ending ${wakeDate(sleepReading.sleep!!).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))} · ${sleepReading.sleep!!.duration}"
                        readingError || sleepReading.label == "Sleep unavailable" -> "Sleep reading unavailable. Return to Sleep and refresh."
                        else -> "No completed estimate around these times yet."
                    }
                }
                updateFeatureStatus?.invoke()
            } else {
                body.place(text("Live widget updates", 19, heading = true), top = 24)
                body.place(text("Update your widgets after each unlock. Android shows a persistent notification while this is on.", 14, muted), top = 8)
                body.place(button(if (LiveUnlockService.running) "Turn off live updates" else "Turn on live updates") {
                    if (LiveUnlockService.running) {
                        LiveUnlockService.setEnabled(this@MainActivity, false)
                        LiveUnlockService.stop(this@MainActivity)
                        render(preserveScroll = true)
                    } else enableLiveUnlocks()
                }.apply { isEnabled = kind.ids(this@MainActivity).isNotEmpty() }, top = 12)
                if (kind.ids(this@MainActivity).isEmpty()) body.place(text("Add an App Unlocks widget to use live updates.", 13, muted), top = 8)
            }
        }
    }

    private fun renderAppSettings() = with(ui) {
        body.place(text("App settings", 28, heading = true))
        body.place(text("Appearance", 18, heading = true), top = 24)
        body.place(equalRow(listOf(
            button("Light", selected = !dark) { if (dark) toggleTheme() },
            button("Dark", selected = dark) { if (!dark) toggleTheme() },
        )), top = 12)
        body.place(text("This changes the app. Each home screen widget has its own appearance.", 13, muted), top = 8)
        body.place(actionRow("Check for updates", "Widgets ${updates.version}") { updates.check() }, top = 24)
    }

    private fun showHistory(
        title: String, days: List<HistoryDay>, values: List<Int?>,
        sleepDetails: List<SleepEstimate?> = emptyList(), format: (Int) -> String,
    ) = with(ui) {
        val panelView = column().apply {
            background = shape(panel, 20)
            setPadding(dp(16), dp(18), dp(16), dp(16))
            place(text(title, 16, heading = true))
        }
        body.place(panelView, top = 20)
        if (values.all { it == null }) {
            panelView.place(text(if (loadingReadings) "Loading history…" else if (readingError) "History unavailable" else "No history yet", 22, heading = true), top = 16)
            if (!loadingReadings) {
                val allowed = if (kind == WidgetKind.Feed) feedTrackingEnabled(this@MainActivity) else Readings.hasUsageAccess(this@MainActivity)
                panelView.place(text(when {
                    readingError -> "Try refreshing your activity."
                    !allowed -> "Enable tracking from the activity page to start recording daily totals."
                    kind == WidgetKind.Sleep -> "History appears after your first overnight estimate."
                    else -> "Daily totals will appear here as you use your phone."
                }, 14, muted), top = 8)
                panelView.place(button(if (readingError) "Try again" else "Back to ${kind.title}", quiet = true) {
                    if (readingError) retryReadings() else goBack()
                }, top = 12)
            }
            return@with
        }

        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        val result = text("", 40, heading = true).apply {
            fontFeatureSettings = "tnum"
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val dayLabel = button("", quiet = true) {}.apply {
            identify(this, "history:date")
            gravity = Gravity.CENTER
        }
        val periods = column()
        val chart = HistoryChart(this@MainActivity, accent, muted, line).apply {
            // Date buttons expose exact values for every bar to accessibility services.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (kind == WidgetKind.Sleep) formatAxis = { value ->
                val minutes = value.roundToInt()
                "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
            }
        }
        lateinit var previous: View
        lateinit var next: View
        lateinit var rangeButtons: List<View>

        fun updateHistory() {
            val selected = days.lastIndex - selectedDayOffset
            val label = if (kind == WidgetKind.Sleep) "Night ending ${days[selected].date.format(date)}"
                else when (selectedDayOffset) {
                    0 -> "Today · ${days[selected].date.format(date)}"
                    1 -> "Yesterday · ${days[selected].date.format(date)}"
                    else -> days[selected].date.format(date)
                }
            val value = values[selected]?.let(format) ?: "No data"
            dayLabel.text = label
            previous.contentDescription = "Previous day, ${days.getOrNull(selected - 1)?.date?.format(date) ?: "start of range"}"
            next.contentDescription = "Next day, ${days.getOrNull(selected + 1)?.date?.format(date) ?: "end of range"}"
            result.contentDescription = "${days[selected].date.format(date)}, $value"
            result.text = value
            result.textSize = if (values[selected] == null) 24f else 40f
            dayLabel.contentDescription = "Choose date. $label"
            previous.isEnabled = selectedDayOffset < historyRange - 1
            next.isEnabled = selectedDayOffset > 0
            val window = values.takeLast(historyRange)
            chart.show(window, days.takeLast(historyRange).map { it.date }, window.lastIndex - selectedDayOffset)
            rangeButtons.forEachIndexed { index, button ->
                button.isSelected = historyRanges[index] == historyRange
            }
            periods.removeAllViews()
            val sleep = sleepDetails.getOrNull(selected)
            if (sleep != null) {
                sleep.periods.forEachIndexed { index, period ->
                    periods.place(text("${if (sleep.periods.size > 1) "Period ${index + 1} · " else ""}${period.interval}", 14), top = 6)
                    periods.place(text(period.duration, 13, muted), top = 3)
                }
                if (sleep.awakeMinutes > 0) periods.place(text("${sleep.awakeMinutes} min awake between periods, excluded from sleep.", 13, muted), top = 10)
                periods.place(text("Estimated from phone inactivity.", 12, muted), top = 8)
            }
        }
        fun selectDay(offset: Int) {
            if (offset !in 0 until historyRange || offset == selectedDayOffset) return
            selectedDayOffset = offset
            updateHistory()
        }

        previous = button("", quiet = true) { selectDay(selectedDayOffset + 1) }.apply {
            identify(this, "history:previous")
            contentDescription = "Previous day"
            decorate(this, R.drawable.ic_arrow_left, 18, accent)
        }
        next = button("", quiet = true) { selectDay(selectedDayOffset - 1) }.apply {
            identify(this, "history:next")
            contentDescription = "Next day"
            decorate(this, R.drawable.ic_arrow_left, 18, accent)
            rotation = 180f
        }
        dayLabel.setOnClickListener {
            val selected = days[days.lastIndex - selectedDayOffset].date
            android.app.DatePickerDialog(this@MainActivity, { _, year, month, day ->
                val datePicked = LocalDate.of(year, month + 1, day)
                selectDay(java.time.temporal.ChronoUnit.DAYS.between(datePicked, days.last().date).toInt())
            }, selected.year, selected.monthValue - 1, selected.dayOfMonth).apply {
                val zone = java.time.ZoneId.systemDefault()
                datePicker.minDate = days[days.size - historyRange].date.atStartOfDay(zone).toInstant().toEpochMilli()
                datePicker.maxDate = days.last().date.atStartOfDay(zone).toInstant().toEpochMilli()
            }.show()
        }
        chart.onDaySelected = { index -> selectDay(historyRange - 1 - index) }
        rangeButtons = historyRanges.map { range ->
            button("$range days", quiet = true) {
                if (historyRange != range) {
                    historyRange = range
                    selectedDayOffset = selectedDayOffset.coerceAtMost(range - 1)
                    updateHistory()
                }
            }
        }

        panelView.place(equalRow(rangeButtons), top = 12)
        panelView.place(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(previous, LinearLayout.LayoutParams(dp(48), -2))
            addView(dayLabel, LinearLayout.LayoutParams(0, -2, 1f))
            addView(next, LinearLayout.LayoutParams(dp(48), -2))
        }, top = 10)
        panelView.place(result, top = 4)
        panelView.place(periods, top = 4)
        panelView.place(chart, top = 14, height = (160 * resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt())
        panelView.place(button(if (kind == WidgetKind.Sleep) "Latest estimate" else "Today", quiet = true) {
            val target = if (kind == WidgetKind.Sleep) (values.lastIndex - values.indexOfLast { it != null }).coerceIn(0, values.lastIndex) else 0
            if (target >= historyRange) historyRange = historyRanges.first { it > target }
            selectDay(target)
            updateHistory()
        }, top = 4)
        if (kind == WidgetKind.Sleep) panelView.place(text("Sleep duration · hours:minutes", 12, muted), top = 4)
        panelView.place(text("Tap or drag across the chart, or tap the date to choose a day. Gaps mean no data; a dot means zero.", 12, muted), top = 8)
        if (kind != WidgetKind.Sleep) panelView.place(text("Today's total is still in progress.", 12, muted), top = 4)
        if (kind == WidgetKind.Feed && !feedTrackingEnabled(this@MainActivity) ||
            kind != WidgetKind.Feed && !Readings.hasUsageAccess(this@MainActivity)) {
            panelView.place(text("Tracking is off. Older readings are still available.", 13, muted), top = 12)
            panelView.place(button("Tracking settings", quiet = true) { navigate(Screen.FeatureSettings) }, top = 8)
        }
        updateHistory()
    }

    @SuppressLint("GestureBackNavigation") // Android 13 and later use the registered callback.
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < 33 && screen != Screen.Home) goBack() else super.onBackPressed()
    }

    private fun renderHome() = with(ui) {
        val number = NumberFormat.getIntegerInstance()
        val feed = feedReading
        body.place(text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), 14, muted))
        body.place(text("Today", 32, heading = true), top = 6)
        if (readingError) {
            body.place(text("Couldn't refresh your readings.", 14, muted), top = 12)
            body.place(button("Try again", quiet = true) { retryReadings() }, top = 4)
        }
        body.place(metricRow("App Unlocks", reading.count?.let(number::format) ?: emptyReadingLabel(WidgetKind.Unlocks),
            if (reading.count != null) "Phone unlocks today" else if (Readings.hasUsageAccess(this@MainActivity)) "View phone activity" else "Allow access to start counting", R.drawable.ic_lock_keyhole) {
            showDashboard(WidgetKind.Unlocks)
        }, top = 20)
        body.place(metricRow("Sleep", sleepReading.sleep?.duration ?: emptyReadingLabel(WidgetKind.Sleep),
            sleepReading.sleep?.let { "${if (it.periods.size > 1) "${it.periods.size} periods · " else ""}Night ending ${wakeDate(it).format(DateTimeFormatter.ofPattern("d MMM"))}" }
                ?: if (Readings.hasUsageAccess(this@MainActivity)) "View your sleep schedule and history" else "Allow access to estimate sleep", R.drawable.ic_moon) {
            showDashboard(WidgetKind.Sleep)
        }, top = 12)
        body.place(metricRow("Feed Activity", feed.count?.let(number::format) ?: emptyReadingLabel(WidgetKind.Feed),
            if (FeedCounter.connected) "Items seen today" else if (feedTrackingEnabled(this@MainActivity)) "Connecting to feed tracking" else if (feed.count != null) "Tracking paused · view details" else "Choose to enable feed tracking", R.drawable.ic_panels_top_left) {
            showDashboard(WidgetKind.Feed)
        }, top = 12)
    }

    override fun onDestroy() {
        readingGeneration++
        discardPrompt?.dismiss()
        updates.close()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        updates.onResult(request, result)
    }

    private fun renderDetails() = renderWidgetEditor(isNew = true)

    private fun renderWidgetSettings() = renderWidgetEditor(isNew = false)

    private fun widgetChoice(title: String, appearance: Appearance, design: Design, action: () -> Unit) = with(ui) {
        LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x28696969), shape(panel, 16), null)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(ImageView(this@MainActivity).apply {
                val actual = currentReading(kind)
                setImageBitmap(UnlockArt.bitmap(SizeF(70f, 70f), design, if (actual.count == null && actual.sleep == null) sample(kind) else actual, appearance))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(70), dp(70)).apply { marginEnd = dp(12) })
            addView(actionRow(title, "${if (appearance.light) "Light" else "Dark"} · ${appearance.color.title} · ${appearance.opacity}% opacity", action = action).apply {
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            },
                LinearLayout.LayoutParams(0, -2, 1f))
            identify(this, "widget:$title")
            buttonSemantics(this, "$title, ${if (appearance.light) "Light" else "Dark"}, ${appearance.color.title}, ${appearance.opacity}% opacity. Edit widget")
            setOnClickListener { action() }
        }
    }

    private fun renderWidgetEditor(isNew: Boolean) = with(ui) {
        val ids = kind.ids(this@MainActivity).sorted()
        body.place(text(if (isNew) "Add widget" else "Edit widget", 28, heading = true))
        body.place(text(kind.title, 14, muted), top = 6)
        if (!isNew && selectedId !in ids) {
            draft = null
            body.place(text("This widget is no longer on your home screen.", 16, muted), top = 20)
            if (!launcherConfig) body.place(button("Back to widgets") {
                draft = null
                if (navigation.parent?.page == Screen.Widgets) leavePage()
                else {
                    intent = Intent(this@MainActivity, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                    entryMode = AppEntryMode.App
                    navigation.clear()
                    navigation.push(PageLocation(Screen.Home, kind.name))
                    navigation.push(PageLocation(Screen.Dashboard, kind.name))
                    screen = Screen.Widgets
                    restoredScroll = 0
                    render()
                }
            }, top = 16)
            footer.place(button(if (launcherConfig) "Cancel" else "Close", primary = true) { leavePage() })
            return@with
        }
        val baseline = if (isNew) newWidgetBase ?: Appearance(light = !dark, design = kind.design(this@MainActivity, "").id).also { newWidgetBase = it }
            else savedAppearance(selectedId)
        val appearance = draft ?: baseline
        val preview = ImageView(this@MainActivity)
        val sampleNote = text("", 13, muted)
        body.place(previewStage(preview, appearance, previewSize), top = 16, height = stageHeight())
        body.place(sampleNote, top = 8)
        updateEditorReading = {
            val actual = currentReading(kind)
            val useSample = actual.count == null && actual.sleep == null
            updatePreview(preview, draft ?: baseline, previewSize, if (useSample) sample(kind) else actual)
            val note = when {
                loadingReadings && useSample -> "Sample preview · loading your reading"
                useSample && readingError -> "Sample preview · your reading is currently unavailable"
                useSample && kind == WidgetKind.Sleep && Readings.hasUsageAccess(this@MainActivity) -> "Sample preview · your first estimate appears after a night of inactivity"
                useSample -> "Sample preview · enable tracking in the app for live data"
                readingError -> "Last reading · refresh unavailable"
                else -> "Your latest reading · each widget has its own appearance"
            }
            sampleNote.accessibilityLiveRegion = if (lastPreviewNote != note) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
            if (sampleNote.text.toString() != note) sampleNote.text = note
            lastPreviewNote = note
        }
        updateEditorReading?.invoke()
        if (kind != WidgetKind.Sleep) {
            val choices = if (kind == WidgetKind.Feed) FeedReadings.designs else Catalog.designs(this@MainActivity)
            val current = kind.design(this@MainActivity, appearance.design)
            val title = if (kind == WidgetKind.Feed) "Feed source" else "Design"
            body.place(actionRow(title, current.title) {
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle(title)
                    .setSingleChoiceItems(choices.map { it.title }.toTypedArray(), choices.indexOf(current)) { dialog, index ->
                        dialog.dismiss()
                        changeDraft(appearance.copy(design = choices[index].id))
                    }.setNegativeButton("Cancel", null))
            }, top = 16)
        }
        body.place(text("Widget theme", 15, heading = true), top = 18)
        body.place(equalRow(listOf(
            button("Dark", selected = !appearance.light) { changeDraft(appearance.copy(light = false)) },
            button("Light", selected = appearance.light) { changeDraft(appearance.copy(light = true)) },
        )), top = 10)
        body.place(button(if (advancedAppearance) "Hide appearance options" else "More appearance options", quiet = true) {
            advancedAppearance = !advancedAppearance
            render(preserveScroll = true)
        }.apply { identify(this, "appearance:advanced") }, top = 10)
        if (advancedAppearance) {
            body.place(actionRow("Background color", appearance.color.title) {
                val colors = WidgetColor.entries
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Background color")
                    .setSingleChoiceItems(colors.map { it.title }.toTypedArray(), appearance.color.ordinal) { dialog, which ->
                        dialog.dismiss()
                        changeDraft(appearance.copy(color = colors[which]))
                    }.setNegativeButton("Cancel", null))
            }, top = 10)
            body.place(actionRow("Layout", if (appearance.minimal) "Minimal" else "Detailed") {
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Layout")
                    .setSingleChoiceItems(arrayOf("Detailed", "Minimal"), if (appearance.minimal) 1 else 0) { dialog, which ->
                        dialog.dismiss()
                        changeDraft(appearance.copy(minimal = which == 1))
                    }.setNegativeButton("Cancel", null))
            }, top = 8)
        } else body.place(text("${appearance.color.title} · ${appearance.opacity}% opacity · ${if (appearance.minimal) "Minimal" else "Detailed"}", 13, muted), top = 4)

        val changed = appearance != baseline
        val save = button(if (isNew) if (pinPending) "Finish on your home screen…" else "Add to home screen"
            else if (changed || launcherConfig) "Save widget" else "Done", primary = true) {
            val value = draft ?: baseline
            if (isNew) pin(kind, kind.design(this@MainActivity, value.design), value)
            else if (value == baseline && !launcherConfig) leavePage()
            else {
                val updated = WidgetAppearance.save(this@MainActivity, selectedId, value)
                if (updated) {
                    draft = null
                    if (launcherConfig) {
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, selectedId))
                        finish()
                    } else {
                        leavePage()
                        Toast.makeText(this@MainActivity, "Widget saved", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this@MainActivity, "Widget was removed from your home screen", Toast.LENGTH_SHORT).show()
                    draft = null
                    render(preserveScroll = true)
                }
            }
        }.apply { isEnabled = !pinPending }
        if (advancedAppearance) {
            val opacity = text(getString(R.string.widget_opacity_value, appearance.opacity), 14)
            body.place(opacity, top = 16)
            body.place(SeekBar(this@MainActivity).apply {
                min = WidgetAppearance.MIN_OPACITY
                max = WidgetAppearance.MAX_OPACITY
                progress = appearance.opacity
                minimumHeight = dp(48)
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                identify(this, "appearance:opacity")
                contentDescription = "Background opacity"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        draft = (draft ?: baseline).copy(opacity = value)
                        opacity.text = getString(R.string.widget_opacity_value, value)
                        updateEditorReading?.invoke()
                        if (!isNew && !launcherConfig) save.text = if (draft != baseline) "Save widget" else "Done"
                    }
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            }, top = 4)
        }
        footer.place(save)
        if (widgetEntry && !launcherConfig && navigation.parent == null) {
            body.place(button("View ${kind.title} activity", quiet = true) {
                confirmLeaving {
                    draft = null
                    intent = Intent(this@MainActivity, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                    entryMode = AppEntryMode.App
                    navigation.push(PageLocation(Screen.Home, kind.name))
                    screen = Screen.Dashboard
                    restoredScroll = 0
                    render()
                }
            }, top = 16)
        }
    }

    private fun chooseSize() = with(ui) {
        val sizes = column().apply { setPadding(dp(22), dp(12), dp(22), dp(6)) }
        var width = columns
        var height = rows
        sizes.place(sizeRow("Width", width) { width = it })
        sizes.place(sizeRow("Height", height) { height = it }, top = 12)
        sizes.place(text("Preview only. Resize the placed widget on your home screen.", 13, muted), top = 12)
        showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Preview size").setView(sizes)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                columns = width
                rows = height
                render(preserveScroll = true)
            })
    }

    private fun showPicker(builder: AlertDialog.Builder) = with(ui) {
        builder.show().apply {
            window?.setBackgroundDrawable(shape(background, 24, line))
            getButton(AlertDialog.BUTTON_POSITIVE)?.isAllCaps = false
            getButton(AlertDialog.BUTTON_NEGATIVE)?.isAllCaps = false
        }
    }

    private fun sizeRow(axis: String, selected: Int, change: (Int) -> Unit) = with(ui) {
        column().apply {
            place(text(axis, 14, muted))
            val choices = mutableListOf<android.widget.Button>()
            val row = equalRow((1..4).map { cells ->
                button(cells.toString(), selected = cells == selected) {
                    choices.forEachIndexed { index, button -> button.isSelected = index + 1 == cells }
                    change(cells)
                }.apply {
                    identify(this, "size:$axis:$cells")
                    minimumWidth = dp(48)
                    contentDescription = "$axis $cells ${if (cells == 1) "cell" else "cells"}"
                    setPadding(dp(4), dp(9), dp(4), dp(9))
                    choices.add(this)
                }
            })
            place(row, top = 8)
        }
    }

    private fun changeDraft(appearance: Appearance) {
        draft = appearance
        render(preserveScroll = true)
    }

    private fun updatePreview(view: ImageView, appearance: Appearance, size: SizeF, reading: Reading) {
        val design = (if (reading.isFeed) WidgetKind.Feed else if (reading.isSleep) WidgetKind.Sleep else WidgetKind.Unlocks).design(this, appearance.design)
        view.setImageBitmap(UnlockArt.bitmap(size, design, reading, appearance))
        view.contentDescription = reading.descriptionFor(design)
    }

    private fun stageHeight(): Int {
        val height = resources.configuration.screenHeightDp
        return (height * .28f).toInt().coerceIn(160, 224)
    }

    private fun previewStage(preview: ImageView, appearance: Appearance, size: SizeF, sample: Boolean = false) = with(ui) {
        FrameLayout(this@MainActivity).apply {
            background = shape(panel, 24, line)
            clipToOutline = true
            addView(ImageView(this@MainActivity).apply {
                setImageResource(if (appearance.light) R.drawable.gallery_art_light else R.drawable.gallery_art)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(-1, -1))
            val clearance = dp(16)
            preview.scaleType = ImageView.ScaleType.FIT_CENTER
            addView(preview, FrameLayout.LayoutParams(-1, -1).apply {
                setMargins(clearance, dp(52), clearance, dp(if (sample) 44 else 16))
            })
            // Enlarge the in-app preview slightly at 1×1 while retaining its real artwork and ratio.
            val limit = dp(if (size.width == 62f && size.height == 62f) 100 else 74) / 62f
            fun fitPreview() {
                val width = preview.width.coerceAtLeast(1)
                val height = preview.height.coerceAtLeast(1)
                val scale = minOf(limit, width / size.width, height / size.height)
                val x = ((width - size.width * scale) / 2).toInt().coerceAtLeast(0)
                val y = ((height - size.height * scale) / 2).toInt().coerceAtLeast(0)
                if (preview.paddingLeft != x || preview.paddingTop != y) preview.setPadding(x, y, x, y)
            }
            preview.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) fitPreview()
            }
            val sizeButton = button("Preview size $columns × $rows") { chooseSize() }
            addView(sizeButton, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                marginEnd = dp(8)
                topMargin = dp(4)
            })
            sizeButton.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val params = preview.layoutParams as FrameLayout.LayoutParams
                val top = sizeButton.height + dp(8)
                if (params.topMargin != top) {
                    params.topMargin = top
                    preview.layoutParams = params
                }
            }
            if (sample) {
                addView(text("Sample preview", 12).apply {
                    background = shape(panel, 7, line)
                    setPadding(dp(8), dp(5), dp(8), dp(5))
                }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = dp(12)
                    bottomMargin = dp(12)
                })
            }
        }
    }

    private fun equalRow(buttons: List<View>) = LinearLayout(this).apply {
        isBaselineAligned = false
        buttons.forEachIndexed { index, button ->
            addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) marginStart = ui.dp(6)
            })
        }
    }

    private fun askForUsageAccess() {
        openAndroidSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), "Open Usage Access in Android settings, choose Widgets and allow access.")
    }

    private fun openAndroidSettings(target: Intent, fallback: String) {
        try {
            startActivity(target)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, fallback, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, fallback, Toast.LENGTH_LONG).show()
        }
    }

    private fun usageAccessControl(message: String) = with(ui) {
        body.place(text(message, 14, muted), top = 12)
        body.place(text("In Android settings, choose Widgets and turn on Usage Access. Then come back here.", 13, muted), top = 8)
        body.place(button("Open Usage Access", primary = true) { askForUsageAccess() }, top = 12)
    }

    private fun currentReading(kind: WidgetKind) = when (kind) {
        WidgetKind.Unlocks -> reading
        WidgetKind.Sleep -> sleepReading
        WidgetKind.Feed -> feedReading
    }

    private fun feedControls() = with(ui) {
        body.place(text("Feed tracking is off. To start, open Android Accessibility, choose downloaded apps, and turn on Feed Activity.", 14, muted), top = 12)
        body.place(button("Set up feed tracking", primary = true) { openFeedSettings() }, top = 12)
    }

    private fun openFeedSettings() {
        openAndroidSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "Open Android Accessibility, choose Widgets, then turn on Feed Activity.")
    }

    private fun sample(kind: WidgetKind): Reading {
        if (kind == WidgetKind.Feed) return Reading(43, listOf(14, 9, 8, 5, 7), "Today", isFeed = true)
        if (kind == WidgetKind.Unlocks) return Reading.sample
        val wake = java.time.LocalDate.now().atTime(7, 0).atZone(java.time.ZoneId.systemDefault())
        val estimate = SleepEstimate(
            wake.minusHours(7).minusMinutes(45).toInstant().toEpochMilli(),
            wake.toInstant().toEpochMilli(),
        )
        return Reading(null, emptyList(), "Sample sleep estimate", sleep = estimate, isSleep = true)
    }

    private fun scheduleTimes(schedule: SleepSchedule): String {
        val format = android.text.format.DateFormat.getTimeFormat(this)
        fun time(value: java.time.LocalTime) = format.format(java.util.Date.from(LocalDate.now().atTime(value)
            .atZone(java.time.ZoneId.systemDefault()).toInstant()))
        return "${time(schedule.bedtime)} to ${time(schedule.wakeTime)}"
    }

    private fun sleepControls() = with(ui) {
        val schedule = SleepReadings.schedule(this@MainActivity)
        val format = android.text.format.DateFormat.getTimeFormat(this@MainActivity)
        fun timeRow(label: String, time: java.time.LocalTime, update: (java.time.LocalTime) -> SleepSchedule) {
            val date = java.time.LocalDate.now().atTime(time).atZone(java.time.ZoneId.systemDefault()).toInstant()
            body.place(actionRow(label, format.format(java.util.Date.from(date))) {
                android.app.TimePickerDialog(this@MainActivity, { _, hour, minute ->
                    val next = update(java.time.LocalTime.of(hour, minute))
                    if (next.bedtime == next.wakeTime) {
                        Toast.makeText(this@MainActivity, "Choose different bedtime and wake times", Toast.LENGTH_LONG).show()
                        return@TimePickerDialog
                    }
                    SleepReadings.save(this@MainActivity, next)
                    refreshHistory()
                    render(preserveScroll = true)
                    Toast.makeText(this@MainActivity, "Sleep schedule saved", Toast.LENGTH_SHORT).show()
                }, time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(this@MainActivity)).show()
            }, top = 8)
        }
        body.place(text("Changes save as soon as you choose a time.", 13, muted), top = 12)
        timeRow("Usual bedtime", schedule.bedtime) { schedule.copy(bedtime = it) }
        timeRow("Usual wake time", schedule.wakeTime) { schedule.copy(wakeTime = it) }
    }

    private fun checkPinResult(): Boolean {
        val token = pendingPinToken ?: return false
        val prefs = getSharedPreferences("widget_pin_results", MODE_PRIVATE)
        val id = prefs.getInt(token, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return false
        prefs.edit().remove(token).apply()
        pendingPinToken = null
        pinPending = false
        pinAwaitingReturn = false
        if (screen == Screen.Preview) {
            draft = null
            newWidgetBase = null
            if (navigation.parent?.page == Screen.Widgets) leavePage()
            else {
                navigation.clear()
                navigation.push(PageLocation(Screen.Home, kind.name))
                navigation.push(PageLocation(Screen.Dashboard, kind.name))
                screen = Screen.Widgets
                restoredScroll = 0
                render()
            }
            Toast.makeText(this, "Widget added", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private fun pin(kind: WidgetKind, design: Design, appearance: Appearance) {
        if (pinPending) return
        if (manager.isRequestPinAppWidgetSupported) {
            val baseline = kind.ids(this).toSet()
            val token = UUID.randomUUID().toString()
            val extras = Bundle().apply {
                val actual = currentReading(kind)
                val preview = if (actual.count == null && actual.sleep == null) sample(kind) else actual
                putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW,
                    previewWidget(this@MainActivity, design, preview, appearance, previewSize))
            }
            val intent = Intent(this, kind.provider).apply {
                action = PIN_UNLOCKS_WIDGET
                data = Uri.fromParts("widgets", UUID.randomUUID().toString(), null)
                putExtra(EXTRA_DESIGN, design.id)
                putExtra(EXTRA_LIGHT, appearance.light)
                putExtra(EXTRA_OPACITY, appearance.opacity)
                putExtra(EXTRA_COLOR, appearance.color.name)
                putExtra(EXTRA_MINIMAL, appearance.minimal)
                putExtra(EXTRA_PIN_TOKEN, token)
            }
            // The launcher fills in the new widget ID.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(this, 0, intent, mutable or PendingIntent.FLAG_ONE_SHOT)
            if (manager.requestPinAppWidget(kind.component(this), extras, callback)) {
                pendingPinToken = token
                pinBaseline = baseline
                pinPending = true
                pinAwaitingReturn = false
                render(preserveScroll = true)
                return
            }
            callback.cancel()
        }

        AlertDialog.Builder(this).setTitle("Add ${kind.title}")
            .setMessage("Touch and hold an empty spot on your home screen. Open the widget picker and find ${kind.title}.")
            .setPositiveButton("Got it", null).show()
    }
}
