package com.example.locationlab

import android.location.Location
import android.os.Build
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class IpInfo(
    val ip: String, val city: String, val country: String, val org: String,
    val timezone: String, val lat: Double?, val lng: Double?
)

/** أفضل نقطة متاحة مع دقتها بالمتر */
data class BestFix(val lat: Double, val lng: Double, val acc: Float)

object Net {
    /** يجلب JSON من رابط HTTPS. يُستدعى من خيط خلفي فقط. */
    fun getJson(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "LocationLab/3.0")
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code: ${body.take(100)}")
            return JSONObject(body)
        } finally {
            c.disconnect()
        }
    }
}

fun meters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
    val r = FloatArray(1)
    Location.distanceBetween(lat1, lng1, lat2, lng2, r)
    return r[0]
}

fun fmtDist(m: Float): String =
    if (m < 1000f) "${m.toInt()} م" else String.format(Locale.US, "%.1f كم", m / 1000f)

fun fmtDur(ms: Long): String {
    val s = maxOf(0L, ms / 1000)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return when {
        h > 0 -> "$h س $m د"
        m > 0 -> "$m د $sec ث"
        else -> "$sec ث"
    }
}

/**
 * مسافة الخطوة بين نقطة المرجع والنقطة الجديدة.
 * تُهمل إذا كانت أصغر من ضجيج القياس (حتى لا يتراكم اهتزاز GPS)
 * أو أكبر من 100 كم (قفزة غير منطقية).
 */
fun stepDist(a: BestFix, b: BestFix): Float {
    val d = meters(a.lat, a.lng, b.lat, b.lng)
    val noise = maxOf(5f, 0.25f * (a.acc + b.acc))
    return if (d >= noise && d < 100_000f) d else 0f
}

/** هل هذا الموقع قادم من تطبيق موقع وهمي (Mock)؟ */
@Suppress("DEPRECATION")
fun Location.mockFlag(): Boolean =
    if (Build.VERSION.SDK_INT >= 31) isMock else isFromMockProvider
