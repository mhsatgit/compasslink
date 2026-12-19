package com.compasslink3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import kotlin.math.roundToInt

internal fun MotionEvent.isCanceledRelease() = Build.VERSION.SDK_INT >= 33 && (flags and MotionEvent.FLAG_CANCELED) != 0

internal open class ControllerCanvas(context: Context, private val editing: Boolean, private val miniature: Boolean = false) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val controlRect = RectF()
    private val colors = mutableMapOf<String, Int>()
    private val widths = mutableMapOf<String, MutableMap<Float, Float>>()
    private fun color(value: String) = colors.getOrPut(value) { Color.parseColor(value) }
    var originalAppearance = false
    protected val density: Double get() = resources.displayMetrics.density.toDouble()
    protected var physical = mutableListOf<PhysicalControl>()
        private set
    protected var models = emptyList<LayoutControl>()
        private set
    protected val viewport: ControllerViewport? get() =
        if (width > 0 && height > 0) ControllerViewport(width, height, dp(48)) else null
    protected var selectedId: String? = null
        set(value) { field = value; invalidate() }

    fun render(controls: List<LayoutControl>) {
        models = controls
        rebuild()
    }

    private fun rebuild() {
        colors.clear()
        widths.clear()
        physical = viewport?.let { area ->
            models.filter { it.type != ControlType.TOUCH_LOOK && (editing || it.visibleInPlay) }
                .mapTo(ArrayList()) { PhysicalControl(it, area.box(it)) }
        } ?: mutableListOf()
        onPhysicalLayout()
        invalidate()
    }

    protected open fun onPhysicalLayout() = Unit
    protected open fun pressed(id: String, slot: Slot? = null): Boolean = false
    protected open fun latched(id: String): Boolean = false
    protected open fun gyroscopeStatus(id: String): GyroscopeStatus? = null
    protected open fun axes(id: String) = LayoutPoint(0.0, 0.0)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(CANVAS_BACKGROUND)
        if (editing || miniature) {
            paint.color = QUIET_OUTLINE
            val spacing = dp(20).toInt().coerceAtLeast(1)
            for (x in spacing until width step spacing) {
                for (y in spacing until height step spacing) canvas.drawCircle(x.toFloat(), y.toFloat(), dp(1).toFloat(), paint)
            }
            models.firstOrNull { it.type == ControlType.TOUCH_LOOK &&
                (it.id == selectedId || miniature && it.style.visible) }?.let { layer ->
                paint.color = CANVAS_ACCENT
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2).toFloat()
                val edge = dp(4).toFloat()
                canvas.drawRect(edge, edge, width - edge, height - edge, paint)
                paint.style = Paint.Style.FILL
                text(canvas, layer.displayName, width / 2f, dp(18).toFloat(), dp(14).toFloat(),
                    CANVAS_ACCENT, 255, width * .8f)
            }
        }
        for (control in physical) drawControl(canvas, control)
        physical.firstOrNull { it.model.id == selectedId }?.let { drawSelection(canvas, it.box) }
    }

    private fun drawControl(canvas: Canvas, item: PhysicalControl) {
        val (control, box) = item
        val halfW = (box.width / 2).toFloat()
        val halfH = (box.height / 2).toFloat()
        val rect = controlRect.apply { set(-halfW, -halfH, halfW, halfH) }
        val style = control.style
        val gyroStatus = if (control.type == ControlType.GYROSCOPE) gyroscopeStatus(control.id) else null
        val active = gyroStatus == GyroscopeStatus.ACTIVE || gyroStatus == null && pressed(control.id)
        val alpha = (255 * style.opacity * if (control.visibleInPlay) 1.0 else .33).roundToInt()
        val savedColors = originalAppearance || control.type == ControlType.GYROSCOPE
        val radius = item.cornerRadius.toFloat()
        canvas.save()
        canvas.translate(box.center.x.toFloat(), box.center.y.toFloat())
        canvas.rotate(box.rotation.toFloat())
        paint.color = if (savedColors) color(if (active) style.pressed else style.background)
            else if (active) ACTION_PRESSED else if (control.type == ControlType.TOUCHPAD) PANEL_COLOR else BUTTON_COLOR
        paint.alpha = alpha
        canvas.drawRoundRect(rect, radius, radius, paint)
        val border = if (savedColors) color(style.border) else CANVAS_ACCENT
        paint.color = border
        paint.alpha = alpha
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5).toFloat()
        canvas.drawRoundRect(rect, radius, radius, paint)
        if (latched(control.id)) {
            paint.color = if (savedColors) color(style.text) else CANVAS_TEXT
            paint.alpha = alpha
            paint.strokeWidth = dp(2).toFloat()
            rect.inset(dp(5).toFloat(), dp(5).toFloat())
            val innerRadius = (radius - dp(5).toFloat()).coerceAtLeast(0f)
            canvas.drawRoundRect(rect, innerRadius, innerRadius, paint)
            rect.set(-halfW, -halfH, halfW, halfH)
        }
        paint.style = Paint.Style.FILL
        val labelColor = if (savedColors) color(style.text) else CANVAS_TEXT
        val unit = minOf(halfW, halfH)
        val labelSize = minOf(dp(18).toFloat(), unit * .52f)
        when (control.type) {
            ControlType.DPAD -> {
                for ((slot, glyph, x, y) in arrows) {
                    val color = if (pressed(control.id, slot)) CANVAS_ACCENT else labelColor
                    text(canvas, glyph, x * halfW, y * halfH, unit * .52f, color, alpha, unit * .8f)
                }
                text(canvas, control.label, 0f, 0f, labelSize * .78f, labelColor, alpha, halfW * .85f)
            }
            ControlType.JOYSTICK -> {
                val value = axes(control.id)
                val base = (halfW * control.settings.radius * .74).toFloat()
                paint.color = border
                paint.alpha = alpha
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(0f, 0f, base, paint)
                paint.style = Paint.Style.FILL
                paint.color = if (active) CANVAS_ACCENT else if (originalAppearance) labelColor else ACTION_FILL
                paint.alpha = (alpha * .78).roundToInt()
                canvas.drawCircle((value.x * base).toFloat(), (value.y * base).toFloat(), unit * .24f, paint)
                text(canvas, control.label, 0f, halfH * .71f, labelSize * .85f, labelColor, alpha, halfW * 1.4f)
            }
            ControlType.TRIGGER, ControlType.SLIDER -> {
                val fraction = axes(control.id).x.toFloat()
                val vertical = control.type == ControlType.TRIGGER || control.settings.vertical
                val travel = (if (vertical) halfH else halfW) * .7f
                paint.color = border
                paint.alpha = alpha
                paint.strokeWidth = dp(3).toFloat()
                val origin = if (vertical) halfW * .62f else halfH * .48f
                if (vertical) canvas.drawLine(-origin, -travel, -origin, travel, paint)
                else canvas.drawLine(-travel, origin, travel, origin, paint)
                paint.color = CANVAS_ACCENT
                paint.alpha = alpha
                val progress = if (control.type == ControlType.TRIGGER) fraction else if (vertical) 1 - fraction else fraction
                val offset = -travel + 2 * travel * progress
                if (vertical) canvas.drawCircle(-origin, offset, dp(5).toFloat(), paint)
                else canvas.drawCircle(offset, origin, dp(5).toFloat(), paint)
                val label = if (control.type == ControlType.SLIDER) {
                    val setting = control.settings
                    val level = setting.minimum + (setting.maximum - setting.minimum) * fraction
                    "${control.displayName} · ${level.roundToInt()}"
                } else control.label
                text(canvas, label, if (vertical) halfW * .17f else 0f, if (vertical) 0f else -halfH * .22f,
                    labelSize, labelColor, alpha, if (vertical) halfW * 1.35f else halfW * 1.75f)
            }
            ControlType.TOUCHPAD -> {
                paint.color = border
                paint.alpha = alpha / 2
                for (row in -1..1) for (column in -2..2) {
                    canvas.drawCircle(column * halfW * .31f, row * halfH * .53f, dp(2).toFloat(), paint)
                }
                text(canvas, control.label, 0f, 0f, labelSize, labelColor, alpha, halfW * 1.7f)
            }
            ControlType.GYROSCOPE -> {
                text(canvas, control.displayName, 0f, if (gyroStatus == null) 0f else -halfH * .24f,
                    labelSize * .86f, labelColor, alpha, halfW * 1.72f)
                gyroStatus?.let {
                    text(canvas, it.title, 0f, halfH * .32f, labelSize * .64f,
                        if (active) labelColor else MUTED_TEXT, alpha, halfW * 1.72f)
                }
            }
            ControlType.TILT -> {
                val label = when {
                    pressed(control.id, Slot.LEFT) -> "◀  ${control.label}"
                    pressed(control.id, Slot.RIGHT) -> "${control.label}  ▶"
                    else -> control.label
                }
                text(canvas, label, 0f, 0f, labelSize, labelColor, alpha, halfW * 1.72f)
            }
            ControlType.BUTTON, ControlType.PROFILE_SWITCH, ControlType.TOUCH_LOOK ->
                text(canvas, control.label, 0f, 0f, labelSize, labelColor, alpha, halfW * 1.72f)
        }
        canvas.restore()
    }

    private fun text(canvas: Canvas, label: String, x: Float, y: Float, size: Float, color: Int, alpha: Int, max: Float) {
        if (label.isEmpty()) return
        paint.textSize = size
        paint.typeface = typeface
        paint.textAlign = Paint.Align.CENTER
        paint.color = color
        paint.alpha = alpha
        val measured = if (editing || widths.size >= 160 && label !in widths) paint.measureText(label)
            else widths.getOrPut(label) { mutableMapOf() }.getOrPut(size) { paint.measureText(label) }
        if (measured > max) paint.textSize *= max / measured
        canvas.drawText(label, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }

    private fun drawSelection(canvas: Canvas, box: ControlBox) {
        canvas.save()
        canvas.translate(box.center.x.toFloat(), box.center.y.toFloat())
        canvas.rotate(box.rotation.toFloat())
        paint.color = CANVAS_ACCENT
        paint.strokeWidth = dp(2).toFloat()
        paint.style = Paint.Style.STROKE
        val w = (box.width / 2).toFloat()
        val h = (box.height / 2).toFloat()
        canvas.drawRect(-w, -h, w, h, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
        for ((point, icon) in listOf(resizeHandle(box) to "↔", rotateHandle(box) to "↻")) {
            paint.color = CANVAS_ACCENT
            canvas.drawCircle(point.x.toFloat(), point.y.toFloat(), dp(10).toFloat(), paint)
            text(canvas, icon, point.x.toFloat(), point.y.toFloat(), dp(13).toFloat(), CANVAS_BACKGROUND, 255, dp(16).toFloat())
        }
    }

    protected fun resizeHandle(box: ControlBox) = box.world(LayoutPoint(box.width / 2 - dp(10), box.height / 2 - dp(10)))
    protected fun rotateHandle(box: ControlBox) = box.world(LayoutPoint(0.0, -box.height / 2 + dp(10)))
    protected fun dp(amount: Number): Double {
        val display = resources.displayMetrics
        val scale = if (miniature) {
            val shortest = minOf(display.widthPixels, display.heightPixels).coerceAtLeast(1)
            (minOf(width, height).toDouble() / shortest).coerceIn(.18, 1.0)
        } else 1.0
        return amount.toDouble() * density * scale
    }

    private data class Arrow(val slot: Slot, val glyph: String, val x: Float, val y: Float)
    private companion object {
        val arrows = listOf(
            Arrow(Slot.UP, "▲", 0f, -.62f), Arrow(Slot.DOWN, "▼", 0f, .62f),
            Arrow(Slot.LEFT, "◀", -.62f, 0f), Arrow(Slot.RIGHT, "▶", .62f, 0f),
        )
    }
}

/** Runs the same uptime-based pulse and release deadlines in Play and the offline tilt preview. */
internal class MotionTimer(private val view: View, private val touch: ControllerTouchEngine,
    private val changed: () -> Unit) : Runnable {
    private var scheduled: Long? = null

    override fun run() {
        scheduled = null
        touch.expireMotion(SystemClock.uptimeMillis())
        schedule()
        changed()
    }

    fun schedule() {
        val next = touch.motionExpiry
        if (scheduled == next) return
        scheduled = next
        view.removeCallbacks(this)
        if (next != null) view.postDelayed(this, (next - SystemClock.uptimeMillis()).coerceAtLeast(0L))
    }
}

internal class ControllerPad(context: Context, profile: ControllerProfile, private val mode: OutputMode,
    onSwitch: (String) -> Unit = {}, send: (ControllerInput) -> Unit) :
    ControllerCanvas(context, editing = false) {
    private val haptics = profile.hybrid?.haptics ?: TouchHaptics.OFF
    var onPointerReleased: (String) -> Unit = {}
    var onGyroscopeStatus: (String) -> GyroscopeStatus = { GyroscopeStatus.UNAVAILABLE }
    var onGyroMode: (String, ButtonActivation) -> Unit = { _, _ -> }
    private val touch = ControllerTouchEngine(density, send, mode, { feedback(haptics) }, onSwitch,
        onLatch = { feedback(haptics) }, onPointerReleased = { onPointerReleased(it) },
        onGyroMode = { id, activation -> onGyroMode(id, activation) })
    private val hasMouseLook = profile.controls.any { it.style.visible &&
        (it.bindings[Slot.POINTER]?.supports(mode) == true || it.mouseDragIn(mode)) }
    private val switchPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val switchFace = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private var ready = false
    private var accessibleFocus = View.NO_ID
    private var accessibleHover = View.NO_ID
    private val controlAccessibilityIds = mutableMapOf<String, Int>()
    private var accessibleActuation = View.NO_ID
    private val releaseAccessibility = Runnable {
        touch.accessibleRelease(SystemClock.uptimeMillis())
        accessibleActuation = View.NO_ID
        invalidate()
    }
    private val timer = MotionTimer(this, touch) { invalidate() }
    private val acceptsInput get() = ready && isShown && hasWindowFocus()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        render(profile.controls)
    }

    fun setReady(value: Boolean) {
        if (ready == value) return
        ready = value
        releaseAll(notify = false)
    }

    fun releaseAll(notify: Boolean = true) {
        removeCallbacks(releaseAccessibility)
        accessibleActuation = View.NO_ID
        touch.clear(notify && ready, resetModes = false)
        timer.schedule()
        invalidate()
    }

    fun modeControls() = models.filter { it.visibleInPlay && it.hasModeSwitch(mode) }

    fun activation(control: LayoutControl) = touch.activation(control)

    fun changeMode(control: LayoutControl) {
        if (touch.switchMode(control)) invalidate()
    }

    fun updateTilt(pose: MotionQuaternion, rotation: Int) {
        if (!acceptsInput) return
        if (touch.updateTilt(pose, rotation, SystemClock.uptimeMillis())) invalidate()
        timer.schedule()
    }

    override fun onPhysicalLayout() {
        releaseAll()
        touch.controls = physical.filterNot { it.model.gyroscope?.activation == GyroEnable.ALWAYS }
        touch.modeSwitches = viewport?.let { area ->
            val reserved = physical.associateWith { item ->
                val fraction = when (item.model.type) {
                    ControlType.BUTTON -> .65
                    else -> 1.0
                }
                item.box.copy(width = item.box.width * fraction, height = item.box.height * fraction)
            }
            buildList<Pair<PhysicalControl, ControlBox>> {
                for (item in physical) {
                    if (!item.model.hasModeSwitch(mode)) continue
                    val neighbors = reserved.filterKeys { it !== item }.values.toList()
                    val bounds = area.modeSwitch(item.box, density, neighbors, map { it.second }) ?: continue
                    add(item to bounds)
                }
            }
        }.orEmpty()
        physical.forEach { accessibilityId(it.model) }
        if (accessibilityControl(accessibleFocus) == null) accessibleFocus = View.NO_ID
        touch.backgroundLook = models.firstOrNull { it.type == ControlType.TOUCH_LOOK && it.style.visible &&
            it.bindings[Slot.POINTER]?.supports(mode) == true }?.let { layer ->
            viewport?.let { area -> PhysicalControl(layer, area.box(layer)) }
        }
    }

    override fun pressed(id: String, slot: Slot?) =
        touch.active(id, slot) || (slot == null && (touch.touched(id) || touch.tiltEnabled(id)))
    override fun latched(id: String) = touch.latched(id)
    override fun axes(id: String) = touch.value(id)
    override fun gyroscopeStatus(id: String) = models.firstOrNull { it.id == id }?.gyroscope?.let { onGyroscopeStatus(id) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for ((item, bounds) in touch.modeSwitches) {
            val x = bounds.center.x.toFloat()
            val y = bounds.center.y.toFloat()
            val w = (bounds.width / 2 - dp(2)).coerceAtLeast(0.0).toFloat()
            val h = (bounds.height / 2 - dp(6)).coerceAtLeast(0.0).toFloat()
            val radius = dp(6).toFloat()
            val activation = touch.activation(item.model)
            switchPaint.color = if (activation == ButtonActivation.TOGGLE) ACTION_PRESSED else PANEL_COLOR
            canvas.drawRoundRect(x - w, y - h, x + w, y + h, radius, radius, switchPaint)
            switchPaint.color = CANVAS_ACCENT
            switchPaint.style = Paint.Style.STROKE
            switchPaint.strokeWidth = dp(1).toFloat()
            canvas.drawRoundRect(x - w, y - h, x + w, y + h, radius, radius, switchPaint)
            switchPaint.style = Paint.Style.FILL
            switchPaint.color = CANVAS_TEXT
            switchPaint.typeface = switchFace
            switchPaint.textAlign = Paint.Align.CENTER
            switchPaint.textSize = dp(10).toFloat()
            canvas.drawText(activation.name, x, y - (switchPaint.ascent() + switchPaint.descent()) / 2, switchPaint)
        }
    }

    private fun hasClickBinding(control: LayoutControl) = when (control.type) {
        ControlType.TILT -> control.bindings.values.any { it.supports(mode) }
        ControlType.PROFILE_SWITCH -> true
        ControlType.GYROSCOPE -> control.gyroscope?.activation != GyroEnable.ALWAYS
        ControlType.TOUCHPAD -> (mode == OutputMode.HYBRID || control.bindings[Slot.AXIS]?.supports(mode) != true) &&
            control.bindings[Slot.TAP]?.supports(mode) == true
        else -> control.bindings[Slot.PRESS]?.supports(mode) == true
    }

    // Each control exposes its own accessible click via the virtual node provider.
    // A canvas-wide click would fire as well as the user's multi-touch gesture.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!acceptsInput) return true
        fun position(index: Int) = LayoutPoint(event.getX(index).toDouble(), event.getY(index).toDouble())
        var redraw = event.actionMasked != MotionEvent.ACTION_MOVE
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN && hasMouseLook) requestUnbufferedDispatch(event)
                touch.down(event.getPointerId(index), position(index), event.eventTime)
            }
            MotionEvent.ACTION_MOVE -> {
                for (history in 0 until event.historySize) {
                    val time = event.getHistoricalEventTime(history)
                    for (i in 0 until event.pointerCount) {
                        val id = event.getPointerId(i)
                        if (touch.tracksPointer(id)) {
                            val sample = LayoutPoint(event.getHistoricalX(i, history).toDouble(), event.getHistoricalY(i, history).toDouble())
                            touch.move(id, sample, time)
                        }
                    }
                }
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    if (!touch.pointerOnly(id)) redraw = true
                    touch.move(id, position(i), event.eventTime)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                touch.up(event.getPointerId(index), position(index), event.eventTime, event.isCanceledRelease())
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        timer.schedule()
        if (redraw) invalidate()
        return true
    }

    override fun performClick() = super.performClick()

    override fun getAccessibilityNodeProvider() = accessibility

    private fun accessibilityId(control: LayoutControl) =
        controlAccessibilityIds.getOrPut(control.id) { (controlAccessibilityIds.size + 1) * 2 }

    private fun accessibilitySwitch(id: Int) = if (id > 0 && id % 2 == 1)
        touch.modeSwitches.firstOrNull { accessibilityId(it.first.model) + 1 == id } else null

    private fun accessibilityControl(id: Int) = if (id > 0 && id % 2 == 1) accessibilitySwitch(id)?.first
        else physical.firstOrNull { accessibilityId(it.model) == id }

    private fun accessibilityLabel(control: LayoutControl, modeSwitch: Boolean): String {
        val activation = if (touch.activation(control) == ButtonActivation.TOGGLE) "Toggle" else "Hold"
        if (modeSwitch) return "${control.displayName} activation mode, $activation"
        gyroscopeStatus(control.id)?.let { return "${control.displayName}, ${it.title}, $activation" }
        if (touch.activation(control) == ButtonActivation.TOGGLE)
            return "${control.displayName}, ${if (touch.latched(control.id)) "latched" else "released"}"
        return control.displayName
    }

    private fun announceNode(id: Int, type: Int) {
        val item = accessibilityControl(id) ?: return
        val event = if (Build.VERSION.SDK_INT >= 30) AccessibilityEvent(type)
            else @Suppress("DEPRECATION") AccessibilityEvent.obtain(type)
        event.setSource(this, id)
        event.packageName = context.packageName
        event.contentDescription = accessibilityLabel(item.model, id % 2 == 1)
        parent?.requestSendAccessibilityEvent(this, event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val manager = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        if (manager?.isTouchExplorationEnabled != true) return super.onHoverEvent(event)
        val point = LayoutPoint(event.x.toDouble(), event.y.toDouble())
        val hovered = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) View.NO_ID else
            touch.modeSwitches.lastOrNull { it.second.contains(point, false) }?.let { accessibilityId(it.first.model) + 1 }
                ?: physical.lastOrNull { it.contains(point) }?.let { accessibilityId(it.model) } ?: View.NO_ID
        if (hovered != accessibleHover) {
            announceNode(accessibleHover, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            accessibleHover = hovered
            announceNode(hovered, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        }
        return true
    }

    private fun runAccessibleAction(item: PhysicalControl, action: Int, arguments: Bundle?): Boolean {
        if (!acceptsInput) return false
        val id = accessibilityId(item.model)
        if (action == R.id.action_release_control) {
            if (accessibleActuation != id) return false
            removeCallbacks(releaseAccessibility)
            releaseAccessibility.run()
            return true
        }
        val direction = accessibilityDirections.firstOrNull { it.first == action }?.second
        val type = item.model.type
        val range = type == ControlType.TRIGGER || type == ControlType.SLIDER
        val level = if (action == android.R.id.accessibilityActionSetProgress && range) {
            arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Float.NaN)
                ?.takeIf { it.isFinite() && it in 0f..1f }?.toDouble() ?: return false
        } else null
        if (direction != null && type != ControlType.JOYSTICK && type != ControlType.DPAD) return false
        if (direction == null && level == null &&
            (action != AccessibilityNodeInfo.ACTION_CLICK || !hasClickBinding(item.model))) return false
        removeCallbacks(releaseAccessibility)
        releaseAccessibility.run()
        if (!touch.accessiblePress(item, direction, level, SystemClock.uptimeMillis())) return false
        if (touch.activation(item.model) != ButtonActivation.TOGGLE) {
            accessibleActuation = id
            postDelayed(releaseAccessibility, 180L)
        }
        timer.schedule()
        invalidate()
        return true
    }

    @Suppress("DEPRECATION")
    private val accessibility = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            if (id == HOST_VIEW_ID) return AccessibilityNodeInfo.obtain(this@ControllerPad).also { host ->
                onInitializeAccessibilityNodeInfo(host)
                for (item in physical) host.addChild(this@ControllerPad, accessibilityId(item.model))
                for ((item, _) in touch.modeSwitches) host.addChild(this@ControllerPad, accessibilityId(item.model) + 1)
            }
            val item = accessibilityControl(id) ?: return null
            val control = item.model
            val switch = accessibilitySwitch(id)?.second
            val box = switch ?: item.box
            val local = Rect((box.center.x - box.halfX).toInt(), (box.center.y - box.halfY).toInt(),
                (box.center.x + box.halfX).toInt(), (box.center.y + box.halfY).toInt())
            val location = IntArray(2).also(::getLocationOnScreen)
            return AccessibilityNodeInfo.obtain().apply {
                setSource(this@ControllerPad, id)
                setParent(this@ControllerPad)
                packageName = context.packageName
                val range = control.type == ControlType.TRIGGER || control.type == ControlType.SLIDER
                val directional = control.type == ControlType.JOYSTICK || control.type == ControlType.DPAD
                className = if (switch != null) "android.widget.Switch" else if (range) "android.widget.SeekBar"
                    else if (directional) "android.view.View" else "android.widget.Button"
                contentDescription = accessibilityLabel(control, switch != null)
                isVisibleToUser = isShown
                isEnabled = acceptsInput
                val toggle = touch.activation(control) == ButtonActivation.TOGGLE
                isCheckable = switch != null || control.type == ControlType.TILT || toggle
                isChecked = if (switch != null) toggle else touch.tiltEnabled(control.id) || touch.latched(control.id) ||
                    gyroscopeStatus(control.id) == GyroscopeStatus.ACTIVE
                isFocusable = true
                isAccessibilityFocused = accessibleFocus == id
                isClickable = isEnabled && hasClickBinding(control)
                @Suppress("DEPRECATION")
                setBoundsInParent(local)
                local.offset(location[0], location[1])
                setBoundsInScreen(local)
                addAction(if (isAccessibilityFocused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                    else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
                if (isClickable) addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                if (isEnabled && directional) for ((action, direction) in accessibilityDirections) {
                    addAction(AccessibilityNodeInfo.AccessibilityAction(action, direction.wire.replaceFirstChar(Char::uppercase)))
                }
                if (range) {
                    rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT,
                        0f, 1f, touch.value(control.id).x.toFloat())
                    if (isEnabled) addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
                }
                if (isEnabled && accessibleActuation == id)
                    addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_release_control, "Release control"))
            }
        }

        override fun findFocus(focus: Int): AccessibilityNodeInfo? {
            if (focus != AccessibilityNodeInfo.FOCUS_ACCESSIBILITY || accessibleFocus == View.NO_ID) return null
            return createAccessibilityNodeInfo(accessibleFocus)
        }

        override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
            if (id == HOST_VIEW_ID) return performAccessibilityAction(action, arguments)
            val item = accessibilityControl(id) ?: return false
            val eventType = when (action) {
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (accessibleFocus != id)
                        announceNode(accessibleFocus, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    accessibleFocus = id
                    AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    accessibleFocus = View.NO_ID
                    AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED
                }
                else -> {
                    if (accessibilitySwitch(id) != null) {
                        if (!acceptsInput || action != AccessibilityNodeInfo.ACTION_CLICK || !touch.switchMode(item.model)) return false
                        invalidate()
                    } else if (!runAccessibleAction(item, action, arguments)) return false
                    AccessibilityEvent.TYPE_VIEW_CLICKED
                }
            }
            val event = AccessibilityEvent.obtain(eventType)
            event.setSource(this@ControllerPad, id)
            event.packageName = context.packageName
            event.className = if (id % 2 == 1) "android.widget.Switch" else "android.widget.Button"
            event.contentDescription = accessibilityLabel(item.model, id % 2 == 1)
            parent?.requestSendAccessibilityEvent(this@ControllerPad, event)
            return true
        }
    }

    private val accessibilityDirections = listOf(R.id.action_control_up to Slot.UP, R.id.action_control_down to Slot.DOWN,
        R.id.action_control_left to Slot.LEFT, R.id.action_control_right to Slot.RIGHT)
}

internal fun View.feedback(level: TouchHaptics) {
    if (level == TouchHaptics.OFF) return
    val effect = if (Build.VERSION.SDK_INT >= 30) when (level) {
        TouchHaptics.LIGHT -> android.view.HapticFeedbackConstants.CLOCK_TICK
        TouchHaptics.MEDIUM -> android.view.HapticFeedbackConstants.CONFIRM
        else -> android.view.HapticFeedbackConstants.LONG_PRESS
    } else android.view.HapticFeedbackConstants.VIRTUAL_KEY
    post { if (isAttachedToWindow) performHapticFeedback(effect) }
}
