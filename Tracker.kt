package com.example.locationlab

import android.location.Location
import android.os.SystemClock

object Tracker {
    @Volatile var running = false
    var service: TrackingService? = null
    var uiVisible = false
    var onChange: (() -> Unit)? = null

    val last = HashMap<String, Location>()
    var filteredFix: BestFix? = null
    var satsVisible = 0
    var satsUsed = 0
    var satsDetail = ""
    var cn0 = 0f
    var satsList: List<SatInfo> = emptyList()

    var hasAccel = false
    var isMoving = true
    var motionLevel = 0f
    var hasBaro = false
    var baroDelta = 0f

    var integrity = IntegrityReport(100, "موثوق", listOf("بانتظار بدء التتبع"), 10, 10)
    var injectMode = ""
    var injectError = ""
    var injectProvidersCount = 0
    var ignoreMockForTest = false
    var proxyConfig = ProxyConfig()
    val securityLog = ArrayList<SecurityEvent>()
    var adaptiveMode = "تكيفي: جاهز"

    var ip: IpInfo? = null
    var ipError = false
    var vpn = false
    var wifiLine = ""
    var wifiBssid = ""

    var cells: List<CellRec> = emptyList()
    var towerSig = ""
    var towerLine = ""
    var towerPos: Triple<Double, Double, Int>? = null

    var savedCount = 0
    var session = 0L
    var sessionStart = 0L
    var sessionDist = 0f
    var sessionPoints = 0
    var sessionMaxMs = 0f
    var sessionAscent = 0f
    var skipped = 0
    var startElapsed = 0L
    var firstGpsSec = -1
    var lastError = ""

    fun addSecurityEvent(e: SecurityEvent) {
        securityLog.add(0, e)
        if (securityLog.size > 50) securityLog.removeAt(securityLog.lastIndex)
    }

    fun changed() { onChange?.invoke() }

    fun fresh(provider: String, maxAgeSec: Long): Location? {
        val l = last[provider] ?: return null
        return if (ageSec(l) <= maxAgeSec) l else null
    }

    fun ageSec(l: Location): Long =
        (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000_000
}
