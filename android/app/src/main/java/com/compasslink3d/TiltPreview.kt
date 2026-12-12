package com.compasslink3d

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import kotlin.math.abs
import kotlin.math.roundToInt

/** Uses the Play engine with a local event sink. Editing never presses a key on the PC. */
internal class TiltPreview(
    private val context: Context,
    private val control: LayoutControl,
    private val listen: (TiltPreview?) -> Unit,
) {
    private var tuning = TiltSensitivity.fromGain(control.settings.sensitivity)
    private val caption = context.hint("")
    private val status = context.hint("Waiting for the orientation sensor…")
    private val touch = ControllerTouchEngine(1.0, ::previewEvent, OutputMode.HYBRID)
    private val timer = MotionTimer(status, touch) { render() }
    private var nextRefresh = 0L
    private val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
        Log.isLoggable("CompassTilt", Log.DEBUG)

    fun show(back: () -> Unit, apply: (Double) -> Unit) {
        val form = ControllerForm(context, back)
        val slider = SeekBar(context).apply {
            id = View.generateViewId()
            contentDescription = "Tilt sensitivity"
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.px(48))
            max = 100
            progress = tuning.percent
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = tune(progress)
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        caption.labelFor = slider.id
        tune(slider.progress)
        form.content(caption)
        form.content(slider)
        form.note("Preview only. Tilt farther for longer presses and shorter gaps.")
        form.content(status)
        form.content(context.actionRow(
            context.builderButton("Set neutral", icon = R.drawable.ic_controller_refresh) { reset() },
            context.builderButton("Default (50%)") { slider.progress = 50 },
        ))
        status.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = listen(this@TiltPreview)
            override fun onViewDetachedFromWindow(view: View) {
                reset()
                listen(null)
            }
        })
        form.show("Tilt sensitivity") { apply(tuning.gain) }
    }

    private fun tune(percent: Int) {
        tuning = TiltSensitivity(percent)
        touch.steering?.sensitivity = tuning
        caption.text = context.getString(R.string.tilt_thresholds, tuning.percent, tuning.start, tuning.hold)
        nextRefresh = 0
    }

    fun reset() {
        touch.clear(notify = false)
        timer.schedule()
        nextRefresh = 0
    }

    fun sample(pose: MotionQuaternion, rotation: Int) {
        val now = SystemClock.uptimeMillis()
        if (touch.steering == null) {
            touch.click(control)
            touch.steering?.sensitivity = tuning
        }
        touch.updateTilt(pose, rotation, now)
        timer.schedule()
        if (now >= nextRefresh) render()
    }

    private fun render() {
        val tilt = touch.steering
        val now = SystemClock.uptimeMillis()
        nextRefresh = now + 85
        if (tilt == null) {
            status.text = if (control.bindings.isEmpty()) "Assign left and right inputs to preview steering."
                else "Waiting for the orientation sensor…"
            return
        }
        val side = tilt.direction.takeUnless { tilt.inReleaseBand }
        val angle = abs(tilt.angle).roundToInt()
        val output = when {
            side == null -> "Neutral"
            control.bindings[side] == null -> "Unbound"
            tilt.holding -> "Hold"
            else -> "${tilt.pressMs} ms down / ${tilt.gapMs} ms up"
        }
        val label = if (side == null) "" else {
            val direction = if (side == Slot.LEFT) "Left" else "Right"
            val key = control.bindings[side]?.description
            if (key == null) "$direction " else "$direction · $key · "
        }
        val text = "$label$angle°   ·   $output"
        if (status.text != text) status.text = text
        if (debug) Log.d("CompassTilt", "$now ${tuning.percent} ${tilt.angle} sample")
    }

    private fun previewEvent(input: ControllerInput) {
        if (debug && input is ControllerInput.Digital) {
            val action = if (input.down) "down" else "up"
            Log.d("CompassTilt", "${SystemClock.uptimeMillis()} ${tuning.percent} ${touch.steering?.angle} ${input.slot} $action")
        }
    }
}
