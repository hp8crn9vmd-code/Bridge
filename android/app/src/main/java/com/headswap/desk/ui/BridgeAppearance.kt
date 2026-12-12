package com.headswap.desk.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable

/** High-contrast surfaces and controls shared by the phone and projected desktop. */
internal object BridgeAppearance {
    val canvas = Color.rgb(12, 16, 23)
    val surface = Color.rgb(22, 29, 40)
    val control = Color.rgb(32, 42, 56)
    val border = Color.rgb(59, 74, 94)
    val text = Color.rgb(248, 249, 252)
    val muted = Color.rgb(186, 199, 216)
    val accent = Color.rgb(255, 205, 112)
    val onAccent = Color.rgb(30, 22, 12)
    val ready = Color.rgb(117, 231, 176)
    val danger = Color.rgb(255, 179, 167)
    val dangerSurface = Color.rgb(70, 37, 41)

    fun panel(color: Int, radius: Int, outline: Int = Color.TRANSPARENT, stroke: Int = 1) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            setStroke(stroke, outline)
        }

    fun action(radius: Int, color: Int = control, outline: Int = border): RippleDrawable {
        val fill = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), panel(surface, radius, border))
            addState(intArrayOf(android.R.attr.state_focused), panel(color, radius, accent, 2))
            addState(intArrayOf(), panel(color, radius, outline))
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(45, 255, 255, 255)), fill, null)
    }
}
