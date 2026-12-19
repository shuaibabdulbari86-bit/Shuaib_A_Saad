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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Criteria
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.provider.ProviderProperties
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
import kotlin.math.abs
import kotlin.random.Random

class TrackingService : Service(), SensorEventListener {

    companion object {
        const val ACTION_START = "com.example.locationlab.START"
        const val ACTION_STOP = "com.example.locationlab.STOP"
        private const val CHANNEL = "tracking"
        private const val NOTIF_ID = 1
        private const val WAKE_TIMEOUT_MS = 12L * 60 * 60 * 1000
    }

    private lateinit var lm: LocationManager
    private lateinit var tm: TelephonyManager
    private lateinit var sm: SensorManager
    private lateinit var db: Db
    private lateinit var prefs: SharedPreferences
    private lateinit var wifiStore: WifiAnchorStore
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private val kalman = KalmanFilter2D()
    private val motion = MotionDetector()
    private val baro = BaroTracker()
    private val integrityEngine = IntegrityEngine()

    private var started = false
    private var registeredMinTime = -1L
    private var lastRecordAt = 0L
    private var lastIpAt = 0L
    private var ipLoading = false
    private var anchor: BestFix? = null
    private var anchorIsGps = false
    private var lastInserted: BestFix? = null
    private var lastInsertAt = 0L
    private var altRef: Double? = null
    private var lastBearing: Float? = null
    private var sharpTurnAt = 0L
    private var lastNotifText = ""

    private val activeTestProviders = ArrayList<String>()
    private var joyLat = 52.5200
    private var joyLng = 13.4050
    private var teleportStep = 0

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        tm = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
        sm = getSystemService(SENSOR_SERVICE) as SensorManager
        db = Db.get(this)
        prefs = getSharedPreferences("lab", MODE_PRIVATE)
        wifiStore = WifiAnchorStore(prefs)
        Tracker.proxyConfig = ProxyConfig.load(prefs)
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

    private fun intervalSec() = prefs.getInt("interval", 10).coerceAtLeast(5)
    private fun adaptiveEnabled() = prefs.getBoolean("adaptive", true)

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
        kalman.reset()
        motion.reset()
        baro.reset()
        integrityEngine.reset()
        Tracker.proxyConfig = ProxyConfig.load(prefs)

        Tracker.last.clear()
        Tracker.filteredFix = null
        Tracker.satsVisible = 0; Tracker.satsUsed = 0; Tracker.satsDetail = ""; Tracker.cn0 = 0f
        Tracker.satsList = emptyList()
        Tracker.hasAccel = false; Tracker.isMoving = true; Tracker.motionLevel = 0f
        Tracker.hasBaro = false; Tracker.baroDelta = 0f
        Tracker.integrity = IntegrityReport(100, "موثوق", listOf("جارٍ فحص الطبقات الـ 10..."), 10, 10)
        Tracker.adaptiveMode = if (adaptiveEnabled()) "تكيفي: نشط" else "يدوي ثابت"
        Tracker.session = db.nextSession()
        Tracker.sessionStart = System.currentTimeMillis()
        Tracker.sessionDist = 0f
        Tracker.sessionPoints = 0
        Tracker.savedCount = db.count()
        Tracker.towerSig = ""
        Tracker.lastError = ""
        Tracker.injectError = ""
        Tracker.injectProvidersCount = 0
        Tracker.sessionMaxMs = 0f
        Tracker.sessionAscent = 0f
        Tracker.skipped = 0
        Tracker.firstGpsSec = -1
        Tracker.startElapsed = SystemClock.elapsedRealtime()
        anchor = null
        anchorIsGps = false
        lastInserted = null
        lastInsertAt = 0L
        altRef = null
        lastBearing = null
        sharpTurnAt = 0L
        lastRecordAt = 0L
        lastIpAt = 0L

        if (!registerLocation()) {
            fail("خدمة الموقع مغلقة. فعّلها من إعدادات الجوال.")
            return
        }
        lm.registerGnssStatusCallback(gnss, handler)
        registerSensors()

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "locationlab:tracking").apply {
            setReferenceCounted(false)
            acquire(WAKE_TIMEOUT_MS)
        }

        started = true
        Tracker.service = this
        Tracker.running = true
        prefs.edit().putBoolean("wasRunning", true).apply()
        syncInjector()
        handler.post(tick)
        Tracker.changed()
    }

    private fun registerSensors() {
        try {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        } catch (e: Exception) { }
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
        stopInjection()
        handler.removeCallbacks(tick)
        try { lm.removeUpdates(listener) } catch (e: Exception) { }
        try { lm.unregisterGnssStatusCallback(gnss) } catch (e: Exception) { }
        try { sm.unregisterListener(this) } catch (e: Exception) { }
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

    fun refreshNow() {
        if (!started) return
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    fun refreshIpNow() {
        lastIpAt = 0L
        Tracker.ip = null
        Tracker.ipError = false
        if (started) refreshIp()
        Tracker.changed()
    }

    fun syncInjector(): Boolean {
        val mode = Tracker.injectMode
        if (mode != "berlin" && mode != "marib" && mode != "joystick" && mode != "teleport") {
            stopInjection()
            Tracker.injectError = ""
            refreshNow()
            return true
        }
        if (!enableTestProviders()) {
            Tracker.injectMode = ""
            Tracker.changed()
            return false
        }
        joyLat = 52.5200
        joyLng = 13.4050
        teleportStep = 0
        Tracker.injectError = ""
        handler.removeCallbacks(injectTick)
        handler.post(injectTick)
        refreshNow()
        return true
    }

    @Suppress("DEPRECATION")
    private fun addOneTestProvider(provider: String): Boolean {
        return try {
            try { lm.removeTestProvider(provider) } catch (_: Exception) { }
            val reqNet = provider == LocationManager.NETWORK_PROVIDER
            val reqSat = provider == LocationManager.GPS_PROVIDER
            val reqCell = provider == LocationManager.NETWORK_PROVIDER
            if (Build.VERSION.SDK_INT >= 31) {
                lm.addTestProvider(
                    provider,
                    reqNet, reqSat, reqCell, false, true, true, true,
                    ProviderProperties.POWER_USAGE_LOW,
                    ProviderProperties.ACCURACY_FINE
                )
            } else {
                lm.addTestProvider(
                    provider,
                    reqNet, reqSat, reqCell, false, true, true, true,
                    Criteria.POWER_LOW,
                    Criteria.ACCURACY_FINE
                )
            }
            lm.setTestProviderEnabled(provider, true)
            true
        } catch (e: SecurityException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun enableTestProviders(): Boolean {
        if (activeTestProviders.isNotEmpty()) return true
        val targets = ArrayList<String>()
        targets.add(LocationManager.GPS_PROVIDER)
        targets.add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= 31) {
            targets.add(LocationManager.FUSED_PROVIDER)
        }
        return try {
            for (p in targets) {
                if (addOneTestProvider(p)) {
                    activeTestProviders.add(p)
                }
            }
            Tracker.injectProvidersCount = activeTestProviders.size
            activeTestProviders.isNotEmpty()
        } catch (e: SecurityException) {
            stopInjection()
            Tracker.injectError = "NEED_MOCK_PERMISSION"
            false
        } catch (e: Exception) {
            stopInjection()
            Tracker.injectError = "تعذّر تشغيل الحاقن: ${e.message}"
            false
        }
    }

    private fun stopInjection() {
        handler.removeCallbacks(injectTick)
        for (p in activeTestProviders) {
            try { lm.setTestProviderEnabled(p, false) } catch (_: Exception) { }
            try { lm.removeTestProvider(p) } catch (_: Exception) { }
        }
        activeTestProviders.clear()
        Tracker.injectProvidersCount = 0
    }

    private fun buildInjectedLocation(provider: String, lat: Double, lng: Double, alt: Double, acc: Float, speed: Float, bearing: Float): Location {
        val loc = Location(provider)
        loc.latitude = lat
        loc.longitude = lng
        loc.altitude = alt
        loc.accuracy = acc
        loc.speed = speed
        loc.bearing = bearing
        loc.time = System.currentTimeMillis()
        loc.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        if (Build.VERSION.SDK_INT >= 26) {
            loc.bearingAccuracyDegrees = 3f
            loc.speedAccuracyMetersPerSecond = 0.3f
            loc.verticalAccuracyMeters = 2f
        }
        return loc
    }

    private val injectTick = object : Runnable {
        override fun run() {
            if (!started || activeTestProviders.isEmpty()) return
            val mode = Tracker.injectMode
            if (mode != "berlin" && mode != "marib" && mode != "joystick" && mode != "teleport") {
                stopInjection()
                return
            }
            val lat: Double
            val lng: Double
            val alt: Double
            val acc: Float
            val speed: Float
            val bearing: Float
            when (mode) {
                "marib" -> {
                    lat = 15.4620 + Random.nextDouble(-0.000004, 0.000004)
                    lng = 45.3258 + Random.nextDouble(-0.000004, 0.000004)
                    alt = 1105.0
                    acc = 1.5f
                    speed = 0f
                    bearing = 0f
                }
                "berlin" -> {
                    lat = 52.5200 + Random.nextDouble(-0.000004, 0.000004)
                    lng = 13.4050 + Random.nextDouble(-0.000004, 0.000004)
                    alt = 34.0
                    acc = 1.5f
                    speed = 0f
                    bearing = 0f
                }
                "joystick" -> {
                    joyLat += 0.000028
                    joyLng += 0.000033
                    lat = joyLat
                    lng = joyLng
                    alt = 34.5 + Random.nextDouble(-0.3, 0.3)
                    acc = 1.5f + Random.nextFloat() * 1.2f
                    speed = 7.8f
                    bearing = 42f
                }
                else -> {
                    val pts = arrayOf(
                        Pair(50.1109, 8.6821),
                        Pair(52.5200, 13.4050),
                        Pair(48.8566, 2.3522)
                    )
                    val p = pts[teleportStep % pts.size]
                    teleportStep++
                    lat = p.first
                    lng = p.second
                    alt = 50.0
                    acc = 2.0f
                    speed = 0f
                    bearing = 0f
                }
            }
            try {
                for (p in activeTestProviders) {
                    val loc = buildInjectedLocation(p, lat, lng, alt, acc, speed, bearing)
                    lm.setTestProviderLocation(p, loc)
                }
            } catch (e: SecurityException) {
                Tracker.injectError = "NEED_MOCK_PERMISSION"
                Tracker.injectMode = ""
                stopInjection()
                Tracker.changed()
                return
            } catch (_: Exception) { }
            val delay = if (mode == "teleport") 4000L else 500L
            handler.postDelayed(this, delay)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        val now = SystemClock.elapsedRealtime()
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                motion.onAccel(event.values[0], event.values[1], event.values[2], now)
                Tracker.hasAccel = motion.hasData
                Tracker.isMoving = motion.isMoving(now)
                Tracker.motionLevel = motion.level
            }
            Sensor.TYPE_PRESSURE -> {
                baro.onPressure(event.values[0])
                Tracker.hasBaro = baro.available
                Tracker.baroDelta = baro.delta()
                if (baro.available) Tracker.sessionAscent = baro.ascent
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            Tracker.last[l.provider ?: ""] = l
            if (l.provider == LocationManager.GPS_PROVIDER) {
                val now = SystemClock.elapsedRealtime()
                if (Tracker.firstGpsSec < 0) {
                    Tracker.firstGpsSec = ((now - Tracker.startElapsed) / 1000).toInt()
                }
                if (l.hasBearing() && l.speed > 1.5f) {
                    val prevB = lastBearing
                    if (prevB != null) {
                        var diff = abs(l.bearing - prevB)
                        if (diff > 180f) diff = 360f - diff
                        if (diff >= 25f) sharpTurnAt = now
                    }
                    lastBearing = l.bearing
                }
                integrityEngine.onGpsFix(l, now)
                val still = motion.hasData && !motion.isMoving(now)
                Tracker.filteredFix = kalman.process(l.latitude, l.longitude, l.accuracy, System.currentTimeMillis(), still)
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
            val list = ArrayList<SatInfo>(s.satelliteCount)
            for (i in 0 until s.satelliteCount) {
                val u = s.usedInFix(i)
                val c = s.getConstellationType(i)
                val cn0 = s.getCn0DbHz(i)
                list.add(SatInfo(s.getSvid(i), c, s.getAzimuthDegrees(i), s.getElevationDegrees(i), cn0, u))
                if (u) {
                    used++
                    cn0Sum += cn0
                    val n = constellation(c)
                    per[n] = (per[n] ?: 0) + 1
                }
            }
            Tracker.satsVisible = s.satelliteCount
            Tracker.satsUsed = used
            Tracker.cn0 = if (used > 0) cn0Sum / used else 0f
            Tracker.satsDetail = per.entries.joinToString("، ") { "${it.key}:${it.value}" }
            Tracker.satsList = list
            Tracker.changed()
        }
    }

    private fun adaptiveConfig(now: Long): Pair<Long, Long> {
        val baseMs = intervalSec() * 1000L
        if (!adaptiveEnabled()) {
            Tracker.adaptiveMode = "ثابت (كل ${intervalSec()} ث)"
            val poll = if (Tracker.uiVisible) 1000L else (baseMs / 2).coerceIn(1000L, 15_000L)
            return Pair(poll, baseMs)
        }
        val g = fresh(LocationManager.GPS_PROVIDER)
        val spd = if (g != null && g.hasSpeed()) g.speed else 0f
        val still = motion.hasData && !motion.isMoving(now) && spd < 0.5f
        val fastOrTurn = spd > 6f || (sharpTurnAt > 0L && now - sharpTurnAt < 10_000L)
        return when {
            fastOrTurn -> {
                val rec = (baseMs / 2).coerceAtLeast(3000L)
                Tracker.adaptiveMode = "تكيفي: سرعة/انعطاف (دقة عالية • ${rec / 1000} ث)"
                Pair(1000L, rec)
            }
            still -> {
                val poll = if (Tracker.uiVisible) 3000L else maxOf(baseMs, 15_000L)
                val rec = maxOf(baseMs, 20_000L)
                Tracker.adaptiveMode = "تكيفي: ثبات (توفير بطارية)"
                Pair(poll, rec)
            }
            else -> {
                val poll = if (Tracker.uiVisible) 1000L else (baseMs / 2).coerceIn(1000L, 10_000L)
                Tracker.adaptiveMode = "تكيفي: حركة عادية (${baseMs / 1000} ث)"
                Pair(poll, baseMs)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerLocation(desiredMinTime: Long = -1L): Boolean {
        val minTime = if (desiredMinTime > 0L) desiredMinTime
        else if (Tracker.uiVisible) 1000L else (intervalSec() * 500L).coerceIn(1000L, 15000L)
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

    private val tick = object : Runnable {
        override fun run() {
            if (!started) return
            val now = SystemClock.elapsedRealtime()
            try {
                if (wakeLock?.isHeld == false) wakeLock?.acquire(WAKE_TIMEOUT_MS)
                Tracker.isMoving = motion.isMoving(now)
                readEnvironment()
                updateTower()
                val ipGap = if (Tracker.ip == null) 30_000L else 120_000L
                if (now - lastIpAt >= ipGap) refreshIp()

                Tracker.integrity = integrityEngine.evaluate(
                    gps = fresh(LocationManager.GPS_PROVIDER),
                    net = fresh(LocationManager.NETWORK_PROVIDER),
                    sats = Tracker.satsList,
                    cells = Tracker.cells,
                    ip = Tracker.ip,
                    vpn = Tracker.vpn,
                    proxyActive = Tracker.proxyConfig.isReady,
                    hasAccel = Tracker.hasAccel,
                    isMoving = Tracker.isMoving,
                    wifiBssid = Tracker.wifiBssid,
                    wifiStore = wifiStore,
                    ignoreMock = Tracker.ignoreMockForTest,
                    nowElapsedMs = now,
                    rfSim = Tracker.injectMode == "rf"
                )

                val (pollMs, recordGapMs) = adaptiveConfig(now)
                if (prefs.getBoolean("record", true) && now - lastRecordAt >= recordGapMs - 300) record()
                if (!registerLocation(pollMs)) Tracker.lastError = "خدمة الموقع مغلقة أو غير متاحة."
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
        readWifi()
    }

    private fun isVpn(): Boolean = try {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    } catch (e: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun readWifi() {
        try {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            if (!wm.isWifiEnabled) {
                Tracker.wifiLine = "مغلق"
                Tracker.wifiBssid = ""
            } else {
                val i = wm.connectionInfo
                val near = try { wm.scanResults.size } catch (e: SecurityException) { -1 }
                val ssid = i?.ssid?.trim('"') ?: ""
                val bssid = if (i != null && i.networkId != -1) (i.bssid ?: "") else ""
                Tracker.wifiBssid = bssid
                val conn = if (i != null && i.networkId != -1)
                    "متصل بـ ${ssid} (${i.rssi} dBm)" else "غير متصل"
                val bssidTag = if (wifiStore.isValidBssid(bssid)) " • BSSID $bssid" else ""
                Tracker.wifiLine = conn + (if (near >= 0) " • قريبة: ${near}" else "") + bssidTag
            }
        } catch (e: Exception) {
            Tracker.wifiLine = "غير متاح"
            Tracker.wifiBssid = ""
        }
    }

    private fun refreshIp() {
        if (ipLoading) return
        ipLoading = true
        lastIpAt = SystemClock.elapsedRealtime()
        val cfg = Tracker.proxyConfig
        Thread {
            var errReason = ""
            val r = try {
                ProxyClient.fetchIp(cfg)
            } catch (e: Exception) {
                errReason = ProxyClient.lastFailureReason.ifBlank {
                    ProxyClient.classifyError(e.message ?: "fetch_failed")
                }
                null
            }
            handler.post {
                ipLoading = false
                if (r != null) {
                    val prevIp = Tracker.ip?.ip.orEmpty()
                    Tracker.ip = r
                    Tracker.ipError = false
                    Tracker.ipErrorReason = ""
                    Tracker.ipLastUpdatedAt = System.currentTimeMillis()
                    if (prevIp.isNotBlank() && prevIp != r.ip) {
                        SessionTelemetryStore.recordDiff("ip:${prevIp.takeLast(4)}->${r.ip.takeLast(4)}(${r.country})")
                    }
                } else {
                    Tracker.ipError = true
                    Tracker.ipErrorReason = errReason.ifBlank { "Timeout/Network" }
                    SessionTelemetryStore.recordDiff("ip_err:${Tracker.ipErrorReason.take(24)}")
                }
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
        val cfg = Tracker.proxyConfig
        Thread {
            var msg = ""
            var pos: Triple<Double, Double, Int>? = null
            try {
                val url = "https://opencellid.org/cell/get?key=${key}&mcc=${reg.mcc}&mnc=${reg.mnc}" +
                    "&lac=${reg.area}&cellid=${reg.id}&format=json"
                val j = ProxyClient.getJson(url, cfg)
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

    private fun record() {
        val maxAcc = prefs.getInt("maxacc", 0)
        var g = fresh(LocationManager.GPS_PROVIDER)
        var n = fresh(LocationManager.NETWORK_PROVIDER)
        if (maxAcc > 0) {
            if (g != null && g.accuracy > maxAcc) g = null
            if (n != null && n.accuracy > maxAcc) n = null
        }
        if (g == null && n == null) return
        val nowE = SystemClock.elapsedRealtime()
        val still = motion.hasData && !motion.isMoving(nowE)

        val fGps = if (g != null) Tracker.filteredFix ?: BestFix(g.latitude, g.longitude, g.accuracy) else null
        val reg = Tracker.cells.firstOrNull { it.registered }
        val ip = Tracker.ip
        val tp = Tracker.towerPos
        val speedVal = if (g != null && g.hasSpeed()) (if (still && g.speed < 0.8f) 0f else g.speed) else null
        val row = Row(
            ts = System.currentTimeMillis(), session = Tracker.session,
            gpsLat = fGps?.lat, gpsLng = fGps?.lng, gpsAcc = g?.accuracy,
            netLat = n?.latitude, netLng = n?.longitude, netAcc = n?.accuracy,
            sats = Tracker.satsUsed, cell = reg?.plain() ?: "", ip = ip?.ip ?: "",
            ipLat = ip?.lat, ipLng = ip?.lng,
            towerLat = tp?.first, towerLng = tp?.second, towerRange = tp?.third,
            speed = speedVal,
            alt = if (g != null && g.hasAltitude() && g.accuracy <= 35f) g.altitude else null,
            mock = (g?.mockFlag() ?: false) || (n?.mockFlag() ?: false)
        )
        val b = row.best ?: return

        val prev = lastInserted
        if (prefs.getBoolean("smart", true) && prev != null && nowE - lastInsertAt < 60_000L) {
            val d = meters(prev.lat, prev.lng, b.lat, b.lng)
            val threshold = if (still) maxOf(14f, 0.75f * (prev.acc + b.acc)) else maxOf(8f, 0.5f * (prev.acc + b.acc))
            val slow = row.speed == null || row.speed < 0.5f
            if (d < threshold && slow) {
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

        val a = anchor
        if (a == null || anchorIsGps != row.isGps) {
            anchor = b
            anchorIsGps = row.isGps
        } else {
            val d = stepDist(a, b)
            val allowMove = !still || d > maxOf(18f, a.acc + b.acc)
            if (d > 0f && allowMove) {
                Tracker.sessionDist += d
                anchor = b
            }
        }
        Tracker.sessionPoints++
        val sp = row.speed
        if (sp != null && sp < 90f && sp > Tracker.sessionMaxMs) Tracker.sessionMaxMs = sp

        if (!baro.available) {
            val alt = row.alt
            if (alt != null && g != null && g.accuracy <= 25f) {
                val ref = altRef
                if (ref == null) {
                    altRef = alt
                } else {
                    val diff = alt - ref
                    if (abs(diff) > 25.0) {
                        altRef = alt
                    } else if (diff >= 3.0) {
                        Tracker.sessionAscent += diff.toFloat()
                        altRef = alt
                    } else if (diff <= -3.0) {
                        altRef = alt
                    }
                }
            }
        }
    }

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
        val ir = Tracker.integrity
        val text = "${src} • ثقة ${ir.score}% (${ir.level}) • ${Tracker.satsUsed} قمر • ${fmtDist(Tracker.sessionDist)}"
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
