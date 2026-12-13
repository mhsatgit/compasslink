package com.compasslink3d

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.util.Locale

class MainActivity : Activity() {
    private enum class Workspace { BROWSE, EDIT, PAUSED, PLAY }
    private lateinit var sensors: MotionSensors
    private val motionHandler = Handler(Looper.getMainLooper())
    private val motionTick = Runnable { tickMotion() }
    private val sensorUiTick = object : Runnable {
        override fun run() {
            if (!foreground) return
            if (streaming && sensorGauge.isAttachedToWindow) updateSensorHealth(SystemClock.elapsedRealtimeNanos())
            motionHandler.postDelayed(this, 250L)
        }
    }
    private lateinit var status: TextView
    private lateinit var values: TextView
    private lateinit var toggle: Button
    private lateinit var motionScreen: LinearLayout
    private var controllerPad: ControllerPad? = null
    private var releaseRequestId = 0
    private var releaseConfirmation: ((String) -> Unit)? = null
    private var controllerStatus: TextView? = null
    private var controllerMessage = "Connecting to the PC…"
    private var controllerRetry: Button? = null
    private var controllerOptions: View? = null
    private var playStatus: TextView? = null
    private var playSurface: View? = null
    private var playProfile: ControllerProfile? = null
    private var playOrientation = ProfileOrientation.LANDSCAPE
    private var workspace = Workspace.BROWSE
    private val playing get() = workspace == Workspace.PLAY
    private var destination = Destination.CONNECT
    private var editorOrigin: String? = null
    private var editorSessionProfile: ControllerProfile? = null
    private var library: ControllerProfiles? = null
    private var librarySelection: String? = null
    private var libraryScroll = 0
    private var connectScreen: ConnectScreen? = null
    private lateinit var connections: ConnectionManager
    private var sensorLinkReady = false
    private var lastSensorPose: MotionQuaternion? = null
    private lateinit var sensorGauge: OrientationGauge
    private lateinit var sensorSummary: TextView
    private var outputMode = OutputMode.KEYBOARD
    private var lastExclusiveOutput = OutputMode.KEYBOARD
    private var editor: ControllerEditor? = null
    private var pendingExport: String? = null
    private lateinit var controllerWindow: ControllerWindow
    private val supportedKeys by lazy {
        val list = JSONArray(assets.open("controller-keys.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        List(list.length()) { list.getString(it) }
    }
    private val profileCodec by lazy { ProfileCodec(supportedKeys.toSet()) }
    private val profiles by lazy { ControllerProfileStore(this, profileCodec) }
    private val grantStore by lazy { ControllerGrantStore(noBackupFilesDir) }
    private var processors = emptyList<MotionProcessor>()
    private var gyroscopes = emptyMap<String, GyroscopeProcessor>()
    private var gyroPreview: GyroscopeProcessor? = null
    private var tiltPreview: TiltPreview? = null
    private var universalPanel: GyroscopePlayPanel? = null
    private var lastUniversalPanelAt = 0L
    private val motion get() = processors.firstOrNull()
    private val gyro get() = processors.firstOrNull { it.settings.source == MotionSource.GYROSCOPE }
    private var motionPanel: MotionPanel? = null
    private var motionActive = false
    private var motionStartsAt = 0L
    private var legacyTilt = false
    private var legacyAt = 0L
    private var streamedAt = 0L
    private var motionRotation: Int? = null
    private var telemeteredAt = 0L
    private var controllerReady = false
    private var selectOnAcknowledgement = false
    private var announceSwitch = false
    private var transport: ControllerTransport? = null
    private var transportConnector: SessionConnector? = null
    private var streaming = false
    private var foreground = false
    private var bluetoothPermission: ((Boolean) -> Unit)? = null
    private var focused = false
    private var samples = 0L
    private var lastPanelTimestamp = 0L
    private val connectionMode get() = connections.legacy?.mode
        ?: if (connections.computer != null) "network" else "unknown"

    private fun launchGrant(intent: Intent) =
        ControllerGrant.parse(intent.getStringExtra("connection_mode"), intent.getStringExtra("controller_token"))

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val grant = launchGrant(intent) ?: return
        setIntent(intent)
        intent.removeExtra("controller_token")
        connections.selectLegacy(grant)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controllerWindow = ControllerWindow(window)
        outputMode = OutputMode.entries.firstOrNull { it.wire == savedInstanceState?.getString("outputMode") }
            ?: OutputMode.KEYBOARD
        lastExclusiveOutput = exclusiveModes.firstOrNull { it.wire == savedInstanceState?.getString("exclusiveOutput") }
            ?: outputMode.takeUnless { it == OutputMode.HYBRID } ?: OutputMode.KEYBOARD
        pendingExport = savedInstanceState?.getString("profileExport")
        connections = ConnectionManager(this, ::requestBluetoothPermissions) { targetChanged ->
            connectScreen?.render()
            if (targetChanged && foreground) syncTransport()
        }
        launchGrant(intent)?.let {
            intent.removeExtra("controller_token")
            connections.selectLegacy(it)
        }
        sensors = MotionSensors(getSystemService(SENSOR_SERVICE) as SensorManager, ::onGyroSample)
        val available = orientationSensor(sensors.available(MotionSensor.GAME), sensors.available(MotionSensor.ROTATION), false)
        status = TextView(this).apply {
            textSize = 18f
            setText(R.string.sensor_ready)
        }
        values = TextView(this).apply {
            textSize = 16f
            text = getString(R.string.sensor_name, sensors.label(available) ?: getString(R.string.sensor_unavailable))
        }
        toggle = builderButton("", highlight = true, icon = R.drawable.ic_controller_signal) {
            if (streaming) stopStream() else startStream()
        }.apply {
            setText(R.string.start_streaming)
            isEnabled = available != null
        }
        sensorGauge = OrientationGauge(this)
        sensorSummary = hint(sensors.label(available) ?: "No orientation sensor")
        motionScreen = builderRoot().apply {
            addView(heading("Sensors"))
            addView(sensorGauge, LinearLayout.LayoutParams(-1, px(128)))
            addView(controlPanel().apply {
                addView(sensorSummary)
                addView(status)
                addView(toggle)
                addView(builderButton("Manage connection") { showConnect() })
                addView(builderButton("Quaternion details") {
                    values.visibility = if (values.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                })
                values.visibility = View.GONE
                addView(values)
            })
        }
        librarySelection = savedInstanceState?.getString("librarySelection")
        libraryScroll = savedInstanceState?.getInt("libraryScroll") ?: 0
        editorOrigin = savedInstanceState?.getString("editorOrigin")
        playOrientation = ProfileOrientation.entries.firstOrNull { it.name == savedInstanceState?.getString("playOrientation") }
            ?: ProfileOrientation.LANDSCAPE
        if (savedInstanceState?.getBoolean("streaming") == true)
            status.setText(R.string.stream_interrupted)
        val draft = savedInstanceState?.getString("draft")?.let {
            runCatching { profileCodec.decode(org.json.JSONObject(it)) }.getOrNull()
        }
        val sessionProfile = savedInstanceState?.getString("sessionProfile")?.let {
            runCatching { profileCodec.decode(org.json.JSONObject(it)) }.getOrNull()
        }
        editorSessionProfile = sessionProfile?.takeIf { it.id == editorOrigin }
        val retainedProfile = savedInstanceState?.getString("playProfile")?.let { id ->
            sessionProfile?.takeIf { it.builtIn && it.id == id } ?: profiles.find(id)
        }
        when {
            draft != null -> {
                showEditor(draft, profiles.find(draft.id) == null)
                editor?.restore(savedInstanceState.getString("selectedControl"), savedInstanceState.getBoolean("canvasOnly"),
                    savedInstanceState.getBoolean("editorClean"))
            }
            retainedProfile != null -> {
                val orientation = ProfileOrientation.entries.find { it.name == savedInstanceState.getString("playOrientation") }
                showControllerScreen(retainedProfile, orientation ?: retainedProfile.orientation, false)
            }
            savedInstanceState?.getString("destination") == Destination.CONTROLLERS.name -> showProfiles()
            savedInstanceState?.getString("destination") == Destination.SENSORS.name -> showMotionScreen()
            else -> showConnect()
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (!navigateBack()) finishAfterTransition()
            }
        }
        if (available == null) status.setText(R.string.sensor_missing)
    }

    private fun playController(profile: ControllerProfile, orientation: ProfileOrientation = profile.orientation, switching: Boolean = false) {
        libraryScroll = library?.scrollY ?: libraryScroll
        library = null
        editorOrigin = null
        editorSessionProfile = null
        librarySelection = profile.id
        outputMode = preferredOutput(profile)
        if (outputMode != OutputMode.HYBRID) lastExclusiveOutput = outputMode
        showControllerScreen(profile, orientation, switching = switching)
    }

    private fun preferredOutput(profile: ControllerProfile): OutputMode {
        val bindings = profile.controls.filter { it.style.visible }.flatMap { it.bindings.values }
        val preferred = profile.motion?.takeIf { it.enabled }?.mapping?.mode
        val gyroModes = profile.gyroscopeOutputModes()
        if (gyroModes.isNotEmpty()) {
            val modes = gyroModes + profile.motionsFor(OutputMode.HYBRID).map { it.mapping.mode } +
                exclusiveModes.filter { mode -> bindings.any { it.supports(mode) } }
            return if (profile.hybrid?.hybrid == true || modes.size > 1) OutputMode.HYBRID else modes.single()
        }
        return when {
            profile.hybrid?.hybrid == true || profile.requiresHybridTouchLook -> OutputMode.HYBRID
            preferred != null -> preferred
            bindings.any { it.supports(lastExclusiveOutput) } -> lastExclusiveOutput
            else -> exclusiveModes.firstOrNull { mode -> bindings.any { it.supports(mode) } } ?: OutputMode.KEYBOARD
        }
    }

    private fun showControllerScreen(profile: ControllerProfile, orientation: ProfileOrientation, startPlaying: Boolean = true,
        switching: Boolean = false) {
        clearControllerScreen()
        playProfile = profile
        selectOnAcknowledgement = true
        announceSwitch = switching
        playOrientation = orientation
        legacyTilt = profile.controls.any { control ->
            control.type == ControlType.TILT && control.style.visible && control.bindings.values.any { it.supports(outputMode) }
        }
        processors = profile.motionsFor(outputMode).mapIndexed { index, settings ->
            MotionProcessor(settings, profile.motionId(index), { event -> transport?.sendInput(event) }, { id -> transport?.discardPointer(id) })
        }
        gyroscopes = profile.controls.mapNotNull { control ->
            control.gyroscope?.let { control.id to GyroscopeProcessor(control.id, it) { event ->
                transport?.sendInput(event)
            } }
        }.toMap()
        val lock = playLock(profile)
        val layoutOrientation = lock ?: resources.configuration.layoutOrientation
        val pad = ControllerPad(this, profile.layoutFor(layoutOrientation), outputMode, { id ->
            motionHandler.post {
                playProfile?.takeIf { playing && it.id == profile.id && controllerReady }?.let { quickSwitch(it, id) }
            }
        }) { event -> onControllerInput(profile.hybrid?.gyroControl, event) }.apply {
            originalAppearance = !profile.builtIn && profile.hybrid?.originalAppearance == true
            onPointerReleased = { id -> transport?.discardPointer(id) }
            onGyroMode = { id, mode -> gyroscopes[id]?.changeMode(mode) }
            onGyroscopeStatus = { id ->
                gyroscopes[id]?.status(SystemClock.elapsedRealtimeNanos()) ?: GyroscopeStatus.UNAVAILABLE
            }
        }
        controllerPad = pad
        val connectionStatus = hint("").apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        controllerStatus = connectionStatus
        val releaseStatus = hint("").apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        val resume = builderButton("Resume Play", true, R.drawable.ic_controller_play) { setPlaying(true) }
        lateinit var release: Button
        release = builderButton("Release All Inputs") {
            releaseStatus.visibility = View.VISIBLE
            releaseStatus.text = "Waiting for Windows to confirm release…"
            resume.isEnabled = false
            release.isEnabled = false
            emergencyRelease { result ->
                releaseStatus.text = result
                resume.isEnabled = true
                release.isEnabled = true
            }
        }
        val content = builderRoot().apply {
            addView(controllerHeader(heading(profile.name), "Back to profiles", ::showProfiles))
            addView(actionRow(
                resume,
                builderButton("Edit", icon = R.drawable.ic_controller_edit) { editFromPlay(playProfile ?: profile) },
                builderButton("End session", icon = R.drawable.ic_controller_stop) { showProfiles() }
            ))
            addView(controlPanel().apply {
                addView(connectionStatus)
                addView(release)
                addView(releaseStatus)
                if (pad.modeControls().isNotEmpty() || profile.legacyOrientationChoice) {
                    val modes = builderButton("Button modes") {
                        val controls = pad.modeControls()
                        choose("Button modes", controls.map {
                            "${it.displayName} · ${pad.activation(it).title}"
                        }) { choice ->
                            val control = controls[choice]
                            choose(control.displayName, ButtonActivation.entries.map { it.title }) { selected ->
                                if (pad.activation(control) != ButtonActivation.entries[selected]) pad.changeMode(control)
                            }
                        }
                    }
                    addView(modes)
                    modes.visibility = if (pad.modeControls().isEmpty()) View.GONE else View.VISIBLE
                    pad.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        modes.visibility = if (pad.modeControls().isEmpty()) View.GONE else View.VISIBLE
                    }
                }
                val retry = builderButton("Retry", icon = R.drawable.ic_controller_refresh) { manageOrRetry() }
                controllerRetry = retry
                addView(retry)
                retry.visibility = View.GONE
                if (legacyTilt && !sensors.available(MotionSensor.GAME) && !sensors.available(MotionSensor.ROTATION))
                    addView(hint("Tilt requires a rotation sensor."))
                if (profile.motion?.enabled == true && motion == null)
                    addView(hint("Motion uses ${profile.motion.mapping.mode.title}."))
            })
            val outputButton = builderButton(outputMode.title, icon = R.drawable.ic_controller_gamepad) {
                choose("Controller output", exclusiveModes.map { it.title }) { choice ->
                    val chosen = exclusiveModes[choice]
                    if (chosen != outputMode) {
                        outputMode = chosen
                        lastExclusiveOutput = chosen
                        showControllerScreen(playProfile ?: profile, playOrientation, startPlaying = false)
                    }
                }
            }
            outputButton.isEnabled = outputMode != OutputMode.HYBRID && profile.gyroscopeOutputModes().isEmpty()
            if (profile.legacyOrientationChoice) {
                lateinit var orientationButton: Button
                orientationButton = builderButton(orientation.title, icon = R.drawable.ic_controller_phone) {
                    choose("Play orientation", ProfileOrientation.entries.map { it.title }) { choice ->
                        val chosen = ProfileOrientation.entries[choice]
                        if (chosen != playOrientation) {
                            playOrientation = chosen
                            orientationButton.text = chosen.title
                            pad.setReady(false)
                            stopMotion()
                            sessionProfileChanged()
                            pad.render((playProfile ?: profile).layoutFor(chosen).controls)
                        }
                    }
                }
                addView(actionRow(orientationButton, outputButton))
            } else addView(actionRow(outputButton))
            val gyroSettings = profile.motionsFor(outputMode).find { it.source == MotionSource.GYROSCOPE }
            if (gyroSettings != null) {
                addView(builderButton("Gyro sensitivity") {
                    val current = playProfile ?: return@builderButton
                    val form = ControllerForm(this@MainActivity)
                    val level = form.number("Gyro sensitivity (0.1–8)", gyroSettings.sensitivity)
                    form.show(if (current.builtIn) "Adjust for this session" else "Adjust saved profile") {
                        val changed = gyroSettings.copy(sensitivity = level.readNumber(.1, 8.0))
                        val updated = if (current.motion?.source == MotionSource.GYROSCOPE) current.copy(motion = changed)
                            else current.copy(hybrid = current.hybrid?.copy(secondaryMotion = changed))
                        if (!updated.builtIn) profiles.save(updated)
                        showControllerScreen(updated, playOrientation, startPlaying = false)
                    }
                })
            }
            if (mouseControls(profile).isNotEmpty()) {
                addView(actionRow(builderButton(getString(R.string.mouse_sensitivity), icon = R.drawable.ic_controller_settings) {
                    adjustMouseSensitivity()
                }))
            }

        }
        val options = ScrollView(this).apply {
            setBackgroundColor(CANVAS_BACKGROUND)
            controllerWindow.insetContent(this, 14)
            addView(content)
        }
        controllerOptions = options
        val view = FrameLayout(this).apply {
            setBackgroundColor(CANVAS_BACKGROUND)
            addView(FrameLayout(context).apply {
                controllerWindow.insetContent(this, 0, protectSystemBars = false)
                addView(pad, FrameLayout.LayoutParams(-1, -1))
                motion?.let { processor ->
                    val feedback = profile.hybrid?.haptics ?: TouchHaptics.OFF
                    val panel = MotionPanel(context, processor.settings, gyro?.settings, profile.hybrid?.gyroControl == null, {
                        if (motionActive) {
                            val now = SystemClock.elapsedRealtimeNanos()
                            processors.forEach { it.recenter(now) }
                            playSurface?.feedback(feedback)
                        }
                    }, { pressed ->
                        if (motionActive) {
                            val previous = gyro?.gyroEnabled
                            gyro?.activate(pressed, SystemClock.elapsedRealtimeNanos())
                            if (pressed && previous != gyro?.gyroEnabled) playSurface?.feedback(feedback)
                        }
                    })
                    motionPanel = panel
                    addView(panel.view, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                }
                if (gyroscopes.isNotEmpty()) {
                    val panel = GyroscopePlayPanel(context, profile.controls, gyroscopes, { motionActive }) {
                        playSurface?.feedback(profile.hybrid?.haptics ?: TouchHaptics.OFF)
                    }
                    universalPanel = panel
                    val position = if (motion == null) Gravity.CENTER_HORIZONTAL else Gravity.START
                    addView(panel.view, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or position))
                }
                playStatus = builderButton("", icon = R.drawable.ic_controller_refresh) { manageOrRetry() }.apply {
                    gravity = Gravity.CENTER
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
                }
                addMovableAction(iconButton("Pause", R.drawable.ic_controller_pause) { setPlaying(false) }, "play-pause",
                    listOfNotNull(motionPanel?.view, universalPanel?.view, playStatus))
                playSurface = this
            }, FrameLayout.LayoutParams(-1, -1))
            addView(options, FrameLayout.LayoutParams(-1, -1))
        }
        pad.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateInputReadiness() }
        setPlaying(startPlaying)
        mountController(view, if (startPlaying) lock else null)
        syncTransport()
    }

    private fun playLock(profile: ControllerProfile) =
        if (profile.legacyOrientationChoice) playOrientation else profile.lockedOrientation

    private fun onControllerInput(legacyActivation: ControlSlot?, event: ControllerInput) {
        if (event is ControllerInput.Digital) {
            val processor = gyroscopes[event.control]
            if (processor != null) {
                if (motionActive) processor.press(event.down)
                return
            }
            if (legacyActivation?.control == event.control && legacyActivation.slot == event.slot)
                gyro?.activate(event.down, SystemClock.elapsedRealtimeNanos())
        }
        if (event == ControllerInput.Neutral) stopMotion()
        transport?.sendInput(event)
        if (event == ControllerInput.Neutral) syncSensorListener()
    }

    private fun onGyroSample(sample: MotionVector, time: Long) {
        if (!foreground || !freshMotion(time, SystemClock.elapsedRealtimeNanos())) return
        val rotation = controllerPad?.display?.rotation
        if (rotation != null && motionRotation == rotation && motionActive && time >= motionStartsAt) {
            gyro?.gyro(sample, time, rotation)
            for (processor in gyroscopes.values) processor.rate(sample, time, rotation)
        }
        gyroPreview?.rate(sample, time, currentDisplayRotation())
    }

    private fun mouseControls(profile: ControllerProfile) = profile.controls.filter {
        it.style.visible && it.bindings[Slot.POINTER]?.supports(outputMode) == true
    }

    private fun adjustMouseSensitivity() {
        val profile = playProfile ?: return
        val controls = mouseControls(profile)
        fun adjust(control: LayoutControl) {
            val form = ControllerForm(this)
            val sensitivity = form.mouseSensitivity(control.settings.sensitivity)
            form.show(control.displayName + if (profile.builtIn) " · This session" else " · Saved profile") {
                val updated = profile.copy(controls = profile.controls.map {
                    if (it.id == control.id) it.copy(settings = it.settings.copy(sensitivity = sensitivity())) else it
                })
                if (updated != profile) {
                    if (!updated.builtIn) profiles.save(updated)
                    playProfile = updated
                    val orientation = playLock(updated) ?: resources.configuration.layoutOrientation
                    controllerPad?.render(updated.layoutFor(orientation).controls)
                }
            }
        }
        if (controls.size == 1) adjust(controls.single())
        else if (controls.isNotEmpty()) choose(getString(R.string.mouse_sensitivity), controls.map { it.displayName }) { adjust(controls[it]) }
    }

    private fun sessionProfileChanged() {
        if (playProfile == null) return
        controllerPad?.releaseAll()
        controllerPad?.setReady(false)
        stopMotion()
        syncTransport()
    }

    private fun quickSwitch(profile: ControllerProfile, control: String) {
        val target = profile.hybrid?.quickSwitch?.get(control)?.let(profiles::find)
        if (target == null) {
            setPlaying(false)
            showError("The switch target is unavailable. Edit the profile to choose another.")
            return
        }
        playController(target, switching = true)
    }

    private fun setPlaying(value: Boolean, notifyRelease: Boolean = true) {
        universalPanel?.dismissChoices()
        workspace = when {
            value -> Workspace.PLAY
            playProfile != null -> Workspace.PAUSED
            else -> Workspace.BROWSE
        }
        controllerPad?.releaseAll(notifyRelease)
        playSurface?.visibility = if (playing) View.VISIBLE else View.GONE
        controllerOptions?.visibility = if (playing) View.GONE else View.VISIBLE
        controllerWindow.immersive(playing)
        val profile = playProfile
        if (profile != null) {
            val lock = playLock(profile)
            orientController(if (playing) lock else null)
            if (playing) controllerPad?.render(profile.layoutFor(lock ?: resources.configuration.layoutOrientation).controls)
        }
        if (playing) playSurface?.requestApplyInsets() else controllerOptions?.requestApplyInsets()
        updateInputReadiness()
        if (playing && controllerReady) acknowledgeProfile()
    }

    private fun emergencyRelease(result: (String) -> Unit) {
        setPlaying(false, notifyRelease = false)
        stopMotion()
        val request = ++releaseRequestId
        if (transport?.sendInput(ControllerInput.ConfirmedNeutral(request)) != true) {
            result("Windows did not confirm release. The controller is paused and the PC is unavailable.")
            return
        }
        releaseConfirmation = result
        motionHandler.postDelayed({
            if (request == releaseRequestId) finishEmergencyRelease("Windows did not confirm release. The controller is paused.")
        }, 10_000)
    }

    private fun finishEmergencyRelease(message: String) {
        val callback = releaseConfirmation ?: return
        releaseConfirmation = null
        callback(message)
    }

    private fun editFromPlay(profile: ControllerProfile) {
        val open = { draft: ControllerProfile, unsaved: Boolean ->
            editorOrigin = profile.id
            editorSessionProfile = profile
            showEditor(draft, unsaved)
        }
        if (profile.builtIn) editBuiltInController(this, profile.layoutFor(playLock(profile)
            ?: resources.configuration.layoutOrientation), open) else open(profile, false)
    }

    private fun browse(keepPausedSession: Boolean = false) {
        library?.let { librarySelection = playProfile?.id ?: it.selectedId; libraryScroll = it.scrollY }
        library = null
        connectScreen = null
        clearControllerScreen()
        if (!keepPausedSession) {
            editorOrigin = null
            editorSessionProfile = null
            syncTransport()
        }
        controllerWindow.immersive(false)
        orientController(null)
    }

    private fun mountDestination(next: Destination, body: View) {
        destination = next
        connections.visibility(foreground, next == Destination.CONNECT)
        val shell = navigationShell(next, body) { target ->
            when (target) {
                Destination.CONNECT -> showConnect()
                Destination.CONTROLLERS -> showProfiles()
                Destination.SENSORS -> showMotionScreen()
            }
        }
        controllerWindow.insetContent(shell, 12)
        setContentView(shell)
        shell.requestApplyInsets()
    }

    private fun showConnect() {
        browse()
        val recent = profiles.active
        val screen = ConnectScreen(this, connections, { grantStore.saved }, ::scanPairingCode, ::connectionDiagnostics, recent,
            profiles.hasPlayed) {
            playController(recent)
        }
        connectScreen = screen
        mountDestination(Destination.CONNECT, screen.view)
        screen.render()
    }

    private fun connectionDiagnostics() {
        val link = connections.status
        val elapsed = connections.connectedSince?.let { (SystemClock.elapsedRealtime() - it) / 1000 }
        information("Connection diagnostics", listOfNotNull(
            link.message,
            connections.endpoint?.let { "Receiver $it" },
            if (connections.computer != null && link.phase == LinkPhase.CONNECTED) "Authentication verified" else null,
            elapsed?.let { "Session duration $it s" },
            link.rttMs?.let { "Network round-trip time $it ms" },
            link.retry.takeIf { it > 0 }?.let { "Reconnect attempt $it" },
            connections.lastDisconnect?.let { "Last interruption — $it" },
            if (playProfile == null) "No controller profile active"
                else if (controllerReady) "Profile synchronized" else "Profile awaiting synchronization",
            "Pending button and pointer reports ${transport?.queuedReports ?: 0}",
            "Input queue overflows ${transport?.queueOverflows ?: 0}",
        ).joinToString("\n"))
    }

    @Suppress("DEPRECATION")
    private fun scanPairingCode() {
        startActivityForResult(Intent(this, PairingScannerActivity::class.java), SCAN_PAIRING_CODE)
    }

    private fun requestBluetoothPermissions(discovery: Boolean, result: (Boolean) -> Unit) {
        val missing = bluetoothPermissions(discovery).filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        when {
            missing.isEmpty() -> result(true)
            bluetoothPermission != null || isFinishing -> result(false)
            else -> {
                bluetoothPermission = result
                requestPermissions(missing.toTypedArray(), BLUETOOTH_PERMISSION)
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == BLUETOOTH_PERMISSION) {
            val complete = bluetoothPermission
            bluetoothPermission = null
            complete?.invoke(grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED })
        }
    }

    private fun showProfiles() {
        browse()
        editorOrigin = null
        val screen = ControllerProfiles(this, profiles, { playController(it) },
            ::showEditor, ::importProfile, ::exportProfile, ::recoverProfiles, librarySelection, libraryScroll)
        library = screen
        mountDestination(Destination.CONTROLLERS, screen.view)
    }

    private fun showEditor(profile: ControllerProfile, unsaved: Boolean) {
        browse(keepPausedSession = editorOrigin != null)
        val screen = ControllerEditor(this, profile, supportedKeys, profiles::save,
            { playController(profiles.find(it.id) ?: it) }, {
                val original = editorOrigin?.let(profiles::find)
                val previous = editorSessionProfile
                val origin = editorSessionProfile?.takeIf { it.builtIn } ?: original
                editorOrigin = null
                editorSessionProfile = null
                if (origin == null) {
                    if (unsaved && profiles.find(profile.id) != null) librarySelection = profile.id
                    showProfiles()
                } else {
                    if (previous != origin && (origin.hasGyroscopes || origin.hybrid?.hybrid == true || origin.requiresHybridTouchLook ||
                        outputMode == OutputMode.HYBRID || previous?.motion != origin.motion ||
                        origin.controls.none { control -> control.style.visible && control.bindings.values.any { it.supports(outputMode) } })) {
                        outputMode = preferredOutput(origin)
                    }
                    showControllerScreen(origin, playOrientation, false)
                }
            }, ::orientController, controllerWindow, unsaved,
            { profiles.profiles }, profiles.find(profile.id), { connections.connector }, ::setGyroscopePreview,
            ::setTiltPreview)
        editor = screen
        workspace = Workspace.EDIT
        mountController(screen.view, profile.lockedOrientation)
        syncTransport()
    }

    private fun mountController(view: View, orientation: ProfileOrientation? = null) {
        connectScreen = null
        connections.visibility(foreground, false)
        setContentView(view)
        view.requestApplyInsets()
        controllerWindow.immersive(playing || editor != null)
        orientController(orientation)
    }

    private fun orientController(orientation: ProfileOrientation?) {
        requestedOrientation = when (orientation) {
            ProfileOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ProfileOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            null -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
    }

    private fun clearControllerScreen() {
        controllerPad?.releaseAll()
        controllerPad?.setReady(false)
        stopMotion()
        controllerReady = false
        controllerPad = null
        controllerStatus = null
        controllerRetry = null
        controllerOptions = null
        playStatus = null
        playSurface = null
        processors = emptyList()
        gyroscopes = emptyMap()
        universalPanel = null
        tiltPreview = null
        setGyroscopePreview(null)
        motionPanel = null
        legacyTilt = false
        editor = null
        playProfile = null
        selectOnAcknowledgement = false
        setPlaying(false)
    }

    private fun showMotionScreen() {
        browse()
        (motionScreen.parent as? android.view.ViewGroup)?.removeView(motionScreen)
        mountDestination(Destination.SENSORS, ScrollView(this).apply { addView(motionScreen) })
    }

    private fun importProfile() {
        openDocument(IMPORT_PROFILE, Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        })
    }

    private fun exportProfile(profile: ControllerProfile, bundle: Boolean) {
        pendingExport = profile.id
        val title = profile.name.replace(Regex("[^a-zA-Z0-9 _.-]"), "_")
        exportDocument(if (bundle) EXPORT_BUNDLE else EXPORT_PROFILE, title + if (bundle) ".bundle.json" else ".json")
    }

    private fun exportDocument(request: Int, title: String) {
        openDocument(request, Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, title)
        })
    }

    private fun recoverProfiles() {
        val error = profiles.loadError ?: return
        android.app.AlertDialog.Builder(this).setTitle("Saved profiles could not be loaded")
            .setMessage("$error\n\nYou can export the original data or start a new library. Starting a new library keeps a backup on this phone.")
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Export backup") { _, _ -> exportDocument(EXPORT_RECOVERY, "compasslink-damaged-profiles.json") }
            .setPositiveButton("Reset library") { _, _ ->
                if (reportErrors { profiles.resetDamaged() }) showProfiles()
            }.show()
    }

    @Suppress("DEPRECATION")
    private fun openDocument(request: Int, intent: Intent) {
        try {
            startActivityForResult(intent, request)
        } catch (_: ActivityNotFoundException) {
            pendingExport = null
            showError("No Android document picker is available.")
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SCAN_PAIRING_CODE) {
            if (resultCode != RESULT_OK) return
            val contents = data?.getStringExtra(PairingScannerActivity.RESULT_CODE_TEXT) ?: return
            val invite = try {
                PairingInvite.parse(contents)
            } catch (error: IllegalArgumentException) {
                showError(error.message ?: "Invalid CompassLink QR code.")
                return
            } catch (_: org.json.JSONException) {
                showError("The QR code does not contain valid CompassLink pairing details.")
                return
            }
            connections.beginPairing(invite)
            return
        }
        val export = pendingExport
        if (requestCode == EXPORT_PROFILE || requestCode == EXPORT_BUNDLE) pendingExport = null
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        reportErrors {
            when (requestCode) {
                IMPORT_PROFILE -> {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBounded(MAX_PROFILE_BUNDLE_BYTES) }
                        ?: throw java.io.IOException("Could not open the selected profile")
                    val importedId = profiles.importDocument(bytes)
                    showProfiles()
                    library?.selectImported(importedId)
                }
                EXPORT_PROFILE, EXPORT_BUNDLE -> {
                    val profile = export?.let(profiles::find) ?: throw IllegalStateException("The saved profile could not be found")
                    val document = if (requestCode == EXPORT_BUNDLE) ProfileBundle.export(profile, profiles.profiles).encode(profileCodec)
                        else profileCodec.encode(profile)
                    val target = contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("The file could not be opened")
                    target.use { it.write(document.toString().toByteArray(Charsets.UTF_8)) }
                    android.widget.Toast.makeText(this, "Controller profile exported", android.widget.Toast.LENGTH_SHORT).show()
                }
                EXPORT_RECOVERY -> {
                    val target = contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("The file could not be opened")
                    target.use(profiles::exportDamaged)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("outputMode", outputMode.wire)
        outState.putString("exclusiveOutput", lastExclusiveOutput.wire)
        outState.putString("profileExport", pendingExport)
        outState.putBoolean("streaming", streaming)
        outState.putString("playProfile", playProfile?.id)
        (editorSessionProfile ?: playProfile?.takeIf { it.builtIn })?.let {
            outState.putString("sessionProfile", profileCodec.encode(it).toString())
        }
        outState.putString("playOrientation", playOrientation.name)
        outState.putString("destination", destination.name)
        outState.putString("editorOrigin", editorOrigin)
        outState.putString("librarySelection", library?.selectedId ?: librarySelection)
        outState.putInt("libraryScroll", library?.scrollY ?: libraryScroll)
        editor?.let {
            outState.putString("draft", profileCodec.encode(it.draft).toString())
            outState.putString("selectedControl", it.selection)
            outState.putBoolean("canvasOnly", it.canvasOnly)
            outState.putBoolean("editorClean", it.isClean)
        }
    }

    private fun startStream() {
        if (streaming) return
        streaming = true
        if (!syncSensorListener()) {
            streaming = false
            status.setText(R.string.sensor_registration_failed)
            return
        }
        samples = 0
        lastSensorPose = null
        sensorGauge.pose(null)
        streamedAt = 0
        toggle.setText(R.string.stop_streaming)
        syncTransport()
    }

    private fun stopStream(keepController: Boolean = true) {
        streaming = false
        lastSensorPose = null
        transport?.clearSamples()
        status.setText(R.string.streaming_stopped)
        sensorSummary.setText(R.string.sensor_ready)
        sensorGauge.pose(null)
        values.text = status.text
        toggle.setText(R.string.start_streaming)
        if (keepController) syncTransport()
    }

    private fun manageOrRetry() {
        if (connections.connector == null || connections.status.phase == LinkPhase.FAILED) showConnect()
        else syncTransport(force = true)
    }

    private fun syncTransport(force: Boolean = false) {
        val profile = playProfile ?: editorSessionProfile ?: editorOrigin?.let(profiles::find)
        val connector = connections.connector
        val descriptor = profile?.takeIf { connector != null }?.hybridDescriptor(outputMode, playOrientation)
        val keepLink = foreground && connector != null && (connector.network || streaming || descriptor != null)
        if (force || transportConnector !== connector || !keepLink) closeTransport()
        if (profile != null && descriptor == null)
            displayConnectionStatus(false, "Choose a PC in Connect to enable controller input.")
        if (!keepLink) {
            if (streaming && connector == null) status.setText(R.string.choose_pc_to_stream)
            if (connector != null && connections.legacy != null && foreground && !keepLink) {
                connections.report(LinkStatus(LinkPhase.DISCONNECTED, "Legacy ADB selected. Open Controllers or Sensors to start."), null)
            }
            syncSensorListener()
            updateKeepAwake()
            return
        }
        transport?.let { existing ->
            val changed = existing.switchProfile(descriptor)
            controllerReady = descriptor != null && existing.profileReady
            if (descriptor != null) {
                val message = when {
                    controllerReady -> "Connected · Profile synchronized"
                    changed && sensorLinkReady -> "Synchronizing the controller profile…"
                    else -> controllerMessage
                }
                displayConnectionStatus(controllerReady, message)
            }
            if (streaming) status.text = if (sensorLinkReady) "PC receiver connected" else connections.status.message
            updateInputReadiness()
            if (controllerReady) acknowledgeProfile()
            updateKeepAwake()
            return
        }
        connections.connecting()
        if (descriptor != null) displayConnectionStatus(false, "Connecting to the PC…")
        val grant = connections.legacy
        lateinit var session: ControllerTransport
        session = ControllerTransport(connector, descriptor, { link, endpoint ->
            runOnUiThread {
                if (transport === session) {
                    sensorLinkReady = link.phase == LinkPhase.CONNECTED
                    connections.report(link, endpoint)
                    if (streaming) status.text = if (sensorLinkReady) "PC receiver connected" else link.message
                }
            }
        }, { ready, message ->
            runOnUiThread {
                if (transport === session && ready == session.profileReady) {
                    val wasReady = controllerReady
                    controllerReady = ready
                    if (wasReady && !ready) {
                        stopMotion()
                        if (playing) setPlaying(false)
                    }
                    updateInputReadiness()
                    displayConnectionStatus(ready, message)
                    if (!ready) finishEmergencyRelease("Windows did not confirm release. $message")
                    if (ready) acknowledgeProfile()
                    updateKeepAwake()
                }
            }
        }, {
            runOnUiThread {
                if (transport === session && grant != null) grantStore.remember(grant)
            }
        }, {
            runOnUiThread {
                if (transport === session && grant != null) {
                    grantStore.forget(grant)
                    connections.disconnect()
                }
            }
        }, onNeutralConfirmed = { request ->
            runOnUiThread {
                if (transport === session && request == releaseRequestId)
                    finishEmergencyRelease("Windows confirmed that all inputs were released. The controller is paused.")
            }
        })
        transportConnector = connector
        transport = session
        session.start()
        syncSensorListener()
        if (streaming) status.setText(R.string.connecting_to_pc)
        updateKeepAwake()
    }

    private fun acknowledgeProfile() {
        val profile = playProfile ?: return
        if (!selectOnAcknowledgement || !playing) return
        selectOnAcknowledgement = false
        reportErrors { profiles.select(profile.id) }
        if (announceSwitch) Toast.makeText(this, profile.name, Toast.LENGTH_SHORT).show()
    }

    private fun displayConnectionStatus(ready: Boolean, message: String) {
        controllerMessage = message
        val link = when (connectionMode) {
            "usb" -> getString(R.string.usb_link)
            "wireless" -> getString(R.string.wireless_link)
            else -> null
        }
        controllerStatus?.text = if (link == null) message else getString(R.string.controller_link_status, link, message)
        playStatus?.apply {
            text = message
            val action = if (connections.connector == null || connections.status.phase == LinkPhase.FAILED)
                "Open Connect." else "Retry connection."
            contentDescription = if (ready) null else "$message $action"
            visibility = if (ready) View.GONE else View.VISIBLE
        }
        controllerRetry?.apply {
            text = when {
                ready -> "Reconnect"
                connections.connector == null || connections.status.phase == LinkPhase.FAILED -> "Open Connect"
                else -> "Retry"
            }
            visibility = View.VISIBLE
        }
    }

    private fun closeTransport() {
        val session = transport
        finishEmergencyRelease("Windows did not confirm release. The PC connection closed.")
        stopMotion()
        controllerReady = false
        sensorLinkReady = false
        transport = null
        transportConnector = null
        controllerPad?.setReady(false)
        session?.close()
    }

    private fun updateKeepAwake() {
        if (streaming || (controllerPad != null && transport != null)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun syncSensorListener(): Boolean {
        val current = foreground && focused
        val controls = current && playing && controllerReady && inputLayoutReady()
        val active = controls && (motion != null || gyroscopes.isNotEmpty())
        if (!active && motionActive) stopMotion()
        if (active && !motionActive) motionStartsAt = SystemClock.elapsedRealtimeNanos() + 300_000_000L
        motionActive = active
        val preview = gyroPreview.takeIf { foreground }
        val sources = if (active) gyroscopes.values else emptyList()
        sensors.configure(foreground && streaming, controls && motion != null,
            controls && legacyTilt || foreground && tiltPreview != null,
            preview?.settings?.source == MotionSource.ORIENTATION || sources.any { it.settings.source == MotionSource.ORIENTATION },
            preview?.settings?.source == MotionSource.GYROSCOPE || sources.any { it.settings.source == MotionSource.GYROSCOPE })
        motionHandler.removeCallbacks(motionTick)
        if (foreground && (sensors.active || active || preview != null)) motionHandler.post(motionTick)
        return sensors.absolute != null
    }

    private fun setGyroscopePreview(processor: GyroscopeProcessor?) {
        gyroPreview?.stop()
        gyroPreview = processor
        if (::sensors.isInitialized) syncSensorListener()
    }

    private fun setTiltPreview(preview: TiltPreview?) {
        tiltPreview = preview
        legacyAt = 0L
        syncSensorListener()
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayRotation() = controllerPad?.display?.rotation ?: windowManager.defaultDisplay.rotation

    private fun inputLayoutReady(): Boolean {
        val lock = playProfile?.let(::playLock)
        return controllerPad?.width?.let { it > 0 } == true &&
            (lock == null || lock == resources.configuration.layoutOrientation)
    }

    private fun updateInputReadiness() {
        controllerPad?.setReady(controllerReady && playing && foreground && focused && inputLayoutReady())
        if (::sensors.isInitialized) syncSensorListener()
    }

    private fun stopMotion() {
        processors.forEach { it.stop() }
        gyroscopes.values.forEach { it.stop() }
        transport?.freshMotion = emptyList()
        motionActive = false
        legacyAt = 0
        motionRotation = null
    }

    private fun updateSensorHealth(now: Long) {
        val source = sensors.absolute
        val at = sensors.timestamp(source)
        val fresh = freshMotion(at, now)
        if (at > 0) lastSensorPose = source?.let(sensors::pose)
        sensorGauge.pose(lastSensorPose, lastKnown = !fresh)
        val ageMs = (now - at).coerceAtLeast(0) / 1_000_000
        val health = when {
            source == null -> "Orientation sensor unavailable"
            at <= 0 -> "Waiting for first orientation sample"
            !fresh -> "Stale · Last known orientation ($ageMs ms old)"
            else -> if (sensorLinkReady) "Live · $ageMs ms old" else "Phone sensor live · PC disconnected"
        }
        val rate = sensors.rate(source, now)?.let { "%.0f Hz".format(it) }
        sensorSummary.text = listOfNotNull(sensors.label(source), rate,
            when (source) {
                MotionSensor.GAME -> "Relative heading"
                MotionSensor.ROTATION -> "Magnetic heading"
                else -> null
            }, health).joinToString(" · ")
        values.text = lastSensorPose?.let {
            String.format(Locale.US, "%s\nSamples sent: %d\nQuaternion x y z w\n%.3f  %.3f  %.3f  %.3f",
                health, samples, it.x, it.y, it.z, it.w)
        } ?: health
    }

    @Suppress("DEPRECATION")
    private fun tickMotion() {
        if (!foreground) return
        val now = SystemClock.elapsedRealtimeNanos()
        val session = transport
        val activeProcessors = processors.takeIf { motionActive }.orEmpty()
        val processor = activeProcessors.firstOrNull()
        val rotation = currentDisplayRotation()
        val previousRotation = motionRotation
        if (previousRotation != null && previousRotation != rotation && controllerReady && playing) {
            controllerPad?.releaseAll()
            stopMotion()
            syncSensorListener()
            return
        }
        motionRotation = rotation
        val universal = gyroscopes.takeIf { motionActive && now >= motionStartsAt }.orEmpty()
        val preview = gyroPreview
        sensors.universalOrientation?.let { source ->
            val timestamp = sensors.timestamp(source)
            if (freshMotion(timestamp, now)) sensors.pose(source)?.let { pose ->
                val reference = sensors.universalReference
                for (processor in universal.values) processor.orientation(pose, timestamp, rotation, reference)
                preview?.orientation(pose, timestamp, rotation, reference)
            }
        }
        universal.values.forEach { it.tick(now) }
        preview?.tick(now, send = false)
        if (gyroscopes.isNotEmpty() && playing && now - lastUniversalPanelAt >= 100_000_000L) {
            controllerPad?.invalidate()
            universalPanel?.update(now)
            lastUniversalPanelAt = now
        }
        val selected = sensors.gameplay
        val time = sensors.timestamp(selected)
        val process = activeProcessors.takeIf { now >= motionStartsAt }.orEmpty()
        val newTilt = (tiltPreview != null || playing && legacyTilt && controllerReady) && time > legacyAt
        if (selected != null && freshMotion(time, now) && (process.isNotEmpty() || newTilt)) {
            sensors.pose(selected)?.let { pose ->
                process.forEach { it.orientation(pose, time, rotation) }
                if (newTilt) {
                    legacyAt = time
                    tiltPreview?.sample(pose, rotation) ?: controllerPad?.updateTilt(pose, rotation)
                }
            }
        }
        if (process.isNotEmpty()) {
            process.forEach { it.expire(now) }
            session?.freshMotion = process.filter { it.fresh(now) }.map { it.id }
        }

        val absoluteAt = sensors.timestamp(sensors.absolute)
        val newStreamSample = streaming && freshMotion(absoluteAt, now) && absoluteAt > streamedAt
        if (session != null && (newStreamSample || processor != null && now - telemeteredAt >= 40_000_000L)) {
            val sample = sensors.telemetry(now, activeProcessors, connectionMode, includePose = streaming)
            session.send(sample)
            telemeteredAt = now
            if (newStreamSample) {
                streamedAt = absoluteAt
                samples++
            }
        }
        if (motionPanel != null && playing && now - lastPanelTimestamp >= 200_000_000L) {
            motionPanel?.update(processor?.relative != null, processor?.fresh(now) == true,
                selected != null || sensors.available(MotionSensor.GAME) || sensors.available(MotionSensor.ROTATION),
                sensors.available(MotionSensor.GYRO), gyro?.gyroEnabled == true,
                processor?.output ?: LayoutPoint(0.0, 0.0), activeProcessors.joinToString("\n") { it.summary(now) })
            lastPanelTimestamp = now
        }
        if (sensors.active || motionActive || gyroPreview != null) motionHandler.postDelayed(motionTick, 16L)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        motionHandler.post(sensorUiTick)
        connections.visibility(true, workspace == Workspace.BROWSE && destination == Destination.CONNECT)
        syncTransport()
        updateInputReadiness()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focused = hasFocus
        if (!hasFocus) {
            controllerPad?.releaseAll()
            if (playing && controllerReady) setPlaying(false)
            editor?.cancelDrag()
        } else controllerWindow.immersive(playing || editor != null)
        if (::sensors.isInitialized) updateInputReadiness()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        editor?.cancelDrag()
        library?.refreshOrientation()
        controllerPad?.releaseAll()
        controllerPad?.setReady(false)
        playProfile?.takeIf { playLock(it) == null }?.let {
            controllerPad?.render(it.layoutFor(newConfig.layoutOrientation).controls)
        }
        stopMotion()
        updateInputReadiness()
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && !event.isCanceled) {
            if (navigateBack()) return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun navigateBack(): Boolean {
        when (workspace) {
            Workspace.EDIT -> editor?.requestBack()
            Workspace.PLAY -> if (universalPanel?.dismissChoices() != true) setPlaying(false)
            Workspace.PAUSED -> showProfiles()
            Workspace.BROWSE -> if (destination != Destination.CONNECT) showConnect() else return connections.cancelPairing()
        }
        return true
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!navigateBack()) super.onBackPressed()
    }

    override fun onPause() {
        foreground = false
        tiltPreview?.reset()
        gyroPreview?.stop()
        connections.visibility(false, workspace == Workspace.BROWSE && destination == Destination.CONNECT)
        motionHandler.removeCallbacks(sensorUiTick)
        if (playing) setPlaying(false)
        if (streaming) {
            stopStream(keepController = false)
            status.setText(R.string.stream_interrupted)
        }
        closeTransport()
        syncSensorListener()
        updateKeepAwake()
        super.onPause()
    }

    override fun onDestroy() {
        connections.cancelPairing()
        closeTransport()
        motionHandler.removeCallbacks(motionTick)
        super.onDestroy()
    }

    private companion object {
        const val IMPORT_PROFILE = 21
        const val EXPORT_PROFILE = 22
        const val EXPORT_BUNDLE = 23
        const val EXPORT_RECOVERY = 24
        const val SCAN_PAIRING_CODE = 25
        const val BLUETOOTH_PERMISSION = 26
        val exclusiveModes = listOf(OutputMode.KEYBOARD, OutputMode.GAMEPAD)
    }
}

