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
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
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
import com.widgets.gallery.AppPage as Screen

class MainActivity : Activity() {
    private val ui by lazy { GalleryStyle(this) }
    private val dashboard by lazy { DashboardViews(this, ui) }
    private val updates by lazy { UpdatePrompt(this, ::showPicker) }
    private val manager by lazy { AppWidgetManager.getInstance(this) }
    private lateinit var scroll: ScrollView
    private lateinit var headerRegion: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var body: LinearLayout
    private var kind = WidgetKind.Unlocks
    private var awayReading = AwayReadings.unavailable("Waiting for Sleep")
    private var sleepReading = Reading(null, emptyList(), "No estimate yet", isSleep = true)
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
    private var historyRange = logRanges.first()
    private var selectedDayOffset = 0
    private var showChart = false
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
    private val updatePermission = 87
    private val updateListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == UpdateChecks.available && screen == Screen.Home) render(preserveScroll = true)
    }
    private val trackingObserver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == WIDGET_PIN_CONFIRMED) {
                checkPinResult()
                return
            }
            if (intent.action != TRACKING_STATE_CHANGED) {
                UnlockRefresh.enqueue(this@MainActivity, WidgetKind.Water.ids(this@MainActivity))
                render(preserveScroll = true)
            }
            refreshHistory()
            if (screen == Screen.FeatureSettings || screen == Screen.Dashboard || screen == Screen.Home) render(preserveScroll = true)
        }
    }

    override fun onStart() {
        super.onStart()
        UpdateChecks.prefs(this).registerOnSharedPreferenceChangeListener(updateListener)
        val filter = IntentFilter(TRACKING_STATE_CHANGED).apply {
            addAction(WIDGET_PIN_CONFIRMED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        androidx.core.content.ContextCompat.registerReceiver(this, trackingObserver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        UpdateChecks.prefs(this).unregisterOnSharedPreferenceChangeListener(updateListener)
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
        savedInstanceState?.getIntArray("tabOffsets")?.copyInto(offsets)
        WidgetKind.entries.forEach { strips[it] = savedInstanceState?.getInt("strip.$it") ?: 0 }
        gallery = savedInstanceState?.getBoolean("gallery") ?: false
        restoredScroll = savedInstanceState?.getInt("scrollY")
        columns = savedInstanceState?.getInt("columns", 2)?.coerceIn(1, 4) ?: 2
        rows = savedInstanceState?.getInt("rows", 2)?.coerceIn(1, 4) ?: 2
        val intentKind = WidgetKind.entries.firstOrNull { it.name == intent.action }
        screen = Screen.entries.firstOrNull { it.name == savedInstanceState?.getString("screen") }
            ?: when {
                widgetEntry -> Screen.WidgetSettings
                intentKind != null -> Screen.Dashboard
                else -> Screen.Home
            }
        historyRange = savedInstanceState?.getInt("historyRange")?.takeIf { it in logRanges } ?: logRanges.first()
        selectedDayOffset = (savedInstanceState?.getInt("selectedDayOffset") ?: 0).coerceIn(0, historyRange - 1)
        showChart = savedInstanceState?.getBoolean("showChart") ?: false
        selectedId = savedInstanceState?.getInt("selectedId")
            ?: intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val placedKind = if (widgetEntry) WidgetKind.entries.firstOrNull { selectedId in it.ids(this) } else null
        kind = placedKind ?: WidgetKind.entries.firstOrNull { it.name == savedInstanceState?.getString("kind") }
            ?: intentKind ?: WidgetKind.Unlocks
        if (savedInstanceState == null && kind == WidgetKind.Away) columns = 4
        draft = savedInstanceState?.getBundle("draft")?.let(::readAppearance)

        @Suppress("DEPRECATION")
        val savedTrail = savedInstanceState?.getParcelableArrayList<Bundle>("pageTrail").orEmpty()
        navigation = PageHistory(savedTrail.mapNotNull { entry ->
            val page = Screen.entries.firstOrNull { it.name == entry.getString("page") } ?: return@mapNotNull null
            PageLocation(page, entry.getString("feature") ?: kind.name, entry.getInt("y"),
                entry.getInt("range", 7), entry.getInt("day"), entry.getBoolean("chart"))
        })
        if (launcherConfig) setResult(RESULT_CANCELED)

        headerRegion = ui.column().apply { setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4)) }
        content = ui.column().apply { setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(20)) }
        footer = ui.column().apply { setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(10)) }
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
        UpdateChecks.schedule(this)
        if (intent.action == UpdateChecks.open && !widgetEntry) {
            intent.action = Intent.ACTION_MAIN
            updates.check()
        }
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
        value.custom?.let { putInt("custom", it) }
    }

    private fun readAppearance(value: Bundle) = Appearance(value.getInt("opacity", 100), value.getBoolean("light"),
        value.getString("design") ?: "classic", WidgetColor.fromId(value.getString("color")), value.getBoolean("minimal"), value.getInt("custom").takeUnless { it == 0 })

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == updatePermission) {
            UpdateChecks.notifyIfNeeded(this)
            render(preserveScroll = true)
            return
        }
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
        outState.putInt("columns", columns)
        outState.putInt("rows", rows)
        outState.putString("screen", screen.name)
        outState.putInt("historyRange", historyRange)
        outState.putInt("selectedDayOffset", selectedDayOffset)
        outState.putBoolean("showChart", showChart)
        outState.putIntArray("tabOffsets", offsets)
        strips.forEach { (feature, x) -> outState.putInt("strip.$feature", x) }
        outState.putBoolean("gallery", gallery)
        outState.putInt("scrollY", restoredScroll ?: scroll.scrollY)
        outState.putInt("selectedId", selectedId)
        outState.putParcelableArrayList("pageTrail", ArrayList(navigation.entries.map { entry ->
            Bundle().apply {
                putString("page", entry.page.name)
                putString("feature", entry.feature)
                putInt("y", entry.scrollY)
                putInt("range", entry.historyRange)
                putInt("day", entry.dayOffset)
                putBoolean("chart", entry.showChart)
            }
        }))
        draft?.let { outState.putBundle("draft", appearanceBundle(it)) }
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
        Screen.Home -> if (gallery) "Widgets" else "Today"
        Screen.Dashboard -> kind.title
        Screen.History -> if (kind == WidgetKind.Feed) "Reels log" else "${kind.title} log"
        Screen.Widgets -> "Home screen widgets"
        Screen.Preview -> "Add widget"
        Screen.WidgetSettings -> "Edit widget"
        Screen.FeatureSettings -> if (kind == WidgetKind.Water) "Water settings" else if (kind == WidgetKind.Sleep) "Sleep schedule" else "Tracking options"
        Screen.Settings -> "Settings"
    }

    private fun header() = with(ui) {
        LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (screen != Screen.Home) {
                val parent = navigation.parent
                val label = when {
                    parent != null -> "Back to ${pageTitle(parent.page)}"
                    launcherConfig -> "Cancel"
                    widgetEntry -> "Close"
                    else -> "Back"
                }
                addView(iconButton(R.drawable.ic_arrow_left, label) { goBack() },
                    LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(4) })
            }
            addView(text(pageTitle(screen), 23, heading = true), LinearLayout.LayoutParams(0, -2, 1f))
            when (screen) {
                Screen.Home -> addView(button("Settings", quiet = true) { navigate(Screen.Settings) })
                Screen.Dashboard -> addView(iconButton(R.drawable.ic_ellipsis,
                    if (kind == WidgetKind.Water) "Water settings" else if (kind == WidgetKind.Sleep) "Sleep schedule" else "Tracking options") { navigate(Screen.FeatureSettings) },
                    LinearLayout.LayoutParams(dp(48), dp(48)))
                else -> Unit
            }
        }
    }

    private fun currentLocation() = PageLocation(screen, kind.name, restoredScroll ?: scroll.scrollY, historyRange, selectedDayOffset, showChart)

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
            showChart = parent.showChart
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
        historyRange = logRanges.first()
        selectedDayOffset = 0
        showChart = false
        restoredScroll = 0
        render()
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        discardPrompt?.dismiss()
        discardPrompt = null
        if (newIntent.action == UpdateChecks.open) {
            updates.check()
            return
        }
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
            awayReading = AwayReadings.unavailable("Enable Usage Access")
            sleepReading = Reading(null, emptyList(), "Enable Usage Access", isSleep = true)
        }
        // The worker also saves history. Phone-event queries never block navigation or taps.
        UnlockRefresh.enqueue(this) { captured ->
            val snapshot = runCatching {
                val context = applicationContext
                ReadingSnapshot(captured?.unlocks ?: Readings.read(context),
                    captured?.sleep ?: SleepReadings.read(context),
                    captured?.away ?: AwayReadings.read(context), FeedReadings.read(context),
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
                        awayReading != next.away || feedReading != next.feed || history != next.history
                    reading = next.unlocks
                    awayReading = next.away
                    sleepReading = resolvedSleep
                    feedReading = next.feed
                    history = next.history
                    updateFeatureStatus?.invoke()
                    if (screen == Screen.Preview || screen == Screen.WidgetSettings) updateEditorReading?.invoke()
                    else if ((changed || wasLoading) && !hasUnsavedAppearance() && discardPrompt?.isShowing != true &&
                        screen != Screen.FeatureSettings && screen != Screen.Settings &&
                        !(screen == Screen.Home && gallery)) render(preserveScroll = true)
                }, {
                    readingError = true
                    updateFeatureStatus?.invoke()
                    if (screen == Screen.Preview || screen == Screen.WidgetSettings) updateEditorReading?.invoke()
                    else if (!hasUnsavedAppearance()) render(preserveScroll = true)
                })
            }
        }
    }

    private data class ReadingSnapshot(val unlocks: Reading, val sleep: Reading, val away: Reading, val feed: Reading, val history: List<HistoryDay>)

    private fun emptyReadingLabel(feature: WidgetKind): String = when {
        (feature == WidgetKind.Feed && !feedTrackingEnabled(this)) ||
            (feature != WidgetKind.Feed && !Readings.hasUsageAccess(this)) -> if (feature == WidgetKind.Feed) "Tracking off" else "Set up tracking"
        feature == WidgetKind.Feed && !FeedCounter.connected && feedTrackingEnabled(this) -> "Connecting…"
        loadingReadings -> "Loading…"
        readingError || (feature == WidgetKind.Unlocks && reading.count == null) ||
            (feature == WidgetKind.Sleep && sleepReading.label == "Sleep unavailable") -> "Reading unavailable"
        feature == WidgetKind.Away -> if (awayReading.label == "Away unavailable") "Reading unavailable" else "Waiting for wake-up"
        feature == WidgetKind.Sleep -> "No estimate yet"
        else -> "No reading yet"
    }

    private fun retryReadings() {
        refreshHistory()
        render(preserveScroll = true)
    }

    private fun renderDashboard() = with(ui) {
        val current = currentReading(kind)
        val allowed = trackingAllowed(kind)
        val label = when (kind) {
            WidgetKind.Water -> "Water today"
            WidgetKind.Away -> "Screen off since waking"
            WidgetKind.Unlocks -> "Unlocks today"
            WidgetKind.Sleep -> current.sleep?.let { "Night ending ${wakeDate(it).format(logDateFormat)}" } ?: "Estimated sleep"
            WidgetKind.Feed -> "Items seen today"
        }
        val log = activityLog()
        val week = DashboardWeek(log)
        val value = readingValue(current)
        val status = emptyReadingLabel(kind)
        val detail = when {
            !allowed && value == null -> null
            current.away?.minutes == 0 -> "No screen-off breaks of a minute yet"
            value == null -> status
            current.water != null -> "${current.water.status} · Goal ${formatLogValue(current.water.goal)} ml"
            current.sleep != null -> current.sleep.interval + if (current.label == "Saved estimate")
                "\nSaved estimate" else "\nEstimated from phone inactivity"
            current.away != null -> {
                val away = current.away
                val start = android.text.format.DateFormat.getTimeFormat(this@MainActivity).format(java.util.Date(away.start))
                val source = if (away.scheduled) "Scheduled wake-up" else "Estimated wake-up"
                val longest = away.periods.maxOfOrNull { (it.end - it.start) / 60000 }
                "$source at $start" + if (longest != null) "\nLongest break · $longest min" else ""
            }
            kind == WidgetKind.Unlocks -> week.days.getOrNull(5)?.value?.let { "Yesterday · ${formatLogValue(it)}" }
            else -> null
        }
        val hero = dashboard.hero(kind, label, value, detail)
        body.place(hero)
        current.water?.let {
            hero.place(dashboard.meter(it.fraction), top = 12, height = 7)
            waterButtons(it)
        }
        current.away?.let { day ->
            val elapsed = day.now - day.start
            if (elapsed > 0) {
                val fraction = day.periods.sumOf { it.end - it.start }.toFloat() / elapsed
                hero.place(dashboard.meter(fraction), top = 14, height = 8)
                hero.place(text("${Math.round(100 * fraction)}% of waking time off screen", 13, muted), top = 8)
            }
        }
        if (kind == WidgetKind.Feed && current.count != null) {
            FeedSource.entries.sortedByDescending { current.countFor(it.design) }.forEach { source ->
                val n = current.countFor(source.design)
                hero.place(text("${source.label}   ${formatLogValue(n)}", 14), top = 10)
                if (n != null) hero.place(dashboard.meter(n.toFloat() / current.count.coerceAtLeast(1)), top = 4, height = 5)
            }
        }
        if (!allowed) {
            val message = when (kind) {
                WidgetKind.Water -> ""
                WidgetKind.Away -> "Allow Usage Access for Sleep to estimate wake-up and Away to track screen-off time."
                WidgetKind.Unlocks -> "Allow Usage Access for Widgets to count phone unlocks."
                WidgetKind.Sleep -> "Allow Usage Access for Widgets to estimate sleep."
                WidgetKind.Feed -> if (value != null) "Tracking paused. This is the last count for today."
                    else "Turn on Feed Activity in Android Accessibility to start counting."
            }
            body.place(text(message, 14, muted), top = 6)
            body.place(trackingButton(), top = 8)
        } else if (readingError || (value == null && !loadingReadings && status == "Reading unavailable")) {
            if (value != null) body.place(text("Couldn't refresh. Showing the last reading.", 14, muted), top = 6)
            body.place(button("Try again") { retryReadings() }, top = 8)
        } else if (kind == WidgetKind.Away && current.away == null && !loadingReadings) {
            body.place(text("Away starts at your estimated wake-up time or your scheduled wake-up if no estimate is available.", 14, muted), top = 6)
        } else if (kind == WidgetKind.Sleep && value == null && !loadingReadings) {
            body.place(text("An estimate appears after a night of phone inactivity.", 14, muted), top = 6)
        }

        body.place(dashboard.week(kind, week, current.water?.goal) { n ->
            if (kind == WidgetKind.Water && n != null) "${formatLogValue(n)} ml" else formatLogValue(n)
        }, top = 14)
        val count = kind.ids(this@MainActivity).size
        if (count > 0) body.place(actionRow("Home screen widgets",
            resources.getQuantityString(R.plurals.placed_widgets, count, count)) { navigate(Screen.Widgets) }, top = 8)
        footer.place(button("Add widget", primary = true) { startNewWidget() })
    }

    private fun readingValue(data: Reading): String? = data.water?.let { "${logNumberFormat.format(it.ml)} ml" }
        ?: data.away?.visibleDuration ?: data.sleep?.duration ?: data.count?.let(logNumberFormat::format)

    private val logNumberFormat by lazy(LazyThreadSafetyMode.NONE) { NumberFormat.getIntegerInstance() }
    private val logDateFormat: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    private val homeDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM")
    private val rowSleepDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")
    private data class GalleryBitmapKey(val feature: WidgetKind, val designId: String, val width: Int, val light: Boolean)
    private val galleryBitmaps = HashMap<GalleryBitmapKey, android.graphics.Bitmap>()

    private fun logLabel() = if (kind == WidgetKind.Feed) "Reels log" else "Log"

    private fun wakeDate(sleep: SleepEstimate): LocalDate = java.time.Instant.ofEpochMilli(sleep.wakeTime)
        .atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    private fun trackingAllowed(feature: WidgetKind) =
        feature == WidgetKind.Water || if (feature == WidgetKind.Feed) feedTrackingEnabled(this) else Readings.hasUsageAccess(this)

    private fun trackingButton() = with(ui) {
        if (kind == WidgetKind.Feed) button("Set up feed tracking", primary = true) { openFeedSettings() }
        else button("Open Usage Access", primary = true) { askForUsageAccess() }
    }

    private fun activityLog(): ActivityLog {
        val today = LocalDate.now()
        val days = history.takeIf { it.lastOrNull()?.date == today }
            ?: historyDates(today, HISTORY_DAYS).map { HistoryDay(it, null, null, null) }
        return when (kind) {
            WidgetKind.Water -> Drinks.log(this, today)
            WidgetKind.Away -> ActivityLog(days.map { day ->
                LogDay(day.date, if (day.date == today) awayReading.away?.minutes ?: day.awayMinutes else day.awayMinutes)
            })
            WidgetKind.Unlocks -> unlockLog(days, today, reading.count)
            WidgetKind.Sleep -> sleepLog(days, sleepReading.sleep, java.time.ZoneId.systemDefault())
            WidgetKind.Feed -> reelsLog(days)
        }
    }

    private fun openLog(log: ActivityLog) {
        historyRange = log.latest?.let { log.rangeFor(it.date) } ?: logRanges.first()
        selectedDayOffset = if (kind == WidgetKind.Sleep) log.latest?.let { log.dayOffset(it.date) } ?: 0 else 0
        showChart = false
        navigate(Screen.History)
    }

    private fun formatLogValue(value: Int?) = when {
        value == null -> "No data"
        kind == WidgetKind.Sleep || kind == WidgetKind.Away -> "${value / 60}h ${value % 60}m"
        else -> logNumberFormat.format(value)
    }

    private fun logRow(day: LogDay) = with(ui) {
        val label = day.date.format(logDateFormat)
        val details: (() -> Unit)? = day.sleep?.let { sleep ->
            {
                val lines = sleep.periods.map { period -> "${period.interval}  ·  ${period.duration}" }.toMutableList()
                if (sleep.awakeMinutes > 0) lines.add("${sleep.awakeMinutes} min awake")
                lines.add("Estimated from phone inactivity")
                showPicker(AlertDialog.Builder(this@MainActivity)
                    .setTitle("Night ending $label").setMessage(lines.joinToString("\n"))
                    .setPositiveButton("Done", null))
            }
        }
        val count = formatLogValue(day.value)
        val unit = when (kind) {
            WidgetKind.Water -> "ml"
            WidgetKind.Away -> "screen off while awake"
            WidgetKind.Unlocks -> "unlocks"
            WidgetKind.Feed -> "Reels"
            WidgetKind.Sleep -> "estimated sleep"
        }
        listRow(label, value = count, action = details).apply {
            contentDescription = if (day.value == null) "$label, $count" else "$label, $count $unit"
        }
    }

    private fun renderHistoryPage() = with(ui) {
        val log = activityLog()
        if (log.latest == null) {
            body.place(text(if (loadingReadings) "Loading log…" else if (readingError) "Log unavailable" else "No readings yet", 18, heading = true), top = 8)
            if (!loadingReadings) {
                val allowed = trackingAllowed(kind)
                body.place(text(when {
                    !allowed && kind == WidgetKind.Feed -> "Turn on Feed Activity in Android Accessibility to log Reels."
                    !allowed -> "Allow Usage Access for Widgets to start recording."
                    readingError -> "Couldn't refresh your readings."
                    kind == WidgetKind.Away -> "Away starts at your estimated wake-up time or your scheduled wake-up if no estimate is available."
                    kind == WidgetKind.Sleep -> "Your first estimate appears after a night of phone inactivity."
                    kind == WidgetKind.Feed -> "Daily totals appear after you view Reels on Instagram."
                    else -> "Daily totals appear as you use your phone."
                }, 14, muted), top = 6)
                when {
                    !allowed -> body.place(trackingButton(), top = 12)
                    readingError -> body.place(button("Try again") { retryReadings() }, top = 12)
                }
            }
            return@with
        }

        body.place(equalRow(listOf(
            button("Last $historyRange days") {
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Log range")
                    .setSingleChoiceItems(logRanges.map { "Last $it days" }.toTypedArray(), logRanges.indexOf(historyRange)) { dialog, index ->
                        dialog.dismiss()
                        historyRange = logRanges[index]
                        selectedDayOffset = selectedDayOffset.coerceAtMost(historyRange - 1)
                        render(preserveScroll = true)
                    }.setNegativeButton("Cancel", null))
            }.apply { identify(this, "log:range") },
            button(if (showChart) "Hide chart" else "Show chart", selected = showChart) {
                showChart = !showChart
                render(preserveScroll = true)
            }.apply { identify(this, "log:chart") },
        )))
        if (showChart) showLogChart(log)

        if (!trackingAllowed(kind) || readingError) {
            body.place(actionRow(if (!trackingAllowed(kind)) "Tracking is off" else "Couldn't refresh the log",
                if (!trackingAllowed(kind)) "Open tracking options" else "Try again") {
                if (!trackingAllowed(kind)) navigate(Screen.FeatureSettings) else retryReadings()
            }, top = 6)
        }
        log.recent(historyRange).forEach { day ->
            body.divider()
            body.place(logRow(day))
        }
    }

    private fun startNewWidget(designId: String = "") {
        resetEditorSession()
        selectedId = AppWidgetManager.INVALID_APPWIDGET_ID
        newWidgetBase = Appearance(light = kind == WidgetKind.Water || !ui.dark, design = kind.design(this, designId).id)
        columns = if (kind == WidgetKind.Away) 4 else 2
        rows = 2
        navigate(Screen.Preview)
    }

    private fun renderWidgetsPage() = with(ui) {
        val ids = kind.ids(this@MainActivity).sorted()
        if (ids.isEmpty()) {
            body.place(text("No widgets on your home screen yet.", 15, muted), top = 8)
        } else {
            ids.forEachIndexed { index, id ->
                if (index > 0) body.divider()
                val appearance = WidgetAppearance.read(this@MainActivity, id)
                val design = kind.design(this@MainActivity, appearance.design)
                body.place(widgetChoice("${design.title} · ${index + 1}", appearance, design) {
                    selectedId = id
                    draft = null
                    advancedAppearance = false
                    columns = if (kind == WidgetKind.Away) 4 else 2
                    rows = 2
                    navigate(Screen.WidgetSettings)
                })
            }
        }
        footer.place(button("Add widget", primary = true) { startNewWidget() })
    }

    private fun renderFeatureSettings() = with(ui) {
        body.place(actionRow(logLabel()) { openLog(activityLog()) })
        body.divider()
        if (kind == WidgetKind.Water) {
            val water = Drinks.today(this@MainActivity)
            fun option(title: String, values: List<Int>, value: Int, goal: Boolean) {
                body.place(actionRow(title, "$value ml") {
                    showPicker(AlertDialog.Builder(this@MainActivity).setTitle(title)
                        .setSingleChoiceItems(values.map { "$it ml" }.toTypedArray(), values.indexOf(value)) { dialog, i ->
                            dialog.dismiss()
                            Drinks.configure(this@MainActivity, if (goal) values[i] else water.goal,
                                if (goal) water.serving else values[i])
                            render()
                        })
                })
            }
            option("Daily goal", Drinks.goals, water.goal, true)
            option("Glass size", Drinks.servings, water.serving, false)
            return@with
        }
        if (kind == WidgetKind.Feed) {
            body.place(text(if (FeedCounter.connected) "Tracking is on" else if (feedTrackingEnabled(this@MainActivity)) "Connecting…" else "Tracking is off", 18))
            body.place(text("Counts visible items in Instagram, YouTube, X and Reddit. Only totals are saved on this phone.", 14, muted), top = 8)
            body.place(button("Open Android Accessibility") { openFeedSettings() }, top = 12)
            body.place(actionRow("Android blocked feed tracking") {
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Allow restricted settings")
                    .setMessage("Open Widgets in Android App info. Use the menu to allow restricted settings, then return to Accessibility and turn on Feed Activity.")
                    .setPositiveButton("Open App info") { _, _ ->
                        openAndroidSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
                            "Open Widgets in Android App info.")
                    }.setNegativeButton("Cancel", null))
            }, top = 8)
        } else {
            body.place(actionRow("Usage Access", if (trackingAllowed(kind)) "Allowed" else "Off") {
                askForUsageAccess()
            })
            body.divider()
            if (kind == WidgetKind.Sleep) {
                sleepControls()
                val status = text("", 14, muted)
                body.place(status, top = 12)
                updateFeatureStatus = {
                    status.text = when {
                        loadingReadings -> "Checking your latest estimate…"
                        !Readings.hasUsageAccess(this@MainActivity) -> "Allow Usage Access to find sleep around these times."
                        sleepReading.sleep != null -> "${sleepReading.sleep?.duration} ${if (sleepReading.label == "Saved estimate") "saved" else "estimated"}"
                        readingError || sleepReading.label == "Sleep unavailable" -> "Sleep reading unavailable. Return to Sleep and refresh."
                        else -> "No completed estimate around these times yet."
                    }
                }
                updateFeatureStatus?.invoke()
            } else if (kind == WidgetKind.Away) {
                body.place(text("Away counts screen-off time after your final wake-up in Sleep. Once Sleep detects your next bedtime, Away removes overnight time from the previous day.", 14, muted), top = 12)
                body.place(actionRow("Sleep", "Review your wake-up time and schedule") { showDashboard(WidgetKind.Sleep) })
            } else {
                body.place(text("Live widget updates", 16, heading = true), top = 16)
                body.place(text(if (kind.ids(this@MainActivity).isEmpty()) "Add an App Unlocks widget to use live updates."
                    else "Refreshes after each unlock and shows an Android notification.", 14, muted), top = 6)
                body.place(button(if (LiveUnlockService.running) "Turn off live updates" else "Turn on live updates") {
                    if (LiveUnlockService.running) {
                        LiveUnlockService.setEnabled(this@MainActivity, false)
                        LiveUnlockService.stop(this@MainActivity)
                        render(preserveScroll = true)
                    } else enableLiveUnlocks()
                }.apply { isEnabled = kind.ids(this@MainActivity).isNotEmpty() }, top = 12)
            }
        }
    }

    private fun renderAppSettings() = with(ui) {
        val themes = listOf("Follow system", "Light", "Dark")
        val modes = listOf(Configuration.UI_MODE_NIGHT_UNDEFINED, Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)
        val prefs = getSharedPreferences("app_appearance", MODE_PRIVATE)
        val current = modes.indexOf(prefs.getInt("night_mode", Configuration.UI_MODE_NIGHT_UNDEFINED)).coerceAtLeast(0)
        body.place(actionRow("App theme", themes[current]) {
            showPicker(AlertDialog.Builder(this@MainActivity).setTitle("App theme")
                .setSingleChoiceItems(themes.toTypedArray(), current) { dialog, index ->
                    dialog.dismiss()
                    if (index != current) {
                        prefs.edit().putInt("night_mode", modes[index]).apply()
                        recreate()
                    }
                }.setNegativeButton("Cancel", null))
        })
        body.divider()
        body.place(actionRow("Check for updates", "Widgets ${updates.version}") { updates.check() })
        if (!getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()) {
            body.place(actionRow("Enable update notifications") {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    (!UpdateChecks.prefs(this@MainActivity).getBoolean("requested", false) ||
                        shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                    UpdateChecks.prefs(this@MainActivity).edit().putBoolean("requested", true).apply()
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), updatePermission)
                } else openAndroidSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName), "Open notification settings for Widgets.")
            })
        }
    }

    private fun showLogChart(log: ActivityLog) = with(ui) {
        val window = log.days.takeLast(historyRange)
        val dates = window.map { it.date }
        val values = window.map { it.value }
        val result = text("", 18, heading = true).apply {
            fontFeatureSettings = "tnum"
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            isAccessibilityHeading = false
        }
        val date = button("", quiet = true) {
            val selected = window[window.lastIndex - selectedDayOffset].date
            val zone = java.time.ZoneId.systemDefault()
            android.app.DatePickerDialog(this@MainActivity, { _, year, month, day ->
                selectedDayOffset = log.dayOffset(LocalDate.of(year, month + 1, day)).coerceIn(window.indices)
                render(preserveScroll = true)
            }, selected.year, selected.monthValue - 1, selected.dayOfMonth).apply {
                datePicker.minDate = dates.first().atStartOfDay(zone).toInstant().toEpochMilli()
                datePicker.maxDate = dates.last().atStartOfDay(zone).toInstant().toEpochMilli()
            }.show()
        }.apply { identify(this, "log:date") }
        val chart = HistoryChart(this@MainActivity, accent, muted, line).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (kind == WidgetKind.Sleep || kind == WidgetKind.Away) formatAxis = { minutes ->
                "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
            }
        }
        lateinit var previous: View
        lateinit var next: View
        fun show(index: Int) {
            selectedDayOffset = window.lastIndex - index
            val day = window[index]
            val label = day.date.format(logDateFormat)
            result.text = formatLogValue(day.value)
            date.text = label
            date.contentDescription = "Choose date. $label"
            previous.isEnabled = index > 0
            next.isEnabled = index < window.lastIndex
            chart.show(values, dates, index)
        }
        previous = iconButton(R.drawable.ic_arrow_left, "Previous day") {
            show(window.lastIndex - selectedDayOffset - 1)
        }
        next = iconButton(R.drawable.ic_arrow_left, "Next day") {
            show(window.lastIndex - selectedDayOffset + 1)
        }.apply { rotation = 180f }
        body.place(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(previous, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(date, LinearLayout.LayoutParams(0, -2, 1f))
            addView(next, LinearLayout.LayoutParams(dp(48), dp(48)))
        }, top = 4)
        body.place(result.apply { gravity = Gravity.CENTER })
        body.place(chart, top = 4, height = 152)
        body.place(text("Dots show zero. Gaps show missing readings.", 12, muted), top = 4)
        body.place(button("Latest reading", quiet = true) {
            val latest = log.latest ?: return@button
            val target = log.dayOffset(latest.date)
            if (target in window.indices) show(window.lastIndex - target)
            else {
                historyRange = log.rangeFor(latest.date)
                selectedDayOffset = target
                render(preserveScroll = true)
            }
        })
        chart.onDaySelected = ::show
        show(window.lastIndex - selectedDayOffset.coerceIn(window.indices))
    }

    @SuppressLint("GestureBackNavigation") // Android 13 and later use the registered callback.
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < 33 && screen != Screen.Home) goBack() else super.onBackPressed()
    }

    private val strips = mutableMapOf<WidgetKind, Int>()
    private var gallery = false
    private val offsets = IntArray(2)

    private fun changeWater(undo: Boolean) {
        Drinks.change(this, undo)
        render(preserveScroll = true)
    }

    private fun waterButtons(water: Water) = with(ui) {
        body.place(equalRow(listOf(button("+ ${water.serving} ml", primary = true) { changeWater(false) },
            button("Undo") { changeWater(true) }.apply { isEnabled = water.ml > 0 })), top = 6)
    }

    private fun dashboardRows(features: List<WidgetKind>) = with(ui) {
        val large = resources.configuration.fontScale > 1.3f
        features.forEach { feature ->
            val data = currentReading(feature)
            val value = readingValue(data)
            val detail = when {
                data.away?.minutes == 0 -> "No breaks yet"
                value == null -> emptyReadingLabel(feature)
                data.water != null -> data.water.status
                data.sleep != null -> "Night ending ${wakeDate(data.sleep).format(rowSleepDateFormat)}"
                else -> data.label
            }
            val row = listRow(feature.title, if (large && value == null) null else detail, value,
                dashboard.iconResource(feature)) { showDashboard(feature) }
            row.contentDescription = listOfNotNull(feature.title, value, detail).joinToString(", ")
            body.place(row)
            data.water?.let { body.place(dashboard.meter(it.fraction), height = 5) }
            if (feature != features.last()) body.divider()
        }
    }

    // Both the page and each strip scroll. Wait until the tile intersects both viewports.
    private class GalleryPreview(context: Context, private val load: () -> android.graphics.Bitmap) :
        ImageView(context), ViewTreeObserver.OnPreDrawListener {
        private val visible = Rect()

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (drawable == null) viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onDetachedFromWindow() {
            viewTreeObserver.removeOnPreDrawListener(this)
            super.onDetachedFromWindow()
        }

        override fun onPreDraw(): Boolean {
            if (getGlobalVisibleRect(visible)) {
                viewTreeObserver.removeOnPreDrawListener(this)
                setImageBitmap(load())
            }
            return true
        }
    }

    private fun renderHome() = with(ui) {
        body.place(equalRow(listOf("Dashboard", "Widgets").mapIndexed { i, title ->
            button(title, selected = gallery == (i == 1)) {
                offsets[if (gallery) 1 else 0] = scroll.scrollY
                gallery = i == 1
                restoredScroll = offsets[i]
                render()
            }
        }))
        UpdateChecks.pending(this@MainActivity)?.let { tag ->
            body.place(button("Update to Widgets ${tag.removePrefix("v")}", primary = true) { updates.check() }, top = 10)
        }
        val prefs = getSharedPreferences("dashboard", MODE_PRIVATE)
        val saved = prefs.getString("order", null)?.split(",")?.mapNotNull { name ->
            WidgetKind.entries.find { it.name == name }
        }.orEmpty()
        val order = (saved + listOf(WidgetKind.Unlocks, WidgetKind.Sleep, WidgetKind.Away, WidgetKind.Feed, WidgetKind.Water)).distinct()
        if (!gallery) {
            body.place(text(LocalDate.now().format(homeDateFormat), 14, muted), top = 16)
            if (readingError) body.place(actionRow("Couldn't refresh readings", "Try again") { retryReadings() })
            dashboardRows(order)
        } else body.place(text("Choose a design to customize. Sample readings shown.", 14, muted), top = 14)
        for (feature in order) {
            if (gallery) {
                val count = feature.ids(this@MainActivity).size
                body.place(actionRow(feature.title, if (count > 0) "Manage $count on home screen" else "View activity") {
                    if (count > 0) { kind = feature; navigate(Screen.Widgets) } else showDashboard(feature)
                }, top = 10)
                val strip = LinearLayout(this@MainActivity)
                val sampleReading = sample(feature)
                val light = feature == WidgetKind.Water || !dark
                val width = if (feature == WidgetKind.Away) 248 else 138
                feature.designs(this@MainActivity).forEach { design ->
                    val style = Appearance(light = light, design = design.id)
                    val cacheKey = GalleryBitmapKey(feature, design.id, width, light)
                    val preview = galleryBitmaps[cacheKey]?.let {
                        ImageView(this@MainActivity).apply { setImageBitmap(it) }
                    } ?: GalleryPreview(this@MainActivity) {
                        UnlockArt.bitmap(SizeF(width.toFloat(), 138f), design, sampleReading, style)
                            .also { galleryBitmaps[cacheKey] = it }
                    }
                    val tile = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        place(preview, height = 138)
                        place(text(design.title, 14), top = 6)
                        buttonSemantics(this, "Customize ${design.title}")
                        setOnClickListener { kind = feature; startNewWidget(design.id) }
                    }
                    strip.addView(tile, LinearLayout.LayoutParams(dp(width), -2).apply { marginEnd = dp(12) })
                }
                body.place(android.widget.HorizontalScrollView(this@MainActivity).apply {
                    scrollBarStyle = View.SCROLLBARS_OUTSIDE_INSET
                    strip.setPadding(0, 0, 0, dp(10))
                    addView(strip)
                    post { scrollTo(strips[feature] ?: 0, 0) }
                    setOnScrollChangeListener { _, x, _, _, _ -> strips[feature] = x }
                })
            }
        }
    }

    override fun onDestroy() {
        readingGeneration++
        galleryBitmaps.clear()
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
        val actual = currentReading(kind)
        val thumbnail = ImageView(this@MainActivity).apply {
            setImageBitmap(UnlockArt.bitmap(SizeF(54f, 54f), design,
                if (actual.count == null && actual.sleep == null && actual.away == null) sample(kind) else actual, appearance))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        listRow(title, "${if (appearance.light) "Light" else "Dark"}, ${appearance.opacity}% opacity",
            thumbnail = thumbnail, action = action)
    }

    private fun renderWidgetEditor(isNew: Boolean) = with(ui) {
        val ids = kind.ids(this@MainActivity).sorted()
        body.place(text(kind.title, 14, muted))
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
        val stage = previewStage(preview, appearance, previewSize)
        if (resources.configuration.screenHeightDp >= 700 && resources.configuration.fontScale <= 1.3f) {
            headerRegion.place(stage, height = stageHeight())
        } else body.place(stage, top = 8, height = stageHeight())
        body.place(sampleNote, top = 6)
        var previewReading = currentReading(kind)
        updateEditorReading = {
            val actual = currentReading(kind)
            val useSample = actual.count == null && actual.sleep == null && actual.away == null
            previewReading = if (useSample) sample(kind) else actual
            updatePreview(preview, draft ?: baseline, previewSize, previewReading)
            val note = when {
                useSample -> "Sample reading"
                readingError -> "Last reading. Refresh unavailable."
                else -> ""
            }
            sampleNote.accessibilityLiveRegion = if (lastPreviewNote != note) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
            if (sampleNote.text.toString() != note) sampleNote.text = note
            sampleNote.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
            lastPreviewNote = note
        }
        updateEditorReading?.invoke()
        run {
            val choices = kind.designs(this@MainActivity)
            val current = kind.design(this@MainActivity, appearance.design)
            val title = if (kind == WidgetKind.Feed) "Feed source" else "Design"
            body.place(actionRow(title, current.title) {
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle(title)
                    .setSingleChoiceItems(choices.map { it.title }.toTypedArray(), choices.indexOf(current)) { dialog, index ->
                        dialog.dismiss()
                        changeDraft(appearance.copy(design = choices[index].id))
                    }.setNegativeButton("Cancel", null))
            }, top = 6)
            body.divider()
        }
        body.place(actionRow("Widget theme", if (appearance.light) "Light" else "Dark") {
            showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Widget theme")
                .setSingleChoiceItems(arrayOf("Light", "Dark"), if (appearance.light) 0 else 1) { dialog, option ->
                    dialog.dismiss()
                    changeDraft(appearance.copy(light = option == 0))
                }.setNegativeButton("Cancel", null))
        })
        body.divider()
        body.place(text("Background color", 14, muted), top = 8)
        body.place(equalRow(WidgetColor.entries.map { color ->
            val choice = appearance.copy(color = color, custom = null)
            val active = appearance == choice
            button(if (active) "✓" else "") { changeDraft((draft ?: appearance).copy(color = color, custom = null)) }.apply {
                contentDescription = color.title
                isSelected = active
                setTextColor(choice.ink)
                backgroundTintList = null
                background = shape(if (appearance.design == "ocean" && appearance.light && color == WidgetColor.Neutral)
                    0xfff6df48.toInt() else choice.background, 14, if (active) accent else line)
                if (appearance.design == "ocean" && appearance.light && color == WidgetColor.Neutral) setTextColor(android.graphics.Color.BLACK)
            }
        }), top = 6)
        body.place(equalRow(listOf(button(if (appearance.custom != null) "✓ Custom" else "Custom", quiet = true) {
            val channels = listOf(16, 8, 0).map { shift -> SeekBar(this@MainActivity).apply {
                max = 255
                progress = (appearance.background ushr shift) and 255
            } }
            fun picked() = android.graphics.Color.rgb(channels[0].progress, channels[1].progress, channels[2].progress)
            val swatch = View(this@MainActivity).apply { setBackgroundColor(picked()) }
            val picker = LinearLayout(this@MainActivity).apply {
                setPadding(dp(24), dp(8), dp(24), dp(8))
                place(swatch, height = 40)
                orientation = LinearLayout.VERTICAL
                channels.forEachIndexed { i, bar ->
                    bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(view: SeekBar, value: Int, fromUser: Boolean) {
                            swatch.setBackgroundColor(picked())
                            updatePreview(preview, (draft ?: appearance).copy(custom = picked()), previewSize, previewReading)
                        }
                        override fun onStartTrackingTouch(view: SeekBar) = Unit
                        override fun onStopTrackingTouch(view: SeekBar) = Unit
                    })
                    bar.contentDescription = listOf("Red", "Green", "Blue")[i]
                    place(text(bar.contentDescription.toString(), 14))
                    place(bar, height = 48)
                }
            }
            showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Custom color").setView(picker)
                .setOnDismissListener { updateEditorReading?.invoke() }
                .setPositiveButton("Apply") { _, _ ->
                    changeDraft((draft ?: appearance).copy(custom = picked()))
                }.setNegativeButton("Cancel", null))
        }, button("Reset", quiet = true) { changeDraft(appearance.copy(custom = null, color = WidgetColor.Neutral)) })))
        body.place(actionRow(if (advancedAppearance) "Hide more options" else "More options") {
            advancedAppearance = !advancedAppearance
            render(preserveScroll = true)
        }.apply { identify(this, "appearance:advanced") })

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
            body.place(opacity, top = 8)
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
            body.divider()
            body.divider()
            if (kind != WidgetKind.Water) body.place(actionRow("Layout", if (appearance.minimal) "Minimal" else "Detailed") {
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Layout")
                    .setSingleChoiceItems(arrayOf("Detailed", "Minimal"), if (appearance.minimal) 1 else 0) { dialog, which ->
                        dialog.dismiss()
                        changeDraft(appearance.copy(minimal = which == 1))
                    }.setNegativeButton("Cancel", null))
            })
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
        val design = kind.design(this, appearance.design)
        view.setImageBitmap(UnlockArt.bitmap(size, design, reading, appearance))
        view.contentDescription = reading.descriptionFor(design)
    }

    private fun stageHeight(): Int {
        val height = resources.configuration.screenHeightDp
        return (height * .25f).toInt().coerceIn(150, 204)
    }

    private fun previewStage(preview: ImageView, appearance: Appearance, size: SizeF) = with(ui) {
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
                setMargins(clearance, dp(52), clearance, clearance)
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

    private fun currentReading(kind: WidgetKind) = when (kind) {
        WidgetKind.Water -> Drinks.today(this).reading()
        WidgetKind.Unlocks -> reading
        WidgetKind.Sleep -> sleepReading
        WidgetKind.Away -> awayReading
        WidgetKind.Feed -> feedReading
    }

    private fun openFeedSettings() {
        openAndroidSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "Open Android Accessibility, choose Widgets, then turn on Feed Activity.")
    }

    internal fun sample(kind: WidgetKind): Reading {
        if (kind == WidgetKind.Water) return Water(1250).reading()
        if (kind == WidgetKind.Feed) return Reading(43, listOf(14, 9, 8, 5, 7), "Today", isFeed = true)
        if (kind == WidgetKind.Unlocks) return Reading.sample
        if (kind == WidgetKind.Away) {
            val periods = listOf(390 to 510, 555 to 570, 588 to 625, 680 to 742,
                850 to 932, 990 to 1058, 1090 to 1124, 1160 to 1180)
            val day = AwayDay(0, 1440 * 60_000L, 1200 * 60_000L,
                periods.map { (from, to) -> AwayPeriod(from * 60_000L, to * 60_000L) })
            return Reading(null, emptyList(), "Sample screen-off time", away = day, isAway = true)
        }
        val wake = java.time.LocalDate.now().atTime(7, 0).atZone(java.time.ZoneId.systemDefault())
        val estimate = SleepEstimate(
            wake.minusHours(7).minusMinutes(45).toInstant().toEpochMilli(),
            wake.toInstant().toEpochMilli(),
        )
        return Reading(null, emptyList(), "Sample sleep estimate", sleep = estimate, isSleep = true)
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
            })
        }
        timeRow("Usual bedtime", schedule.bedtime) { schedule.copy(bedtime = it) }
        body.divider()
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
                val preview = if (actual.count == null && actual.sleep == null && actual.away == null) sample(kind) else actual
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
                appearance.custom?.let { putExtra("custom", it) }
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
