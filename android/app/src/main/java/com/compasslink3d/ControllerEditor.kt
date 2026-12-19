package com.compasslink3d

import android.app.AlertDialog
import android.content.Context
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ScrollView
import java.util.UUID

internal class ControllerEditor(
    private val context: Context,
    initial: ControllerProfile,
    private val keys: List<String>,
    private val save: (ControllerProfile) -> Unit,
    private val play: (ControllerProfile) -> Unit,
    private val profiles: () -> Unit,
    private val changedOrientation: (ProfileOrientation?) -> Unit,
    private val window: ControllerWindow,
    unsaved: Boolean = false,
    private val availableProfiles: () -> List<ControllerProfile> = { emptyList() },
    savedProfile: ControllerProfile? = null,
    private val captureConnection: () -> SessionConnector? = { null },
    private val gyroPreview: (GyroscopeProcessor?) -> Unit = {},
    private val tiltPreview: (TiltPreview?) -> Unit = {},
) {
    private val history = EditorHistory(initial)
    private var saved = savedProfile ?: initial.takeUnless { unsaved }
    val isClean get() = saved == history.current
    val draft get() = history.current
    val selection get() = selected
    private var selected: String? = null
    private val deleteLayer = FrameLayout(context).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
    private val deleteButtons = mutableMapOf<String, ImageButton>()
    private val deleteSize = context.px(36)
    private val canvas = ControllerEditorCanvas(context, ::select, ::drag, ::layoutDeleteButtons)
    private val title = context.heading("")
    private val detail = context.hint("")
    private val historyButton = context.iconButton("Undo and redo", R.drawable.ic_controller_history) { showHistory() }
    private val properties = context.builderButton("Properties", icon = R.drawable.ic_controller_settings) {
        selectedControl()?.let(::properties)
    }.apply { contentDescription = "Control properties" }
    private val bind = context.builderButton("Input bindings", icon = R.drawable.ic_controller_signal) {
        selectedControl()?.let {
            when (it.type) {
                ControlType.PROFILE_SWITCH -> switchTarget(it)
                ControlType.GYROSCOPE -> gyroProperties(it)
                else -> bindings(it)
            }
        }
    }
    private val arrange = context.stackedButton("Arrange", R.drawable.ic_controller_layers) {
        selectedControl()?.let(::arrange)
    }.apply { contentDescription = "Arrange control" }
    private val rename = context.stackedButton("Rename", R.drawable.ic_controller_edit) { selectedControl()?.let(::rename) }
    private val add = context.stackedButton("Add control", R.drawable.ic_controller_add) { add() }
    private val layout = context.stackedButton("Layout", R.drawable.ic_controller_phone) {
        layoutProperties()
    }.apply { contentDescription = "Layout settings" }
    private val orientationButton = context.stackedButton("Orientation", R.drawable.ic_controller_rotate) { cycleOrientation() }
    private var renderedOrientation = initial.lockedOrientation
    var canvasOnly = true
        private set

    private val tools = ScrollView(context).apply {
        isClickable = true
        addView(context.controlPanel().apply {
            addView(context.controllerHeader(
                title, "Done", { leave(profiles) },
                historyButton,
                context.iconButton("Save", R.drawable.ic_controller_save) { saveDraft() },
                context.iconButton("Play", R.drawable.ic_controller_play) { leave { play(history.current) } },
            ))
            addView(context.actionRow(add, layout, orientationButton))
            addView(detail)
            addView(context.actionRow(properties, bind))
            addView(context.actionRow(
                arrange,
                rename,
                context.stackedButton("Resume", R.drawable.ic_controller_back) { showCanvas(true) }
                    .apply { contentDescription = "Resume editing" },
            ))
        })
        visibility = View.GONE
    }

    private val pencil = context.iconButton("Open editor tools", R.drawable.ic_controller_edit) { showCanvas(false) }
    private val resumeCanvas = View(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { showCanvas(true) }
    }
    private val portraitTools = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
    private val landscapeTools = FrameLayout.LayoutParams(context.px(340), -2, Gravity.END or Gravity.CENTER_VERTICAL)

    val view: View = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            val wide = w >= context.px(620) && w > h
            val params = if (wide) landscapeTools else portraitTools
            if (tools.layoutParams !== params) tools.layoutParams = params
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        setBackgroundColor(CANVAS_BACKGROUND)
        window.insetContent(this, 0, protectSystemBars = false)
        addView(canvas, FrameLayout.LayoutParams(-1, -1))
        addView(deleteLayer, FrameLayout.LayoutParams(-1, -1))
        addMovableAction(pencil, "editor-tools")
        addView(resumeCanvas, FrameLayout.LayoutParams(-1, -1))
        addView(tools, portraitTools)
    }

    init {
        refresh()
        showCanvas(initial.controls.isNotEmpty())
    }

    fun restore(id: String?, canvas: Boolean, clean: Boolean) {
        if (clean) saved = history.current
        select(id)
        showCanvas(canvas)
    }

    fun requestBack() = leave(profiles)

    fun cancelDrag() = canvas.cancelDrag()

    private fun showCanvas(value: Boolean) {
        cancelDrag()
        canvasOnly = value
        pencil.visibility = if (value) View.VISIBLE else View.GONE
        deleteLayer.visibility = if (value) View.VISIBLE else View.GONE
        resumeCanvas.visibility = if (value) View.GONE else View.VISIBLE
        tools.visibility = if (value) View.GONE else View.VISIBLE
        window.immersive(true)
        view.requestApplyInsets()
    }

    private fun saveDraft() = context.reportErrors {
        save(history.current)
        saved = history.current
        refresh()
    }

    private fun leave(next: () -> Unit) {
        if (saved == history.current) {
            next()
            return
        }
        val dialog = AlertDialog.Builder(context).setTitle("Unsaved controller")
            .setMessage("Save the changes to this controller before leaving?")
            .setNegativeButton("Keep editing", null)
            .setNeutralButton("Discard") { _, _ ->
                val previous = saved
                if (previous != null) history.commit(previous)
                if (previous == null) profiles() else next()
            }
            .setPositiveButton("Save", null).create()
        dialog.escapeDismisses()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (saveDraft()) {
                    dialog.dismiss()
                    next()
                }
            }
        }
        dialog.show()
    }

    private fun selectedControl() = history.current.controls.firstOrNull { it.id == selected }

    private fun select(id: String?) {
        selected = id
        canvas.selectControl(id)
        updateDetail()
    }

    private fun updateDetail() {
        val selected = selectedControl()
        val name = selected?.let { "Selected  ·  ${it.displayName}${if (it.visibleInPlay) "" else "  ·  Hidden in Play"}" }
            ?: "Tap a control on the canvas or choose Add control."
        detail.text = name
        properties.isEnabled = selected != null
        bind.isEnabled = selected != null && selected.type != ControlType.TOUCH_LOOK
        arrange.isEnabled = selected != null
        rename.isEnabled = selected != null
    }

    private fun refresh() {
        val name = history.current.name
        title.text = if (saved == history.current) name else context.getString(R.string.unsaved_profile_title, name)
        if (selectedControl() == null) selected = null
        canvas.originalAppearance = history.current.hybrid?.originalAppearance == true
        canvas.render(history.current.controls)
        canvas.selectControl(selected)
        historyButton.isEnabled = history.canUndo || history.canRedo
        add.isEnabled = history.current.controls.size < MAX_CONTROLS
        updateDetail()
        val policy = history.current.orientationPolicy
        orientationButton.text = policy.shortTitle
        val icon = when (policy) {
            OrientationPolicy.SYSTEM -> R.drawable.ic_controller_rotate
            OrientationPolicy.PORTRAIT -> R.drawable.ic_controller_phone
            OrientationPolicy.LANDSCAPE -> R.drawable.ic_controller_landscape
        }
        orientationButton.setCompoundDrawablesRelative(null, context.getDrawable(icon)?.apply {
            setBounds(0, 0, context.px(19), context.px(19))
        }, null, null)
        orientationButton.contentDescription = "Orientation: ${policy.title}. Tap to change."
        orientationButton.tooltipText = policy.title
        val orientation = history.current.lockedOrientation
        if (renderedOrientation != orientation) {
            renderedOrientation = orientation
            changedOrientation(orientation)
        }
    }

    private fun showHistory() {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (history.canUndo) actions.add("Undo" to { history.undo() })
        if (history.canRedo) actions.add("Redo" to { history.redo() })
        context.choose("Edit history", actions.map { it.first }) {
            actions[it].second()
            refresh()
        }
    }

    private fun commit(profile: ControllerProfile) {
        val options = profile.hybrid
        val gyro = listOfNotNull(profile.motion, options?.secondaryMotion).firstOrNull { it.source == MotionSource.GYROSCOPE }
        val source = options?.gyroControl
        val normalized = if (options != null && source != null &&
            (source !in profile.activationSlots() || gyro == null || gyro.gyroEnable == GyroEnable.ALWAYS || !options.hybrid)) {
            android.widget.Toast.makeText(context, "Gyro now uses its dedicated activation control.", android.widget.Toast.LENGTH_LONG).show()
            profile.copy(hybrid = options.copy(gyroControl = null))
        } else profile
        history.commit(normalized)
        refresh()
    }

    private fun replacing(control: LayoutControl) = history.current.copy(
        controls = history.current.controls.map { if (it.id == control.id) control else it },
    )

    private fun drag(control: LayoutControl, finished: Boolean) {
        if (finished) commit(replacing(control))
        else canvas.preview(control)?.let { corner ->
            deleteButtons[control.id]?.let { button ->
                button.translationX = (corner.x.toFloat() - deleteSize / 2f).coerceIn(0f, (canvas.width - deleteSize).coerceAtLeast(0).toFloat())
                button.translationY = (corner.y.toFloat() - deleteSize / 2f).coerceIn(0f, (canvas.height - deleteSize).coerceAtLeast(0).toFloat())
            }
        }
    }

    private fun layoutDeleteButtons(corners: List<Pair<LayoutControl, LayoutPoint>>) {
        val ids = corners.mapTo(HashSet()) { it.first.id }
        for (id in deleteButtons.keys - ids) deleteLayer.removeView(deleteButtons.remove(id))
        val maxX = (canvas.width - deleteSize).coerceAtLeast(0).toFloat()
        val maxY = (canvas.height - deleteSize).coerceAtLeast(0).toFloat()
        for ((control, corner) in corners) {
            val label = "Delete ${control.displayName}"
            val button = deleteButtons.getOrPut(control.id) {
                context.iconButton(label, R.drawable.ic_controller_delete) { deleteControl(control.id) }.apply {
                    background = InsetDrawable(background, context.px(4))
                    val padding = context.px(9)
                    setPadding(padding, padding, padding, padding)
                    minimumWidth = deleteSize
                    minimumHeight = deleteSize
                    deleteLayer.addView(this, FrameLayout.LayoutParams(deleteSize, deleteSize, Gravity.TOP or Gravity.START))
                }
            }
            if (button.contentDescription != label) {
                button.contentDescription = label
                button.tooltipText = label
            }
            button.translationX = (corner.x.toFloat() - deleteSize / 2f).coerceIn(0f, maxX)
            button.translationY = (corner.y.toFloat() - deleteSize / 2f).coerceIn(0f, maxY)
        }
    }

    private fun append(control: LayoutControl) {
        if (control.type == ControlType.GYROSCOPE && history.current.controls.count { it.type == control.type } >= MAX_GYRO_CONTROLS)
            return context.showError("Use up to $MAX_GYRO_CONTROLS gyroscope controls")
        if (history.current.controls.size == MAX_CONTROLS) return
        val placed = canvas.clamp(control)
        selected = placed.id
        commit(history.current.copy(controls = history.current.controls + placed))
    }

    private fun add() {
        val types = ControlType.entries.filter { type ->
            when (type) {
                ControlType.TOUCH_LOOK -> history.current.controls.none { it.type == type }
                ControlType.GYROSCOPE -> history.current.controls.count { it.type == type } < MAX_GYRO_CONTROLS
                else -> true
            }
        }
        context.controlPicker(types) { type ->
            val control = newControl(type)
            if (control.type == ControlType.PROFILE_SWITCH) switchTarget(control, add = true)
            else {
                insertControl(control)
                showCanvas(true)
            }
        }
    }

    private fun insertControl(control: LayoutControl, options: HybridSettings? = history.current.hybrid) {
        if (history.current.controls.size >= MAX_CONTROLS) return
        if (control.type == ControlType.TOUCH_LOOK) {
            val profile = history.current
            val settings = options ?: HybridSettings(hybrid = false, orientation = profile.inferredPolicy())
            val next = profile.copy(controls = listOf(control) + profile.controls, hybrid = settings)
            selected = control.id
            commit(next)
            if (next.requiresHybridTouchLook && !settings.hybrid) {
                android.widget.Toast.makeText(context, "Touch-look and Xbox controls will play together.", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val positions = listOf(.48 to .52, .22 to .30, .78 to .31, .20 to .73, .80 to .74,
            .50 to .22, .50 to .79, .14 to .48, .86 to .49)
        val placed = positions.map { (x, y) -> control.copy(geometry = control.geometry.copy(x = x, y = y)) }
            .minBy(canvas::overlap)
        selected = placed.id
        commit(history.current.copy(controls = history.current.controls + canvas.clamp(placed), hybrid = options))
    }

    private fun arrange(control: LayoutControl) {
        if (control.type == ControlType.TOUCH_LOOK) {
            context.choose(control.displayName, listOf("Delete control", "Select a control")) {
                if (it == 0) deleteControl(control.id)
                else chooseControl()
            }
            return
        }
        val actions = listOf("Bring forward", "Send backward", "Duplicate control", "Delete control",
            if (canvas.uniformResize) "Allow independent resize" else "Use uniform resize",
            "Select a control")
        context.choose(control.displayName, actions) { choice ->
            val controls = history.current.controls.toMutableList()
            val index = controls.indexOfFirst { it.id == control.id }
            when (choice) {
                0, 1 -> {
                    val first = if (controls.first().type == ControlType.TOUCH_LOOK) 1 else 0
                    val next = (index + if (choice == 0) 1 else -1).coerceIn(first, controls.lastIndex)
                    controls.add(next, controls.removeAt(index))
                    commit(history.current.copy(controls = controls))
                }
                2 -> {
                    val copy = control.copy(id = UUID.randomUUID().toString(), geometry = control.geometry.copy(
                        x = control.geometry.x + .035, y = control.geometry.y + .035,
                    ))
                    if (control.type == ControlType.PROFILE_SWITCH) switchTarget(copy, add = true)
                    else append(copy)
                }
                3 -> deleteControl(control.id)
                4 -> canvas.uniformResize = !canvas.uniformResize
                5 -> chooseControl()
            }
        }
    }

    private fun deleteControl(id: String) {
        cancelDrag()
        val profile = history.current
        commit(profile.withoutControl(id))
        if (profile.hybrid?.gyroControl?.control == id) {
            android.widget.Toast.makeText(context, "Gyro now uses its dedicated activation control.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun chooseControl() {
        val controls = history.current.controls
        if (controls.isEmpty()) return
        context.choose("Select control", controls.map { it.displayName + if (it.style.visible) "" else " (hidden)" }) {
            select(controls[it].id)
        }
    }

    private fun layoutProperties() {
        val profile = history.current
        val options = profile.hybrid ?: HybridSettings(hybrid = false, orientation = profile.inferredPolicy())
        val items = mutableListOf("Profile options", "Select a control", "Motion settings")
        if (options.hybrid && profile.motion != null) items.add("Secondary motion")
        if (options.hybrid && listOfNotNull(profile.motion, options.secondaryMotion).any {
                it.source == MotionSource.GYROSCOPE && it.gyroEnable != GyroEnable.ALWAYS
            }) items.add("Gyro activation")
        context.choose("Layout", items) { choice ->
            when (items[choice]) {
                "Select a control" -> chooseControl()
                "Motion settings" -> context.configureMotion(profile.motion ?: MotionSettings(), keys, ::layoutProperties) {
                    require(it.source != options.secondaryMotion?.source) { "Use a different sensor from secondary motion" }
                    commit(profile.copy(motion = it, hybrid = if (it.gyroEnable == GyroEnable.ALWAYS) options else profile.hybrid))
                }
                "Secondary motion" -> {
                    val alternative = if (profile.motion?.source == MotionSource.GYROSCOPE) MotionSource.ORIENTATION else MotionSource.GYROSCOPE
                    context.configureMotion(options.secondaryMotion ?: MotionSettings(source = alternative), keys, ::layoutProperties) {
                        require(it.source != profile.motion?.source) { "Use a different sensor from primary motion" }
                        commit(profile.copy(hybrid = options.copy(secondaryMotion = it.takeIf { settings -> settings.enabled })))
                    }
                }
                "Gyro activation" -> configureGyroSource(profile, options)
                else -> profileOptions(profile, options)
            }
        }
    }

    private fun profileOptions(profile: ControllerProfile, options: HybridSettings) {
        val form = ControllerForm(context, ::layoutProperties)
        val name = form.text("Profile name", profile.name)
        val haptics = form.choice("Touch haptics", TouchHaptics.entries, options.haptics) { it.name.lowercase().replaceFirstChar(Char::titlecase) }
        val hybrid = form.flag("Use keyboard, mouse and virtual gamepad together", options.hybrid)
        val appearance = form.flag("Show saved control colours", options.originalAppearance)
        form.show("Profile options") {
            val title = name.value().trim()
            require(title.isNotBlank() && title.none { it.isISOControl() }) { "Enter a profile name" }
            require(hybrid.isChecked || options.secondaryMotion == null) { "Disable secondary motion before turning off hybrid output" }
            commit(profile.copy(name = title, hybrid = options.copy(hybrid = hybrid.isChecked, haptics = haptics(),
                originalAppearance = appearance.isChecked)))
        }
    }

    private fun cycleOrientation() {
        val profile = history.current
        val next = OrientationPolicy.entries[(profile.orientationPolicy.ordinal + 1) % OrientationPolicy.entries.size]
        commit(profile.withOrientationPolicy(next))
    }

    private fun configureGyroSource(profile: ControllerProfile, options: HybridSettings) {
        val sources = listOf(null) + profile.activationSlots()
        val names = sources.map { source ->
            if (source == null) "Dedicated gyro control"
            else "${profile.controls.first { it.id == source.control }.displayName} · ${source.slot.wire}"
        }
        context.choose("Gyro activation", names, onBack = ::layoutProperties) { choice ->
            commit(profile.copy(hybrid = options.copy(gyroControl = sources[choice])))
        }
    }

    private fun switchTarget(control: LayoutControl, add: Boolean = false) {
        val profile = history.current
        val targets = availableProfiles().filter { it.id != profile.id }
        if (targets.isEmpty()) return context.showError("No other profile is available")
        val options = profile.hybrid ?: HybridSettings(hybrid = false, orientation = profile.inferredPolicy())
        val current = options.quickSwitch[control.id]?.let { id -> targets.firstOrNull { it.id == id } }
        val title = current?.let { "Switch target · ${it.name}" } ?: "Switch to profile"
        context.choose(title, targets.map { it.name }, onBack = { if (add) this.add() else properties(control) }) { choice ->
            val target = targets[choice]
            val next = options.copy(quickSwitch = options.quickSwitch + (control.id to target.id))
            if (add) {
                insertControl(control.copy(label = target.name), next)
                showCanvas(true)
            } else commit(profile.copy(hybrid = next))
        }
    }

    private fun properties(control: LayoutControl) {
        if (control.type == ControlType.GYROSCOPE) {
            gyroProperties(control)
            return
        }
        if (control.type == ControlType.TOUCH_LOOK) {
            behavior(control)
            return
        }
        val switch = control.type == ControlType.PROFILE_SWITCH
        val behaviorLabel = when {
            control.type == ControlType.TILT -> listOf("Tilt sensitivity")
            control.supportsButtonActivation -> listOf("Button behavior")
            !switch && control.type !in listOf(ControlType.BUTTON, ControlType.DPAD) -> listOf("Control behavior")
            else -> emptyList()
        }
        val options = listOf("Position and size", "Appearance", if (switch) "Switch target" else "Input bindings") +
            behaviorLabel
        context.choose(control.displayName, options) { choice ->
            when (choice) {
                0 -> geometry(control)
                1 -> appearance(control)
                2 -> if (switch) switchTarget(control) else bindings(control)
                3 -> when (control.type) {
                    ControlType.BUTTON -> buttonBehavior(control)
                    ControlType.TILT -> TiltPreview(context, control, tiltPreview).show({ properties(control) }) { gain ->
                        commit(replacing(control.copy(settings = control.settings.copy(sensitivity = gain))))
                    }
                    else -> behavior(control)
                }
            }
        }
    }

    private fun gyroProperties(control: LayoutControl) {
        fun current() = history.current.controls.firstOrNull { it.id == control.id }
        GyroscopeEditor(context, control.id, keys, { current()?.gyroscope ?: requireNotNull(control.gyroscope) },
            { settings -> current()?.let { commit(replacing(it.copy(gyroscope = settings))) } },
            gyroPreview, { current()?.let(::geometry) }, { current()?.let(::appearance) },
        ).show(control.displayName)
    }

    private fun rename(control: LayoutControl) {
        val form = ControllerForm(context)
        val label = form.text("Label", control.label)
        form.show("Rename control", "Rename") {
            commit(replacing(control.copy(label = readLabel(label.value()))))
        }
    }

    private fun readLabel(label: String): String {
        require(label.none { it.isISOControl() }) { "Use a single-line label" }
        return label
    }

    private fun geometry(control: LayoutControl) {
        val form = ControllerForm(context) { properties(control) }
        val g = control.geometry
        val x = form.number("Center X (0–1)", g.x)
        val y = form.number("Center Y (0–1)", g.y)
        val width = form.number("Width (0.01–1)", g.width)
        val height = form.number("Height (0.01–1)", g.height)
        val rotation = form.number("Rotation (degrees)", g.rotation)
        form.show("Position and size") {
            val geometry = ControlGeometry(x.readNumber(0.0, 1.0), y.readNumber(0.0, 1.0),
                width.readNumber(.01, 1.0), height.readNumber(.01, 1.0), wrapDegrees(rotation.readNumber(-360.0, 360.0)))
            commit(replacing(canvas.clamp(control.copy(geometry = geometry))))
        }
    }

    private fun appearance(control: LayoutControl) {
        val form = ControllerForm(context) { properties(control) }
        if (control.type != ControlType.GYROSCOPE && history.current.hybrid?.originalAppearance != true)
            form.note("Your colours are saved. Turn on Show saved control colours in Profile options to display them.")
        val style = control.style
        val label = form.text("Label", control.label)
        val shapes = if (control.type == ControlType.JOYSTICK) listOf(ControlShape.CIRCLE) else ControlShape.entries
        val shape = form.choice("Shape", shapes, style.shape.takeIf { it in shapes } ?: shapes.first()) {
            it.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
        }
        val background = form.color("Background color", style.background)
        val border = form.color("Border color", style.border)
        val text = form.color("Text color", style.text)
        val pressed = form.color("Pressed color", style.pressed)
        val opacity = form.number("Opacity (15–100%)", style.opacity * 100)
        val radius = form.number("Corner radius (0–0.5)", style.cornerRadius)
        val visible = if (control.type == ControlType.GYROSCOPE) null else form.flag("Visible in Play Mode", style.visible)
        form.show("Appearance") {
            val title = readLabel(label.value())
            val next = ControlStyle(background.readColor(), border.readColor(), text.readColor(), pressed.readColor(),
                opacity.readNumber(15.0, 100.0) / 100, shape(), radius.readNumber(0.0, .5), visible?.isChecked ?: style.visible)
            commit(replacing(canvas.clamp(control.copy(label = title, style = next))))
        }
    }

    private fun behavior(control: LayoutControl) {
        val form = ControllerForm(context) { if (control.type != ControlType.TOUCH_LOOK) properties(control) }
        val previous = control.settings
        val read: () -> ControlSettings = when (control.type) {
            ControlType.JOYSTICK -> {
                val deadZone = form.number("Dead zone (0–0.85)", previous.deadZone)
                val radius = form.number("Travel radius (0.2–1)", previous.radius)
                val threshold = form.number("Direction threshold (0.05–0.98)", previous.threshold)
                val hysteresis = form.number("Release hysteresis (0–0.3)", previous.hysteresis)
                val sensitivity = form.number("Gamepad sensitivity (0.1–8)", previous.sensitivity)
                val update: () -> ControlSettings = {
                    previous.copy(deadZone = deadZone.readNumber(0.0, .85), radius = radius.readNumber(.2, 1.0),
                        threshold = threshold.readNumber(.05, .98), hysteresis = hysteresis.readNumber(0.0, .3),
                        sensitivity = sensitivity.readNumber(.1, 8.0))
                }
                update
            }
            ControlType.TRIGGER -> {
                val threshold = form.number("Press threshold (0.05–0.98)", previous.threshold)
                val hysteresis = form.number("Release hysteresis (0–0.3)", previous.hysteresis)
                val update: () -> ControlSettings = {
                    previous.copy(threshold = threshold.readNumber(.05, .98), hysteresis = hysteresis.readNumber(0.0, .3))
                }
                update
            }
            ControlType.SLIDER -> {
                val minimum = form.number("Minimum value", previous.minimum)
                val maximum = form.number("Maximum value", previous.maximum)
                val rangeStart = form.number("Press from (% of travel)", previous.rangeStart * 100)
                val rangeEnd = form.number("Press through (% of travel)", previous.rangeEnd * 100)
                val hysteresis = form.number("Release hysteresis (0–0.3)", previous.hysteresis)
                val vertical = form.flag("Vertical slider", previous.vertical)
                val update: () -> ControlSettings = {
                    val min = minimum.readNumber(-100000.0, 100000.0)
                    val max = maximum.readNumber(-100000.0, 100000.0)
                    val start = rangeStart.readNumber(0.0, 100.0) / 100
                    val end = rangeEnd.readNumber(0.0, 100.0) / 100
                    require(min < max && start <= end) { "Check the slider value and press ranges" }
                    previous.copy(minimum = min, maximum = max, rangeStart = start, rangeEnd = end,
                        hysteresis = hysteresis.readNumber(0.0, .3), vertical = vertical.isChecked)
                }
                update
            }
            ControlType.TOUCHPAD, ControlType.TOUCH_LOOK -> {
                val sensitivity = form.mouseSensitivity(previous.sensitivity)
                val invertX = form.flag("Invert horizontal movement", previous.invertX)
                val invertY = form.flag("Invert vertical movement", previous.invertY)
                val tap = if (control.type == ControlType.TOUCHPAD) form.flag("Tap to click", previous.tapToClick) else null
                val update: () -> ControlSettings = {
                    previous.copy(sensitivity = sensitivity(),
                        invertX = invertX.isChecked, invertY = invertY.isChecked, tapToClick = tap?.isChecked == true)
                }
                update
            }
            else -> return
        }
        form.show("${control.type.title} behavior") { commit(replacing(control.copy(settings = read()))) }
    }

    private fun buttonBehavior(control: LayoutControl) {
        val form = ControllerForm(context) { properties(control) }
        val previous = control.settings
        val button = previous.button
        val activation = form.choice("Default activation mode", ButtonActivation.entries, button.activation) {
            if (it == ButtonActivation.HOLD) "Hold" else "Toggle"
        }
        form.note("Hold presses while your finger is down. Toggle holds the input between taps.")
        val showSwitch = form.flag("Show mini mode switch during Play", button.showModeSwitch)
        form.note("The switch changes the mode for the current Play session. Hide it to use the saved mode throughout Play.")
        val haptics = form.whenVisible({ activation() == ButtonActivation.TOGGLE || showSwitch.isChecked }) {
            form.flag("Vibrate when latching or unlatching", button.latchHaptics).also {
                form.note("Uses the Touch haptics level in Profile options.")
            }
        }
        val drag = if (control.supportsMouseDrag) form.flag("Move cursor while pressing", button.dragMouse) else null
        val sensitivity = drag?.let {
            form.whenVisible({ it.isChecked }) { form.number("Drag cursor sensitivity (0.05–8)", button.dragSensitivity) }
        }
        val invertX = drag?.let { form.whenVisible({ it.isChecked }) { form.flag("Invert horizontal drag", previous.invertX) } }
        val invertY = drag?.let { form.whenVisible({ it.isChecked }) { form.flag("Invert vertical drag", previous.invertY) } }
        form.show("Button behavior") {
            val enabled = drag?.isChecked == true
            val updated = previous.copy(
                button = ButtonBehavior(activation(), showSwitch.isChecked, enabled,
                    if (enabled) requireNotNull(sensitivity).readNumber(.05, 8.0) else button.dragSensitivity,
                    haptics.isChecked),
                invertX = invertX?.isChecked ?: previous.invertX,
                invertY = invertY?.isChecked ?: previous.invertY,
            )
            commit(replacing(control.copy(settings = updated)))
        }
    }

    private fun bindings(control: LayoutControl) {
        val slots = control.type.slots
        context.choose("Input bindings", slots.map {
            val binding = control.bindings[it]
            val mode = OutputMode.entries.firstOrNull { mode -> binding?.supports(mode) == true }
            val detail = listOfNotNull(binding?.description ?: "Unbound", mode?.title).joinToString("  ·  ")
            "${it.wire.replaceFirstChar(Char::uppercase)}  ·  $detail"
        }, onBack = { properties(control) }) { choice -> binding(control, slots[choice]) }
    }

    private fun binding(control: LayoutControl, slot: Slot) {
        fun set(binding: Binding?) {
            val next = if (binding == null) control.bindings - slot else control.bindings + (slot to binding)
            commit(replacing(control.copy(bindings = next).normalizeButtonBehavior()))
        }
        val options = when (slot) {
            Slot.POINTER -> listOf("Mouse movement")
            Slot.WHEEL -> listOf("Mouse wheel")
            Slot.AXIS -> listOf("Gamepad axis")
            Slot.TAP -> listOf("Capture keyboard or mouse", "Mouse button", "Gamepad button")
            else -> listOf("Capture keyboard or mouse", "Keyboard", "Mouse button", "Gamepad button")
        }
        val choices = listOf("Unbound") + options
        context.choose("Bind ${slot.wire}", choices, onBack = { bindings(control) }) {
            when (choices[it]) {
                "Unbound" -> set(null)
                "Capture keyboard or mouse" -> context.captureBinding(keys.toSet(), slot == Slot.TAP, captureConnection(),
                    { binding(control, slot) }, ::set)
                "Mouse movement" -> set(Binding(BindingType.POINTER))
                "Mouse wheel" -> set(Binding(BindingType.WHEEL))
                "Mouse button" -> context.choose("Mouse button", MOUSE_BUTTONS, onBack = { binding(control, slot) }) { index ->
                    set(Binding(BindingType.MOUSE_BUTTON, MOUSE_BUTTONS[index]))
                }
                "Keyboard" -> chooseKeyboardBinding(control, slot, ::set)
                "Gamepad axis" -> context.choose("Virtual Gamepad axis", control.type.axisTargets.map { it.replace('_', ' ') }, onBack = { binding(control, slot) }) { index ->
                    set(Binding(BindingType.GAMEPAD_AXIS, control.type.axisTargets[index]))
                }
                "Gamepad button" -> context.choose("Virtual Gamepad button", GAMEPAD_BUTTONS, onBack = { binding(control, slot) }) { index ->
                    set(Binding(BindingType.GAMEPAD, GAMEPAD_BUTTONS[index]))
                }
            }
        }
    }

    private fun chooseKeyboardBinding(control: LayoutControl, slot: Slot, apply: (Binding) -> Unit) {
        context.choose("Keyboard key", keys.map(::keyboardKeyLabel), onBack = { binding(control, slot) }) { index ->
            val key = keys[index]
            val form = ControllerForm(context) { chooseKeyboardBinding(control, slot, apply) }
            val previous = control.bindings[slot]?.modifiers.orEmpty()
            val modifiers = MODIFIERS.filterNot { it == key }.associateWith { form.flag(it, it in previous) }
            form.show("Modifiers for ${keyboardKeyLabel(key)}") {
                apply(Binding(BindingType.KEYBOARD, key, modifiers.filterValues { it.isChecked }.keys.toList()))
            }
        }
    }
}
