package com.compasslink3d

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal data class LayoutPoint(val x: Double, val y: Double) {
    operator fun plus(other: LayoutPoint) = LayoutPoint(x + other.x, y + other.y)
    operator fun minus(other: LayoutPoint) = LayoutPoint(x - other.x, y - other.y)
    operator fun times(scale: Double) = LayoutPoint(x * scale, y * scale)
    val length: Double get() = hypot(x, y)
    val angle: Double get() = atan2(y, x) * 180.0 / PI
}

internal data class ControlBox(val center: LayoutPoint, val width: Double, val height: Double, val rotation: Double) {
    private val cosine = cos(rotation * PI / 180)
    private val sine = sin(rotation * PI / 180)
    val halfX = abs(width * cosine) / 2 + abs(height * sine) / 2
    val halfY = abs(width * sine) / 2 + abs(height * cosine) / 2

    fun local(point: LayoutPoint): LayoutPoint {
        val x = point.x - center.x
        val y = point.y - center.y
        return LayoutPoint(x * cosine + y * sine, y * cosine - x * sine)
    }

    fun world(local: LayoutPoint) = center + LayoutPoint(local.x * cosine - local.y * sine, local.x * sine + local.y * cosine)

    fun overlaps(other: ControlBox) =
        abs(center.x - other.center.x) < halfX + other.halfX &&
            abs(center.y - other.center.y) < halfY + other.halfY

    fun contains(point: LayoutPoint, round: Boolean, radius: Double = 0.0): Boolean {
        val dx = point.x - center.x
        val dy = point.y - center.y
        if (round) return dx * dx + dy * dy <= width * width / 4
        if (abs(dx) > halfX || abs(dy) > halfY) return false
        val x = abs(dx * cosine + dy * sine)
        val y = abs(dy * cosine - dx * sine)
        if (x > width / 2 || y > height / 2) return false
        if (radius == 0.0) return true
        val rx = maxOf(x - width / 2 + radius, 0.0)
        val ry = maxOf(y - height / 2 + radius, 0.0)
        return rx * rx + ry * ry <= radius * radius
    }
}

internal class ControllerViewport(val width: Int, val height: Int, private val minimumTargetPx: Double) {
    fun modeSwitch(box: ControlBox, density: Double, reserved: List<ControlBox>, placed: List<ControlBox> = emptyList()): ControlBox? {
        val w = 56 * density
        val h = 36 * density
        if (width < w || height < h) return null
        val right = box.width * .43
        val top = box.height / 2 + h * .16
        // Preserve the usual corner, then check the other edges for densely packed controls.
        val side = box.width / 2 + w * .16
        val candidates = listOf(
            LayoutPoint(right, -top), LayoutPoint(-right, top), LayoutPoint(-right, -top), LayoutPoint(right, top),
            LayoutPoint(0.0, -top), LayoutPoint(0.0, top), LayoutPoint(side, 0.0), LayoutPoint(-side, 0.0),
        ).map { corner ->
            val anchor = box.world(corner)
            ControlBox(LayoutPoint(anchor.x.coerceIn(w / 2, width - w / 2),
                anchor.y.coerceIn(h / 2, height - h / 2)), w, h, 0.0)
        }.filterNot { it.contains(box.center, false) }
        return candidates.firstOrNull { target ->
            reserved.none { target.overlaps(it) || target.contains(it.center, false) } &&
                placed.none { target.overlaps(it) }
        }
    }

    fun box(control: LayoutControl): ControlBox {
        val geometry = control.geometry
        var w = (geometry.width * width).coerceIn(minOf(minimumTargetPx, width.toDouble()), width.toDouble())
        var h = (geometry.height * height).coerceIn(minOf(minimumTargetPx, height.toDouble()), height.toDouble())
        if (control.round) {
            w = minOf(w, h)
            h = w
        }
        val center = LayoutPoint(geometry.x * width, geometry.y * height)
        val unbounded = ControlBox(center, w, h, geometry.rotation)
        val extentX = if (control.round) w / 2 else unbounded.halfX
        val extentY = if (control.round) h / 2 else unbounded.halfY
        val fit = minOf(1.0, width / (2 * extentX), height / (2 * extentY))
        val padX = (extentX * fit).coerceAtMost(width / 2.0)
        val padY = (extentY * fit).coerceAtMost(height / 2.0)
        return ControlBox(LayoutPoint(center.x.coerceIn(padX, width - padX), center.y.coerceIn(padY, height - padY)),
            w * fit, h * fit, geometry.rotation)
    }

    /** Saves the visible, clamped placement in the same unit space as the profile. */
    fun clamp(control: LayoutControl): LayoutControl {
        val box = box(control)
        return control.copy(geometry = ControlGeometry(
            box.center.x / width, box.center.y / height, (box.width / width).coerceAtLeast(.01),
            (box.height / height).coerceAtLeast(.01), box.rotation,
        ))
    }
}

/** Moves a floating action by the shortest available distance from its preferred position. */
internal fun floatingActionPosition(
    preferred: LayoutPoint,
    travel: LayoutPoint,
    size: Double,
    obstacles: List<ControlBox>,
): LayoutPoint {
    val x = preferred.x.coerceIn(0.0, travel.x)
    val y = preferred.y.coerceIn(0.0, travel.y)
    val clamped = LayoutPoint(x, y)
    val columns = listOf(x, 0.0, travel.x) + obstacles.flatMap {
        listOf(it.center.x - it.halfX - size, it.center.x + it.halfX)
    }.filter { it in 0.0..travel.x }
    val rows = listOf(y, 0.0, travel.y) + obstacles.flatMap {
        listOf(it.center.y - it.halfY - size, it.center.y + it.halfY)
    }.filter { it in 0.0..travel.y }
    val radius = LayoutPoint(size / 2, size / 2)
    return columns.flatMap { left -> rows.map { top -> LayoutPoint(left, top) } }
        .filter { point -> obstacles.none { ControlBox(point + radius, size, size, 0.0).overlaps(it) } }
        .minByOrNull { (it - clamped).length } ?: clamped
}

internal fun wrapDegrees(degrees: Double) = ((degrees + 180) % 360 + 360) % 360 - 180
