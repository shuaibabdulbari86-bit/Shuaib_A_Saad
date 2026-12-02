package com.example.locationlab

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * الواجهة فقط: التتبع نفسه يعمل في TrackingService (خدمة أمامية) ويستمر في الخلفية.
 * هذه الشاشة تعرض الحالة وتتحكم بالإعدادات وتدير السجل والتصدير والخريطة.
 */
class MainActivity : AppCompatActivity() {

    private val fine = Manifest.permission.ACCESS_FINE_LOCATION
    private val coarse = Manifest.permission.ACCESS_COARSE_LOCATION
    private val gpsP = "gps"
    private val netP = "network"

    private lateinit var db: Db
    private lateinit var prefs: SharedPreferences

    private lateinit var liveView: ScrollView
    private lateinit var histView: ScrollView
    private lateinit var mapBox: LinearLayout
    private lateinit var mapView: WebView
    private lateinit var mapLabel: TextView
    private lateinit var liveText: TextView
    private lateinit var histText: TextView
    private lateinit var sessionsBox: LinearLayout
    private lateinit var startBtn: Button
    private lateinit var keyEdit: EditText
    private var tabBtns: List<Button> = emptyList()

    private var askedNotif = false
    private var autoBoxRef: CheckBox? = null
    private var mapSession = -1L      // -1 كل السجل، -2 آخر جلسة، غير ذلك رقم الجلسة
    private var gpxSession = -1L

    private val intervals = intArrayOf(5, 10, 30, 60)
    private val accLimits = intArrayOf(0, 50, 100, 500)

    private val csvLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            if (uri != null) writeCsv(uri)
        }
    private val gpxLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
            if (uri != null) writeGpx(uri, gpxSession)
        }

    // ---------------------------------------------------------------- بناء الواجهة

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun btn(t: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.setOnClickListener { onClick() }
        return b
    }

    private fun label(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.setPadding(dp(4), dp(10), dp(4), dp(2))
        return v
    }

    private fun spinner(items: List<String>, selected: Int, onPick: (Int) -> Unit): Spinner {
        val s = Spinner(this)
        s.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        s.setSelection(selected)
        s.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { onPick(pos) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        return s
    }

    private fun vbox(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        l.setPadding(dp(12), dp(8), dp(12), dp(16))
        return l
    }

    private fun weighted() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = Db.get(this)
        prefs = getSharedPreferences("lab", MODE_PRIVATE)

        // الشريط العلوي
        val bar = LinearLayout(this)
        val btns = ArrayList<Button>()
        listOf("مباشر", "السجل", "الخريطة").forEachIndexed { i, name ->
            val b = btn(name) { show(i) }
            btns.add(b)
            bar.addView(b, weighted())
        }
        tabBtns = btns

        // ---- تبويب المباشر
        startBtn = btn("بدء التتبع") { if (Tracker.running) stopTracking() else startTracking() }

        val recordBox = CheckBox(this)
        recordBox.text = "سجّل القراءات في السجل"
        recordBox.isChecked = prefs.getBoolean("record", true)
        recordBox.setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("record", c).apply() }

        val smartBox = CheckBox(this)
        smartBox.text = "تسجيل ذكي: تخطّي القراءات المتكررة عند الثبات"
        smartBox.isChecked = prefs.getBoolean("smart", true)
        smartBox.setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("smart", c).apply() }

        val autoBox = CheckBox(this)
        autoBox.text = "استئناف التتبع تلقائيًا بعد إعادة تشغيل الجوال أو تحديث التطبيق"
        autoBox.isChecked = prefs.getBoolean("autostart", false) && hasBg()
        autoBox.setOnCheckedChangeListener { _, checked ->
            if (!checked) {
                prefs.edit().putBoolean("autostart", false).apply()
            } else if (!hasFine()) {
                autoBox.isChecked = false
                toast("امنح إذن الموقع أولًا بالضغط على «بدء التتبع».")
            } else if (!hasBg()) {
                AlertDialog.Builder(this)
                    .setMessage("لاستئناف التتبع بعد إعادة التشغيل يشترط أندرويد إذن الموقع «السماح طوال الوقت». سيُفتح لك طلب الإذن أو صفحة الإعدادات.")
                    .setPositiveButton("متابعة") { _, _ ->
                        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 3)
                    }
                    .setNegativeButton("إلغاء") { _, _ -> autoBox.isChecked = false }
                    .setOnCancelListener { autoBox.isChecked = false }
                    .show()
            } else {
                prefs.edit().putBoolean("autostart", true).apply()
            }
        }
        autoBoxRef = autoBox

        val intervalSpin = spinner(
            intervals.map { "كل $it ثانية" },
            intervals.indexOf(prefs.getInt("interval", 10)).coerceAtLeast(0)
        ) { prefs.edit().putInt("interval", intervals[it]).apply() }

        val accSpin = spinner(
            accLimits.map { if (it == 0) "بلا حد" else "أسوأ من $it م" },
            accLimits.indexOf(prefs.getInt("maxacc", 0)).coerceAtLeast(0)
        ) { prefs.edit().putInt("maxacc", accLimits[it]).apply() }

        keyEdit = EditText(this)
        keyEdit.hint = "مفتاح OpenCellID (اختياري)"
        keyEdit.setSingleLine()
        keyEdit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        keyEdit.setText(prefs.getString("ocid", ""))
        val saveKey = btn("حفظ المفتاح / إعادة بحث البرج") {
            prefs.edit().putString("ocid", keyEdit.text.toString().trim()).apply()
            Tracker.towerSig = ""
            toast("تم الحفظ")
        }
        val batteryBtn = btn("إعدادات البطارية (للتشغيل الطويل)") {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
        val hint = TextView(this)
        hint.textSize = 12f
        hint.text = "لتشغيل مستقر في الخلفية: اجعل التطبيق «بدون قيود» في البطارية، وفعّل التشغيل التلقائي إن وُجد (شاومي، هواوي، سامسونج…)."

        liveText = TextView(this)
        liveText.textSize = 13f
        liveText.setPadding(dp(4), dp(8), dp(4), dp(8))

        val liveCol = vbox()
        liveCol.addView(startBtn)
        liveCol.addView(recordBox)
        liveCol.addView(smartBox)
        liveCol.addView(autoBox)
        liveCol.addView(label("فترة التسجيل"))
        liveCol.addView(intervalSpin)
        liveCol.addView(label("تجاهل القراءات ذات دقة"))
        liveCol.addView(accSpin)
        liveCol.addView(keyEdit)
        liveCol.addView(saveKey)
        liveCol.addView(batteryBtn)
        liveCol.addView(hint)
        liveCol.addView(liveText)
        liveView = ScrollView(this)
        liveView.addView(liveCol)

        // ---- تبويب السجل
        histText = TextView(this)
        histText.textSize = 13f
        histText.setPadding(dp(4), dp(8), dp(4), dp(8))
        sessionsBox = LinearLayout(this)
        sessionsBox.orientation = LinearLayout.VERTICAL
        val histCol = vbox()
        histCol.addView(btn("تصدير كل السجل CSV") { csvLauncher.launch("location_history.csv") })
        histCol.addView(btn("تصدير كل السجل GPX") { gpxSession = -1L; gpxLauncher.launch("location_history.gpx") })
        histCol.addView(btn("مسح كل السجل") {
            confirm("حذف كل السجل نهائيًا؟") {
                db.clear()
                Tracker.savedCount = 0
                refreshHistory()
            }
        })
        histCol.addView(histText)
        histCol.addView(sessionsBox)
        histView = ScrollView(this)
        histView.addView(histCol)

        // ---- تبويب الخريطة
        mapView = WebView(this)
        mapView.settings.javaScriptEnabled = true
        mapView.settings.domStorageEnabled = true
        mapLabel = TextView(this)
        mapLabel.setPadding(dp(8), dp(4), dp(8), dp(4))
        val mapBar = LinearLayout(this)
        mapBar.addView(btn("كل السجل") { mapSession = -1L; loadMap() }, weighted())
        mapBar.addView(btn("آخر جلسة") { mapSession = -2L; loadMap() }, weighted())
        mapBox = LinearLayout(this)
        mapBox.orientation = LinearLayout.VERTICAL
        mapBox.addView(mapBar)
        mapBox.addView(mapLabel)
        mapBox.addView(mapView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val frame = FrameLayout(this)
        frame.addView(liveView)
        frame.addView(histView)
        frame.addView(mapBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        show(0)
    }

    private fun confirm(msg: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton("حذف") { _, _ -> onYes() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun show(i: Int) {
        liveView.visibility = if (i == 0) View.VISIBLE else View.GONE
        histView.visibility = if (i == 1) View.VISIBLE else View.GONE
        mapBox.visibility = if (i == 2) View.VISIBLE else View.GONE
        tabBtns.forEachIndexed { k, b -> b.alpha = if (k == i) 1f else 0.5f }
        if (i == 1) refreshHistory()
        if (i == 2) loadMap()
    }

    // ---------------------------------------------------------------- دورة الحياة

    override fun onStart() {
        super.onStart()
        Tracker.uiVisible = true
        Tracker.onChange = { render() }
        if (!Tracker.running) Tracker.savedCount = db.count()
        if (prefs.getBoolean("wasRunning", false) && !Tracker.running) {
            prefs.edit().putBoolean("wasRunning", false).apply()
            toast("توقف التتبع السابق بشكل غير متوقع (غالبًا بسبب قيود البطارية).")
        }
        Tracker.service?.refreshNow()
        render()
    }

    override fun onStop() {
        super.onStop()
        Tracker.uiVisible = false
        Tracker.onChange = null
        Tracker.service?.refreshNow()
    }

    override fun onDestroy() {
        mapView.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- الأذونات والتشغيل

    private fun hasFine() =
        ContextCompat.checkSelfPermission(this, fine) == PackageManager.PERMISSION_GRANTED

    private fun hasBg() = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasNotif() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun startTracking() {
        if (!hasFine()) {
            ActivityCompat.requestPermissions(this, arrayOf(fine, coarse), 1)
            return
        }
        if (!hasNotif() && !askedNotif) {
            askedNotif = true
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            return
        }
        Tracker.lastError = ""
        ContextCompat.startForegroundService(
            this, Intent(this, TrackingService::class.java).setAction(TrackingService.ACTION_START)
        )
    }

    private fun stopTracking() {
        startService(Intent(this, TrackingService::class.java).setAction(TrackingService.ACTION_STOP))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        when (code) {
            1 -> if (hasFine()) startTracking() else toast("بدون إذن الموقع الدقيق لا يعمل التطبيق. اختر «الدقيق».")
            2 -> startTracking()
            3 -> if (hasBg()) {
                prefs.edit().putBoolean("autostart", true).apply()
                toast("تم تفعيل الاستئناف التلقائي.")
            } else {
                prefs.edit().putBoolean("autostart", false).apply()
                autoBoxRef?.isChecked = false
                toast("لم يُمنح «السماح طوال الوقت». فعّله من إعدادات التطبيق ثم أعد المحاولة.")
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (e: Exception) { }
            }
        }
    }

    // ---------------------------------------------------------------- العرض المباشر

    private fun line(label: String, l: android.location.Location?): String {
        if (l == null) return "$label: لا قراءة بعد\n"
        return String.format(Locale.US, "%s: %.5f, %.5f  ±%.0f م  (قبل %d ث)\n",
            label, l.latitude, l.longitude, l.accuracy, Tracker.ageSec(l))
    }

    private fun render() {
        val t = Tracker
        startBtn.text = if (t.running) "إيقاف التتبع" else "بدء التتبع"
        val sb = StringBuilder()
        if (t.lastError.isNotEmpty()) sb.append("⚠ ${t.lastError}\n\n")
        if (t.running) {
            sb.append("الحالة: يعمل، ويستمر حتى بعد إغلاق التطبيق أو الشاشة\n")
            sb.append("الجلسة #${t.session}: ${fmtDur(System.currentTimeMillis() - t.sessionStart)} • ${fmtDist(t.sessionDist)} • ${t.sessionPoints} نقطة\n")
            sb.append(String.format(Locale.US, "أقصى سرعة %.1f كم/س • صعود %.0f م • تخطّي %d قراءة مكررة\n",
                t.sessionMaxMs * 3.6f, t.sessionAscent, t.skipped))
            if (t.firstGpsSec >= 0) sb.append("أول إشارة GPS بعد ${t.firstGpsSec} ث من البدء\n")
        } else {
            sb.append("الحالة: متوقف\n")
        }
        sb.append("\n")

        val gps = t.last[gpsP]
        val net = t.last[netP]
        val ref = t.fresh(gpsP, 30) ?: t.fresh(netP, 30)

        sb.append(line("GPS", gps))
        if (gps != null && t.fresh(gpsP, 30) != null) {
            val parts = ArrayList<String>()
            if (gps.hasSpeed()) parts.add(String.format(Locale.US, "السرعة %.1f كم/س", gps.speed * 3.6f))
            if (gps.hasAltitude()) parts.add(String.format(Locale.US, "الارتفاع %.0f م", gps.altitude))
            if (parts.isNotEmpty()) sb.append("   ").append(parts.joinToString(" • ")).append("\n")
        }
        sb.append(line("Network (واي فاي + أبراج)", net))
        if ((gps != null && gps.mockFlag()) || (net != null && net.mockFlag())) {
            sb.append("⚠ موقع وهمي (Mock): هناك تطبيق يغيّر موقعك.\n")
        }
        if (gps != null && net != null) {
            sb.append("المسافة بين GPS وNetwork: ${fmtDist(gps.distanceTo(net))}\n")
        }
        sb.append("الأقمار: ${t.satsVisible} مرئي، ${t.satsUsed} مستخدم")
        if (t.satsUsed > 0) sb.append(String.format(Locale.US, " • متوسط الإشارة %.0f dB-Hz", t.cn0))
        if (t.satsDetail.isNotEmpty()) sb.append(" (${t.satsDetail})")
        sb.append("\n")
        if (t.wifiLine.isNotEmpty()) sb.append(t.wifiLine).append("\n")

        sb.append("\n")
        val ip = t.ip
        if (ip != null) {
            sb.append("IP: ${ip.ip} — ${ip.city}، ${ip.country}\nالشركة: ${ip.org}\n")
            var farKm = -1f
            if (ip.lat != null && ip.lng != null && ref != null) {
                val d = meters(ref.latitude, ref.longitude, ip.lat, ip.lng)
                farKm = d / 1000f
                sb.append("بُعد موقع الـ IP عن موقعك: ${fmtDist(d)}\n")
            }
            sb.append("VPN على الجوال: ${if (t.vpn) "مفعّل" else "غير مفعّل"}\n")
            val localTz = TimeZone.getDefault().id
            if (ip.timezone.isNotEmpty()) {
                sb.append("المنطقة الزمنية: الجهاز $localTz | الـ IP ${ip.timezone} → ${if (localTz == ip.timezone) "متطابقة" else "مختلفة"}\n")
            }
            if (farKm > 50f) {
                sb.append(if (t.vpn) "التفسير: الفرق متوقع لأن الـ IP يتبع سيرفر الـ VPN.\n"
                else "التفسير: لا VPN، فغالبًا موقع مزود الإنترنت بعيد عن مكانك.\n")
            }
        } else {
            sb.append(if (t.ipError) "IP: تعذّر الجلب (تأكد من الإنترنت)\n" else "IP: جارٍ الجلب...\n")
        }

        sb.append("\nأبراج الجوال (★ = المتصل به):\n")
        if (t.cells.isEmpty()) {
            sb.append("لا بيانات (لا شريحة، أو لم تُمنح الموقع الدقيق، أو لم يبدأ التتبع)\n")
        } else {
            t.cells.forEach { sb.append(it.text()).append("\n") }
        }
        val tp = t.towerPos
        if (tp != null) {
            sb.append(String.format(Locale.US, "موقع البرج (OpenCellID): %.5f, %.5f — نطاق ~%d م\n", tp.first, tp.second, tp.third))
            if (ref != null) {
                sb.append("يبعد البرج عنك: ${fmtDist(meters(ref.latitude, ref.longitude, tp.first, tp.second))}\n")
            }
        } else if (t.towerLine.isNotEmpty()) {
            sb.append(t.towerLine).append("\n")
        }

        sb.append("\nالسجل: ${t.savedCount} قراءة محفوظة")
        liveText.text = sb.toString()
    }

    // ---------------------------------------------------------------- السجل

    private fun hms(ts: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ts))
    private fun iso(ts: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(ts))

    private fun refreshHistory() {
        Thread {
            val rows = db.all(-1L)
            val sessions = summarize(rows)
            val accs = rows.mapNotNull { it.gpsAcc }
            val total = sessions.sumOf { it.dist.toDouble() }.toFloat()
            val sb = StringBuilder()
            if (rows.isEmpty()) {
                sb.append("السجل فارغ. ابدأ التتبع مع تفعيل التسجيل.")
            } else {
                sb.append("القراءات: ${rows.size} في ${sessions.size} جلسة\n")
                sb.append("من ${hms(rows.first().ts)}\nإلى ${hms(rows.last().ts)}\n")
                sb.append("المسافة الإجمالية التقريبية: ${fmtDist(total)}\n")
                val gpsRows = rows.count { it.isGps }
                sb.append("فيها GPS: ${gpsRows}، وNetwork فقط: ${rows.size - gpsRows}\n")
                if (accs.isNotEmpty()) sb.append(String.format(Locale.US, "متوسط دقة GPS: %.1f م\n", accs.average()))
            }
            runOnUiThread {
                Tracker.savedCount = rows.size
                histText.text = sb.toString()
                fillSessions(sessions.take(30))
            }
        }.start()
    }

    private fun fillSessions(list: List<SessionInfo>) {
        sessionsBox.removeAllViews()
        for (s in list) {
            val title = TextView(this)
            val name = if (s.id == 0L) "جلسات قديمة" else "جلسة #${s.id}"
            title.text = "$name  ${hms(s.start)}\nالمدة ${fmtDur(s.end - s.start)} • ${fmtDist(s.dist)} • ${s.count} قراءة (GPS ${s.gpsCount})\n" +
                String.format(Locale.US, "أقصى سرعة %.1f كم/س • متوسط الحركة %.1f كم/س • صعود %.0f م", s.maxKmh, s.avgKmh, s.ascent)
            title.setPadding(dp(4), dp(14), dp(4), dp(2))
            val row = LinearLayout(this)
            row.addView(btn("خريطة") { mapSession = s.id; show(2) }, weighted())
            row.addView(btn("GPX") { gpxSession = s.id; gpxLauncher.launch("session_${s.id}.gpx") }, weighted())
            row.addView(btn("حذف") {
                confirm("حذف ${name}؟") { db.deleteSession(s.id); refreshHistory() }
            }, weighted())
            sessionsBox.addView(title)
            sessionsBox.addView(row)
        }
    }

    private fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

    private fun writeCsv(uri: Uri) {
        Thread {
            val msg = try {
                val rows = db.all(-1L)
                val out = contentResolver.openOutputStream(uri) ?: throw IllegalStateException("لا يمكن فتح الملف")
                out.bufferedWriter(Charsets.UTF_8).use { w ->
                    w.write("session,time_iso,gps_lat,gps_lng,gps_acc,net_lat,net_lng,net_acc,sats_used,cell,ip,ip_lat,ip_lng,tower_lat,tower_lng,tower_range,speed_ms,alt_m,mock\n")
                    for (r in rows) {
                        w.write(
                            listOf(
                                r.session.toString(), iso(r.ts),
                                r.gpsLat?.toString() ?: "", r.gpsLng?.toString() ?: "", r.gpsAcc?.toString() ?: "",
                                r.netLat?.toString() ?: "", r.netLng?.toString() ?: "", r.netAcc?.toString() ?: "",
                                r.sats.toString(), q(r.cell), q(r.ip),
                                r.ipLat?.toString() ?: "", r.ipLng?.toString() ?: "",
                                r.towerLat?.toString() ?: "", r.towerLng?.toString() ?: "", r.towerRange?.toString() ?: "",
                                r.speed?.toString() ?: "", r.alt?.toString() ?: "", if (r.mock) "1" else "0"
                            ).joinToString(",") + "\n"
                        )
                    }
                }
                "تم تصدير ${rows.size} قراءة."
            } catch (e: Exception) {
                "تعذّر الحفظ: ${e.message}"
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    private fun writeGpx(uri: Uri, session: Long) {
        Thread {
            val msg = try {
                val rows = db.all(session).filter { it.best != null }
                val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("UTC")
                val out = contentResolver.openOutputStream(uri) ?: throw IllegalStateException("لا يمكن فتح الملف")
                out.bufferedWriter(Charsets.UTF_8).use { w ->
                    w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                    w.write("<gpx version=\"1.1\" creator=\"LocationLab\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
                    w.write("<trk><name>Location Lab</name>\n")
                    for ((id, rs) in rows.groupBy { it.session }) {
                        w.write("<trkseg><!-- session $id -->\n")
                        for (r in rs) {
                            val b = r.best ?: continue
                            val ele = if (r.isGps && r.alt != null) "<ele>${r.alt}</ele>" else ""
                            w.write("<trkpt lat=\"${b.lat}\" lon=\"${b.lng}\">$ele<time>${fmt.format(Date(r.ts))}</time></trkpt>\n")
                        }
                        w.write("</trkseg>\n")
                    }
                    w.write("</trk></gpx>\n")
                }
                "تم تصدير ${rows.size} نقطة."
            } catch (e: Exception) {
                "تعذّر الحفظ: ${e.message}"
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    // ---------------------------------------------------------------- الخريطة

    private fun loadMap() {
        val sel = mapSession
        Thread {
            var rows = db.all(-1L)
            val target = if (sel == -2L) (rows.maxOfOrNull { it.session } ?: -1L) else sel
            if (target >= 0) rows = rows.filter { it.session == target }
            val pts = rows.filter { it.best != null }
            val sp = speedsOf(pts)
            val step = maxOf(1, pts.size / 1500)
            val sb = StringBuilder("[")
            var first = true
            pts.forEachIndexed { i, r ->
                if (i % step == 0) {
                    val b = r.best ?: return@forEachIndexed
                    if (!first) sb.append(",")
                    first = false
                    val kmh = (sp[i] * 3.6f).coerceIn(0f, 200f)
                    sb.append("[").append(b.lat).append(",").append(b.lng).append(",")
                        .append(if (r.isGps) 0 else 1).append(",")
                        .append(String.format(Locale.US, "%.1f", kmh)).append("]")
                }
            }
            sb.append("]")
            val towers = LinkedHashMap<String, Triple<Double, Double, Int>>()
            for (r in rows) {
                val a = r.towerLat
                val b = r.towerLng
                if (a != null && b != null) {
                    towers[String.format(Locale.US, "%.4f,%.4f", a, b)] = Triple(a, b, r.towerRange ?: 0)
                }
            }
            val tb = towers.values.take(100).joinToString(",", "[", "]") { "[" + it.first + "," + it.second + "," + it.third + "]" }
            val html = MAP_HTML.replace("__POINTS__", sb.toString()).replace("__TOWERS__", tb)
            val title = (if (target >= 0) "جلسة #$target" else "كل السجل") + " — ${pts.size} نقطة"
            runOnUiThread {
                mapLabel.text = title
                mapView.loadDataWithBaseURL("https://appassets.local/", html, "text/html", "utf-8", null)
            }
        }.start()
    }

    companion object {
        private val MAP_HTML = """
<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.css">
<style>html,body,#m{height:100%;margin:0}
.box{position:absolute;z-index:999;left:8px;right:8px;background:#fff;color:#333;padding:6px 10px;border-radius:6px;font:13px sans-serif}
#e{top:8px;display:none}#lg{bottom:22px}
#tg{position:absolute;z-index:999;top:8px;right:8px;font:13px sans-serif;padding:6px 10px;border:0;border-radius:6px;background:#1f5fd6;color:#fff}
#bar{height:8px;border-radius:4px;margin-bottom:4px;background:linear-gradient(90deg,hsl(240,85%,45%),hsl(180,85%,45%),hsl(120,85%,45%),hsl(60,85%,45%),hsl(0,85%,45%))}
#lt{display:flex;justify-content:space-between}</style>
</head><body><div id="e" class="box"></div><div id="m"></div>
<button id="tg" style="display:none">المسار بلون واحد</button>
<div id="lg" class="box"><div id="bar"></div><div id="lt"><span id="lo"></span><span>السرعة (كم/س)</span><span id="hi"></span></div>
<div>نقاط برتقالية: Network فقط • دوائر رمادية: أبراج الجوال</div></div>
<script src="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.js"></script>
<script>
var pts = __POINTS__, towers = __TOWERS__;
var e = document.getElementById('e');
function msg(t){ e.style.display='block'; e.textContent=t; document.getElementById('lg').style.display='none'; }
if (typeof L === 'undefined') { msg('تعذّر تحميل الخريطة، تأكد من الإنترنت.'); }
else {
  var map = L.map('m').setView([20,20],2);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap'}).addTo(map);
  if (pts.length === 0) { msg('لا نقاط في السجل بعد.'); }
  else {
    var ll = pts.map(function(p){ return [p[0],p[1]]; });
    var solid = L.layerGroup(), colored = L.layerGroup();
    var line = L.polyline(ll,{color:'#1f5fd6',weight:4}).addTo(solid);
    var sorted = pts.map(function(p){ return p[3]; }).sort(function(a,b){ return a-b; });
    var lo = sorted[Math.floor(sorted.length*0.05)];
    var hi = sorted[Math.floor((sorted.length-1)*0.95)];
    if (hi - lo < 1) hi = lo + 1;
    document.getElementById('lo').textContent = lo.toFixed(0);
    document.getElementById('hi').textContent = hi.toFixed(0);
    function col(v){
      var t = Math.min(1, Math.max(0, (v-lo)/(hi-lo)));
      return 'hsl(' + Math.round(240*(1-t)) + ',85%,45%)';
    }
    for (var i = 1; i < pts.length; i++) {
      L.polyline([ll[i-1], ll[i]], {color: col(pts[i][3]), weight: 5}).addTo(colored);
    }
    colored.addTo(map);
    var tg = document.getElementById('tg');
    tg.style.display = 'block';
    tg.onclick = function(){
      if (map.hasLayer(colored)) { map.removeLayer(colored); solid.addTo(map); tg.textContent = 'تلوين بالسرعة'; }
      else { map.removeLayer(solid); colored.addTo(map); tg.textContent = 'المسار بلون واحد'; }
    };
    pts.forEach(function(p){
      if (p[2] === 1) L.circleMarker([p[0],p[1]],{radius:3,color:'#d17a1f',weight:1,fillOpacity:.9}).addTo(map);
    });
    towers.forEach(function(t){
      L.circle([t[0],t[1]],{radius:Math.max(t[2],50),color:'#777',weight:1,fillOpacity:.05}).addTo(map);
      L.circleMarker([t[0],t[1]],{radius:5,color:'#555',fillColor:'#999',fillOpacity:1}).addTo(map).bindTooltip('برج');
    });
    L.circleMarker(ll[0],{radius:8,color:'#17744f',fillColor:'#17744f',fillOpacity:1}).addTo(map).bindTooltip('البداية');
    L.circleMarker(ll[ll.length-1],{radius:8,color:'#c0392b',fillColor:'#c0392b',fillOpacity:1}).addTo(map).bindTooltip('النهاية');
    map.fitBounds(line.getBounds().pad(0.2),{maxZoom:17});
  }
}
</script></body></html>
"""
    }
}
