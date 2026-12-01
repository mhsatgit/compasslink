package com.compasslink3d

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

/** Owns camera and permission state inside the CompassLink task. */
class PairingScannerActivity : Activity() {
    private lateinit var preview: FrameLayout
    private lateinit var status: TextView
    private lateinit var recovery: Button
    private var scanner: DecoratedBarcodeView? = null
    private var resumed = false
    private var starting = false
    private var permissionPending = false
    private var cameraFailed = false
    private var recoveryAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permissionPending = savedInstanceState?.getBoolean("permissionPending") == true
        val chrome = ControllerWindow(window)
        chrome.immersive(false)
        preview = FrameLayout(this)
        status = hint("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        recovery = builderButton("") { recoveryAction?.invoke() }.apply { visibility = View.GONE }
        val content = builderRoot().apply {
            addView(heading(getString(R.string.pairing_scanner_title)))
            addView(status)
            addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(recovery)
            addView(builderButton(getString(R.string.pairing_scanner_back)) { finish() })
        }
        chrome.insetContent(content, 12)
        setContentView(content)
        content.requestApplyInsets()

        if (savedInstanceState == null && hasCamera() && !canUseCamera()) {
            permissionPending = true
            status.setText(R.string.pairing_scanner_loading)
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        showCamera()
    }

    override fun onPause() {
        resumed = false
        starting = false
        scanner?.pause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("permissionPending", permissionPending)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CAMERA) return
        permissionPending = false
        if (resumed) showCamera()
    }

    private fun hasCamera() = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    private fun canUseCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun showCamera() {
        when {
            !hasCamera() -> status.setText(R.string.pairing_scanner_unavailable)
            permissionPending -> status.setText(R.string.pairing_scanner_loading)
            !canUseCamera() -> showRecovery(R.string.pairing_scanner_denied, R.string.pairing_scanner_settings) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
            !cameraFailed && !starting -> startCamera()
        }
    }

    private fun startCamera() {
        starting = true
        recovery.visibility = View.GONE
        status.setText(R.string.pairing_scanner_loading)
        try {
            val view = scanner ?: createScanner().also {
                scanner = it
                preview.addView(it, FrameLayout.LayoutParams(-1, -1))
            }
            view.resume()
        } catch (_: RuntimeException) {
            onCameraFailure()
        }
    }

    private fun createScanner() = DecoratedBarcodeView(this).apply {
        statusView.visibility = View.GONE
        decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        decodeSingle(BarcodeCallback { result ->
            if (resumed && !isFinishing) {
                setResult(RESULT_OK, Intent().putExtra(RESULT_CODE_TEXT, result.text))
                finish()
            }
        })
        barcodeView.addStateListener(object : CameraPreview.StateListener {
            override fun previewSized() = Unit
            override fun previewStopped() = Unit
            override fun cameraClosed() = Unit
            override fun previewStarted() {
                if (resumed) status.setText(R.string.pairing_scanner_aim)
            }
            override fun cameraError(error: Exception) {
                if (resumed) onCameraFailure()
            }
        })
    }

    private fun onCameraFailure() {
        starting = false
        cameraFailed = true
        scanner?.pause()
        preview.removeAllViews()
        scanner = null
        showRecovery(R.string.pairing_scanner_failed, R.string.pairing_scanner_retry) {
            cameraFailed = false
            showCamera()
        }
    }

    private fun showRecovery(message: Int, label: Int, action: () -> Unit) {
        status.setText(message)
        recovery.setText(label)
        recoveryAction = action
        recovery.visibility = View.VISIBLE
    }

    internal companion object {
        const val RESULT_CODE_TEXT = "com.compasslink3d.PAIRING_CODE_TEXT"
        private const val REQUEST_CAMERA = 1
    }
}
