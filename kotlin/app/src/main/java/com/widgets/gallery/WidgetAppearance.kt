package com.widgets.gallery

import android.content.Context
import kotlin.math.roundToInt

internal enum class WidgetColor(val title: String, val dark: Int, val light: Int) {
    Neutral("Neutral", 0xff18181c.toInt(), 0xfff4f4f6.toInt()),
    Slate("Slate", 0xff192532.toInt(), 0xffe4edf6.toInt()),
    Plum("Plum", 0xff302135.toInt(), 0xfff1e6f4.toInt()),
    Sand("Sand", 0xff30251d.toInt(), 0xfff6eadc.toInt());

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.name == id } ?: Neutral
    }
}

internal data class Appearance(
    val opacity: Int = 100,
    val light: Boolean = false,
    val design: String = "classic",
    val color: WidgetColor = WidgetColor.Neutral,
    val minimal: Boolean = false,
    val custom: Int? = null,
) {
    val background get() = custom ?: if (light) color.light else color.dark
    val darkInk get() = android.graphics.Color.luminance(background) > .179f
    val ink get() = if (custom == null) {
        if (light) 0xff1b1b20.toInt() else 0xfff7f7fa.toInt()
    } else if (darkInk) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    val alpha: Int get() = (opacity * 255 / 100f).roundToInt()
}

internal object WidgetAppearance {
    const val MIN_OPACITY = 0
    const val MAX_OPACITY = 100

    private fun prefs(context: Context) =
        context.getSharedPreferences("widget_appearance", Context.MODE_PRIVATE)

    fun read(context: Context, id: Int): Appearance {
        val prefs = prefs(context)
        return Appearance(
            prefs.getInt(id.toString(), MAX_OPACITY).coerceIn(MIN_OPACITY, MAX_OPACITY),
            prefs.getBoolean("light.$id", false),
            prefs.getString("design.$id", "classic").orEmpty(),
            WidgetColor.fromId(prefs.getString("color.$id", null)),
            prefs.getBoolean("minimal.$id", false),
            prefs.getInt("custom.$id", 0).takeUnless { it == 0 },
        )
    }

    fun save(context: Context, id: Int, appearance: Appearance, complete: () -> Unit = {}): Boolean {
        if (id !in UnlockRefresh.ids(context)) return false
        prefs(context).edit()
            .putInt(id.toString(), appearance.opacity)
            .putBoolean("light.$id", appearance.light)
            .putString("design.$id", appearance.design)
            .putString("color.$id", appearance.color.name)
            .putBoolean("minimal.$id", appearance.minimal)
            .putInt("custom.$id", appearance.custom ?: 0)
            .apply()
        UnlockRefresh.enqueue(context, intArrayOf(id)) { complete() }
        return true
    }

    fun remove(context: Context, ids: IntArray) {
        val editor = prefs(context).edit()
        ids.forEach { id -> editor.remove(id.toString()).remove("light.$id").remove("design.$id").remove("color.$id").remove("minimal.$id").remove("custom.$id") }
        editor.apply()
    }
}
