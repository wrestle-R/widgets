package com.widgets.gallery

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal class GalleryStyle(private val activity: Activity) {
    val dark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    val background = if (dark) 0xff101214.toInt() else 0xfff5f5f7.toInt()
    val textColor = if (dark) 0xfff4f5f4.toInt() else 0xff19191c.toInt()
    val muted = if (dark) 0xffafb7bc.toInt() else 0xff53535a.toInt()
    val panel = if (dark) 0xff181d20.toInt() else 0xffececef.toInt()
    val line = if (dark) 0xff363e43.toInt() else 0xffcccdd2.toInt()
    val accent = if (dark) 0xffe4e4eb.toInt() else 0xff303039.toInt()
    private val onAccent = if (dark) 0xff19191f.toInt() else 0xfffafafa.toInt()
    private val selectedFill = if (dark) 0xff2a2a31.toInt() else 0xffe1e1e7.toInt()
    private val inter = activity.resources.getFont(R.font.inter)
    private val displayTypeface = Typeface.create(inter, 400, false)
    private val mediumTypeface = Typeface.create(inter, 550, false)
    private val headingTypeface = Typeface.create(inter, 650, false)

    private val identities = mutableMapOf<String, Int>()
    fun identify(view: View, key: String) {
        view.id = identities.getOrPut(key) { View.generateViewId() }
    }

    fun buttonSemantics(view: View, description: String) {
        view.isFocusable = true
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        view.contentDescription = description
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
    }

    fun text(value: String, size: Int, color: Int = textColor, heading: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            includeFontPadding = false
            typeface = displayTypeface
            setLineSpacing(0f, 1.15f)
            if (heading) {
                typeface = headingTypeface
                if (size >= 22) letterSpacing = -.035f
                isAccessibilityHeading = true
            }
        }

    fun button(
        label: String,
        primary: Boolean = false,
        selected: Boolean = false,
        quiet: Boolean = false,
        action: () -> Unit,
    ) = Button(activity).apply {
        text = label
        identify(this, "button:$label")
        textSize = 14f
        isAllCaps = false
        minHeight = dp(48)
        stateListAnimator = null
        setPadding(dp(10), dp(9), dp(10), dp(9))
        gravity = Gravity.CENTER
        typeface = mediumTypeface
        isSelected = selected
        val disabledState = intArrayOf(-android.R.attr.state_enabled)
        val selectedState = intArrayOf(android.R.attr.state_selected)
        setTextColor(ColorStateList(
            arrayOf(disabledState, selectedState, intArrayOf()),
            intArrayOf(muted, if (primary) onAccent else accent, if (primary) onAccent else textColor)
        ))
        fun surface(active: Boolean): RippleDrawable {
            val fill = when {
                primary -> accent
                active -> selectedFill
                quiet -> Color.TRANSPARENT
                else -> panel
            }
            val border = when {
                primary || quiet -> null
                active -> 0xff71717d.toInt()
                else -> line
            }
            return RippleDrawable(
                ColorStateList.valueOf(if (primary == dark) 0x33000000 else 0x26ffffff),
                shape(fill, 13, border),
                shape(Color.WHITE, 13)
            )
        }
        background = StateListDrawable().apply {
            addState(disabledState, shape(if (quiet) Color.TRANSPARENT else panel, 13, if (quiet) null else line))
            addState(selectedState, surface(active = true))
            addState(intArrayOf(), surface(active = false))
        }
        setOnClickListener { action() }
    }

    fun iconButton(resource: Int, label: String, action: () -> Unit) = ImageButton(activity).apply {
        identify(this, "icon:$label")
        contentDescription = label
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setImageResource(resource)
        imageTintList = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf((accent and 0x00ffffff) or 0x66000000, accent),
        )
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(13), dp(13), dp(13), dp(13))
        background = RippleDrawable(ColorStateList.valueOf(0x28696969), null, shape(Color.WHITE, 12))
        setOnClickListener { action() }
    }

    fun actionRow(title: String, subtitle: String? = null, action: () -> Unit) =
        listRow(title, subtitle, action = action)

    fun listRow(
        title: String,
        subtitle: String? = null,
        value: String? = null,
        icon: Int? = null,
        thumbnail: View? = null,
        action: (() -> Unit)? = null,
    ) = LinearLayout(activity).apply {
        identify(this, "row:$title")
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (icon == null) 48 else 58)
        setPadding(0, dp(8), 0, dp(8))
        if (thumbnail != null) {
            addView(thumbnail, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
        } else if (icon != null) {
            addView(ImageView(activity).apply {
                setImageResource(icon)
                setColorFilter(accent)
                background = shape(panel, 11)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
        }
        val names = column().apply {
            place(text(title, 15).apply { typeface = mediumTypeface })
            if (subtitle != null) place(text(subtitle, 13, muted), top = 2)
        }
        addView(names, LinearLayout.LayoutParams(0, -2, 3f))
        val reading = value?.let {
            text(it, 15, if (it == "No data") muted else textColor).apply {
                gravity = Gravity.END
                typeface = mediumTypeface
                fontFeatureSettings = "tnum"
            }
        }
        if (reading != null) {
            addView(reading, LinearLayout.LayoutParams(0, -2, 2f).apply { marginStart = dp(8) })
        }
        if (action != null) {
            val chevron = ImageView(activity).apply {
                setImageResource(R.drawable.ic_chevron_right)
                setColorFilter(muted)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(chevron, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(7) })
            background = RippleDrawable(ColorStateList.valueOf(0x28696969), null, shape(Color.WHITE, 8))
            buttonSemantics(this, listOfNotNull(title, subtitle, value).joinToString(", "))
            setOnClickListener { action() }
        } else if (reading != null) {
            isScreenReaderFocusable = true
            contentDescription = listOfNotNull(title, subtitle, value).joinToString(", ")
        }
        if (action != null || reading != null) {
            names.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            reading?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    fun LinearLayout.divider() {
        addView(View(activity).apply {
            setBackgroundColor(line)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-1, 1))
    }

    fun shape(color: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }

    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun LinearLayout.place(view: View, top: Int = 0, height: Int = -2) {
        addView(view, LinearLayout.LayoutParams(-1, if (height > 0) dp(height) else height).apply {
            topMargin = dp(top)
        })
    }

    fun dp(value: Int) = (activity.resources.displayMetrics.density * value + .5f).toInt()
}
