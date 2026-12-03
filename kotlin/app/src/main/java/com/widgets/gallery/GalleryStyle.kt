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
    private val displayTypeface by lazy {
        Typeface.Builder(activity.resources.assets, "fonts/space_grotesk.ttf")
            .setFontVariationSettings("'wght' 600").build()
    }

    fun text(value: String, size: Int, color: Int = textColor, heading: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            includeFontPadding = false
            if (heading) {
                typeface = displayTypeface
                letterSpacing = -.035f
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
        textSize = 14f
        isAllCaps = false
        minHeight = dp(48)
        stateListAnimator = null
        setPadding(dp(10), dp(9), dp(10), dp(9))
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
            addState(disabledState, shape(panel, 13, line))
            addState(selectedState, surface(active = true))
            addState(intArrayOf(), surface(active = false))
        }
        setOnClickListener { action() }
    }

    fun decorate(label: TextView, resource: Int, size: Int, tint: Int? = null) {
        val icon = activity.getDrawable(resource)?.mutate()?.apply {
            setBounds(0, 0, dp(size), dp(size))
            tint?.let(::setTint)
        }
        label.setCompoundDrawablesRelative(icon, null, null, null)
        label.compoundDrawablePadding = dp(8)
    }

    fun actionRow(title: String, subtitle: String, icon: Int? = null, action: () -> Unit) = LinearLayout(activity).apply {
        val featured = icon != null
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (featured) 80 else 60)
        val horizontal = dp(if (featured) 14 else 12)
        setPadding(horizontal, dp(10), horizontal, dp(10))
        background = RippleDrawable(ColorStateList.valueOf(0x28696969), shape(panel, if (featured) 19 else 13), null)
        isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        contentDescription = "$title, $subtitle"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        if (icon != null) {
            addView(ImageView(activity).apply {
                setImageResource(icon)
                setColorFilter(accent)
                background = shape(selectedFill, 14)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(12) })
        }
        addView(column().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (featured) {
                place(text(title, 20, heading = true))
                place(text(subtitle, 14, muted), top = 3)
            } else {
                place(text(title, 12, muted))
                place(text(subtitle, 15).apply {
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }, top = 3)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_chevron_right)
            setColorFilter(muted)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(5) })
        setOnClickListener { action() }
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
