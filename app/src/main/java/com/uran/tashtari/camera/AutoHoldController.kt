package com.uran.tashtari.camera

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Turns the tracked cap offset (ex, ey in -1..1) into small roll/pitch stick units.
 * Output is ADDED to the pilot's stick. Throttle and yaw are never touched.
 * Stick scale: 20 units = 10 degrees, so maxUnits = 8 is about 4 degrees.
 *
 * Signs assume: camera points down, image top = drone front.
 *  cap right in image  -> roll  +  (fly right)
 *  cap above in image  -> pitch +  (fly forward)   (ey is negative when the cap is above center)
 * Verify with props OFF and flip rollSign / pitchSign / swapAxes if needed.
 */
class AutoHoldController(
    private val kp: Float = 10f,                 // stick units per 1.0 of normalized offset
    private val kd: Float = 1.5f,                // damping, units per (offset/second)
    private val deadband: Float = 0.06f,
    private val maxUnits: Float = 8f,
    private val maxSlewUnitsPerSec: Float = 12f, // how fast the output may change
    private val maxAgeMs: Long = 250L,
    private val rollSign: Float = 1f,
    private val pitchSign: Float = -1f,
    private val swapAxes: Boolean = false
) {
    data class Output(val roll: Int, val pitch: Int)

    private var havePrev = false
    private var prevX = 0f
    private var prevY = 0f
    private var prevMs = 0L
    private var outRoll = 0f
    private var outPitch = 0f

    fun reset() {
        havePrev = false
        outRoll = 0f
        outPitch = 0f
    }

    /** Call once per NEW processed frame. Anything but a fresh TARGET returns zero (level). */
    fun update(track: TrackOutput, nowMs: Long): Output {
        if (track.state != TrackState.TARGET || !track.ex.isFinite() || !track.ey.isFinite() ||
            track.ageMs > maxAgeMs
        ) {
            reset()
            return Output(0, 0)
        }

        val x = if (swapAxes) track.ey else track.ex
        val y = if (swapAxes) track.ex else track.ey
        val dt = if (havePrev) ((nowMs - prevMs) / 1000f).coerceIn(0.02f, 0.5f) else 0f
        val dx = if (havePrev) (x - prevX) / dt else 0f
        val dy = if (havePrev) (y - prevY) / dt else 0f
        havePrev = true
        prevX = x
        prevY = y
        prevMs = nowMs

        val targetRoll = rollSign * (kp * dead(x) + kd * dx)
        val targetPitch = pitchSign * (kp * dead(y) + kd * dy)

        val step = maxSlewUnitsPerSec * dt
        outRoll = (outRoll + (targetRoll - outRoll).coerceIn(-step, step)).coerceIn(-maxUnits, maxUnits)
        outPitch = (outPitch + (targetPitch - outPitch).coerceIn(-step, step)).coerceIn(-maxUnits, maxUnits)
        return Output(outRoll.roundToInt(), outPitch.roundToInt())
    }

    private fun dead(v: Float): Float =
        if (abs(v) < deadband) 0f else v - sign(v) * deadband
}
