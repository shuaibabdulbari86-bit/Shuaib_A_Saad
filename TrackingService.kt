package com.example.locationlab

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * خدمة أمامية (Foreground Service) من نوع location:
 * تبقى تعمل مع إغلاق الشاشة أو الخروج من التطبيق، وتعرض إشعارًا دائمًا فيه زر إيقاف.
 */
class TrackingService : Service() {

    companion object {
        const val ACTION_START = "com.example.locationlab.START"
        const val ACTION_STOP = "com.example.locationlab.STOP"
        private const val CHANNEL = "tracking"
        private const val NOTIF_ID = 1
        private const val WAKE_TIMEOUT_MS = 12L * 60 * 60 * 1000
    }

    private lateinit var lm: LocationManager
    private lateinit var tm: TelephonyManager
    private lateinit var db: Db
    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private var started = false
    private var registeredMinTime = -1L
    private var lastRecordAt = 0L
    private var lastIpAt = 0L
    private var ipLoading = false
    private var anchor: BestFix? = null
    private var lastInserted: BestFix? = null
    private var lastInsertAt = 0L
    private var altRef: Double? = null
    private var lastNotifText = ""

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        tm = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
        db = Db.get(this)
        prefs = getSharedPreferences("lab", MODE_PRIVATE)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (started) stopTracking(true) else stopSelf()
        } else {
            startTracking()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (started) stopTracking(false)
        super.onDestroy()
    }

    // ------------------------------------------------------------ تشغيل / إيقاف

    private fun intervalSec() = prefs.getInt("interval", 10).coerceAtLeast(5)

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun startTracking() {
        if (started) {
            try {
                ServiceCompat.startForeground(
                    this, NOTIF_ID, buildNotification(lastNotifText.ifEmpty { "التتبع يعمل" }),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } catch (e: Exception) { }
            return
        }
        createChannel()
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification("جارٍ البحث عن إشارة..."),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: Exception) {
            fail("تعذّر تشغيل الخدمة: ${e.message}")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            fail("إذن الموقع الدقيق غير ممنوح.")
            return
        }
        Tracker.last.clear()
        Tracker.satsVisible = 0; Tracker.satsUsed = 0; Tracker.satsDetail = ""; Tracker.cn0 = 0f
        Tracker.session = db.nextSession()
        Tracker.sessionStart = System.currentTimeMillis()
        Tracker.sessionDist = 0f
        Tracker.sessionPoints = 0
        Tracker.savedCount = db.count()
        Tracker.towerSig = ""
        Tracker.lastError = ""
        Tracker.sessionMaxMs = 0f
        Tracker.sessionAscent = 0f
        Tracker.skipped = 0
        Tracker.firstGpsSec = -1
        Tracker.startElapsed = SystemClock.elapsedRealtime()
        anchor = null
        lastInserted = null
        lastInsertAt = 0L
        altRef = null
        lastRecordAt = 0L
        lastIpAt = 0L

        if (!registerLocation()) {
            fail("خدمة الموقع مغلقة. فعّلها من إعدادات الجوال.")
            return
        }
        lm.registerGnssStatusCallback(gnss, handler)

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "locationlab:tracking").apply {
            setReferenceCounted(false)
            acquire(WAKE_TIMEOUT_MS)
        }

        started = true
        Tracker.service = this
        Tracker.running = true
        prefs.edit().putBoolean("wasRunning", true).apply()
        handler.post(tick)
        Tracker.changed()
    }

    private fun fail(msg: String) {
        Tracker.lastError = msg
        Tracker.running = false
        Tracker.service = null
        started = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        Tracker.changed()
    }

    private fun stopTracking(userRequested: Boolean) {
        handler.removeCallbacks(tick)
        try { lm.removeUpdates(listener) } catch (e: Exception) { }
        try { lm.unregisterGnssStatusCallback(gnss) } catch (e: Exception) { }
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        wakeLock = null
        started = false
        registeredMinTime = -1L
        Tracker.running = false
        Tracker.service = null
        if (userRequested) prefs.edit().putBoolean("wasRunning", false).apply()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        Tracker.changed()
    }

    /** تستدعيها الواجهة عند ظهورها أو اختفائها لتغيير معدل التحديث فورًا */
    fun refreshNow() {
        if (!started) return
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    // ------------------------------------------------------------ المصادر

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            Tracker.last[l.provider ?: ""] = l
            if (Tracker.firstGpsSec < 0 && l.provider == LocationManager.GPS_PROVIDER) {
                Tracker.firstGpsSec = ((SystemClock.elapsedRealtime() - Tracker.startElapsed) / 1000).toInt()
            }
            Tracker.changed()
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("مطلوب في إصدارات أندرويد القديمة")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            var used = 0
            var cn0Sum = 0f
            val per = HashMap<String, Int>()
            for (i in 0 until s.satelliteCount) {
                if (s.usedInFix(i)) {
                    used++
                    cn0Sum += s.getCn0DbHz(i)
                    val n = constellation(s.getConstellationType(i))
                    per[n] = (per[n] ?: 0) + 1
                }
            }
            Tracker.satsVisible = s.satelliteCount
            Tracker.satsUsed = used
            Tracker.cn0 = if (used > 0) cn0Sum / used else 0f
            Tracker.satsDetail = per.entries.joinToString("، ") { it.key + ":" + it.value }
            Tracker.changed()
        }
    }

    /** يسجّل المستمعين. معدل أبطأ عندما تكون الواجهة مخفية لتوفير البطارية. */
    @SuppressLint("MissingPermission")
    private fun registerLocation(): Boolean {
        val minTime = if (Tracker.uiVisible) 1000L else (intervalSec() * 500L).coerceIn(1000L, 15000L)
        if (minTime == registeredMinTime) return true
        lm.removeUpdates(listener)
        var any = false
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (lm.isProviderEnabled(p)) {
                lm.requestLocationUpdates(p, minTime, 0f, listener, Looper.getMainLooper())
                any = true
            }
        }
        registeredMinTime = if (any) minTime else -1L
        return any
    }

    private fun fresh(p: String): Location? =
        Tracker.fresh(p, maxOf(30, intervalSec() * 2).toLong())

    // ------------------------------------------------------------ الدورة الدورية

    private val tick = object : Runnable {
        override fun run() {
            if (!started) return
            val now = SystemClock.elapsedRealtime()
            try {
                if (wakeLock?.isHeld == false) wakeLock?.acquire(WAKE_TIMEOUT_MS)
                readEnvironment()
                updateTower()
                val ipGap = if (Tracker.ip == null) 30_000L else 120_000L
                if (now - lastIpAt >= ipGap) refreshIp()
                val intervalMs = intervalSec() * 1000L
                if (prefs.getBoolean("record", true) && now - lastRecordAt >= intervalMs - 300) record()
                if (!registerLocation()) Tracker.lastError = "خدمة الموقع مغلقة أو غير متاحة."
                updateNotification()
            } catch (e: Exception) {
                Tracker.lastError = "خطأ: ${e.message}"
            }
            Tracker.changed()
            val next = if (Tracker.uiVisible) 2000L else minOf(5000L, intervalSec() * 1000L)
            handler.postDelayed(this, next)
        }
    }

    private fun readEnvironment() {
        Tracker.cells = try { readCells(tm) } catch (e: Exception) { emptyList() }
        Tracker.vpn = isVpn()
        Tracker.wifiLine = wifiText()
    }

    private fun isVpn(): Boolean = try {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    } catch (e: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun wifiText(): String = try {
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        if (!wm.isWifiEnabled) {
            "واي فاي: مغلق"
        } else {
            val i = wm.connectionInfo
            val near = try { wm.scanResults.size } catch (e: SecurityException) { -1 }
            val ssid = i?.ssid?.trim('"') ?: ""
            val conn = if (i != null && i.networkId != -1)
                "متصل بـ $ssid (${i.rssi} dBm، ${i.frequency} MHz)" else "غير متصل"
            "واي فاي: $conn" + if (near >= 0) " | شبكات قريبة: $near" else ""
        }
    } catch (e: Exception) {
        "واي فاي: غير متاح"
    }

    private fun refreshIp() {
        if (ipLoading) return
        ipLoading = true
        lastIpAt = SystemClock.elapsedRealtime()
        Thread {
            val r = try {
                val j = Net.getJson("https://ipinfo.io/json")
                val loc = j.optString("loc", "").split(",")
                IpInfo(
                    j.optString("ip"), j.optString("city"), j.optString("country"), j.optString("org"),
                    j.optString("timezone"),
                    loc.getOrNull(0)?.toDoubleOrNull(), loc.getOrNull(1)?.toDoubleOrNull()
                )
            } catch (e: Exception) {
                null
            }
            handler.post {
                ipLoading = false
                if (r != null) { Tracker.ip = r; Tracker.ipError = false } else Tracker.ipError = true
                Tracker.changed()
            }
        }.start()
    }

    private fun updateTower() {
        val reg = Tracker.cells.firstOrNull { it.registered }
        if (reg == null) {
            Tracker.towerLine = "لا برج متصل حاليًا."
            Tracker.towerPos = null
            return
        }
        val key = prefs.getString("ocid", "").orEmpty().trim()
        if (key.isEmpty()) {
            Tracker.towerLine = "أدخل مفتاح OpenCellID (مجاني) لتحويل البرج إلى موقع."
            Tracker.towerPos = null
            return
        }
        if (!reg.lookupable) {
            Tracker.towerLine = "نوع البرج (${reg.type}) غير مدعوم في البحث."
            Tracker.towerPos = null
            return
        }
        val sig = "${reg.mcc}-${reg.mnc}-${reg.area}-${reg.id}"
        if (sig == Tracker.towerSig) return
        Tracker.towerSig = sig
        Tracker.towerPos = null
        Tracker.towerLine = "جارٍ البحث عن موقع البرج..."
        Thread {
            var msg = ""
            var pos: Triple<Double, Double, Int>? = null
            try {
                val url = "https://opencellid.org/cell/get?key=$key&mcc=${reg.mcc}&mnc=${reg.mnc}" +
                    "&lac=${reg.area}&cellid=${reg.id}&format=json"
                val j = Net.getJson(url)
                if (j.has("lat") && j.has("lon")) {
                    pos = Triple(j.getDouble("lat"), j.getDouble("lon"), j.optInt("range", 0))
                } else {
                    msg = "هذا البرج غير موجود في قاعدة OpenCellID."
                }
            } catch (e: Exception) {
                msg = "تعذّر البحث (${e.message}). اضغط «حفظ المفتاح» للمحاولة مرة أخرى."
            }
            handler.post {
                if (Tracker.towerSig == sig) {
                    Tracker.towerPos = pos
                    Tracker.towerLine = msg
                }
                Tracker.changed()
            }
        }.start()
    }

    // ------------------------------------------------------------ التسجيل

    private fun record() {
        val maxAcc = prefs.getInt("maxacc", 0)
        var g = fresh(LocationManager.GPS_PROVIDER)
        var n = fresh(LocationManager.NETWORK_PROVIDER)
        if (maxAcc > 0) {
            if (g != null && g.accuracy > maxAcc) g = null
            if (n != null && n.accuracy > maxAcc) n = null
        }
        if (g == null && n == null) return
        val reg = Tracker.cells.firstOrNull { it.registered }
        val ip = Tracker.ip
        val tp = Tracker.towerPos
        val row = Row(
            ts = System.currentTimeMillis(), session = Tracker.session,
            gpsLat = g?.latitude, gpsLng = g?.longitude, gpsAcc = g?.accuracy,
            netLat = n?.latitude, netLng = n?.longitude, netAcc = n?.accuracy,
            sats = Tracker.satsUsed, cell = reg?.plain() ?: "", ip = ip?.ip ?: "",
            ipLat = ip?.lat, ipLng = ip?.lng,
            towerLat = tp?.first, towerLng = tp?.second, towerRange = tp?.third,
            speed = if (g != null && g.hasSpeed()) g.speed else null,
            alt = if (g != null && g.hasAltitude()) g.altitude else null,
            mock = (g?.mockFlag() ?: false) || (n?.mockFlag() ?: false)
        )
        val b = row.best ?: return
        val nowE = SystemClock.elapsedRealtime()

        // تسجيل ذكي: عند الثبات لا نحفظ قراءة مكررة أكثر من مرة كل دقيقة
        val prev = lastInserted
        if (prefs.getBoolean("smart", true) && prev != null && nowE - lastInsertAt < 60_000L) {
            val d = meters(prev.lat, prev.lng, b.lat, b.lng)
            val still = d < maxOf(8f, 0.5f * (prev.acc + b.acc))
            val slow = row.speed == null || row.speed < 0.5f
            if (still && slow) {
                lastRecordAt = nowE
                Tracker.skipped++
                return
            }
        }

        try {
            db.insert(row)
        } catch (e: Exception) {
            Tracker.lastError = "تعذّر الحفظ في السجل: ${e.message}"
            return
        }
        Tracker.savedCount++
        lastRecordAt = nowE
        lastInsertAt = nowE
        lastInserted = b

        // إحصاءات الجلسة الحية
        val a = anchor
        if (a == null) {
            anchor = b
        } else {
            val d = stepDist(a, b)
            if (d > 0f) {
                Tracker.sessionDist += d
                anchor = b
            }
        }
        Tracker.sessionPoints++
        val sp = row.speed
        if (sp != null && sp < 90f && sp > Tracker.sessionMaxMs) Tracker.sessionMaxMs = sp
        val alt = row.alt
        if (alt != null) {
            val ref = altRef
            if (ref == null) {
                altRef = alt
            } else {
                val diff = alt - ref
                if (diff >= 3.0) {
                    Tracker.sessionAscent += diff.toFloat()
                    altRef = alt
                } else if (diff <= -3.0) {
                    altRef = alt
                }
            }
        }
    }

    // ------------------------------------------------------------ الإشعار

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "التتبع في الخلفية", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            flags
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TrackingService::class.java).setAction(ACTION_STOP), flags
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Location Lab: التتبع يعمل")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "إيقاف", stop)
            .build()
    }

    private fun updateNotification() {
        val g = fresh(LocationManager.GPS_PROVIDER)
        val n = fresh(LocationManager.NETWORK_PROVIDER)
        val src = when {
            g != null -> String.format(Locale.US, "GPS ±%.0f م", g.accuracy)
            n != null -> String.format(Locale.US, "Network ±%.0f م", n.accuracy)
            else -> "بحث عن إشارة"
        }
        val text = "$src • ${Tracker.satsUsed} قمر • ${fmtDist(Tracker.sessionDist)} • ${Tracker.sessionPoints} نقطة"
        if (text == lastNotifText) return
        lastNotifText = text
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotification(text))
    }

    private fun constellation(t: Int) = when (t) {
        GnssStatus.CONSTELLATION_GPS -> "GPS"
        GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
        GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"
        GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
        GnssStatus.CONSTELLATION_QZSS -> "QZSS"
        GnssStatus.CONSTELLATION_SBAS -> "SBAS"
        GnssStatus.CONSTELLATION_IRNSS -> "IRNSS"
        else -> "؟"
    }
}
