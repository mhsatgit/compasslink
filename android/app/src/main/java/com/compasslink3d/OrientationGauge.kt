package com.compasslink3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun roundedHeading(degrees: Double) = Math.floorMod(degrees.roundToInt(), 360)

/** A fixed screen-top index over a rotating compass rose. The labels always stay upright. */
internal class OrientationGauge(context: Context) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val index = Path().apply {
        moveTo(-6f, -116f)
        lineTo(6f, -116f)
        lineTo(0f, -106f)
        close()
    }
    private val glow = RadialGradient(0f, -92f, 108f, 0x38FF3B4E, 0x00FF3B4E, Shader.TileMode.CLAMP)
    private var heading: Float? = null
    private var stale = false
    private var magnetic = false
    private var reading = "—"
    private val bearings = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    private val marks = Array(8) { (it * 45).toString() }
    private var degrees: Int? = null
    private fun ticks(length: Float, include: (Int) -> Boolean): FloatArray {
        val lines = FloatArray(120 * 4)
        var end = 0
        for (i in 1 until 120) if (include(i)) {
            val angle = Math.toRadians(i * 3.0)
            val x = sin(angle).toFloat()
            val y = -cos(angle).toFloat()
            lines[end++] = x * 100
            lines[end++] = y * 100
            lines[end++] = x * length
            lines[end++] = y * length
        }
        return lines.copyOf(end)
    }
    private val major = ticks(87f) { it % 15 == 0 }
    private val medium = ticks(91f) { it % 5 == 0 && it % 15 != 0 }
    private val minor = ticks(96f) { it % 5 != 0 }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    fun update(value: Double?, lastKnown: Boolean, north: Boolean) {
        val next = value?.toFloat()
        if (next == heading && lastKnown == stale && magnetic == north) return
        heading = next
        stale = lastKnown
        magnetic = north
        val rounded = value?.let(::roundedHeading)
        if (rounded != degrees) {
            degrees = rounded
            reading = rounded?.let { "$it°" } ?: "—"
        }
        invalidate()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.contentDescription = if (heading == null) "Heading unavailable"
            else (if (stale) "Last known heading" else "Heading") + " $reading"
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height) / 236f
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(size, size)
        val value = heading
        val accent = if (stale || value == null) MUTED_TEXT else CANVAS_ACCENT
        pen.style = Paint.Style.FILL
        pen.color = CANVAS_BACKGROUND
        canvas.drawCircle(0f, 0f, 108f, pen)
        if (accent == CANVAS_ACCENT) {
            pen.shader = glow
            canvas.drawCircle(0f, 0f, 108f, pen)
            pen.shader = null
        }
        pen.style = Paint.Style.STROKE
        pen.color = QUIET_OUTLINE
        pen.strokeWidth = 1f
        canvas.drawCircle(0f, 0f, 108f, pen)
        canvas.drawCircle(0f, 0f, 59f, pen)
        pen.color = accent
        pen.strokeWidth = 2f
        canvas.drawArc(-108f, -108f, 108f, 108f, -113f, 46f, false, pen)
        pen.style = Paint.Style.FILL
        canvas.drawPath(index, pen)
        canvas.save()
        canvas.rotate(-(value ?: 0f))
        pen.strokeWidth = 1f
        pen.color = CONTROL_OUTLINE
        canvas.drawLines(minor, pen)
        pen.color = MUTED_TEXT
        canvas.drawLines(medium, pen)
        pen.strokeWidth = 2f
        pen.color = CANVAS_TEXT
        canvas.drawLines(major, pen)
        if (value != null) pen.color = accent
        canvas.drawLine(0f, -100f, 0f, -87f, pen)
        canvas.restore()
        if (value != null) {
            for (i in bearings.indices) {
                val angle = Math.toRadians(i * 45.0 - value)
                pen.textSize = if (i % 2 == 0 && magnetic) 14f else 10f
                pen.color = if (i == 0) accent else if (i % 2 == 0) CANVAS_TEXT else MUTED_TEXT
                canvas.drawText(if (magnetic) bearings[i] else marks[i],
                    73f * sin(angle).toFloat(), -73f * cos(angle).toFloat() + pen.textSize * .35f, pen)
            }
        }
        pen.textSize = 38f
        pen.color = if (stale) MUTED_TEXT else CANVAS_TEXT
        canvas.drawText(reading, 0f, 5f, pen)
        pen.textSize = 11f
        pen.color = accent
        canvas.drawText(if (value != null && magnetic) bearings[((value + 22.5f) / 45f).toInt() % 8]
            else if (magnetic) "HEADING" else "RELATIVE", 0f, 28f, pen)
    }
}

/** Signed, center-zero indicator. The adjacent text carries the accessible numeric value. */
internal class AxisMeter(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var position: Float? = null
    fun setFraction(fraction: Float?) {
        val next = fraction?.coerceIn(-1f, 1f)
        if (position != next) {
            position = next
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val y = height / 2f
        val center = width / 2f
        paint.strokeWidth = context.px(3).toFloat()
        paint.color = QUIET_OUTLINE
        canvas.drawLine(0f, y, width.toFloat(), y, paint)
        position?.let {
            paint.color = CANVAS_ACCENT
            val end = center + it * (center - context.px(3))
            canvas.drawLine(center, y, end, y, paint)
            canvas.drawCircle(end, y, context.px(3).toFloat(), paint)
        }
        paint.color = CANVAS_TEXT
        paint.strokeWidth = context.px(1).toFloat()
        canvas.drawLine(center, 0f, center, height.toFloat(), paint)
    }
}
