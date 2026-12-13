package com.compasslink3d

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.ProgressBar
import android.widget.SeekBar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal class GyroscopeEditor(
    private val context: Context,
    private val id: String,
    private val keys: List<String>,
    private val read: () -> GyroscopeSettings,
    private val commit: (GyroscopeSettings) -> Unit,
    private val preview: (GyroscopeProcessor?) -> Unit,
    private val geometry: () -> Unit,
    private val appearance: () -> Unit,
) {
    private var name = "Gyroscope"

    fun show(label: String) {
        name = label
        properties()
    }

    private fun properties() = menu(name, "Gyroscope control", listOf(
        "Motion threshold and smoothing" to ::response,
        "Activation behavior" to ::activation,
        "General · Position and size" to geometry,
        "Input sensor" to ::sensor,
        "Axis mappings" to ::axes,
        "Calibration and live preview" to ::calibration,
        "Appearance" to appearance,
    ))

    private fun response() {
        val original = read()
        val form = ControllerForm(context, ::properties)
        val rate = original.source == MotionSource.GYROSCOPE
        form.note(if (rate) "Rotate past the threshold to start moving. After a brief stop, small hand movements are ignored again."
            else "Tilting inside this angle around neutral sends no input. The larger of this and each axis dead zone applies.")
        fun slider(label: String, initial: Double, steps: Int, scale: Double, unit: String, start: Int = 0): () -> Double {
            var value = initial
            val caption = context.hint("")
            fun show() {
                val display = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
                caption.text = context.getString(R.string.gyro_slider, label, display, unit)
            }
            show()
            val slider = SeekBar(context).apply {
                id = View.generateViewId()
                max = steps - start
                progress = (initial * scale).roundToInt() - start
                minimumHeight = context.px(48)
                contentDescription = label
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, position: Int, user: Boolean) {
                        if (!user) return
                        value = (position + start) / scale
                        show()
                    }
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            }
            caption.labelFor = slider.id
            form.content(caption)
            form.content(slider)
            return { value }
        }
        val threshold = slider("Minimum rotation", original.minimumDegrees, 120, 4.0, "°")
        val first = original.axes.firstOrNull { it.enabled } ?: original.axes.first()
        form.note("Changing sensitivity or smoothing here adjusts all enabled axes. Use Axis mappings to tune them separately.")
        val gain = slider("Sensitivity", first.sensitivity, 800, 100.0, "×", 1)
        val smooth = slider("Smoothing", first.smoothingMs, 500, 1.0, " ms")
        form.note("Start with 1.5° and 14 ms for mouse look. Tap Recenter in Play to reset tracking. Long-press it while still to calibrate.")
        form.show("Gyroscope response") {
            commit(original.copy(minimumDegrees = threshold(), axes = original.axes.map { axis ->
                if (!axis.enabled) axis else axis.copy(
                    sensitivity = if (gain() == first.sensitivity) axis.sensitivity else gain(),
                    smoothingMs = if (smooth() == first.smoothingMs) axis.smoothingMs else smooth(),
                )
            }))
        }
    }

    private fun activation() {
        val previous = read()
        val form = ControllerForm(context, ::properties)
        val mode = form.choice("Activation", GyroEnable.entries, previous.activation) {
            when (it) {
                GyroEnable.HOLD -> "Hold"
                GyroEnable.TOGGLE -> "Toggle"
                GyroEnable.ALWAYS -> "Always active"
            }
        }
        val indicator = form.whenVisible({ mode() == GyroEnable.ALWAYS }) {
            form.flag("Show status indicator in Play Mode", previous.showIndicator)
        }
        form.note("Hold works while pressed. Toggle switches on or off with a tap. In Play, tap the mode badge to switch between them.")
        form.show("Activation behavior") { commit(previous.copy(activation = mode(), showIndicator = indicator.isChecked)) }
    }

    private fun sensor() {
        val previous = read()
        val form = ControllerForm(context, ::properties)
        val source = form.choice("Motion input", MotionSource.entries, previous.source) { it.title }
        form.whenVisible({ source() == MotionSource.ORIENTATION }) {
            form.note("Hold the phone away from its neutral position to maintain an output. Use this for steering or flight controls.")
        }
        form.whenVisible({ source() == MotionSource.GYROSCOPE }) {
            form.note("Output follows rotation speed. Use this for mouse aiming or other actions that should stop when the phone stops turning.")
        }
        form.show("Input sensor") { commit(previous.copy(source = source())) }
    }

    private fun axes() = menu("Axis mappings", "Map each direction independently.", GYRO_AXES.indices.map { index ->
        val axis = read().axes[index]
        val count = axis.positive.size + axis.negative.size
        val description = when {
            !axis.enabled -> "Disabled"
            axis.positive.size == 1 && axis.negative.size == 1 ->
                "+ ${axis.positive.first().description}   − ${axis.negative.first().description}"
            count == 1 -> "1 mapping"
            else -> "$count mappings"
        }
        "${axisName(index)} · $description" to { axis(index) }
    }, ::properties)

    private fun axis(index: Int) = menu(axisName(index), axisDescription(index), listOf(
        "Positive direction" to { routes(index, true) },
        "Negative direction" to { routes(index, false) },
        "Axis tuning" to { tuning(index) },
    ), ::axes)

    private fun tuning(index: Int) {
        val settings = read()
        val previous = settings.axes[index]
        val orientation = settings.source == MotionSource.ORIENTATION
        val form = ControllerForm(context) { axis(index) }
        val enabled = form.flag("Enable axis", previous.enabled)
        val invert = form.flag("Invert axis", previous.inverted)
        val range = if (orientation) form.number("Full travel (1–180°)", previous.range)
            else form.number("Full speed (1–2000°/s)", previous.rate)
        val sensitivity = form.number("Sensitivity (0.01–8)", previous.sensitivity)
        val deadZone = form.number("Dead zone (% of range)", previous.deadZone * 100)
        val smoothing = form.number("Smoothing (0–500 ms)", previous.smoothingMs)
        val maximum = form.number("Maximum output (1–100%)", previous.maximum * 100)
        val offset = if (orientation) form.number("Neutral offset (degrees)", previous.offset) else null
        val curve = form.choice("Response curve", GyroCurve.entries, previous.curve) {
            it.name.lowercase().replaceFirstChar(Char::uppercase)
        }
        val engage = form.number("Key or button activation (%)", previous.engage * 100)
        val release = form.number("Key or button release (%)", previous.release * 100)
        form.show("${axisName(index)} tuning") {
            val start = engage.readNumber(1.0, 100.0)
            val end = release.readNumber(0.0, 100.0)
            require(end < start) { "Release threshold must be below activation threshold" }
            updateAxis(index, previous.copy(
                enabled = enabled.isChecked, inverted = invert.isChecked,
                range = if (orientation) range.readNumber(1.0, 180.0) else previous.range,
                rate = if (orientation) previous.rate else range.readNumber(1.0, 2000.0),
                sensitivity = sensitivity.readNumber(.01, 8.0), deadZone = deadZone.readNumber(0.0, 95.0) / 100,
                smoothingMs = smoothing.readNumber(0.0, 500.0), maximum = maximum.readNumber(1.0, 100.0) / 100,
                offset = offset?.readNumber(-180.0, 180.0) ?: previous.offset,
                curve = curve(), engage = start / 100, release = end / 100,
            ))
        }
    }

    private fun routes(index: Int, positive: Boolean) {
        val mappings = read().axes[index].routes(positive)
        val choices = mappings.mapIndexed { position, route ->
            route.description to { editRoute(index, positive, position) }
        }.toMutableList()
        if (mappings.size < MAX_GYRO_ROUTES_PER_DIRECTION) choices.add("Add mapping" to { output(index, positive, null) })
        menu("${axisName(index)} · ${if (positive) "Positive" else "Negative"}",
            if (mappings.isEmpty()) "Unassigned" else null, choices, { axis(index) })
    }

    private fun editRoute(index: Int, positive: Boolean, position: Int) {
        val previous = read().axes[index].routes(positive)[position]
        menu(previous.description, null, listOf(
            "Change mapping" to { output(index, positive, position) },
            "Remove mapping" to {
                setRoute(index, positive, position, null)
                routes(index, positive)
            },
        ), { routes(index, positive) })
    }

    private fun output(index: Int, positive: Boolean, position: Int?) {
        val back = { if (position == null) routes(index, positive) else editRoute(index, positive, position) }
        context.choose("Motion output", GyroOutput.entries.map { it.title }, onBack = back) { choice ->
            val type = GyroOutput.entries[choice]
            val targets = if (type == GyroOutput.KEY) keys else type.targets
            fun select(target: String) {
                val form = ControllerForm(context) { output(index, positive, position) }
                val previous = position?.let { read().axes[index].routes(positive)[it] }
                val route = GyroRoute(Binding(type.bindingType, target))
                val sign = if (route.reversible) form.choice("Output direction", listOf(1, -1),
                    previous?.sign ?: if (positive) 1 else -1) {
                    when (type) {
                        GyroOutput.WHEEL -> if (it > 0) "Scroll up" else "Scroll down"
                        GyroOutput.MOUSE -> if (target == "X") { if (it > 0) "Right" else "Left" } else if (it > 0) "Down" else "Up"
                        else -> if (target.endsWith("_X")) { if (it > 0) "Right" else "Left" } else if (it > 0) "Up" else "Down"
                    }
                } else null
                val modifiers = if (type == GyroOutput.KEY) MODIFIERS.filter { it != target }.associateWith {
                    form.flag(it, it in previous?.binding?.modifiers.orEmpty())
                } else emptyMap()
                form.note(type.title)
                form.show(if (type == GyroOutput.WHEEL) type.title else target.replace('_', ' ')) {
                    setRoute(index, positive, position, route.copy(
                        binding = route.binding.copy(modifiers = modifiers.filterValues { it.isChecked }.keys.toList()),
                        sign = sign?.invoke() ?: 1,
                    ))
                    android.os.Handler(android.os.Looper.getMainLooper()).post { routes(index, positive) }
                }
            }
            if (targets.size == 1) select(targets.single())
            else context.choose(type.title, targets.map { it.replace('_', ' ') },
                onBack = { output(index, positive, position) }) { select(targets[it]) }
        }
    }

    private fun setRoute(index: Int, positive: Boolean, position: Int?, route: GyroRoute?) {
        val axis = read().axes[index]
        val mappings = axis.routes(positive).toMutableList()
        if (position != null) mappings.removeAt(position)
        if (route != null) {
            require(route !in mappings) { "This direction already has that mapping" }
            mappings.add(position ?: mappings.size, route)
        }
        updateAxis(index, if (positive) axis.copy(positive = mappings) else axis.copy(negative = mappings))
    }

    private fun updateAxis(index: Int, axis: GyroAxisSettings) {
        val current = read()
        val axes = current.axes.toMutableList()
        axes[index] = axis
        commit(current.copy(axes = axes))
    }

    private fun calibration() {
        val form = ControllerForm(context, ::properties)
        var draft = read()
        val orientation = draft.source == MotionSource.ORIENTATION
        val countdown = form.flag("Use a 3-second countdown", draft.countdown)
        val unit = if (orientation) "°" else "°/s"
        fun create() = GyroscopeProcessor(id, draft.copy(activation = GyroEnable.ALWAYS, countdown = countdown.isChecked))
        var processor = create()
        val status = context.hint("")
        val labels = GYRO_AXES.indices.map { context.hint(axisName(it)) }
        val bars = GYRO_AXES.map {
            ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        fun beginCalibration() {
            processor.calibrate(SystemClock.elapsedRealtimeNanos(), countdown.isChecked) { calibrated ->
                draft = draft.copy(neutral = calibrated.neutral, bias = calibrated.bias)
            }
        }
        form.note(if (orientation) "Hold the phone in your neutral position. Devices with relative heading only need calibration in Play Mode."
            else "Rest the phone on a stationary surface while the gyroscope bias is measured.")
        form.content(context.actionRow(
            context.builderButton(if (orientation) "Set neutral" else "Calibrate bias", icon = R.drawable.ic_controller_gyroscope) { beginCalibration() },
            context.builderButton("Clear calibration") {
                draft = if (orientation) draft.copy(neutral = null) else draft.copy(bias = MotionVector(0.0, 0.0, 0.0))
                processor = create()
                preview(processor)
            },
        ))
        form.content(status)
        for (i in labels.indices) {
            form.content(labels[i])
            form.content(bars[i])
        }
        val update = object : Runnable {
            override fun run() {
                val state = processor.status(SystemClock.elapsedRealtimeNanos())
                val neutral = if (orientation) {
                    processor.neutralPose?.let { pose ->
                        val angles = pose.angles()
                        val values = GYRO_AXES.map { "%.0f°".format(Locale.US, Math.toDegrees(angles.axis(it))) }
                        "Neutral ${values.joinToString(" / ")}" + if (draft.neutral == null) " · Sensor session" else ""
                    } ?: "No neutral set"
                } else "Bias %.3f / %.3f / %.3f rad/s".format(Locale.US, draft.bias.x, draft.bias.y, draft.bias.z)
                status.text = context.getString(R.string.gyro_preview, state.title, processor.feedback,
                    neutral, draft.activation.name.lowercase())
                for (i in labels.indices) {
                    val level = (processor.levels[i] * 100).roundToInt()
                    val options = draft.axes[i]
                    val input = "%.1f".format(Locale.US, processor.raw[i])
                    val deadZone = (options.deadZone * 100).roundToInt()
                    labels[i].text = context.getString(R.string.gyro_preview_axis, axisName(i), input, unit, level, deadZone)
                    bars[i].progress = abs(level)
                }
                status.postDelayed(this, 100L)
            }
        }
        status.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                preview(processor)
                view.post(update)
            }
            override fun onViewDetachedFromWindow(view: View) {
                view.removeCallbacks(update)
                preview(null)
            }
        })
        form.show("Calibration and live preview") {
            require(processor.status(SystemClock.elapsedRealtimeNanos()) != GyroscopeStatus.CALIBRATING) { "Wait for calibration to finish" }
            commit(draft.copy(countdown = countdown.isChecked))
        }
    }

    private fun menu(title: String, note: String?, entries: List<Pair<String, () -> Unit>>, back: (() -> Unit)? = null) {
        context.selectionSheet(title, back) { rows, dialog ->
            note?.let { rows.addView(context.hint(it)) }
            for ((label, action) in entries) rows.addView(context.builderButton(label) { dialog.dismiss(); action() })
        }
    }

    private fun axisName(index: Int) = GYRO_AXES[index].name.lowercase().replaceFirstChar(Char::uppercase)

    private fun axisDescription(index: Int) = when (GYRO_AXES[index]) {
        MotionAxis.PITCH -> "Rotate forward or backward around the screen's horizontal axis."
        MotionAxis.YAW -> "Rotate left or right around the screen's vertical axis."
        else -> "Bank side to side around the axis through the screen."
    }
}
