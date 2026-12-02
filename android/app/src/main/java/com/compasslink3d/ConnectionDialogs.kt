package com.compasslink3d

import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.widget.EditText

internal class ConnectionDialogs(
    private val context: Context,
    private val connection: ConnectionManager,
    private val savedGrant: () -> ControllerGrant?,
) {
    private val codeInputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

    fun advanced() = with(context) {
        choose("Advanced connection settings", listOf("Connect by IP address", "Legacy ADB")) { selected ->
            when (selected) {
                0 -> direct()
                1 -> legacy()
            }
        }
    }

    fun enterCode() = with(context) {
        val input = EditText(this).apply {
            hint = "8-character code"
            contentDescription = "Case-sensitive pairing code"
            inputType = codeInputType
            setSingleLine()
            filterCode()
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
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun direct() = ControllerForm(context).apply {
        note("In the PC dashboard, open Devices. Find the IPv4 address and port under Network settings, then select Pair new phone for the code.")
        val address = text("PC IPv4 address", "", 15, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val port = text("Port", NETWORK_PORT.toString(), 5, InputType.TYPE_CLASS_NUMBER)
        val code = text("Case-sensitive pairing code", "", 8, codeInputType).apply { filterCode() }
        show("Connect by IP address", "Connect") {
            val portNumber = requireNotNull(port.value().toIntOrNull()) { "Enter a port from 1 to 65535." }
            val endpoint = ConnectionEndpoint.parse(address.value(), portNumber)
            val pairing = code.value()
            require(pairingCode.matches(pairing)) { "Enter the 8-character code exactly as shown on your PC." }
            connection.beginDirectPairing(endpoint, pairing)
        }
    }

    private fun legacy() = with(context) {
        val grant = savedGrant()
        AlertDialog.Builder(this).setTitle("Legacy ADB")
            .setMessage("Enable USB or wireless debugging, then run npm run connect:usb or npm run connect:wireless on the PC. The command sets up the ADB tunnel and opens CompassLink. If the tunnel is already running, use the saved authorization.")
            .setNegativeButton("Done", null).apply {
                if (grant != null) setPositiveButton("Use saved authorization") { _, _ -> connection.selectLegacy(grant) }
            }.create().apply { escapeDismisses(); show() }
    }

    private fun EditText.filterCode() {
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        filters = arrayOf(InputFilter { source, start, end, _, _, _ ->
            val value = source.subSequence(start, end)
            if (value.all(::isCodeCharacter)) null else value.filter(::isCodeCharacter)
        }, InputFilter.LengthFilter(8))
    }

    private fun isCodeCharacter(character: Char) = character in 'A'..'Z' || character in 'a'..'z' || character in '0'..'9'
}
