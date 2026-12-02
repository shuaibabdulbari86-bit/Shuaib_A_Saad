package com.example.locationlab

import android.location.Location
import android.os.SystemClock

/**
 * الحالة المشتركة بين الخدمة (التي تكتبها) والواجهة (التي تقرؤها).
 * كل التعديلات والقراءات تتم على الخيط الرئيسي.
 */
object Tracker {
    @Volatile var running = false
    var service: TrackingService? = null
    var uiVisible = false
    var onChange: (() -> Unit)? = null

    val last = HashMap<String, Location>()
    var satsVisible = 0
    var satsUsed = 0
    var satsDetail = ""
    var cn0 = 0f

    var ip: IpInfo? = null
    var ipError = false
    var vpn = false
    var wifiLine = ""

    var cells: List<CellRec> = emptyList()
    var towerSig = ""
    var towerLine = ""
    var towerPos: Triple<Double, Double, Int>? = null

    var savedCount = 0
    var session = 0L
    var sessionStart = 0L
    var sessionDist = 0f
    var sessionPoints = 0
    var sessionMaxMs = 0f        // أقصى سرعة بالمتر/ثانية
    var sessionAscent = 0f       // إجمالي الصعود بالمتر
    var skipped = 0              // قراءات مكررة تم تخطيها عند الثبات
    var startElapsed = 0L        // لحساب زمن أول إشارة GPS
    var firstGpsSec = -1
    var lastError = ""

    fun changed() { onChange?.invoke() }

    fun fresh(provider: String, maxAgeSec: Long): Location? {
        val l = last[provider] ?: return null
        return if (ageSec(l) <= maxAgeSec) l else null
    }

    fun ageSec(l: Location): Long =
        (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000_000
}
