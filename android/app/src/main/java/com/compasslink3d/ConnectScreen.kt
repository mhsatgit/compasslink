package com.compasslink3d

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.InputType
import android.text.InputFilter
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

internal class ConnectScreen(
    private val context: Context,
    private val connection: ConnectionManager,
    private val savedGrant: () -> ControllerGrant?,
    private val scan: () -> Unit,
    private val diagnostics: () -> Unit,
    recent: ControllerProfile,
    play: () -> Unit,
) {
    private val linkTitle = context.heading("PC connection")
    private val status = context.hint("").apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val metrics = context.hint("")
    private val linkAction = context.builderButton("") {
        if (!connection.cancelPairing()) connection.disconnect()
    }
    private val scanButton = context.builderButton("Scan QR code", true, click = scan)
    private val manualButton = context.builderButton("Enter pairing code") { enterCode() }
    private val saved = context.controlPanel()
    private val nearby = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var savedRows: List<PairedComputer>? = null
    private var nearbyRows: List<NearbyReceiver>? = null
    private var discoveryStatus = ""
    private var storageError = false
    private val content = with(context) {
        builderRoot().apply {
            section(heading("Connect").apply { textSize = 30f }, 0)
            val current = controlPanel().apply {
                addView(linkTitle)
                addView(status)
                addView(metrics)
                addView(linkAction, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
            }
            val add = controlPanel().apply {
                addView(heading("Add a PC"))
                addView(hint("Open CompassLink on your PC to see the QR code and pairing code."))
                addView(actionRow(scanButton, manualButton))
            }
            section(connectionOverview(current, add))
            section(saved)
            section(controlPanel().apply {
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(heading("Nearby PCs"), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(iconButton("Refresh nearby PCs", R.drawable.ic_controller_refresh, connection::refreshDiscovery))
                })
                addView(nearby)
            })
            section(actionRow(
                builderButton("Connection help", icon = R.drawable.ic_controller_settings) { help() },
                builderButton("Diagnostics", click = diagnostics),
            ))
            section(controlPanel().apply {
                addView(heading(recent.name))
                addView(builderButton("Play controller", icon = R.drawable.ic_controller_play, click = play))
            })
            setPadding(0, 0, 0, px(12))
        }
    }

    val view: View = with(context) {
        ScrollView(this).apply {
            val center = object : FrameLayout(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val width = MeasureSpec.getSize(widthMeasureSpec)
                    content.layoutParams.width = minOf(width, context.px(740))
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
            center.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(center)
        }
    }

    private fun LinearLayout.section(child: View, spacing: Int = 12) {
        addView(child, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.px(spacing) })
    }

    private fun connectionOverview(current: View, add: View) = object : LinearLayout(context) {
        init {
            orientation = VERTICAL
            addView(current, LayoutParams(-1, -2))
            addView(add, LayoutParams(-1, -2).apply { topMargin = context.px(12) })
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val wide = MeasureSpec.getSize(widthMeasureSpec) >= context.px(560) &&
                resources.configuration.fontScale < 1.35f
            val direction = if (wide) HORIZONTAL else VERTICAL
            if (orientation != direction) {
                orientation = direction
                val cardWidth = if (wide) 0 else MATCH_PARENT
                val cardWeight = if (wide) 1f else 0f
                (current.layoutParams as LayoutParams).apply {
                    width = cardWidth
                    weight = cardWeight
                }
                (add.layoutParams as LayoutParams).apply {
                    width = cardWidth
                    weight = cardWeight
                    marginStart = if (wide) context.px(12) else 0
                    topMargin = if (wide) 0 else context.px(12)
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    fun render() = with(context) {
        val current = connection.status
        val computer = connection.computer
        val hasTarget = connection.connector != null
        val name = computer?.name ?: connection.legacy?.let {
            if (it.mode == "usb") "Legacy USB debugging" else "Legacy wireless debugging"
        }
        linkTitle.update(name ?: "PC connection")
        status.update(when (current.phase) {
            LinkPhase.CONNECTED -> if (connection.legacy == null) "Connected securely" else "ADB receiver reachable"
            LinkPhase.RECONNECTING -> "${current.message} Reconnecting (attempt ${current.retry})."
            else -> current.message
        })
        val details = listOfNotNull(
            connection.endpoint?.toString(),
            current.rttMs?.let { "RTT $it ms" },
        ).joinToString(" · ")
        metrics.visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
        metrics.update(details)
        val action = when {
            connection.pairing -> "Cancel pairing"
            current.phase == LinkPhase.RECONNECTING -> "Cancel reconnect"
            hasTarget -> "Disconnect"
            else -> ""
        }
        linkAction.update(action)
        linkAction.visibility = if (action.isEmpty()) View.GONE else View.VISIBLE
        scanButton.isEnabled = !connection.pairing
        manualButton.isEnabled = !connection.pairing
        renderSaved()
        renderNearby()
    }

    private fun TextView.update(value: String) {
        if (text.toString() != value) text = value
    }

    private fun renderSaved() = with(context) {
        val devices = connection.computers
        if (devices == savedRows && storageError == connection.storageError) return
        savedRows = devices
        storageError = connection.storageError
        saved.removeAllViews()
        saved.visibility = if (devices.isEmpty() && !storageError) View.GONE else View.VISIBLE
        saved.addView(heading("Saved PCs"))
        if (storageError) saved.addView(hint("Saved credentials could not be read. Pair again to restore access."))
        devices.forEach { device ->
            val last = if (device.lastConnected == 0L) "Paired"
                else "Last connected ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(device.lastConnected))}"
            saved.section(builderButton(device.name) { manage(device) }.apply {
                contentDescription = "${device.name}, $last. Manage connection."
            }, 6)
            saved.addView(hint(last))
        }
    }

    private fun renderNearby() = with(context) {
        val savedIds = connection.computers.map { it.id }.toSet()
        val devices = connection.receivers.filterNot { it.id in savedIds }
        val message = connection.discoveryMessage
        if (devices == nearbyRows && message == discoveryStatus) return
        nearbyRows = devices
        discoveryStatus = message
        nearby.removeAllViews()
        if (devices.isEmpty()) nearby.addView(hint(message))
        devices.forEach { receiver ->
            nearby.section(builderButton(receiver.name) { enterCode() }.apply {
                contentDescription = "${receiver.name}. Enter pairing code."
            }, 6)
        }
    }

    private fun enterCode() = with(context) {
        val input = EditText(this).apply {
            hint = "8-character code"
            contentDescription = "Case-sensitive pairing code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            setSingleLine()
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(InputFilter { source, start, end, _, _, _ ->
                val value = source.subSequence(start, end)
                if (value.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }) null
                else value.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }
            }, InputFilter.LengthFilter(8))
        }
        val dialog = AlertDialog.Builder(this).setTitle("Enter pairing code")
            .setView(controlPanel().apply {
                addView(hint("Use the 8-character code shown on your PC. Uppercase and lowercase letters matter."))
                addView(input)
            }).setNegativeButton("Cancel", null).create()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) {
                val code = text?.toString().orEmpty()
                if (dialog.isShowing && pairingCode.matches(code)) {
                    dialog.dismiss()
                    connection.beginCodePairing(code)
                }
            }
        })
        dialog.escapeDismisses()
        input.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun manage(computer: PairedComputer) = with(context) {
        choose(computer.name, listOf("Connect", "Rename", "Re-pair by QR", "Forget PC")) { selected ->
            when (selected) {
                0 -> connection.select(computer)
                1 -> ControllerForm(this).apply {
                    val name = text("PC name", computer.name, 63)
                    show("Rename PC", "Save") { connection.rename(computer, name.value()) }
                }
                2 -> scan()
                3 -> AlertDialog.Builder(this).setTitle("Forget ${computer.name}?")
                    .setMessage("This phone will remove its saved credential. To block that credential on the PC, revoke this phone in the PC dashboard.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Forget") { _, _ ->
                        reportErrors { connection.forget(computer) }
                    }.create().apply { escapeDismisses(); show() }
            }
        }
    }

    private fun help(): Unit = with(context) {
        choose("Connection help", listOf("Same Wi-Fi or Ethernet", "Mobile hotspot", "USB tethering", "Legacy ADB")) { choice ->
            when (choice) {
                0 -> information("Same Wi-Fi or Ethernet", "Connect the PC and phone to the same local network. The PC can use Ethernet. Enable local connections in the PC dashboard. If a guest network blocks discovery, try the pairing QR code, or use a trusted network that allows device-to-device connections.")
                1 -> information("Mobile hotspot", "Connect the phone to the PC hotspot, or connect the PC to the Android hotspot. If discovery is unavailable, use the pairing QR code. Some devices or carriers restrict tethering.")
                2 -> AlertDialog.Builder(this).setTitle("USB tethering")
                    .setMessage("Connect a USB data cable and enable USB tethering in Android settings. Once Windows shows a new network adapter, scan the pairing QR code from the PC dashboard.")
                    .setNegativeButton("Done", null).setPositiveButton("Open settings") { _, _ ->
                        val actions = listOf("android.settings.TETHER_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)
                        actions.firstOrNull { runCatching { startActivity(Intent(it)) }.isSuccess }
                    }.create().apply { escapeDismisses(); show() }
                3 -> {
                    val grant = savedGrant()
                    AlertDialog.Builder(this).setTitle("Legacy ADB")
                        .setMessage("For development, run the USB or wireless connection command on the PC. It starts this app with an authorization grant and uses the ADB reverse tunnel.")
                        .setNegativeButton("Done", null).apply {
                            if (grant != null) setPositiveButton("Use saved grant") { _, _ -> connection.selectLegacy(grant) }
                        }.create().apply { escapeDismisses(); show() }
                }
            }
        }
    }
}
