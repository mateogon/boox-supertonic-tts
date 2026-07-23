/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.mateogon.booxdisplaytest

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

class DisplayTestActivity : Activity() {
    private lateinit var patternView: DisplayPatternView

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()
        patternView = DisplayPatternView(this)
        patternView.patternIndex = savedInstanceState?.getInt(STATE_PATTERN_INDEX) ?: 0
        setContentView(patternView)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_PATTERN_INDEX, patternView.patternIndex)
        super.onSaveInstanceState(outState)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> {
            patternView.previous()
            true
        }

        KeyEvent.KEYCODE_VOLUME_DOWN -> {
            patternView.next()
            true
        }

        else -> super.onKeyDown(keyCode, event)
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private companion object {
        const val STATE_PATTERN_INDEX = "pattern_index"
    }
}

@SuppressLint("ViewConstructor")
private class DisplayPatternView(activity: Activity) : View(activity) {
    private val solidPaint = Paint().apply {
        isAntiAlias = false
        isDither = false
        style = Paint.Style.FILL
    }
    private val textPaint = Paint().apply {
        isAntiAlias = true
        color = Color.BLACK
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.SANS_SERIF,
            android.graphics.Typeface.NORMAL,
        )
    }
    private val patternNames = resources.getStringArray(R.array.pattern_names)
    private val density = resources.displayMetrics.density
    private val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onSingleTapUp(event: MotionEvent): Boolean {
                performClick()
                if (event.x < width / 2f) previous() else next()
                return true
            }
        },
    )

    var patternIndex: Int = 0
        set(value) {
            val count = Pattern.values().size
            field = ((value % count) + count) % count
            invalidate()
        }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = detector.onTouchEvent(event)

    fun next() {
        patternIndex += 1
    }

    fun previous() {
        patternIndex -= 1
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pattern = Pattern.values()[patternIndex]
        when (pattern) {
            Pattern.INTRO -> drawIntroduction(canvas)
            Pattern.WHITE -> canvas.drawColor(Color.WHITE)
            Pattern.GREEN_LIGHT -> canvas.drawColor(GREEN_LIGHT)
            Pattern.GREEN_MEDIUM -> canvas.drawColor(GREEN_MEDIUM)
            Pattern.GRAY_LIGHT -> canvas.drawColor(GRAY_LIGHT)
            Pattern.GRAY_MEDIUM -> canvas.drawColor(GRAY_MEDIUM)
            Pattern.GREEN_BARS -> drawBars(canvas, GREEN_BAR_COLORS)
            Pattern.GRAY_BARS -> drawBars(canvas, GRAY_BAR_COLORS)
            Pattern.ALPHA_COMPARE -> drawAlphaComparison(canvas)
            Pattern.GHOSTING_PRIMER -> drawGhostingPrimer(canvas)
            Pattern.POST_GHOSTING_GRAY -> canvas.drawColor(GRAY_MEDIUM)
            Pattern.BLACK -> canvas.drawColor(Color.BLACK)
        }
        if (pattern != Pattern.INTRO) drawPatternLabel(canvas, pattern)
    }

    private fun drawIntroduction(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        textPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        textPaint.textSize = 27f * density
        var y = 64f * density
        canvas.drawText(context.getString(R.string.intro_title), 28f * density, y, textPaint)

        textPaint.typeface = android.graphics.Typeface.DEFAULT
        textPaint.textSize = 18f * density
        y += 48f * density
        y = drawWrappedText(
            canvas,
            context.getString(R.string.intro_body),
            28f * density,
            y,
            width - 56f * density,
            28f * density,
        )
        textPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        y += 24f * density
        drawWrappedText(
            canvas,
            context.getString(R.string.navigation_hint),
            28f * density,
            y,
            width - 56f * density,
            28f * density,
        )
    }

    private fun drawWrappedText(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxWidth: Float,
        lineHeight: Float,
    ): Float {
        var y = startY
        var remaining = text.trim()
        while (remaining.isNotEmpty()) {
            var count = textPaint.breakText(remaining, true, maxWidth, null).coerceAtLeast(1)
            if (count < remaining.length) {
                val lastSpace = remaining.substring(0, count).lastIndexOf(' ')
                if (lastSpace > 0) count = lastSpace
            }
            canvas.drawText(remaining.substring(0, count), x, y, textPaint)
            remaining = remaining.substring(count).trimStart()
            y += lineHeight
        }
        return y
    }

    private fun drawBars(canvas: Canvas, colors: IntArray) {
        val barWidth = width.toFloat() / colors.size
        colors.forEachIndexed { index, color ->
            solidPaint.color = color
            val left = index * barWidth
            canvas.drawRect(left, 0f, left + barWidth + 1f, height.toFloat(), solidPaint)
        }
    }

    private fun drawAlphaComparison(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        solidPaint.color = ALPHA_GREEN
        canvas.drawRect(0f, 0f, width / 2f, height.toFloat(), solidPaint)
        solidPaint.color = compositeOverWhite(ALPHA_GREEN)
        canvas.drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), solidPaint)

        textPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        textPaint.textSize = 14f * density
        textPaint.color = Color.BLACK
        canvas.drawText(context.getString(R.string.alpha_left), 16f * density, 32f * density, textPaint)
        canvas.drawText(
            context.getString(R.string.alpha_right),
            width / 2f + 16f * density,
            32f * density,
            textPaint,
        )
    }

    private fun drawGhostingPrimer(canvas: Canvas) {
        val stripeWidth = width / 8f
        repeat(8) { index ->
            solidPaint.color = if (index % 2 == 0) Color.BLACK else Color.WHITE
            val left = index * stripeWidth
            canvas.drawRect(left, 0f, left + stripeWidth + 1f, height.toFloat(), solidPaint)
        }
    }

    private fun drawPatternLabel(canvas: Canvas, pattern: Pattern) {
        val footerHeight = 46f * density
        solidPaint.color = if (pattern == Pattern.BLACK) Color.WHITE else LABEL_BACKGROUND
        canvas.drawRect(0f, height - footerHeight, width.toFloat(), height.toFloat(), solidPaint)
        textPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        textPaint.textSize = 15f * density
        textPaint.color = Color.BLACK
        val label = "${patternIndex + 1}/${Pattern.values().size}  ${patternNames[patternIndex]}"
        canvas.drawText(label, 14f * density, height - 16f * density, textPaint)
    }

    private fun compositeOverWhite(color: Int): Int {
        val alpha = Color.alpha(color)
        fun channel(component: Int): Int =
            (component * alpha + 255 * (255 - alpha) + 127) / 255
        return Color.rgb(
            channel(Color.red(color)),
            channel(Color.green(color)),
            channel(Color.blue(color)),
        )
    }

    private enum class Pattern {
        INTRO,
        WHITE,
        GREEN_LIGHT,
        GREEN_MEDIUM,
        GRAY_LIGHT,
        GRAY_MEDIUM,
        GREEN_BARS,
        GRAY_BARS,
        ALPHA_COMPARE,
        GHOSTING_PRIMER,
        POST_GHOSTING_GRAY,
        BLACK,
    }

    private companion object {
        val GREEN_LIGHT = Color.rgb(220, 236, 203)
        val GREEN_MEDIUM = Color.rgb(197, 223, 168)
        val GRAY_LIGHT = Color.rgb(227, 227, 227)
        val GRAY_MEDIUM = Color.rgb(204, 204, 204)
        val ALPHA_GREEN = Color.argb(102, 0, 176, 80)
        val LABEL_BACKGROUND = Color.rgb(250, 250, 250)
        val GREEN_BAR_COLORS = intArrayOf(
            Color.rgb(241, 248, 235),
            Color.rgb(229, 241, 219),
            Color.rgb(216, 235, 203),
            Color.rgb(201, 226, 181),
            Color.rgb(181, 214, 158),
            Color.rgb(158, 199, 135),
            Color.rgb(129, 180, 109),
            Color.rgb(96, 157, 82),
        )
        val GRAY_BAR_COLORS = intArrayOf(
            Color.rgb(246, 246, 246),
            Color.rgb(232, 232, 232),
            Color.rgb(218, 218, 218),
            Color.rgb(204, 204, 204),
            Color.rgb(186, 186, 186),
            Color.rgb(166, 166, 166),
            Color.rgb(142, 142, 142),
            Color.rgb(112, 112, 112),
        )
    }
}
