package com.twinframe.dualcam.core.reframe

import kotlin.math.exp

/**
 * Moves the crop window after a subject like a camera operator: small subject movements are ignored,
 * larger ones are followed by a critically damped spring, which never overshoots.
 */
class WindowFollower {
    private val horizontal = Axis()
    private val vertical = Axis()

    fun reset(center: CropCenter) {
        horizontal.reset(center.x)
        vertical.reset(center.y)
    }

    /** Advances by [dtSeconds] towards [target]. A null target lets the window coast to a stop. */
    fun step(target: CropCenter?, size: CropSize, dtSeconds: Float): CropCenter {
        val dt = dtSeconds.coerceIn(0f, 0.1f)
        val wanted = target?.let { FrameGeometry.clamp(it, size) }
        val moved = CropCenter(
            horizontal.step(wanted?.x, size.width, dt),
            vertical.step(wanted?.y, size.height, dt),
        )
        val clamped = FrameGeometry.clamp(moved, size)
        if (clamped.x != moved.x) horizontal.reset(clamped.x)
        if (clamped.y != moved.y) vertical.reset(clamped.y)
        return clamped
    }

    private class Axis {
        private var position = 0.5f
        private var velocity = 0f
        private var goal = 0.5f

        fun reset(value: Float) {
            position = value
            goal = value
            velocity = 0f
        }

        fun step(target: Float?, extent: Float, dt: Float): Float {
            if (target != null) {
                val slack = extent * DEAD_ZONE
                goal = goal.coerceIn(target - slack, target + slack)
            }
            // Exact solution of a critically damped spring, so it is stable at any frame rate.
            val decay = exp(-STIFFNESS * dt)
            val offset = position - goal
            val drift = (velocity + STIFFNESS * offset) * dt
            position = goal + (offset + drift) * decay
            velocity = (velocity - STIFFNESS * drift) * decay
            return position
        }
    }

    private companion object {
        const val DEAD_ZONE = 0.03f
        const val STIFFNESS = 8f
    }
}
