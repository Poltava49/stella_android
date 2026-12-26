package com.samantha.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

/** OS1 source palette; MUTED is the documented accessible Android adaptation. */
internal object Palette {
    val CORAL = Color.rgb(205, 79, 51)
    val CORAL_DEEP = Color.rgb(168, 72, 50)
    val CORAL_GLOW = Color.rgb(224, 106, 76)
    val PAPER = Color.rgb(255, 253, 249)
    val STUDIO = Color.rgb(237, 215, 189)
    val INK = Color.rgb(56, 40, 30)
    val MUTED = Color.rgb(119, 104, 94)
}

internal enum class Destination { HOME, MEMORY, SETTINGS }

/** Presentation helpers never change actions, permissions, enabled state or private-input flags. */
internal object UiStyle {
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    /**
     * Install an unparented content column. Insets belong only to this outer root;
     * the platform does not also resize the window for IME, avoiding double padding.
     * Callers own content padding and safe paper/deep surfaces for ordinary text.
     */
    fun install(activity: Activity, content: View, selected: Destination? = null) {
        require(content.parent == null) { "Screen content must not already have a parent" }
        val root = LinearLayout(activity).apply {
            id = R.id.os1_root
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Palette.CORAL, Palette.CORAL_DEEP))
        }
        val scroll = ScrollView(activity).apply {
            id = R.id.os1_scroll
            isFillViewport = true
            clipToPadding = false
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (selected != null) root.addView(navigation(activity, selected))
        activity.window.setDecorFitsSystemWindows(false)
        activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, ime.bottom))
            insets
        }
        activity.setContentView(root)
        // PhoneWindow needs its decor before resolving the controller on Android 13.
        activity.window.insetsController?.setSystemBarsAppearance(0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        root.requestApplyInsets()
    }

    fun text(view: TextView, sizeSp: Float = 16f, color: Int = Palette.INK): TextView = view.apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        includeFontPadding = true
    }

    fun heading(view: TextView, onCoral: Boolean = false): TextView =
        text(view, 28f, if (onCoral) Palette.PAPER else Palette.INK).apply {
            isAccessibilityHeading = true
        }

    fun card(view: View): View = view.apply {
        background = rounded(context, Palette.PAPER, 20)
        val padding = dp(context, 20)
        setPadding(padding, padding, padding, padding)
    }

    fun button(view: Button, primary: Boolean = false): Button = view.apply {
        val foreground = if (primary) Palette.PAPER else Palette.CORAL_DEEP
        val fill = if (primary) Palette.CORAL_DEEP else Palette.PAPER
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setSingleLine(false)
        maxLines = Int.MAX_VALUE
        ellipsize = null
        gravity = Gravity.CENTER
        minHeight = max(minHeight, dp(context, 48))
        minimumHeight = max(minimumHeight, dp(context, 48))
        minimumWidth = max(minimumWidth, dp(context, 48))
        setPadding(dp(context, 18), dp(context, 12), dp(context, 18), dp(context, 12))
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(Palette.MUTED, foreground)))
        val states = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), rounded(context, Palette.PAPER, 24, Palette.MUTED))
            addState(intArrayOf(), rounded(context, fill, 24, Palette.CORAL_DEEP))
        }
        // A stronger dark ripple on PAPER would reduce the label contrast below 4.5:1.
        background = RippleDrawable(ColorStateList.valueOf(Color.argb(16, 56, 40, 30)), states, null)
        backgroundTintList = null
    }

    fun field(view: EditText): EditText = view.apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setTextColor(Palette.INK)
        setHintTextColor(Palette.MUTED)
        highlightColor = Color.argb(48, 168, 72, 50)
        minHeight = max(minHeight, dp(context, 56))
        minimumHeight = max(minimumHeight, dp(context, 56))
        setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
        background = rounded(context, Palette.PAPER, 16, Palette.MUTED)
        backgroundTintList = null
    }

    fun navigate(activity: Activity, destination: Destination) {
        if (FullSpeechConfirmation.blocksUserActions(activity)) return
        val target = when (destination) {
            Destination.HOME -> HomeActivity::class.java
            Destination.MEMORY -> MemoryActivity::class.java
            Destination.SETTINGS -> SettingsActivity::class.java
        }
        if (target.isInstance(activity)) return
        activity.startActivity(Intent(activity, target)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        // Tab sections do not accumulate behind one another. Home remains the task root.
        if (activity is MemoryActivity || activity is SettingsActivity) activity.finish()
    }

    private fun navigation(activity: Activity, selected: Destination): LinearLayout = LinearLayout(activity).apply {
        id = R.id.os1_navigation
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 8), dp(activity, 8))
        setBackgroundColor(Palette.CORAL_DEEP)
        val tabs = listOf(
            Triple(Destination.HOME, R.id.os1_nav_home, R.string.os1_tab_home),
            Triple(Destination.MEMORY, R.id.os1_nav_memory, R.string.os1_tab_memory),
            Triple(Destination.SETTINGS, R.id.os1_nav_settings, R.string.os1_tab_settings),
        )
        tabs.forEach { (destination, viewId, label) ->
            addView(Button(activity).apply {
                id = viewId
                setText(label)
                button(this, primary = destination != selected)
                setPadding(dp(activity, 8), dp(activity, 10), dp(activity, 8), dp(activity, 10))
                isSelected = destination == selected
                setOnClickListener { if (destination != selected) navigate(activity, destination) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun rounded(context: Context, fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(context, 1), stroke)
        }
}
