package com.example.locationlab

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object TelemetryReporter {

    private fun maskId(valStr: String, redact: Boolean): String {
        if (!redact || valStr.isBlank()) return valStr
        return if (valStr.length <= 4) "***" else valStr.take(2) + "***" + valStr.takeLast(2)
    }

    private fun fmtTime(ms: Long): String {
        if (ms <= 0L) return "none"
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        sdf.timeZone = TimeZone.getDefault()
        return sdf.format(Date(ms))
    }

    fun buildTextSummary(t: TrackerSnapshot, redact: Boolean = true): String {
        val ip = t.ip
        val ipLine = when {
            ip != null && ip.ip.isNotBlank() -> {
                val stale = if (t.ipError) " [STALE: ${t.ipErrorReason.ifBlank { "refresh_failed" }}]" else ""
                "${maskId(ip.ip, redact)} (${ip.city}, ${ip.country}) | tz=${ip.timezone} | org=${ip.org.take(36)}$stale"
            }
            t.ipError -> "NONE (${t.ipErrorReason.ifBlank { "fetch_failed" }})"
            else -> "LOADING"
        }
        val sim = t.proxyConfig.simulatedRegion.ifBlank { "none" }
        val proxyLine = if (t.proxyConfig.isReady) {
            "ACTIVE ${t.proxyConfig.type} ${maskId(t.proxyConfig.host, redact)}:${t.proxyConfig.port}"
        } else if (t.proxyConfig.enabled) {
            "ENABLED_INCOMPLETE"
        } else {
            "OFF (fallbackDirect=${t.proxyConfig.fallbackDirect})"
        }
        val gps = t.gps?.let { "%.5f,%.5f(±%.0fm)".format(Locale.US, it.lat, it.lng, it.acc) } ?: "none"
        val net = t.net?.let { "%.5f,%.5f(±%.0fm)".format(Locale.US, it.lat, it.lng, it.acc) } ?: "none"
        val kal = t.kalman?.let { "%.5f,%.5f(±%.1fm)".format(Locale.US, it.lat, it.lng, it.acc) } ?: "none"
        val gap = if (t.gps != null && t.net != null) "%.1fm".format(Locale.US, t.gps.distTo(t.net)) else "n/a"
        val bssid = maskId(t.wifiBssid, redact)
        val diffs = if (t.diffs.isEmpty()) "none" else t.diffs.takeLast(12).joinToString(" ; ")

        return buildString {
            appendLine("=== Location Lab v4.8 Session Report ===")
            appendLine("Session: #${t.sessionId} | pts=${t.points} | duration=${t.durationSec}s | netType=${t.networkType} | vpn=${t.vpn}")
            appendLine("Inject: mode=${t.injectMode.ifBlank { "OFF" }} | active=${t.injectActive} | stealth=${t.stealthAttacker} | err=${t.injectError.ifBlank { "none" }}")
            appendLine("Coords: GPS=$gps | NET=$net | KAL=$kal | gap=$gap")
            appendLine("IP: $ipLine | updated=${fmtTime(t.ipLastUpdatedAt)}")
            appendLine("Proxy: $proxyLine | simRegion=$sim")
            appendLine("WiFi/Cells: ssid=${t.wifiSsid.ifBlank { "none" }} bssid=$bssid cells=${t.cellsCount} sats=${t.satsVisible}")
            appendLine("Shield: healthy=${t.healthyLayers}/10 | score=${t.shieldScore}% | lastFail=${ProxyClient.lastFailureReason.ifBlank { "none" }}")
            if (t.baseline.isNotBlank()) appendLine("Baseline: ${t.baseline}")
            appendLine("Diffs(last12): $diffs")
            appendLine("Note: IP reflects ISP gateway (e.g. Aden/Sanaa), not Marib; triple-injection affects sensors only.")
        }.trim()
    }

    fun buildJson(t: TrackerSnapshot, redact: Boolean = true): String {
        val root = JSONObject()
        root.put("app_version", "4.8")
        root.put("session_id", t.sessionId)
        root.put("points", t.points)
        root.put("duration_sec", t.durationSec)
        root.put("network_type", t.networkType)
        root.put("vpn", t.vpn)
        root.put("inject_mode", t.injectMode)
        root.put("inject_active", t.injectActive)
        root.put("stealth_attacker", t.stealthAttacker)
        root.put("inject_error", t.injectError)
        root.put("gap_meters", t.gapMeters)
        root.put("gps", t.gps?.let { JSONArray(listOf(it.lat, it.lng, it.acc)) })
        root.put("net", t.net?.let { JSONArray(listOf(it.lat, it.lng, it.acc)) })
        root.put("kalman", t.kalman?.let { JSONArray(listOf(it.lat, it.lng, it.acc)) })
        val ipObj = JSONObject()
        if (t.ip != null) {
            ipObj.put("ip", maskId(t.ip.ip, redact))
            ipObj.put("city", t.ip.city)
            ipObj.put("country", t.ip.country)
            ipObj.put("tz", t.ip.timezone)
            ipObj.put("org", t.ip.org.take(40))
        }
        ipObj.put("error", t.ipError)
        ipObj.put("error_reason", t.ipErrorReason)
        ipObj.put("updated_at", fmtTime(t.ipLastUpdatedAt))
        ipObj.put("sim_region", t.proxyConfig.simulatedRegion)
        root.put("ip", ipObj)
        root.put("proxy_enabled", t.proxyConfig.enabled)
        root.put("proxy_type", t.proxyConfig.type)
        root.put("proxy_fallback_direct", t.proxyConfig.fallbackDirect)
        root.put("proxy_last_failure", ProxyClient.lastFailureReason)
        root.put("wifi_bssid", maskId(t.wifiBssid, redact))
        root.put("cells_count", t.cellsCount)
        root.put("sats_visible", t.satsVisible)
        root.put("shield_healthy", t.healthyLayers)
        root.put("shield_score", t.shieldScore)
        root.put("baseline", t.baseline)
        root.put("diffs", JSONArray(t.diffs.takeLast(15)))
        return root.toString()
    }
}

data class TrackerSnapshot(
    val sessionId: Long,
    val points: Int,
    val durationSec: Long,
    val networkType: String,
    val vpn: Boolean,
    val injectMode: String,
    val injectActive: Boolean,
    val stealthAttacker: Boolean,
    val injectError: String,
    val gps: Fix?,
    val net: Fix?,
    val kalman: Fix?,
    val gapMeters: Double?,
    val ip: IpInfo?,
    val ipError: Boolean,
    val ipErrorReason: String,
    val ipLastUpdatedAt: Long,
    val proxyConfig: ProxyConfig,
    val wifiSsid: String,
    val wifiBssid: String,
    val cellsCount: Int,
    val satsVisible: Int,
    val healthyLayers: Int,
    val shieldScore: Int,
    val baseline: String,
    val diffs: List<String>
)


object SessionTelemetryStore {
    @Volatile var networkType: String = "Unknown"
    @Volatile var baselineSummary: String = ""
    private val diffs = ArrayList<String>()

    @Synchronized
    fun recordDiff(entry: String) {
        if (entry.isBlank()) return
        if (diffs.lastOrNull() == entry) return
        diffs.add(entry)
        if (diffs.size > 40) diffs.removeAt(0)
    }

    @Synchronized
    fun snapshotDiffs(): List<String> = diffs.toList()
}
