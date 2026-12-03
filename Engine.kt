package com.example.locationlab

import android.content.SharedPreferences
import android.hardware.SensorManager
import android.location.Location
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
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

data class SecurityEvent(
    val ts: Long,
    val severity: String,
    val message: String
) {
    fun format(): String {
        val t = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ts))
        return "[$t] ($severity) $message"
    }
}

data class IntegrityReport(
    val score: Int,
    val level: String,
    val reasons: List<String>,
    val passedLayers: Int,
    val totalLayers: Int,
    val realRegionHint: String = "",
    val simulated: Boolean = false
)

data class CountryBox(
    val nameAr: String,
    val minLat: Double, val maxLat: Double,
    val minLng: Double, val maxLng: Double
) {
    fun contains(lat: Double, lng: Double, marginDeg: Double = 1.5): Boolean =
        lat >= (minLat - marginDeg) && lat <= (maxLat + marginDeg) &&
            lng >= (minLng - marginDeg) && lng <= (maxLng + marginDeg)
}

object MccGeo {
    private val map = hashMapOf(
        "421" to CountryBox("اليمن", 12.0, 19.1, 41.7, 54.6),
        "420" to CountryBox("السعودية", 16.3, 32.2, 34.5, 55.7),
        "424" to CountryBox("الإمارات", 22.6, 26.2, 51.5, 56.5),
        "422" to CountryBox("عُمان", 16.6, 26.4, 51.9, 59.9),
        "427" to CountryBox("قطر", 24.4, 26.2, 50.7, 51.7),
        "426" to CountryBox("البحرين", 25.7, 26.4, 50.3, 50.9),
        "419" to CountryBox("الكويت", 28.5, 30.2, 46.5, 48.6),
        "416" to CountryBox("الأردن", 29.1, 33.4, 34.9, 39.3),
        "418" to CountryBox("العراق", 29.0, 37.4, 38.7, 48.8),
        "417" to CountryBox("سوريا", 32.3, 37.4, 35.6, 42.4),
        "415" to CountryBox("لبنان", 33.0, 34.7, 35.0, 36.7),
        "425" to CountryBox("فلسطين", 29.4, 33.4, 34.2, 35.9),
        "602" to CountryBox("مصر", 21.9, 31.7, 24.6, 36.9),
        "634" to CountryBox("السودان", 8.6, 22.3, 21.8, 38.6),
        "606" to CountryBox("ليبيا", 19.4, 33.2, 9.3, 25.2),
        "605" to CountryBox("تونس", 30.2, 37.6, 7.5, 11.7),
        "603" to CountryBox("الجزائر", 18.9, 37.2, -8.7, 12.0),
        "604" to CountryBox("المغرب", 20.7, 36.0, -17.1, -1.0),
        "609" to CountryBox("موريتانيا", 14.7, 27.3, -17.1, -4.8),
        "637" to CountryBox("الصومال", -1.7, 12.0, 40.9, 51.5),
        "638" to CountryBox("جيبوتي", 10.9, 12.8, 41.7, 43.5),
        "286" to CountryBox("تركيا", 35.8, 42.2, 25.6, 44.9),
        "262" to CountryBox("ألمانيا", 47.2, 55.1, 5.8, 15.1),
        "234" to CountryBox("بريطانيا", 49.8, 60.9, -8.6, 1.8),
        "208" to CountryBox("فرنسا", 41.3, 51.1, -5.2, 9.6),
        "204" to CountryBox("هولندا", 50.7, 53.6, 3.3, 7.3),
        "222" to CountryBox("إيطاليا", 36.6, 47.1, 6.6, 18.6),
        "214" to CountryBox("إسبانيا", 27.6, 43.8, -18.2, 4.4),
        "250" to CountryBox("روسيا", 41.1, 81.9, 19.6, 180.0),
        "310" to CountryBox("أمريكا", 18.9, 71.5, -179.2, -66.9),
        "311" to CountryBox("أمريكا", 18.9, 71.5, -179.2, -66.9),
        "302" to CountryBox("كندا", 41.6, 83.2, -141.0, -52.6),
        "404" to CountryBox("الهند", 6.7, 35.7, 68.1, 97.4),
        "405" to CountryBox("الهند", 6.7, 35.7, 68.1, 97.4),
        "410" to CountryBox("باكستان", 23.6, 37.1, 60.8, 77.9),
        "460" to CountryBox("الصين", 18.1, 53.6, 73.4, 135.1),
        "440" to CountryBox("اليابان", 24.0, 45.6, 122.9, 154.0),
        "502" to CountryBox("ماليزيا", 0.8, 7.4, 99.6, 119.3),
        "510" to CountryBox("إندونيسيا", -11.0, 6.1, 95.0, 141.1),
        "505" to CountryBox("أستراليا", -43.7, -10.0, 112.9, 153.7)
    )

    fun find(mcc: String): CountryBox? = map[mcc.trim()]
}

class WifiAnchorStore(private val prefs: SharedPreferences) {
    private val cache = HashMap<String, Pair<Double, Double>>()

    fun isValidBssid(bssid: String): Boolean {
        val b = bssid.trim().lowercase(Locale.US)
        if (b.length < 11) return false
        if (b == "02:00:00:00:00:00" || b == "00:00:00:00:00:00" || b.contains("unknown")) return false
        return true
    }

    fun get(bssid: String): Pair<Double, Double>? {
        val key = bssid.trim().lowercase(Locale.US)
        if (!isValidBssid(key)) return null
        cache[key]?.let { return it }
        val raw = prefs.getString("bssid_$key", null) ?: return null
        val parts = raw.split(",")
        val lat = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val lng = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
        val pair = Pair(lat, lng)
        cache[key] = pair
        return pair
    }

    fun saveIfNew(bssid: String, lat: Double, lng: Double) {
        val key = bssid.trim().lowercase(Locale.US)
        if (!isValidBssid(key)) return
        if (get(key) != null) return
        cache[key] = Pair(lat, lng)
        prefs.edit().putString("bssid_$key", "$lat,$lng").apply()
    }
}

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

class IntegrityEngine {
    private var prevGpsLat: Double? = null
    private var prevGpsLng: Double? = null
    private var prevGpsMs: Long = 0L
    private var lastJumpMs: Long = 0L

    private val recentAcc = ArrayDeque<Float>()
    private val recentAlt = ArrayDeque<Double>()
    private var joystickSinceMs: Long = 0L
    private var zeroSatAccurateSinceMs: Long = 0L
    private val lastLoggedAt = HashMap<String, Long>()

    fun reset() {
        prevGpsLat = null
        prevGpsLng = null
        prevGpsMs = 0L
        lastJumpMs = 0L
        recentAcc.clear()
        recentAlt.clear()
        joystickSinceMs = 0L
        zeroSatAccurateSinceMs = 0L
        lastLoggedAt.clear()
    }

    fun onGpsFix(l: Location, nowElapsedMs: Long) {
        val pLat = prevGpsLat
        val pLng = prevGpsLng
        if (pLat != null && pLng != null) {
            val dtSec = (nowElapsedMs - prevGpsMs) / 1000f
            if (dtSec > 0.2f && dtSec < 120f) {
                val dist = meters(pLat, pLng, l.latitude, l.longitude)
                if (dist > 300f && (dist / dtSec) > 120f) {
                    lastJumpMs = nowElapsedMs
                }
            }
        }
        prevGpsLat = l.latitude
        prevGpsLng = l.longitude
        prevGpsMs = nowElapsedMs

        if (recentAcc.size >= 6) recentAcc.removeFirst()
        recentAcc.addLast(l.accuracy)
        if (l.hasAltitude()) {
            if (recentAlt.size >= 6) recentAlt.removeFirst()
            recentAlt.addLast(l.altitude)
        }
    }

    fun evaluate(
        gps: Location?,
        net: Location?,
        sats: List<SatInfo>,
        cells: List<CellRec>,
        ip: IpInfo?,
        vpn: Boolean,
        proxyActive: Boolean,
        hasAccel: Boolean,
        isMoving: Boolean,
        wifiBssid: String,
        wifiStore: WifiAnchorStore,
        ignoreMock: Boolean,
        nowElapsedMs: Long,
        rfSim: Boolean = false
    ): IntegrityReport {
        val totalLayers = 10
        var failedLayers = 0
        var score = 100
        val reasons = ArrayList<String>()
        var regionHint = ""

        val mockDetected = (gps != null && gps.mockFlag()) || (net != null && net.mockFlag())
        if (mockDetected) {
            if (ignoreMock) {
                reasons.add("ملاحظة اختبار — تم تجاهل علامة Mock (وضع المهاجم الخفي)")
            } else {
                score -= 60
                failedLayers++
                reasons.add("طبقة 1 — موقع وهمي (Mock) مفعّل عبر النظام")
            }
        }

        val jumpDetected = (lastJumpMs > 0L && nowElapsedMs - lastJumpMs < 60_000L) || rfSim
        if (jumpDetected) {
            score -= 25
            failedLayers++
            reasons.add("طبقة 2 — قفزة مكانية مستحيلة فيزيائيًا (أكبر من 430 كم/س)")
        }

        val regCell = cells.firstOrNull { it.registered && it.mcc.length == 3 }
        val mccCountry = regCell?.let { MccGeo.find(it.mcc) }
        if (mccCountry != null && gps != null) {
            if (!mccCountry.contains(gps.latitude, gps.longitude)) {
                score -= 35
                failedLayers++
                regionHint = "الموقع الحقيقي المرجّح من برج الجوال: ${mccCountry.nameAr} (MCC ${regCell.mcc})"
                reasons.add("طبقة 3 — تضارب جغرافي حاد: برج الجوال في ${mccCountry.nameAr} (MCC ${regCell.mcc}) بينما الـ GPS خارجها")
            }
        }

        val gpsSpeed = if (gps != null && gps.hasSpeed()) gps.speed else 0f
        val phoneStill = hasAccel && !isMoving
        if (gpsSpeed >= 2.5f && phoneStill) {
            if (joystickSinceMs == 0L) joystickSinceMs = nowElapsedMs
            if (nowElapsedMs - joystickSinceMs >= 5000L) {
                score -= 25
                failedLayers++
                reasons.add(String.format(Locale.US, "طبقة 4 — تضارب حركي (Joystick): الـ GPS يسجّل %.0f كم/س بينما الجوال ثابت فيزيائيًا", gpsSpeed * 3.6f))
            }
        } else {
            joystickSinceMs = 0L
        }

        val syntheticAcc = recentAcc.size >= 5 && (recentAcc.max() - recentAcc.min() == 0f)
        val syntheticAltZero = recentAlt.size >= 5 && recentAlt.all { abs(it) < 0.01 }
        if (syntheticAcc || syntheticAltZero) {
            score -= 20
            failedLayers++
            val detail = if (syntheticAltZero) "ارتفاع ثابت على 0.0 م" else "دقة GPS متطابقة تمامًا دون أي تذبذب طبيعي"
            reasons.add("طبقة 5 — بصمة إشارة مصطنعة ($detail)")
        }

        val usedSats = sats.filter { it.used && it.cn0 > 0f }
        if (rfSim) {
            score -= 25
            failedLayers++
            reasons.add("طبقة 6 — تجانس شاذ في قوة إشارة الأقمار (C/N0 متطابق — محاكاة RF)")
        } else if (gps != null && gps.accuracy <= 15f && usedSats.isEmpty()) {
            if (zeroSatAccurateSinceMs == 0L) zeroSatAccurateSinceMs = nowElapsedMs
            if (nowElapsedMs - zeroSatAccurateSinceMs >= 4000L) {
                score -= 25
                failedLayers++
                reasons.add("طبقة 6 — تناقض الأقمار: قراءة GPS دقيقة (±${gps.accuracy.toInt()} م) مع 0 قمر مستخدم فعليًا")
            }
        } else {
            zeroSatAccurateSinceMs = 0L
            if (usedSats.size >= 4) {
                val mean = usedSats.map { it.cn0.toDouble() }.average()
                val variance = usedSats.map { (it.cn0 - mean) * (it.cn0 - mean) }.average()
                if (sqrt(variance) < 1.0) {
                    score -= 15
                    failedLayers++
                    reasons.add("طبقة 6 — تجانس غير طبيعي في قوة إشارة الأقمار (مؤشر تشويش/تزييف)")
                }
            }
        }

        if (gps != null && net != null) {
            val gap = gps.distanceTo(net)
            val allowed = maxOf(500f, (gps.accuracy + net.accuracy) * 2f)
            if (gap > maxOf(1500f, allowed)) {
                score -= 20
                failedLayers++
                reasons.add("طبقة 7 — تباعد كبير بين GPS والشبكة (${fmtDist(gap)})")
            } else if (gap > allowed) {
                score -= 10
                failedLayers++
                reasons.add("طبقة 7 — اختلاف ملحوظ بين GPS والشبكة (${fmtDist(gap)})")
            }
        }

        if (gps != null && gps.time > 1_500_000_000_000L) {
            val ageMs = Tracker.ageSec(gps) * 1000L
            val skewMs = abs((System.currentTimeMillis() - ageMs) - gps.time)
            if (skewMs > 120_000L) {
                score -= 15
                failedLayers++
                reasons.add("طبقة 8 — تضارب زمني بين ساعة الجوال وساعة القمر الصناعي (${skewMs / 60000} د)")
            }
        }

        if (ip != null && ip.timezone.isNotEmpty()) {
            val localTz = TimeZone.getDefault().id
            if (vpn || proxyActive) {
                val tag = if (proxyActive) "بروكسي داخلي" else "VPN"
                reasons.add("ملاحظة شبكة — $tag مفعّل (اختلاف موقع الـ IP متوقع)")
            } else if (localTz != ip.timezone) {
                score -= 10
                failedLayers++
                reasons.add("طبقة 9 — اختلاف المنطقة الزمنية للـ IP بدون VPN أو بروكسي")
            }
        }

        if (wifiStore.isValidBssid(wifiBssid)) {
            val anchor = wifiStore.get(wifiBssid)
            if (anchor == null) {
                val trustedRef = when {
                    gps != null && !gps.mockFlag() && failedLayers == 0 -> Pair(gps.latitude, gps.longitude)
                    net != null && !net.mockFlag() -> Pair(net.latitude, net.longitude)
                    else -> null
                }
                if (trustedRef != null) {
                    wifiStore.saveIfNew(wifiBssid, trustedRef.first, trustedRef.second)
                }
            } else if (gps != null) {
                val d = meters(anchor.first, anchor.second, gps.latitude, gps.longitude)
                if (d > 500f) {
                    score -= 35
                    failedLayers++
                    reasons.add("طبقة 10 — تضارب بصمة الواي فاي (BSSID): ما زلت متصلًا بنفس الراوتر بينما الـ GPS قفز ${fmtDist(d)}")
                    if (regionHint.isEmpty()) {
                        regionHint = "بصمة الواي فاي ($wifiBssid) تثبت أنك لم تغادر موقعك الحقيقي (فرق ${fmtDist(d)})"
                    }
                }
            }
        }

        val clamped = score.coerceIn(0, 100)
        val level = when {
            clamped >= 85 -> "موثوق"
            clamped >= 60 -> "تحذير"
            else -> "اختراق / تزييف"
        }

        if (reasons.isEmpty()) {
            reasons.add("جميع الطبقات الـ 10 متطابقة وسليمة")
        }

        if (clamped < 85) {
            val sev = if (clamped < 60) "خطر" else "تحذير"
            for (r in reasons) {
                if (r.startsWith("ملاحظة")) continue
                val key = (if (rfSim) "[محاكاة RF] " else "") + r
                val lastAt = lastLoggedAt[key] ?: 0L
                if (nowElapsedMs - lastAt >= 20_000L) {
                    lastLoggedAt[key] = nowElapsedMs
                    Tracker.addSecurityEvent(SecurityEvent(System.currentTimeMillis(), sev, key))
                }
            }
        }

        return IntegrityReport(
            score = clamped,
            level = level,
            reasons = reasons,
            passedLayers = (totalLayers - failedLayers).coerceIn(0, totalLayers),
            totalLayers = totalLayers,
            realRegionHint = regionHint,
            simulated = rfSim
        )
    }
}
