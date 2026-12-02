package com.example.locationlab

import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

data class SatInfo(
    val svid: Int,
    val constellation: Int,
    val azimuth: Float,
    val elevation: Float,
    val cn0: Float,
    val used: Boolean
)

class KalmanFilter2D(private val qMoving: Float = 2.5f) {
    private var lat = 0.0
    private var lng = 0.0
    private var variance = -1f
    private var lastTs = 0L

    fun reset() {
        variance = -1f
        lastTs = 0L
    }

    fun process(newLat: Double, newLng: Double, accMeters: Float, tsMs: Long, isStill: Boolean): BestFix {
        val acc = maxOf(accMeters, 3f)
        if (variance < 0f || tsMs - lastTs > 60_000L) {
            lat = newLat
            lng = newLng
            variance = acc * acc
            lastTs = tsMs
            return BestFix(lat, lng, acc)
        }
        val dt = ((tsMs - lastTs).coerceAtLeast(1L)) / 1000f
        val q = if (isStill) 0.2f else qMoving
        variance += dt * q * q
        val k = variance / (variance + acc * acc)
        lat += k * (newLat - lat)
        lng += k * (newLng - lng)
        variance *= (1f - k)
        lastTs = tsMs
        return BestFix(lat, lng, sqrt(variance).coerceAtLeast(1f))
    }
}

class MotionDetector {
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var seeded = false
    private var lastMoveMs = 0L
    var hasData = false
        private set
    var level = 0f
        private set

    fun reset() {
        seeded = false
        hasData = false
        level = 0f
        lastMoveMs = 0L
    }

    fun onAccel(x: Float, y: Float, z: Float, nowMs: Long) {
        if (!seeded) {
            gx = x
            gy = y
            gz = z
            seeded = true
            hasData = true
            return
        }
        val alpha = 0.8f
        gx = alpha * gx + (1f - alpha) * x
        gy = alpha * gy + (1f - alpha) * y
        gz = alpha * gz + (1f - alpha) * z
        val lx = x - gx
        val ly = y - gy
        val lz = z - gz
        val mag = sqrt(lx * lx + ly * ly + lz * lz)
        level = level * 0.85f + mag * 0.15f
        if (mag > 0.75f) lastMoveMs = nowMs
        hasData = true
    }

    fun isMoving(nowMs: Long): Boolean {
        if (!hasData) return true
        return (nowMs - lastMoveMs) < 4000L || level > 0.45f
    }
}

class BaroTracker {
    var available = false
        private set
    private var baseAlt: Float? = null
    private var smoothAlt: Float? = null
    private var refAlt: Float? = null
    var ascent = 0f
        private set

    fun reset() {
        available = false
        baseAlt = null
        smoothAlt = null
        refAlt = null
        ascent = 0f
    }

    fun onPressure(hPa: Float) {
        if (hPa <= 300f || hPa >= 1200f) return
        val raw = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, hPa)
        val cur = smoothAlt?.let { it * 0.8f + raw * 0.2f } ?: raw
        smoothAlt = cur
        if (baseAlt == null) baseAlt = cur
        val ref = refAlt
        if (ref == null) {
            refAlt = cur
        } else {
            val diff = cur - ref
            if (diff >= 1.5f && abs(diff) < 30f) {
                ascent += diff
                refAlt = cur
            } else if (diff <= -1.5f && abs(diff) < 30f) {
                refAlt = cur
            }
        }
        available = true
    }

    fun delta(): Float {
        val b = baseAlt ?: return 0f
        val c = smoothAlt ?: return 0f
        return c - b
    }
}
