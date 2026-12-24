package com.samantha.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * Static interpretation of the OS1 presence ribbon, Nicholas Vasilescu, MIT.
 * The original notice is bundled in res/raw/os1_license.txt and available in Settings.
 * This decoration samples no audio and schedules no drawing or animation callbacks.
 */
internal class PresenceView(context: Context) : View(context) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.PAPER
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribbons = mutableListOf<Pair<Path, Int>>()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        contentDescription = context.getString(R.string.os1_presence_decoration)
        minimumHeight = UiStyle.dp(context, 128)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(UiStyle.dp(context, 320), widthMeasureSpec),
            resolveSize(UiStyle.dp(context, 144), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ribbons.clear()
        val span = w * 0.88f
        val amplitude = h * 0.2f
        for (fiber in -2..2) {
            val offset = fiber / 2f
            for (sign in listOf(-1, 1)) {
                val path = Path()
                for (step in 0..120) {
                    val u = step / 120f
                    val x = w / 2f - span / 2f + u * span
                    val envelope = sin(PI * u).coerceAtLeast(0.0).pow(0.75)
                    val y = h / 2f + sign * amplitude * (1f + offset * 0.045f) * envelope *
                        sin(3 * PI * u + offset * 0.025)
                    if (step == 0) path.moveTo(x, y.toFloat()) else path.lineTo(x, y.toFloat())
                }
                ribbons.add(path to (230 - abs(fiber) * 55))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        stroke.strokeWidth = resources.displayMetrics.density * 1.2f
        ribbons.forEach { (path, alpha) ->
            stroke.alpha = alpha
            canvas.drawPath(path, stroke)
        }
    }
}
