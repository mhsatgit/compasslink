package com.compasslink3d

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

internal class GyroscopePlayPanel(
    context: Context,
    controls: List<LayoutControl>,
    private val processors: Map<String, GyroscopeProcessor>,
    private val ready: () -> Boolean,
    private val feedback: () -> Unit,
) {
    private val status = context.hint("").apply { visibility = View.GONE }
    private val choices = context.builderRoot()
    private val scroll = ScrollView(context).apply {
        addView(choices)
        layoutParams = LinearLayout.LayoutParams(-2, context.px(140))
        visibility = View.GONE
    }
    val view = context.builderRoot().apply {
        addView(context.builderButton("Recenter", icon = R.drawable.ic_controller_gyroscope) {
            if (processors.size == 1) recenter(processors.values)
            else if (ready()) scroll.visibility = if (scroll.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }.apply {
            setOnLongClickListener {
                calibrate(processors.values)
                true
            }
        })
        addView(status)
        if (processors.size > 1) {
            choices.background = context.angularSurface(PANEL_COLOR, CONTROL_OUTLINE)
            choices.addView(context.builderButton("Recenter all") { recenter(processors.values) })
            choices.addView(context.builderButton("Calibrate all") { calibrate(processors.values) })
            for (control in controls) {
                val processor = processors[control.id] ?: continue
                choices.addView(context.builderButton("Recenter · ${control.displayName}") { recenter(listOf(processor)) })
                choices.addView(context.builderButton("Calibrate · ${control.displayName}") { calibrate(listOf(processor)) })
            }
            addView(scroll)
        }
    }

    fun dismissChoices(): Boolean {
        if (scroll.visibility != View.VISIBLE) return false
        scroll.visibility = View.GONE
        return true
    }

    private fun recenter(items: Collection<GyroscopeProcessor>) {
        dismissChoices()
        if (!ready()) return
        val now = SystemClock.elapsedRealtimeNanos()
        items.forEach { it.recenter(now) }
        feedback()
    }

    private fun calibrate(items: Collection<GyroscopeProcessor>) {
        dismissChoices()
        if (!ready()) return
        val now = SystemClock.elapsedRealtimeNanos()
        items.forEach { it.calibrate(now) }
        feedback()
    }

    fun update(now: Long) {
        val pending = processors.values.firstOrNull { it.status(now) == GyroscopeStatus.CALIBRATING }
        val message = pending?.feedback ?: processors.values.map { it.feedback }.distinct()
            .filter { it != "Ready" }.joinToString(" · ")
        if (status.text.toString() != message) status.text = message
        status.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
    }
}
