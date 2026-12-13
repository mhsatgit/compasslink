package com.compasslink3d

import org.json.JSONArray
import org.json.JSONObject

internal val GYRO_AXES = listOf(MotionAxis.PITCH, MotionAxis.YAW, MotionAxis.ROLL)
internal const val MAX_GYRO_ROUTES_PER_DIRECTION = 4
internal const val MAX_GYRO_CONTROLS = 8
internal enum class GyroCurve { LINEAR, QUADRATIC, CUBIC }

internal enum class GyroOutput(val title: String, val bindingType: BindingType, val targets: List<String>) {
    KEY("Keyboard key", BindingType.KEYBOARD, emptyList()),
    BUTTON("Mouse button", BindingType.MOUSE_BUTTON, MOUSE_BUTTONS),
    MOUSE("Mouse movement", BindingType.POINTER, listOf("X", "Y")),
    WHEEL("Mouse wheel", BindingType.WHEEL, listOf("VERTICAL")),
    XBOX_BUTTON("Xbox button or D-pad", BindingType.GAMEPAD, GAMEPAD_BUTTONS),
    XBOX_AXIS("Xbox axis", BindingType.GAMEPAD_AXIS, listOf(
        "LEFT_X", "LEFT_Y", "RIGHT_X", "RIGHT_Y", "LEFT_TRIGGER", "RIGHT_TRIGGER",
    ));

    val gamepad get() = this == XBOX_BUTTON || this == XBOX_AXIS
}

internal data class GyroRoute(val binding: Binding, val sign: Int = 1) {
    val output get() = GyroOutput.entries.first { it.bindingType == binding.type }
    val reversible get() = output in listOf(GyroOutput.MOUSE, GyroOutput.WHEEL) ||
        output == GyroOutput.XBOX_AXIS && binding.target !in GAMEPAD_TRIGGERS
    val description get() = when (output) {
        GyroOutput.MOUSE -> "Mouse " + if (binding.target == "X") {
            if (sign > 0) "right" else "left"
        } else if (sign > 0) "down" else "up"
        GyroOutput.XBOX_AXIS -> "${output.title} · ${binding.target.replace('_', ' ')}${if (reversible) " · ${if (sign == 1) "+" else "−"}" else ""}"
        GyroOutput.WHEEL -> if (sign == 1) "Scroll up" else "Scroll down"
        else -> binding.description
    }

    fun encode() = JSONObject().put("binding", binding.encode().apply {
        if (output == GyroOutput.MOUSE) put("target", binding.target)
    }).put("sign", sign)

    companion object {
        fun decode(data: JSONObject, keys: Set<String>): GyroRoute {
            data.fields("binding", "sign")
            val binding = data.getJSONObject("binding")
            val type = BindingType.valueOf(binding.strictString("type"))
            val output = GyroOutput.entries.first { it.bindingType == type }
            val target = when (type) {
                BindingType.KEYBOARD -> binding.strictString("key").also { require(it in keys) { "Unsupported key" } }
                BindingType.MOUSE_BUTTON -> binding.strictString("button")
                BindingType.WHEEL -> "VERTICAL"
                else -> binding.strictString("target")
            }
            val modifiers = if (type == BindingType.KEYBOARD) {
                binding.fields("type", "key", "modifiers")
                val list = binding.getJSONArray("modifiers")
                List(list.length()) { list.get(it) as? String ?: throw IllegalArgumentException("Invalid modifier") }.also { values ->
                    require(values.size <= 3 && values.distinct() == values && values.all { it in MODIFIERS && it != target })
                }.sortedBy(MODIFIERS::indexOf)
            } else {
                when (type) {
                    BindingType.MOUSE_BUTTON -> binding.fields("type", "button")
                    BindingType.WHEEL -> binding.fields("type")
                    else -> binding.fields("type", "target")
                }
                require(target in output.targets) { "Unsupported motion target" }
                emptyList()
            }
            val sign = data.finite("sign", -1.0, 1.0)
            require(sign == 1.0 || sign == -1.0)
            return GyroRoute(Binding(type, target, modifiers), sign.toInt()).also { require(it.reversible || it.sign == 1) }
        }
    }
}

internal data class GyroAxisSettings(
    val enabled: Boolean = true,
    val inverted: Boolean = false,
    val sensitivity: Double = 1.0,
    val deadZone: Double = 0.0,
    val smoothingMs: Double = 0.0,
    val maximum: Double = 1.0,
    val range: Double = 45.0,
    val rate: Double = 360.0,
    val offset: Double = 0.0,
    val curve: GyroCurve = GyroCurve.LINEAR,
    val engage: Double = .5,
    val release: Double = .35,
    val positive: List<GyroRoute> = emptyList(),
    val negative: List<GyroRoute> = emptyList(),
) {
    fun routes(positiveDirection: Boolean) = if (positiveDirection) positive else negative

    fun encode() = JSONObject().put("enabled", enabled).put("inverted", inverted).put("sensitivity", sensitivity)
        .put("deadZone", deadZone).put("smoothingMs", smoothingMs).put("maximum", maximum)
        .put("range", range).put("rate", rate).put("offset", offset).put("curve", curve.name)
        .put("engage", engage).put("release", release)
        .put("positive", JSONArray(positive.map(GyroRoute::encode))).put("negative", JSONArray(negative.map(GyroRoute::encode)))

    companion object {
        fun decode(data: JSONObject, keys: Set<String>): GyroAxisSettings {
            data.fields("enabled", "inverted", "sensitivity", "deadZone", "smoothingMs", "maximum", "range", "rate",
                "offset", "curve", "engage", "release", "positive", "negative")
            fun routes(name: String): List<GyroRoute> {
                val array = data.getJSONArray(name)
                require(array.length() <= MAX_GYRO_ROUTES_PER_DIRECTION)
                return List(array.length()) { GyroRoute.decode(array.getJSONObject(it), keys) }.also {
                    require(it.distinct() == it) { "Duplicate motion mapping" }
                }
            }
            val engage = data.finite("engage", .01, 1.0)
            val release = data.finite("release", 0.0, engage)
            require(release < engage) { "Release threshold must be below activation threshold" }
            return GyroAxisSettings(
                data.strictFlag("enabled"), data.strictFlag("inverted"), data.finite("sensitivity", .01, 8.0),
                data.finite("deadZone", 0.0, .95), data.finite("smoothingMs", 0.0, 500.0),
                data.finite("maximum", .01, 1.0), data.finite("range", 1.0, 180.0),
                data.finite("rate", 1.0, 2000.0), data.finite("offset", -180.0, 180.0),
                GyroCurve.valueOf(data.strictString("curve")), engage, release, routes("positive"), routes("negative"),
            )
        }
    }
}

internal data class GyroscopeSettings(
    val activation: GyroEnable = GyroEnable.HOLD,
    val source: MotionSource = MotionSource.ORIENTATION,
    val showIndicator: Boolean = true,
    val countdown: Boolean = false,
    val axes: List<GyroAxisSettings> = List(3) { GyroAxisSettings() },
    val neutral: MotionQuaternion? = null,
    val bias: MotionVector = MotionVector(0.0, 0.0, 0.0),
    val minimumDegrees: Double = 0.0,
) {
    val routes get() = axes.filter { it.enabled }.flatMap { it.positive + it.negative }

    fun encode() = JSONObject().put("activation", activation.name).put("source", source.name)
        .put("showIndicator", showIndicator).put("countdown", countdown)
        .put("minimumDegrees", minimumDegrees)
        .put("axes", JSONArray(axes.map(GyroAxisSettings::encode)))
        .put("bias", JSONArray(listOf(bias.x, bias.y, bias.z)))
        .put("neutral", neutral?.let { JSONArray(listOf(it.x, it.y, it.z, it.w)) } ?: JSONObject.NULL)

    fun descriptor(control: LayoutControl) = JSONObject().put("id", control.id).put("label", control.displayName)
        .put("source", source.name).put("axes", JSONArray(axes.map { axis ->
            JSONObject().put("engage", axis.engage).put("release", axis.release)
                .put("positive", JSONArray(if (axis.enabled) axis.positive.map(GyroRoute::encode) else emptyList<Any>()))
                .put("negative", JSONArray(if (axis.enabled) axis.negative.map(GyroRoute::encode) else emptyList<Any>()))
        }))

    companion object {
        fun mouseLook(): GyroscopeSettings {
            fun pointer(direction: String): GyroAxisSettings {
                val route = GyroRoute(Binding(BindingType.POINTER, direction), -1)
                // At full rate Windows emits 1,200 counts/s. Keep small corrections linear.
                return GyroAxisSettings(rate = 180.0, deadZone = .0075, smoothingMs = 14.0,
                    positive = listOf(route), negative = listOf(route.copy(sign = 1)))
            }
            return GyroscopeSettings(activation = GyroEnable.TOGGLE, source = MotionSource.GYROSCOPE,
                minimumDegrees = 1.5, axes = listOf(pointer("Y"), pointer("X"), GyroAxisSettings(enabled = false)))
        }

        fun decode(data: JSONObject, keys: Set<String>): GyroscopeSettings {
            val original = arrayOf("activation", "source", "showIndicator", "countdown", "axes", "bias", "neutral")
            if (data.has("minimumDegrees")) data.fields(*original, "minimumDegrees") else data.fields(*original)
            val axes = data.getJSONArray("axes")
            require(axes.length() == GYRO_AXES.size)
            val bias = data.getJSONArray("bias").components(3, .25)
            val neutral = if (data.isNull("neutral")) null else data.getJSONArray("neutral").components(4, 1.0).let {
                val normSquared = it.sumOf { value -> value * value }
                require(normSquared in .999..1.001) { "Invalid neutral orientation" }
                MotionQuaternion(it[0], it[1], it[2], it[3])
            }
            return GyroscopeSettings(
                GyroEnable.valueOf(data.strictString("activation")), MotionSource.valueOf(data.strictString("source")),
                data.strictFlag("showIndicator"), data.strictFlag("countdown"),
                List(axes.length()) { GyroAxisSettings.decode(axes.getJSONObject(it), keys) },
                neutral, MotionVector(bias[0], bias[1], bias[2]),
                if (data.has("minimumDegrees")) data.finite("minimumDegrees", 0.0, 30.0) else 1.5,
            )
        }
    }
}

private fun JSONObject.fields(vararg expected: String) {
    require(length() == expected.size && expected.all(::has)) { "Invalid gyroscope fields" }
}

private fun JSONObject.strictFlag(key: String) = get(key) as? Boolean ?: throw IllegalArgumentException("Invalid $key")
private fun JSONObject.strictString(key: String) = get(key) as? String ?: throw IllegalArgumentException("Invalid $key")

private fun JSONObject.finite(key: String, min: Double, max: Double): Double {
    val value = (get(key) as? Number)?.toDouble()
    require(value != null && value.isFinite() && value in min..max) { "Invalid $key" }
    return value
}

private fun JSONArray.components(size: Int, limit: Double): DoubleArray {
    require(length() == size)
    return DoubleArray(size) {
        val value = (get(it) as? Number)?.toDouble()
        require(value != null && value.isFinite() && value in -limit..limit)
        value
    }
}
