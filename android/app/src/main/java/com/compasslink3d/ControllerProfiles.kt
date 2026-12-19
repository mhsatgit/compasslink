package com.compasslink3d

import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

internal class ControllerProfiles(
    private val context: Context,
    private val store: ControllerProfileStore,
    private val onPlay: (ControllerProfile) -> Unit,
    private val onEdit: (ControllerProfile, Boolean) -> Unit,
    private val onImport: () -> Unit,
    private val onExport: (ControllerProfile, Boolean) -> Unit,
    private val onRecovery: () -> Unit,
    initialSelection: String? = null, initialScroll: Int = 0,
) {
    var selectedId = initialSelection?.let(store::find)?.id ?: store.active.id
        private set
    private val scroll = ScrollView(context)
    val scrollY get() = scroll.scrollY
    private val list = context.builderRoot()
    private val preview = LayoutPreview(context)
    private val drawer = PreviewDrawer(context, preview)
    private val name = context.heading("")
    private val details = context.hint("")
    private val edit = context.builderButton("Edit", icon = R.drawable.ic_controller_edit) { edit() }
    private val orientationButton = context.builderButton("", icon = R.drawable.ic_controller_rotate) { chooseOrientation() }

    val view: View = context.builderRoot().apply {
        addView(context.workspaceHeader("Controllers"))
        val categories = context.builderRoot().apply {
            addView(context.actionRow(
                context.builderButton("New profile", icon = R.drawable.ic_controller_add) { create() },
                context.builderButton("Import JSON", icon = R.drawable.ic_controller_import, click = onImport),
            ))
            store.loadError?.let {
                addView(context.builderButton("Recover saved profiles", icon = R.drawable.ic_controller_refresh, click = onRecovery))
            }
            addView(scroll.apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val selection = ScrollView(context).apply {
            setPadding(0, context.px(8), 0, 0)
            isFillViewport = true
            addView(context.controlPanel().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(name)
                addView(details)
                addView(context.actionRow(
                    orientationButton,
                    context.builderButton("More", icon = R.drawable.ic_controller_more) { more() },
                ))
                addView(context.actionRow(
                    edit,
                    context.builderButton("Play", highlight = true, icon = R.drawable.ic_controller_play) {
                        onPlay(selected())
                    },
                ))
                addView(drawer)
            })
        }
        val body = object : LinearLayout(context) {
            private val categoryStack = LayoutParams(-1, 0, 1f)
            private val selectionStack = LayoutParams(-1, -2)
            private val categorySide = LayoutParams(0, -1, 1.15f).apply { marginEnd = context.px(12) }
            private val selectionSide = LayoutParams(0, -1, 1f)
            init {
                orientation = VERTICAL
                addView(categories, categoryStack)
                addView(selection, selectionStack)
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = MeasureSpec.getSize(widthMeasureSpec)
                val h = MeasureSpec.getSize(heightMeasureSpec)
                val wide = w >= context.px(500) && w >= h * 1.25
                val direction = if (wide) HORIZONTAL else VERTICAL
                if (orientation != direction) {
                    orientation = direction
                    categories.layoutParams = if (wide) categorySide else categoryStack
                    selection.layoutParams = if (wide) selectionSide else selectionStack
                }
                drawer.boundHeight((h * if (wide) .44f else .26f).toInt())
                if (!wide) {
                    selectionStack.height = minOf((h * .64f).toInt(), context.px(244) + drawer.contentHeight)
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    init { refresh(); scroll.post { scroll.scrollTo(0, initialScroll) } }

    private fun selected() = store.find(selectedId) ?: DEFAULT_PROFILE

    fun selectImported(id: String) {
        selectedId = id
        refresh()
    }

    private fun refresh() {
        list.removeAllViews()
        val chosen = selected()
        val rows = mutableMapOf<String, View>()
        val lastPlayed = store.active.id.takeIf { store.hasPlayed }
        for ((builtInGroup, group) in store.profiles.groupBy { it.builtIn }.toSortedMap()) {
            list.addView(context.hint(if (builtInGroup) "Built-in layouts" else "My layouts"))
            for (profile in group) {
                val marker = if (profile.id == lastPlayed) "  ·  Last played" else ""
                val item = context.builderButton(profile.name + marker, icon = R.drawable.ic_controller_gamepad) {
                    if (selectedId != profile.id) {
                        rows[selectedId]?.isSelected = false
                        selectedId = profile.id
                        rows[selectedId]?.isSelected = true
                        refreshDetails(selected())
                    }
                }
                item.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                item.isSelected = profile.id == chosen.id
                rows[profile.id] = item
                val params = LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.px(6) }
                list.addView(item, params)
            }
        }
        refreshDetails(chosen)
    }

    private fun refreshDetails(chosen: ControllerProfile) {
        val builtIn = chosen.builtIn
        name.text = chosen.name
        refreshOrientation()
        edit.text = if (builtIn) "Edit a copy" else "Edit"
    }

    fun refreshOrientation() {
        val profile = selected()
        preview.profile = profile
        val policy = profile.orientationPolicy
        orientationButton.text = policy.shortTitle
        orientationButton.contentDescription = "Profile orientation · ${policy.shortTitle}"
        val orientationLabel = if (policy == OrientationPolicy.SYSTEM)
            context.resources.configuration.layoutOrientation.title + " preview"
        else policy.locked?.title.orEmpty()
        val supported = listOf(OutputMode.KEYBOARD, OutputMode.GAMEPAD).filter { mode ->
            profile.motionsFor(mode).isNotEmpty() || profile.controls.any { control ->
                control.style.visible && control.bindings.values.any { it.supports(mode) }
            }
        }
        val outputLabel = when {
            profile.hybrid?.hybrid == true || profile.requiresHybridTouchLook -> OutputMode.HYBRID.title
            supported.isEmpty() -> "No output bindings yet"
            else -> supported.joinToString(" / ") { it.title }
        }
        val count = profile.controls.count { it.style.visible }
        val countLabel = context.resources.getQuantityString(R.plurals.profile_control_count, count, count)
        details.text = listOf(outputLabel, orientationLabel, countLabel).joinToString(" · ")
    }

    private fun chooseOrientation() {
        val profile = selected()
        context.selectionSheet("Profile orientation") { rows, dialog ->
            for (policy in OrientationPolicy.entries) {
                val option = context.builderButton(policy.shortTitle) {
                    dialog.dismiss()
                    if (context.reportErrors { store.setOrientation(profile.id, policy) }) refreshOrientation()
                }
                option.isSelected = profile.orientationPolicy == policy
                rows.addView(option, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.px(4) })
            }
        }
    }

    private fun more() {
        val profile = selected()
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "Duplicate" to ::duplicate,
            "Export JSON" to { onExport(profile, false) },
        )
        if (!profile.builtIn) {
            actions.add("Export profile bundle" to { onExport(profile, true) })
            actions.add("Rename" to ::rename)
            actions.add("Delete" to ::delete)
        }
        context.choose(profile.name, actions.map { it.first }) { actions[it].second() }
    }

    private fun readName(name: String): String {
        val trimmed = name.trim()
        require(trimmed.isNotBlank() && trimmed.none { it.isISOControl() }) { "Enter a profile name" }
        return trimmed
    }

    private fun create() {
        val form = ControllerForm(context)
        val name = form.text("Profile name", "My Controller")
        val template = form.choice("Start with", listOf("Blank layout") + BUILT_IN_PROFILES.map { it.name }, "Blank layout") { it }
        form.show("Create controller", "Create") {
            val base = BUILT_IN_PROFILES.find { it.name == template() } ?: DEFAULT_PROFILE.copy(
                controls = emptyList(), hybrid = HybridSettings(hybrid = false))
            val orientation = base.lockedOrientation ?: context.resources.configuration.layoutOrientation
            val layout = base.layoutFor(orientation)
            val settings = layout.hybrid ?: HybridSettings(hybrid = false, orientation = layout.inferredPolicy())
            onEdit(layout.copy(hybrid = settings).duplicate(readName(name.value())), true)
        }
    }

    private fun rename() {
        val profile = selected()
        val form = ControllerForm(context)
        val name = form.text("Profile name", profile.name)
        form.show("Rename controller", "Rename") {
            store.save(profile.copy(name = readName(name.value())))
            refresh()
        }
    }

    private fun duplicate() {
        val profile = selected()
        val form = ControllerForm(context)
        val name = form.text("Name for the copy", (profile.name.take(MAX_LABEL - 5) + " copy"))
        form.show("Duplicate controller", "Duplicate") {
            val copy = copyLayout(profile).duplicate(readName(name.value()))
            store.save(copy)
            selectedId = copy.id
            refresh()
        }
    }

    private fun edit() {
        val profile = selected()
        if (profile.builtIn) {
            editBuiltInController(context, copyLayout(profile), onEdit)
        } else {
            onEdit(profile, false)
        }
    }

    private fun copyLayout(profile: ControllerProfile): ControllerProfile {
        val orientation = when {
            profile.lockedOrientation != null -> requireNotNull(profile.lockedOrientation)
            profile.builtIn -> context.resources.configuration.layoutOrientation
            else -> profile.orientation
        }
        return profile.layoutFor(orientation)
    }

    private fun delete() {
        val profile = selected()
        AlertDialog.Builder(context).setTitle("Delete controller?")
            .setMessage(profile.name)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                context.reportErrors {
                    store.delete(profile.id)
                    selectedId = store.active.id
                    refresh()
                }
            }.show()
    }
}

internal fun editBuiltInController(context: Context, profile: ControllerProfile, edit: (ControllerProfile, Boolean) -> Unit) {
    val form = ControllerForm(context)
    val input = form.text("Name for the copy", "${profile.name} copy")
    form.show("Customize ${profile.name}", "Edit copy") {
        val name = input.value().trim()
        require(name.isNotBlank() && name.none { it.isISOControl() }) { "Enter a profile name" }
        edit(profile.duplicate(name), true)
    }
}
