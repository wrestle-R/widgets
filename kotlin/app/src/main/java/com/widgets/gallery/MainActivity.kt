package com.widgets.gallery

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.Context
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
    private var reading = Reading.sample
    private val previewSize: SizeF
        get() = SizeF(columns * 62f, rows * 62f)
    private enum class Screen { Home, Dashboard, Preview, WidgetSettings }

    private var screen = Screen.Home
    private val widgetEntry get() = launcherConfig || intent.action == EDIT_WIDGET
    private val historyRanges = listOf(7, 30, HISTORY_DAYS)
    private var historyRange = historyRanges.first()
    private var selectedDayOffset = 0
    private var dashboardScrollY = 0
    private var backRegistered = false
    private val backCallback by lazy { OnBackInvokedCallback { goBack() } }
    private var selectedId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var draft: Appearance? = null
    private var restoredScroll: Int? = null
    private val launcherConfig get() = intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE
    private val liveUnlockPermission = 86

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
        updates.restore(savedInstanceState)
        restoredScroll = savedInstanceState?.getInt("scrollY")
        dashboardScrollY = savedInstanceState?.getInt("dashboardScrollY") ?: 0
        designId = savedInstanceState?.getString("designId") ?: "classic"
        columns = savedInstanceState?.getInt("columns", 2)?.coerceIn(1, 4) ?: 2
        rows = savedInstanceState?.getInt("rows", 2)?.coerceIn(1, 4) ?: 2
        val intentKind = WidgetKind.entries.firstOrNull { it.name == intent.action }
        screen = Screen.entries.firstOrNull { it.name == savedInstanceState?.getString("screen") }
            ?: when {
                widgetEntry -> Screen.WidgetSettings
                intentKind != null -> Screen.Preview
                else -> Screen.Home
            }
        historyRange = savedInstanceState?.getInt("historyRange")?.takeIf { it in historyRanges } ?: 7
        selectedDayOffset = (savedInstanceState?.getInt("selectedDayOffset") ?: 0).coerceIn(0, historyRange - 1)
        selectedId = savedInstanceState?.getInt("selectedId")
            ?: intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val placedKind = if (widgetEntry) WidgetKind.entries.firstOrNull { selectedId in it.ids(this) } else null
        if (widgetEntry && placedKind == null) {
            finish()
            return
        }
        kind = placedKind ?: WidgetKind.entries.firstOrNull { it.name == savedInstanceState?.getString("kind") }
            ?: intentKind ?: WidgetKind.Unlocks
        if (savedInstanceState?.containsKey("opacity") == true) {
            draft = Appearance(savedInstanceState.getInt("opacity"), savedInstanceState.getBoolean("light"),
                savedInstanceState.getString("draftDesign") ?: "classic",
                WidgetColor.fromId(savedInstanceState.getString("draftColor")),
                savedInstanceState.getBoolean("draftMinimal"))
        }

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
        reading = Readings.read(this)
        sleepReading = SleepReadings.read(this)
        if (LiveUnlockService.running && !Readings.hasUsageAccess(this)) LiveUnlockService.stop(this)
        LiveUnlockService.ensureStarted(this)
        UnlockRefresh.schedule(this)
        refreshHistory()
        render(preserveScroll = true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == liveUnlockPermission && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            enableLiveUnlocks()
        }
    }

    private fun enableLiveUnlocks() {
        if (!Readings.hasUsageAccess(this)) {
            askForUsageAccess()
            return
        }
        if (WidgetKind.Unlocks.ids(this).isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), liveUnlockPermission)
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
        outState.putString("kind", kind.name)
        outState.putString("designId", designId)
        outState.putInt("columns", columns)
        outState.putInt("rows", rows)
        outState.putString("screen", screen.name)
        outState.putInt("historyRange", historyRange)
        outState.putInt("selectedDayOffset", selectedDayOffset)
        outState.putInt("scrollY", scroll.scrollY)
        outState.putInt("dashboardScrollY", dashboardScrollY)
        outState.putInt("selectedId", selectedId)
        draft?.let {
            outState.putInt("opacity", it.opacity)
            outState.putBoolean("light", it.light)
            outState.putString("draftDesign", it.design)
            outState.putString("draftColor", it.color.name)
            outState.putBoolean("draftMinimal", it.minimal)
        }
    }

    private fun render(preserveScroll: Boolean = false) {
        val offset = restoredScroll ?: if (preserveScroll) scroll.scrollY else 0
        restoredScroll = null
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
        scroll.post { scroll.scrollTo(0, offset) }
    }

    private fun header() = with(ui) {
        LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (screen == Screen.Home) {
                addView(text("Widgets", 28, heading = true), LinearLayout.LayoutParams(0, -2, 1f))
                val target = if (dark) "Light" else "Dark"
                addView(button(target, quiet = true) { toggleTheme() }.apply {
                    contentDescription = "Switch to ${target.lowercase()} mode"
                    decorate(this, if (dark) R.drawable.ic_sun else R.drawable.ic_moon, 17, accent)
                }, LinearLayout.LayoutParams(-2, -2))
            } else {
                addView(button("Back", quiet = true) { goBack() }.apply {
                    decorate(this, R.drawable.ic_arrow_left, 18, accent)
                }, LinearLayout.LayoutParams(-2, -2))
            }
        }
    }

    private fun toggleTheme() {
        val mode = if (ui.dark) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
        getSharedPreferences("app_appearance", MODE_PRIVATE).edit().putInt("night_mode", mode).apply()
        recreate()
    }

    private fun goBack() {
        if (widgetEntry || (screen == Screen.Preview && WidgetKind.entries.any { it.name == intent.action })) {
            finish()
            return
        }
        screen = when (screen) {
            Screen.Home -> return
            Screen.Dashboard -> Screen.Home
            Screen.Preview, Screen.WidgetSettings -> {
                restoredScroll = dashboardScrollY
                Screen.Dashboard
            }
        }
        render()
    }

    private fun showDashboard(feature: WidgetKind) {
        kind = feature
        screen = Screen.Dashboard
        historyRange = historyRanges.first()
        selectedDayOffset = 0
        render()
    }

    private fun refreshHistory() {
        UnlockRefresh.enqueue(this) {
            runOnUiThread {
                if (screen == Screen.Dashboard && !isFinishing && !isDestroyed) render(preserveScroll = true)
            }
        }
    }

    private fun renderDashboard() = with(ui) {
        val today = LocalDate.now()
        val days = DailyHistory.read(this@MainActivity, today, HISTORY_DAYS)
        val number = NumberFormat.getIntegerInstance()
        val usageAllowed = Readings.hasUsageAccess(this@MainActivity)

        body.place(text(kind.title, 32, heading = true))
        when (kind) {
            WidgetKind.Unlocks -> {
                val values = days.map { if (it.date == today) it.unlocks ?: reading.count else it.unlocks }
                showHistory("Daily phone unlocks", days, values, number::format)
                if (!usageAllowed) usageAccessControl("Allow Usage Access to count phone unlocks.")
            }
            WidgetKind.Sleep -> {
                showHistory("Overnight sleep estimate", days, days.map { it.sleepMinutes }) {
                    "${it / 60}h ${it % 60}m"
                }
                if (!usageAllowed) usageAccessControl("Allow Usage Access to estimate sleep from phone activity.")
            }
            WidgetKind.Feed -> {
                val feed = currentReading(kind)
                body.place(text("Items seen today across all feeds", 15, muted), top = 12)
                body.place(text(feed.count?.let(number::format) ?: "No count yet", 36, heading = true), top = 4)
                body.place(text("Instagram, YouTube, X and Reddit", 14, muted), top = 8)
                if (!FeedCounter.connected) feedControls()
                showHistory("Instagram Reels history", days, days.map { it.reels }, number::format)
            }
        }

        body.place(text("Home screen widget", 20, heading = true), top = 24)
        body.place(button("Preview and add", primary = true) {
            designId = kind.design(this@MainActivity, "").id
            columns = 2
            rows = 2
            openFromDashboard(Screen.Preview)
        }, top = 8)
        if (kind.ids(this@MainActivity).isNotEmpty()) {
            body.place(button("Edit placed widgets") {
                selectedId = AppWidgetManager.INVALID_APPWIDGET_ID
                draft = null
                columns = 2
                rows = 2
                openFromDashboard(Screen.WidgetSettings)
            }, top = 8)
        }

        if (kind == WidgetKind.Sleep) {
            body.place(text("Sleep schedule", 20, heading = true), top = 24)
            sleepControls()
        }
        if (kind == WidgetKind.Feed && FeedCounter.connected) {
            body.place(button("Manage feed tracking", quiet = true) { openFeedSettings() }, top = 12)
        }
    }

    private fun openFromDashboard(destination: Screen) {
        dashboardScrollY = scroll.scrollY
        screen = destination
        render()
    }

    private fun showHistory(title: String, days: List<HistoryDay>, values: List<Int?>, format: (Int) -> String) = with(ui) {
        val panelView = column().apply {
            background = shape(panel, 20, line)
            setPadding(dp(16), dp(16), dp(16), dp(12))
            place(text(title, 16, heading = true))
        }
        body.place(panelView, top = 16)
        if (values.all { it == null }) {
            panelView.place(text("No readings yet", 18, muted), top = 8)
            return@with
        }

        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        val result = text("", 40, heading = true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val dayLabel = text("", 15).apply { gravity = Gravity.CENTER }
        val chart = HistoryChart(this@MainActivity, accent, muted, line).apply {
            // The labelled day buttons provide the same navigation for accessibility.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        lateinit var previous: View
        lateinit var next: View
        lateinit var rangeButtons: List<View>

        fun updateHistory() {
            val selected = days.lastIndex - selectedDayOffset
            val label = if (selectedDayOffset == 0) "Today" else days[selected].date.format(date)
            val value = values[selected]?.let(format) ?: "No reading"
            dayLabel.text = label
            result.contentDescription = "$label, $value"
            result.text = value
            previous.isEnabled = selectedDayOffset < historyRange - 1
            next.isEnabled = selectedDayOffset > 0
            val window = values.takeLast(historyRange)
            chart.visibility = if (window.any { it != null }) View.VISIBLE else View.GONE
            chart.show(window, window.lastIndex - selectedDayOffset)
            rangeButtons.forEachIndexed { index, button ->
                button.isSelected = historyRanges[index] == historyRange
            }
        }
        fun selectDay(offset: Int) {
            if (offset !in 0 until historyRange || offset == selectedDayOffset) return
            selectedDayOffset = offset
            updateHistory()
        }

        previous = button("‹", quiet = true) { selectDay(selectedDayOffset + 1) }.apply {
            contentDescription = "Previous day"
        }
        next = button("›", quiet = true) { selectDay(selectedDayOffset - 1) }.apply {
            contentDescription = "Next day"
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

        panelView.place(result, top = 8)
        panelView.place(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(previous, LinearLayout.LayoutParams(dp(48), -2))
            addView(dayLabel, LinearLayout.LayoutParams(0, -2, 1f))
            addView(next, LinearLayout.LayoutParams(dp(48), -2))
        }, top = 8)
        panelView.place(chart, top = 4, height = 88)
        panelView.place(equalRow(rangeButtons), top = 8)
        updateHistory()
    }

    @SuppressLint("GestureBackNavigation") // Android 13 and later use the registered callback.
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < 33 && screen != Screen.Home) goBack() else super.onBackPressed()
    }

    private fun renderHome() = with(ui) {
        body.place(actionRow("App Unlocks", "How often you unlock your phone", R.drawable.ic_lock_keyhole) {
            showDashboard(WidgetKind.Unlocks)
        })
        body.place(actionRow("Sleep", "Your overnight sleep estimate", R.drawable.ic_moon) {
            showDashboard(WidgetKind.Sleep)
        }, top = 8)
        body.place(actionRow("Feed Activity", "Items seen across your feeds", R.drawable.ic_panels_top_left) {
            showDashboard(WidgetKind.Feed)
        }, top = 8)
        footer.place(button("Check for updates", quiet = true) { updates.check() })
    }

    override fun onDestroy() {
        updates.close()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        updates.onResult(request, result)
    }

    private fun renderDetails() = with(ui) {
        val design = kind.design(this@MainActivity, designId)
        val appearance = Appearance(light = !dark, design = design.id)
        val actual = currentReading(kind)
        val useSample = actual.count == null && actual.sleep == null
        val preview = ImageView(this@MainActivity)
        val size = previewSize
        updatePreview(preview, appearance, size, if (useSample) sample(kind) else actual)
        body.place(text("${kind.title} widget", 32, heading = true))
        body.place(previewStage(preview, appearance, size, useSample), top = 16, height = stageHeight())
        showPreviewControls(kind, design.id) {
            designId = it
            render(preserveScroll = true)
        }
        footer.place(button("Add to home", primary = true) { pin(kind, design, appearance) })
    }

    private fun renderWidgetSettings() = with(ui) {
        val placed = kind.ids(this@MainActivity).sorted()
        body.place(text("${kind.title} widget settings", 28, heading = true))
        if (placed.isEmpty()) {
            body.place(text("No placed widgets", 15, muted), top = 8)
            return@with
        }

        val id = placed.firstOrNull { it == selectedId } ?: placed.first().also {
            selectedId = it
            draft = null
        }
        if (placed.size > 1 && !widgetEntry) {
            placed.chunked(2).forEach { row ->
                body.place(equalRow(row.map { widgetId ->
                    val savedDesign = WidgetAppearance.read(this@MainActivity, widgetId).design
                    val name = kind.design(this@MainActivity, savedDesign).title
                    button("${placed.indexOf(widgetId) + 1} · $name", selected = widgetId == id) {
                        if (selectedId != widgetId) {
                            selectedId = widgetId
                            draft = null
                            render(preserveScroll = true)
                        }
                    }
                }), top = 8)
            }
        }

        val reading = currentReading(kind)
        val saved = WidgetAppearance.read(this@MainActivity, id).let {
            it.copy(design = kind.design(this@MainActivity, it.design).id)
        }
        val appearance = draft ?: saved
        val preview = ImageView(this@MainActivity)
        val size = previewSize
        updatePreview(preview, appearance, size, reading)
        body.place(previewStage(preview, appearance, size), top = 16, height = stageHeight())
        showPreviewControls(kind, appearance.design) { changeDraft(appearance.copy(design = it)) }
        body.place(equalRow(listOf(
            button("Dark widget", selected = !appearance.light) { changeDraft(appearance.copy(light = false)) },
            button("Light widget", selected = appearance.light) { changeDraft(appearance.copy(light = true)) },
        )), top = 12)

        body.place(actionRow("Background color", appearance.color.title) {
            val colors = WidgetColor.entries
            showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Background color")
                .setSingleChoiceItems(colors.map { it.title }.toTypedArray(), appearance.color.ordinal) { dialog, which ->
                    dialog.dismiss()
                    changeDraft(appearance.copy(color = colors[which]))
                })
        }, top = 10)
        body.place(actionRow("Layout", if (appearance.minimal) "Minimal" else "Detailed") {
            showPicker(AlertDialog.Builder(this@MainActivity).setTitle("Layout")
                .setSingleChoiceItems(arrayOf("Detailed", "Minimal"), if (appearance.minimal) 1 else 0) { dialog, which ->
                    dialog.dismiss()
                    changeDraft(appearance.copy(minimal = which == 1))
                })
        }, top = 8)

        val opacity = text(getString(R.string.widget_opacity_value, appearance.opacity), 14)
        body.place(opacity, top = 16)
        val save = button("Save appearance", primary = true) {
            val updated = WidgetAppearance.save(this@MainActivity, id, draft ?: saved)
            if (launcherConfig && updated) {
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                finish()
                return@button
            }
            draft = null
            render(preserveScroll = true)
            Toast.makeText(this@MainActivity, if (updated) "Appearance saved" else "Widget removed", Toast.LENGTH_SHORT).show()
        }
        save.isEnabled = launcherConfig || appearance != saved
        body.place(SeekBar(this@MainActivity).apply {
            min = WidgetAppearance.MIN_OPACITY
            max = WidgetAppearance.MAX_OPACITY
            progress = appearance.opacity
            minimumHeight = dp(48)
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            contentDescription = "Background opacity"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val change = (draft ?: saved).copy(opacity = value)
                    draft = change
                    opacity.text = getString(R.string.widget_opacity_value, value)
                    updatePreview(preview, change, size, reading)
                    save.isEnabled = launcherConfig || change != saved
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }, top = 2)
        if (kind == WidgetKind.Unlocks && !launcherConfig) {
            body.place(text("Update the counter after each unlock with a persistent notification.", 14, muted), top = 12)
            body.place(button(if (LiveUnlockService.running) "Turn off live unlock count" else "Turn on live unlock count", quiet = true) {
                if (LiveUnlockService.running) {
                    LiveUnlockService.setEnabled(this@MainActivity, false)
                    LiveUnlockService.stop(this@MainActivity)
                    render(preserveScroll = true)
                } else {
                    enableLiveUnlocks()
                }
            }, top = 8)
        }
        footer.place(save)
    }

    private fun showPreviewControls(kind: WidgetKind, current: String, select: (String) -> Unit) = with(ui) {
        if (kind == WidgetKind.Sleep) {
            body.place(actionRow("Preview size", "$columns × $rows") { chooseSize() }, top = 12)
            return@with
        }
        val choices = if (kind == WidgetKind.Feed) FeedReadings.designs else Catalog.designs(this@MainActivity)
        val currentDesign = kind.design(this@MainActivity, current)
        val label = if (kind == WidgetKind.Feed) "Feed" else "Design"
        body.place(equalRow(listOf(
            actionRow(label, currentDesign.title) {
                showPicker(AlertDialog.Builder(this@MainActivity).setTitle(label)
                    .setSingleChoiceItems(choices.map { it.title }.toTypedArray(), choices.indexOf(currentDesign)) { dialog, index ->
                        dialog.dismiss()
                        select(choices[index].id)
                    }
                    .setNegativeButton("Cancel", null))
            },
            actionRow("Preview size", "$columns × $rows") { chooseSize() },
        )), top = 12)
    }

    private fun chooseSize() = with(ui) {
        val sizes = column().apply { setPadding(dp(22), dp(12), dp(22), dp(6)) }
        var width = columns
        var height = rows
        fun showChoices() {
            sizes.removeAllViews()
            sizes.place(sizeRow("Width", width) {
                width = it
                showChoices()
            })
            sizes.place(sizeRow("Height", height) {
                height = it
                showChoices()
            }, top = 8)
        }
        showChoices()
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
        LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(axis, 13, muted), LinearLayout.LayoutParams(dp(56), -2))
            addView(equalRow((1..4).map { cells ->
                button(cells.toString(), selected = cells == selected, action = { change(cells) }).apply {
                    contentDescription = "$axis $cells ${if (cells == 1) "cell" else "cells"}"
                    setPadding(dp(4), dp(9), dp(4), dp(9))
                }
            }), LinearLayout.LayoutParams(0, -2, 1f))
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
        return (height * .34f).toInt().coerceIn(128, 268)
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
                setMargins(clearance, clearance, clearance, dp(if (sample) 44 else 16))
            })
            // Enlarge the in-app preview slightly at 1×1 while retaining its real artwork and ratio.
            val limit = dp(if (size.width == 62f && size.height == 62f) 100 else 74) / 62f
            addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                    val margins = preview.layoutParams as FrameLayout.LayoutParams
                    val width = (right - left - margins.leftMargin - margins.rightMargin).coerceAtLeast(1)
                    val height = (bottom - top - margins.topMargin - margins.bottomMargin).coerceAtLeast(1)
                    val scale = minOf(limit, width / size.width, height / size.height)
                    preview.setPadding(
                        ((width - size.width * scale) / 2).toInt(), ((height - size.height * scale) / 2).toInt(),
                        ((width - size.width * scale) / 2).toInt(), ((height - size.height * scale) / 2).toInt(),
                    )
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
        AlertDialog.Builder(this).setTitle("Usage Access")
            .setMessage(if (kind == WidgetKind.Sleep)
                "Allow Usage Access so Widgets can estimate sleep from screen and unlock events on this device."
            else "Allow Usage Access so Widgets can count today’s lock-screen events on this device.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open settings") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, "Open Usage Access in Android settings.", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun usageAccessControl(message: String) = with(ui) {
        body.place(text(message, 14, muted), top = 12)
        body.place(button("Enable Usage Access") { askForUsageAccess() }, top = 8)
    }

    private fun currentReading(kind: WidgetKind) = when (kind) {
        WidgetKind.Unlocks -> reading
        WidgetKind.Sleep -> sleepReading
        WidgetKind.Feed -> FeedReadings.read(this)
    }

    private fun feedControls() = with(ui) {
        body.place(text("Feed tracking is off. Daily counts stay on this phone.", 14, muted), top = 8)
        body.place(button("Enable feed tracking") { openFeedSettings() }, top = 8)
    }

    private fun openFeedSettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Open Accessibility in Android settings.", Toast.LENGTH_LONG).show()
        }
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

    private fun sleepControls() = with(ui) {
        val schedule = SleepReadings.schedule(this@MainActivity)
        val format = android.text.format.DateFormat.getTimeFormat(this@MainActivity)
        fun timeRow(label: String, time: java.time.LocalTime, update: (java.time.LocalTime) -> SleepSchedule) {
            val date = java.time.LocalDate.now().atTime(time).atZone(java.time.ZoneId.systemDefault()).toInstant()
            body.place(actionRow(label, format.format(java.util.Date.from(date))) {
                android.app.TimePickerDialog(this@MainActivity, { _, hour, minute ->
                    SleepReadings.save(this@MainActivity, update(java.time.LocalTime.of(hour, minute)))
                    sleepReading = SleepReadings.read(this@MainActivity)
                    refreshHistory()
                    render(preserveScroll = true)
                }, time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(this@MainActivity)).show()
            }, top = 8)
        }
        timeRow("Usual bedtime", schedule.bedtime) { schedule.copy(bedtime = it) }
        timeRow("Usual wake time", schedule.wakeTime) { schedule.copy(wakeTime = it) }
    }

    private fun pin(kind: WidgetKind, design: Design, appearance: Appearance) {
        if (manager.isRequestPinAppWidgetSupported) {
            val extras = Bundle().apply {
                val actual = currentReading(kind)
                val preview = if (actual.count == null && actual.sleep == null) sample(kind) else actual
                putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW,
                    previewWidget(this@MainActivity, design, preview, appearance, SizeF(60f, 60f)))
            }
            val intent = Intent(this, kind.provider).apply {
                action = PIN_UNLOCKS_WIDGET
                data = Uri.fromParts("widgets", UUID.randomUUID().toString(), null)
                putExtra(EXTRA_DESIGN, design.id)
                putExtra(EXTRA_LIGHT, appearance.light)
            }
            // The launcher fills in the new widget ID.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(this, 0, intent, mutable or PendingIntent.FLAG_ONE_SHOT)
            if (manager.requestPinAppWidget(kind.component(this), extras, callback)) return
            callback.cancel()
        }

        AlertDialog.Builder(this).setTitle("Add ${kind.title}")
            .setMessage("Touch and hold an empty spot on your home screen. Open the widget picker and find ${kind.title}.")
            .setPositiveButton("Got it", null).show()
    }
}
