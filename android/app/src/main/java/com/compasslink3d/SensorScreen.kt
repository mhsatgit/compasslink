package com.compasslink3d

import android.content.Context
import android.graphics.Typeface
import android.hardware.SensorManager
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

/** Local preview and receiving a PC connection have independent lifetimes. */
internal class SensorScreen(
    private val context: Context,
    private val sensors: MotionSensors,
    private val connection: ConnectionManager,
    manage: () -> Unit,
    toggle: () -> Unit,
) {
    private val mode = context.hint("").apply {
        setPadding(context.px(10), context.px(6), context.px(10), context.px(6))
        background = context.angularSurface(SELECTED_SURFACE)
        setTextColor(CANVAS_TEXT)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val gauge = OrientationGauge(context)
    private val source = context.heading("").apply { textSize = 17f }
    private val health = context.hint("")
    private val pitch = Axis("Pitch", 90f)
    private val roll = Axis("Roll", 180f)
    private val frequency = number()
    private val age = number()
    private val sent = number()
    private val target = context.heading("").apply { textSize = 18f }
    private val link = context.hint("")
    private val notice = context.hint("")
    private val start = context.builderButton("", true, click = toggle)
    private val hardware = context.hint("")
    private val components = context.hint("").apply {
        typeface = Typeface.MONOSPACE
        setTextColor(CANVAS_TEXT)
    }
    private val details = context.controlPanel().apply {
        addView(hardware)
        addView(components)
        visibility = View.GONE
    }
    private var lastUpdate = 0L
    private var lastToggle: Boolean? = null
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)

    private fun number() = context.hint("—").apply {
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 17f
        setTextColor(CANVAS_TEXT)
        setPadding(0, 0, 0, 0)
    }

    private fun metric(title: String, value: TextView) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(value)
        addView(context.hint(title).apply { gravity = Gravity.CENTER })
    }

    private inner class Axis(title: String, private val range: Float) {
        private val value = number().apply { textSize = 21f }
        private val meter = AxisMeter(context)
        val panel = metric(title, value).apply {
            addView(meter, LayoutParams(-1, context.px(10)))
        }
        fun render(angle: Double?, fresh: Boolean) {
            val degrees = angle?.let(Math::toDegrees)
            value.update(degrees?.let { context.getString(R.string.sensor_degrees, it.roundToInt()) } ?: "—")
            value.setTextColor(if (fresh) CANVAS_TEXT else MUTED_TEXT)
            meter.setFraction(if (fresh) degrees?.toFloat()?.div(range) else null)
        }
    }

    val view: View = with(context) {
        val axes = LinearLayout(context).apply {
            addView(pitch.panel)
            addView(roll.panel)
        }
        val instrument = object : LinearLayout(context) {
            private var compact: Boolean? = null
            private val dialAbove = LayoutParams(-1, px(198))
            private val dialBeside = LayoutParams(0, px(156), 1f)
            private val horizontalAxes = LayoutParams(-1, -2)
            private val verticalAxes = LayoutParams(px(80), -2)
            private val pitchLeft = LayoutParams(0, -2, 1f).apply { marginEnd = px(12) }
            private val pitchTop = LayoutParams(-1, -2).apply { bottomMargin = px(12) }
            private val rollRight = LayoutParams(0, -2, 1f).apply { marginStart = px(12) }
            private val rollBottom = LayoutParams(-1, -2)

            init {
                addView(gauge)
                addView(axes)
                gravity = Gravity.CENTER_VERTICAL
            }
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val short = resources.configuration.screenHeightDp < 500 &&
                    MeasureSpec.getSize(widthMeasureSpec) >= px(225)
                if (short != compact) {
                    compact = short
                    orientation = if (short) HORIZONTAL else VERTICAL
                    axes.orientation = if (short) VERTICAL else HORIZONTAL
                    gauge.layoutParams = if (short) dialBeside else dialAbove
                    axes.layoutParams = if (short) verticalAxes else horizontalAxes
                    pitch.panel.layoutParams = if (short) pitchTop else pitchLeft
                    roll.panel.layoutParams = if (short) rollBottom else rollRight
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        val orientation = controlPanel().apply {
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(source, LayoutParams(0, -2, 1f))
                addView(health)
            })
            addView(instrument)
        }
        val receiver = builderRoot().apply {
            addView(controlPanel().apply {
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(LinearLayout(context).apply {
                        this.orientation = LinearLayout.VERTICAL
                        addView(target)
                        addView(link)
                    }, LayoutParams(0, -2, 1f).apply { marginEnd = px(8) })
                    addView(iconButton("Manage connection", R.drawable.ic_controller_settings, manage))
                })
                addView(notice)
                addView(View(context).apply { setBackgroundColor(QUIET_OUTLINE) },
                    LayoutParams(-1, px(1)).apply { topMargin = px(10); bottomMargin = px(12) })
                addView(LinearLayout(context).apply {
                    addView(metric("Sample rate", frequency), LayoutParams(0, -2, 1f))
                    addView(metric("Age", age), LayoutParams(0, -2, 1f))
                    addView(metric("Sent", sent), LayoutParams(0, -2, 1f))
                })
                addView(start, LayoutParams(-1, -2).apply { topMargin = px(8) })
            })
            lateinit var expand: android.widget.Button
            expand = builderButton("Quaternion details", icon = R.drawable.ic_controller_layers) {
                val opening = details.visibility != View.VISIBLE
                details.visibility = if (opening) View.VISIBLE else View.GONE
                expand.update(if (opening) "Hide quaternion details" else "Quaternion details")
                if (opening) {
                    lastUpdate = 0L
                    details.post { details.requestRectangleOnScreen(
                        android.graphics.Rect(0, 0, details.width, details.height)) }
                }
            }
            addView(expand, LayoutParams(-1, -2).apply { topMargin = px(12) })
            addView(details, LayoutParams(-1, -2).apply { topMargin = px(6) })
        }
        ScrollView(context).apply {
            addView(builderRoot().apply {
                addView(workspaceHeader("Sensors", mode))
                addView(workspacePanels(orientation, receiver), LayoutParams(-1, -2).apply { topMargin = px(10) })
                setPadding(0, 0, 0, px(8))
            })
        }
    }

    private var lastPose: MotionQuaternion? = null
    private var lastRotation = -1
    private var displayPose: MotionQuaternion? = null
    private var heading: Double? = null

    fun render(now: Long, rotation: Int, streaming: Boolean, interrupted: Boolean,
        connected: Boolean, count: Long, force: Boolean) {
        val kind = sensors.absolute
        val at = sensors.timestamp(kind)
        val fresh = freshMotion(at, now)
        val q = kind?.let(sensors::pose)
        if (lastPose !== q || rotation != lastRotation) {
            lastPose = q
            lastRotation = rotation
            displayPose = q?.forDisplay(rotation)
            heading = displayPose?.headingDegrees()
        }
        val display = displayPose
        val magnetic = kind == MotionSensor.ROTATION
        gauge.update(heading, !fresh, magnetic)
        // Keep the dial smooth without flooding accessibility services with rapidly changing text.
        val interval = if (accessibility?.isEnabled == true) 1_500_000_000L else 150_000_000L
        if (!force && now - lastUpdate < interval) return
        lastUpdate = now
        val angles = display?.angles()
        pitch.render(angles?.x, fresh)
        roll.render(angles?.z, fresh)
        source.update(when (kind) {
            MotionSensor.ROTATION -> "Magnetic heading"
            MotionSensor.GAME -> "Relative heading"
            else -> "Orientation"
        })
        health.update(when {
            kind == null -> "Unavailable"
            at == 0L -> "Waiting"
            !fresh -> "Last known"
            else -> "●  Live"
        })
        health.setTextColor(if (fresh) CANVAS_ACCENT else MUTED_TEXT)
        mode.update(when {
            interrupted && !streaming -> "Stream paused"
            !streaming -> "Local preview"
            !connected -> "Waiting for PC"
            !fresh -> "Waiting for data"
            else -> "Streaming"
        })
        val available = sensors.available(MotionSensor.GAME) || sensors.available(MotionSensor.ROTATION)
        val message = when {
            !available -> context.getString(R.string.sensor_missing)
            kind == null -> context.getString(R.string.sensor_registration_failed)
            else -> ""
        }
        notice.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        notice.update(message)
        target.update(connection.computer?.name ?: if (connection.legacy != null) "Legacy ADB" else "PC receiver")
        link.update(when {
            connected -> "Connected"
            connection.connector == null -> "Choose a PC in Connections"
            connection.status.phase == LinkPhase.RECONNECTING -> "Reconnecting…"
            connection.status.phase == LinkPhase.CONNECTING -> "Connecting…"
            connection.status.phase == LinkPhase.VERIFYING -> "Verifying…"
            connection.status.phase == LinkPhase.FAILED -> "Connection failed"
            else -> "Disconnected"
        })
        frequency.update(if (fresh) sensors.rate(kind, now)?.let {
            context.getString(R.string.sensor_hz, it.roundToInt())
        } ?: "—" else "—")
        val ms = (now - at).coerceAtLeast(0L) / 1_000_000
        age.update(when {
            at == 0L -> "—"
            ms >= 1000 -> context.getString(R.string.sensor_seconds, ms / 1000)
            else -> context.getString(R.string.sensor_age, ms)
        })
        sent.update(count.toString())
        start.isEnabled = streaming || available
        if (lastToggle != streaming) {
            lastToggle = streaming
            start.setText(if (streaming) R.string.stop_streaming else R.string.start_streaming)
            start.setCompoundDrawablesRelativeWithIntrinsicBounds(
                if (streaming) R.drawable.ic_controller_stop else R.drawable.ic_controller_play, 0, 0, 0)
        }
        if (details.visibility == View.VISIBLE) {
            val accuracy = when (sensors.accuracy(kind)) {
                SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "High accuracy"
                SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "Medium accuracy"
                SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "Low accuracy"
                else -> "Accuracy unknown"
            }
            hardware.update(sensors.label(kind)?.let { context.getString(R.string.sensor_hardware, it, accuracy) }
                ?: "Sensor unavailable")
            components.update(q?.let { context.getString(R.string.sensor_components, it.x, it.y, it.z, it.w) }
                ?: "Waiting for orientation")
        }
    }

    private fun TextView.update(value: String) {
        if (text.toString() != value) text = value
    }
}
