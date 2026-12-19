package com.example.locationlab

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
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
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class MainActivity : AppCompatActivity() {

    private val fine = Manifest.permission.ACCESS_FINE_LOCATION
    private val coarse = Manifest.permission.ACCESS_COARSE_LOCATION
    private val gpsP = "gps"
    private val netP = "network"
    private val rlm = "\u200F"

    private lateinit var db: Db
    private lateinit var prefs: SharedPreferences

    private lateinit var liveView: ScrollView
    private lateinit var histView: ScrollView
    private lateinit var mapBox: LinearLayout
    private lateinit var mapView: WebView
    private lateinit var mapLabel: TextView
    private lateinit var chartBox: LinearLayout
    private lateinit var chartTitle: TextView
    private lateinit var chartSummary: TextView
    private lateinit var speedChart: ChartView
    private lateinit var altChart: ChartView
    private lateinit var accChart: ChartView

    private lateinit var statusBadge: TextView
    private lateinit var startBtn: Button
    private lateinit var metricDur: TextView
    private lateinit var metricDist: TextView
    private lateinit var metricSpd: TextView
    private lateinit var integrityBadge: TextView
    private lateinit var integrityMeta: TextView
    private lateinit var integrityText: TextView
    private lateinit var stealthBox: CheckBox
    private lateinit var injectBtn: Button
    private lateinit var proxyBtn: Button
    private lateinit var auditBtn: Button
    private lateinit var sensorSummary: TextView
    private lateinit var skyplot: SkyplotView
    private lateinit var skyInfo: TextView
    private lateinit var netInfo: TextView
    private lateinit var cellInfo: TextView
    private lateinit var settingsToggle: Button
    private lateinit var settingsBody: LinearLayout
    private lateinit var histText: TextView
    private lateinit var sessionsBox: LinearLayout
    private lateinit var keyEdit: EditText
    private var tabBtns: List<Button> = emptyList()

    private var askedNotif = false
    private var autoBoxRef: CheckBox? = null
    private var mapSession = -1L
    private var gpxSession = -1L
    private var showingChart = false
    private var settingsOpen = false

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

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun isDark() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun cBg() = if (isDark()) 0xFF0F141A.toInt() else 0xFFF1F5F9.toInt()
    private fun cCard() = if (isDark()) 0xFF1A2029.toInt() else 0xFFFFFFFF.toInt()
    private fun cStroke() = if (isDark()) 0xFF2B3442.toInt() else 0xFFE2E8F0.toInt()
    private fun cText() = if (isDark()) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt()
    private fun cSub() = if (isDark()) 0xFF94A3B8.toInt() else 0xFF475569.toInt()
    private fun cAccent() = 0xFF2563EB.toInt()
    private fun cDanger() = 0xFFDC2626.toInt()
    private fun cSuccess() = 0xFF16A34A.toInt()
    private fun cWarn() = 0xFFD97706.toInt()

    private fun roundedBg(fill: Int, stroke: Int = 0, radiusDp: Int = 14): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(fill)
        d.cornerRadius = dp(radiusDp).toFloat()
        if (stroke != 0) d.setStroke(dp(1), stroke)
        return d
    }

    private fun card(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        l.background = roundedBg(cCard(), cStroke(), 14)
        l.setPadding(dp(14), dp(12), dp(14), dp(12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(12)
        l.layoutParams = lp
        return l
    }

    private fun cardTitle(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 14.5f
        v.setTypeface(null, Typeface.BOLD)
        v.setTextColor(cText())
        v.setPadding(0, 0, 0, dp(8))
        return v
    }

    private fun bodyText(): TextView {
        val v = TextView(this)
        v.textSize = 13f
        v.setTextColor(cSub())
        v.setLineSpacing(dp(3).toFloat(), 1f)
        v.textDirection = View.TEXT_DIRECTION_RTL
        return v
    }

    private fun pillBtn(t: String, fill: Int, textColor: Int = 0xFFFFFFFF.toInt(), onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.isAllCaps = false
        b.textSize = 13.5f
        b.setTextColor(textColor)
        b.background = roundedBg(fill, 0, 12)
        b.minHeight = dp(42)
        b.minimumHeight = dp(42)
        b.setPadding(dp(12), dp(6), dp(12), dp(6))
        b.setOnClickListener { onClick() }
        return b
    }

    private fun smallBtn(t: String, danger: Boolean = false, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.isAllCaps = false
        b.textSize = 12f
        val fill = if (danger) (if (isDark()) 0xFF3B1B1F.toInt() else 0xFFFEE2E2.toInt())
        else (if (isDark()) 0xFF252E3B.toInt() else 0xFFEFF6FF.toInt())
        val tc = if (danger) cDanger() else (if (isDark()) 0xFF93C5FD.toInt() else cAccent())
        b.setTextColor(tc)
        b.background = roundedBg(fill, 0, 10)
        b.minWidth = 0
        b.minimumWidth = 0
        b.minHeight = dp(36)
        b.minimumHeight = dp(36)
        b.setPadding(dp(4), dp(4), dp(4), dp(4))
        b.setOnClickListener { onClick() }
        return b
    }

    private fun label(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 12.5f
        v.setTextColor(cSub())
        v.setPadding(dp(2), dp(10), dp(2), dp(4))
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

    private fun metricTile(title: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.background = roundedBg(if (isDark()) 0xFF131820.toInt() else 0xFFF8FAFC.toInt(), cStroke(), 10)
        box.setPadding(dp(6), dp(8), dp(6), dp(8))
        val valView = TextView(this)
        valView.text = "—"
        valView.textSize = 14f
        valView.setTypeface(null, Typeface.BOLD)
        valView.setTextColor(cText())
        val lbl = TextView(this)
        lbl.text = title
        lbl.textSize = 11f
        lbl.setTextColor(cSub())
        box.addView(valView)
        box.addView(lbl)
        return Pair(box, valView)
    }

    private fun vbox(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        l.setPadding(dp(12), dp(10), dp(12), dp(18))
        return l
    }

    private fun weighted(marginEndDp: Int = 0): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        if (marginEndDp > 0) lp.marginEnd = dp(marginEndDp)
        return lp
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = Db.get(this)
        prefs = getSharedPreferences("lab", MODE_PRIVATE)
        Tracker.proxyConfig = ProxyConfig.load(prefs)

        val barWrap = LinearLayout(this)
        barWrap.setPadding(dp(12), dp(10), dp(12), dp(8))
        barWrap.setBackgroundColor(cBg())
        val bar = LinearLayout(this)
        bar.background = roundedBg(cCard(), cStroke(), 12)
        bar.setPadding(dp(4), dp(4), dp(4), dp(4))
        val btns = ArrayList<Button>()
        listOf("مباشر", "السجل", "الخريطة").forEachIndexed { i, name ->
            val b = Button(this)
            b.text = name
            b.isAllCaps = false
            b.textSize = 13.5f
            b.minHeight = dp(38)
            b.minimumHeight = dp(38)
            b.setPadding(dp(4), dp(4), dp(4), dp(4))
            b.setOnClickListener { show(i) }
            btns.add(b)
            bar.addView(b, weighted())
        }
        tabBtns = btns
        barWrap.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val heroCard = card()
        val topRow = LinearLayout(this)
        topRow.orientation = LinearLayout.HORIZONTAL
        topRow.gravity = Gravity.CENTER_VERTICAL
        statusBadge = TextView(this)
        statusBadge.textSize = 12f
        statusBadge.setTypeface(null, Typeface.BOLD)
        statusBadge.setPadding(dp(10), dp(4), dp(10), dp(4))
        val heroTitle = TextView(this)
        heroTitle.text = "حالة محرك التتبع"
        heroTitle.textSize = 15f
        heroTitle.setTypeface(null, Typeface.BOLD)
        heroTitle.setTextColor(cText())
        topRow.addView(heroTitle, weighted())
        topRow.addView(statusBadge)
        heroCard.addView(topRow)

        startBtn = pillBtn("بدء التتبع", cAccent()) { if (Tracker.running) stopTracking() else startTracking() }
        val startLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        startLp.topMargin = dp(10)
        startLp.bottomMargin = dp(10)
        heroCard.addView(startBtn, startLp)

        val metricsRow = LinearLayout(this)
        val (m1Box, m1Val) = metricTile("المدة")
        val (m2Box, m2Val) = metricTile("المسافة")
        val (m3Box, m3Val) = metricTile("أقصى سرعة")
        metricDur = m1Val
        metricDist = m2Val
        metricSpd = m3Val
        metricsRow.addView(m1Box, weighted(6))
        metricsRow.addView(m2Box, weighted(6))
        metricsRow.addView(m3Box, weighted())
        heroCard.addView(metricsRow)

        val integrityCard = card()
        val intTop = LinearLayout(this)
        intTop.orientation = LinearLayout.HORIZONTAL
        intTop.gravity = Gravity.CENTER_VERTICAL
        val intTitle = TextView(this)
        intTitle.text = "درع الحماية وكشف التزييف (10 طبقات)"
        intTitle.textSize = 14f
        intTitle.setTypeface(null, Typeface.BOLD)
        intTitle.setTextColor(cText())
        integrityBadge = TextView(this)
        integrityBadge.textSize = 12f
        integrityBadge.setTypeface(null, Typeface.BOLD)
        integrityBadge.setPadding(dp(10), dp(4), dp(10), dp(4))
        intTop.addView(intTitle, weighted())
        intTop.addView(integrityBadge)
        integrityCard.addView(intTop)

        integrityMeta = bodyText()
        integrityMeta.textSize = 12f
        integrityMeta.setPadding(0, dp(6), 0, dp(2))
        integrityCard.addView(integrityMeta)

        integrityText = bodyText()
        integrityText.setPadding(0, dp(4), 0, dp(6))
        integrityCard.addView(integrityText)

        stealthBox = CheckBox(this)
        stealthBox.text = "وضع المهاجم الخفي (تجاهل علامة Mock لاختبار الطبقات 2–10)"
        stealthBox.textSize = 12f
        stealthBox.setTextColor(cSub())
        stealthBox.isChecked = Tracker.ignoreMockForTest
        stealthBox.setOnCheckedChangeListener { _, checked ->
            Tracker.ignoreMockForTest = checked
            Tracker.service?.refreshNow()
            render()
        }
        integrityCard.addView(stealthBox)

        val secBtnRow = LinearLayout(this)
        val secLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        secLp.topMargin = dp(6)
        auditBtn = smallBtn("الحوادث (0)") { showSecurityLog() }
        injectBtn = smallBtn("تثبيت وحقن") { showInjectorDialog() }
        proxyBtn = smallBtn("بروكسي داخلي") { showProxyDialog() }
        secBtnRow.addView(auditBtn, weighted(6))
        secBtnRow.addView(injectBtn, weighted(6))
        secBtnRow.addView(proxyBtn, weighted())
        integrityCard.addView(secBtnRow, secLp)

        val posCard = card()
        posCard.addView(cardTitle("الموقع ودمج الحساسات (Kalman + Motion)"))
        sensorSummary = bodyText()
        posCard.addView(sensorSummary)

        val skyCard = card()
        skyCard.addView(cardTitle("رادار الأقمار الصناعية (Skyplot)"))
        skyInfo = bodyText()
        skyInfo.setPadding(0, 0, 0, dp(6))
        skyplot = SkyplotView(this)
        skyCard.addView(skyInfo)
        skyCard.addView(skyplot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240)))

        val netCard = card()
        netCard.addView(cardTitle("الشبكة والـ IP والبروكسي وبصمة الواي فاي"))
        netInfo = bodyText()
        netCard.addView(netInfo)

        val cellCard = card()
        cellCard.addView(cardTitle("أبراج الجوال (★ = البرج المتصل)"))
        cellInfo = bodyText()
        cellCard.addView(cellInfo)

        val settingsCard = card()
        settingsToggle = pillBtn("الإعدادات والتحديثات ▾", if (isDark()) 0xFF252E3B.toInt() else 0xFFE2E8F0.toInt(), cText()) {
            settingsOpen = !settingsOpen
            settingsBody.visibility = if (settingsOpen) View.VISIBLE else View.GONE
            settingsToggle.text = if (settingsOpen) "الإعدادات والتحديثات ▴" else "الإعدادات والتحديثات ▾"
        }
        settingsCard.addView(settingsToggle)

        settingsBody = LinearLayout(this)
        settingsBody.orientation = LinearLayout.VERTICAL
        settingsBody.visibility = View.GONE
        settingsBody.setPadding(0, dp(8), 0, 0)

        val recordBox = CheckBox(this)
        recordBox.text = "سجّل القراءات في السجل"
        recordBox.isChecked = prefs.getBoolean("record", true)
        recordBox.setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("record", c).apply() }

        val smartBox = CheckBox(this)
        smartBox.text = "تسجيل ذكي: تخطّي القراءات المتكررة عند الثبات"
        smartBox.isChecked = prefs.getBoolean("smart", true)
        smartBox.setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("smart", c).apply() }

        val adaptiveBox = CheckBox(this)
        adaptiveBox.text = "تتبع تكيفي ذكي (يرفع الدقة عند السرعة والانعطاف ويوفر البطارية عند الثبات)"
        adaptiveBox.isChecked = prefs.getBoolean("adaptive", true)
        adaptiveBox.setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("adaptive", c).apply() }

        val autoBox = CheckBox(this)
        autoBox.text = "استئناف التتبع تلقائيًا بعد إعادة تشغيل الجوال"
        autoBox.isChecked = prefs.getBoolean("autostart", false) && hasBg()
        autoBox.setOnCheckedChangeListener { _, checked ->
            if (!checked) {
                prefs.edit().putBoolean("autostart", false).apply()
            } else if (!hasFine()) {
                autoBox.isChecked = false
                toast("امنح إذن الموقع أولًا بالضغط على «بدء التتبع».")
            } else if (!hasBg()) {
                AlertDialog.Builder(this)
                    .setMessage("لاستئناف التتبع بعد إعادة التشغيل يشترط أندرويد إذن الموقع «السماح طوال الوقت».")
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
            intervals.map { "كل ${it} ثانية" },
            intervals.indexOf(prefs.getInt("interval", 10)).coerceAtLeast(0)
        ) { prefs.edit().putInt("interval", intervals[it]).apply() }

        val accSpin = spinner(
            accLimits.map { if (it == 0) "بلا حد" else "أسوأ من ${it} م" },
            accLimits.indexOf(prefs.getInt("maxacc", 0)).coerceAtLeast(0)
        ) { prefs.edit().putInt("maxacc", accLimits[it]).apply() }

        keyEdit = EditText(this)
        keyEdit.hint = "مفتاح OpenCellID (اختياري)"
        keyEdit.setSingleLine()
        keyEdit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        keyEdit.setText(prefs.getString("ocid", ""))
        val saveKey = smallBtn("حفظ المفتاح / إعادة بحث البرج") {
            prefs.edit().putString("ocid", keyEdit.text.toString().trim()).apply()
            Tracker.towerSig = ""
            toast("تم الحفظ")
        }
        val batteryBtn = smallBtn("إعدادات البطارية (بدون قيود)") {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
        val updateBtn = smallBtn("التحقق من وجود تحديث للتطبيق (${Updater.currentVersion(this)})") {
            Updater.check(this, silentIfUpToDate = false)
        }
        val btnGap = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        btnGap.topMargin = dp(8)

        settingsBody.addView(recordBox)
        settingsBody.addView(smartBox)
        settingsBody.addView(adaptiveBox)
        settingsBody.addView(autoBox)
        settingsBody.addView(label("فترة التسجيل الأساسية"))
        settingsBody.addView(intervalSpin)
        settingsBody.addView(label("تجاهل القراءات ذات دقة"))
        settingsBody.addView(accSpin)
        settingsBody.addView(label("مفتاح أبراج OpenCellID"))
        settingsBody.addView(keyEdit)
        settingsBody.addView(saveKey, btnGap)
        settingsBody.addView(batteryBtn, btnGap)
        settingsBody.addView(updateBtn, btnGap)
        settingsCard.addView(settingsBody)

        val liveCol = vbox()
        liveCol.addView(heroCard)
        liveCol.addView(integrityCard)
        liveCol.addView(posCard)
        liveCol.addView(skyCard)
        liveCol.addView(netCard)
        liveCol.addView(cellCard)
        liveCol.addView(settingsCard)
        liveView = ScrollView(this)
        liveView.setBackgroundColor(cBg())
        liveView.addView(liveCol)

        val histActionsCard = card()
        val exportRow = LinearLayout(this)
        exportRow.addView(smallBtn("تقرير الجلسة") { showSessionReportDialog() }, weighted(6))
        exportRow.addView(smallBtn("تصدير CSV") { csvLauncher.launch("location_history.csv") }, weighted(6))
        exportRow.addView(smallBtn("تصدير GPX") { gpxSession = -1L; gpxLauncher.launch("location_history.gpx") }, weighted(6))
        exportRow.addView(smallBtn("مسح الكل", danger = true) {
            confirm("حذف كل السجل نهائيًا؟") {
                db.clear()
                Tracker.savedCount = 0
                refreshHistory()
            }
        }, weighted())
        histActionsCard.addView(exportRow)

        histText = bodyText()
        histText.setPadding(0, dp(10), 0, 0)
        histActionsCard.addView(histText)

        sessionsBox = LinearLayout(this)
        sessionsBox.orientation = LinearLayout.VERTICAL

        val histCol = vbox()
        histCol.addView(histActionsCard)
        histCol.addView(sessionsBox)
        histView = ScrollView(this)
        histView.setBackgroundColor(cBg())
        histView.addView(histCol)

        mapView = WebView(this)
        mapView.settings.javaScriptEnabled = true
        mapView.settings.domStorageEnabled = true
        mapLabel = TextView(this)
        mapLabel.textSize = 13f
        mapLabel.setTextColor(cSub())
        mapLabel.setPadding(dp(12), dp(6), dp(12), dp(6))
        val mapBar = LinearLayout(this)
        mapBar.setPadding(dp(12), dp(4), dp(12), dp(4))
        mapBar.addView(smallBtn("مقارنة حية") { mapSession = -3L; loadMap() }, weighted(6))
        mapBar.addView(smallBtn("آخر جلسة") { mapSession = -2L; loadMap() }, weighted(6))
        mapBar.addView(smallBtn("كل السجل") { mapSession = -1L; loadMap() }, weighted())
        mapBox = LinearLayout(this)
        mapBox.orientation = LinearLayout.VERTICAL
        mapBox.setBackgroundColor(cBg())
        mapBox.addView(mapBar)
        mapBox.addView(mapLabel)
        mapBox.addView(mapView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val chartTopBar = LinearLayout(this)
        chartTopBar.orientation = LinearLayout.HORIZONTAL
        chartTopBar.gravity = Gravity.CENTER_VERTICAL
        chartTopBar.setPadding(dp(12), dp(6), dp(12), dp(6))
        val backBtn = smallBtn("← رجوع للسجل") { show(1) }
        chartTitle = TextView(this)
        chartTitle.textSize = 15f
        chartTitle.setTypeface(null, Typeface.BOLD)
        chartTitle.setTextColor(cText())
        chartTitle.setPadding(dp(10), dp(4), dp(6), dp(4))
        chartTopBar.addView(backBtn)
        chartTopBar.addView(chartTitle, weighted())

        val sumCard = card()
        chartSummary = bodyText()
        sumCard.addView(chartSummary)

        val spdCard = card()
        spdCard.addView(cardTitle("السرعة (كم/س) مقابل الزمن"))
        speedChart = ChartView(this)
        spdCard.addView(speedChart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210)))

        val altCard = card()
        altCard.addView(cardTitle("الارتفاع (م) مقابل الزمن — GPS"))
        altChart = ChartView(this)
        altCard.addView(altChart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210)))

        val accCard = card()
        accCard.addView(cardTitle("دقة إشارة GPS (م) مقابل الزمن"))
        accChart = ChartView(this)
        accCard.addView(accChart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190)))

        val chartHint = bodyText()
        chartHint.textSize = 12f
        chartHint.text = "تلميح: المس أي رسم بياني واسحب بإصبعك لمعاينة الوقت والقيمة بدقة."

        val chartCol = vbox()
        chartCol.addView(sumCard)
        chartCol.addView(spdCard)
        chartCol.addView(altCard)
        chartCol.addView(accCard)
        chartCol.addView(chartHint)

        val chartScroll = ScrollView(this)
        chartScroll.setBackgroundColor(cBg())
        chartScroll.addView(chartCol)

        chartBox = LinearLayout(this)
        chartBox.orientation = LinearLayout.VERTICAL
        chartBox.setBackgroundColor(cBg())
        chartBox.addView(chartTopBar)
        chartBox.addView(chartScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val frame = FrameLayout(this)
        frame.addView(liveView)
        frame.addView(histView)
        frame.addView(mapBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(chartBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(cBg())
        root.addView(barWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (showingChart) {
                    show(1)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        show(0)
        Updater.check(this, silentIfUpToDate = true)
    }

    private fun showSecurityLog() {
        val msg = if (Tracker.securityLog.isEmpty()) {
            "لم تُرصد أي محاولات تزييف أو تشويش حتى الآن."
        } else {
            Tracker.securityLog.joinToString("\n\n") { it.format() }
        }
        AlertDialog.Builder(this)
            .setTitle("سجل الحوادث الأمنية")
            .setMessage(msg)
            .setPositiveButton("إغلاق", null)
            .setNeutralButton("مسح السجل") { _, _ ->
                Tracker.securityLog.clear()
                render()
            }
            .show()
    }

    private fun showProxyDialog() {
        val cur = ProxyConfig.load(prefs)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(18), dp(12), dp(18), dp(8))

        val enableBox = CheckBox(this)
        enableBox.text = "تفعيل البروكسي الداخلي (لتوجيه IP التطبيق)"
        enableBox.isChecked = cur.enabled

        val fallbackBox = CheckBox(this)
        fallbackBox.text = "إعادة الاستخدام المباشر عند فشل البروكسي"
        fallbackBox.isChecked = cur.fallbackDirect

        val simRegions = listOf("بدون محاكاة IP", "مأرب (اليمن — محاكاة)", "عدن (اليمن — محاكاة)", "صنعاء (اليمن — محاكاة)", "برلين (ألمانيا — محاكاة)")
        val simValues = listOf("", "مأرب، اليمن", "عدن، اليمن", "صنعاء، اليمن", "برلين، ألمانيا")
        val simSpin = Spinner(this)
        simSpin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, simRegions)
        simSpin.setSelection(simValues.indexOf(cur.simulatedRegion).coerceAtLeast(0))

        val countryNames = listOf(
            "أي دولة متاحة (الأسرع)",
            "ألمانيا (DE)",
            "أمريكا (US)",
            "هولندا (NL)",
            "بريطانيا (GB)",
            "فرنسا (FR)",
            "تركيا (TR)",
            "السعودية (SA)",
            "الإمارات (AE)",
            "اليمن (YE — نادر عام)"
        )
        val countryCodes = listOf("all", "DE", "US", "NL", "GB", "FR", "TR", "SA", "AE", "YE")
        val countrySpin = Spinner(this)
        countrySpin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, countryNames)

        val types = listOf("HTTP", "SOCKS5")
        val typeSpin = Spinner(this)
        typeSpin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, types)
        typeSpin.setSelection(if (cur.type.equals("SOCKS5", ignoreCase = true)) 1 else 0)

        val hostEdit = EditText(this)
        hostEdit.hint = "عنوان الخادم (يُعبّأ تلقائيًا أو يدويًا)"
        hostEdit.setSingleLine()
        hostEdit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        hostEdit.setText(cur.host)

        val portEdit = EditText(this)
        portEdit.hint = "المنفذ (مثال: 8080 أو 1080)"
        portEdit.setSingleLine()
        portEdit.inputType = InputType.TYPE_CLASS_NUMBER
        portEdit.setText(if (cur.port > 0) cur.port.toString() else "")

        val userEdit = EditText(this)
        userEdit.hint = "اسم المستخدم (اختياري)"
        userEdit.setSingleLine()
        userEdit.setText(cur.user)

        val passEdit = EditText(this)
        passEdit.hint = "كلمة المرور (اختياري)"
        passEdit.setSingleLine()
        passEdit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        passEdit.setText(cur.pass)

        val testResult = bodyText()
        testResult.setPadding(0, dp(8), 0, dp(4))
        testResult.text = "اضغط «جلب بروكسي شغّال تلقائيًا» للعثور على خادم نشط فورًا دون بحث يدوي."

        fun readForm() = ProxyConfig(
            enabled = enableBox.isChecked,
            type = types[typeSpin.selectedItemPosition],
            host = hostEdit.text.toString().trim(),
            port = portEdit.text.toString().trim().toIntOrNull() ?: 0,
            user = userEdit.text.toString().trim(),
            pass = passEdit.text.toString(),
            fallbackDirect = fallbackBox.isChecked,
            simulatedRegion = simValues[simSpin.selectedItemPosition]
        )

        val btnLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        btnLp.topMargin = dp(8)

        var autoBtnRef: Button? = null
        val autoBtn = pillBtn("جلب واختبار بروكسي شغّال تلقائيًا", cAccent()) {
            val cc = countryCodes[countrySpin.selectedItemPosition]
            autoBtnRef?.isEnabled = false
            testResult.text = "جارٍ البحث عن بروكسي شغّال..."
            val cached = ProxyConfig.loadLastWorking(prefs)
            val allowDirect = fallbackBox.isChecked
            Thread {
                val res = ProxyClient.autoFind(cc, cached, allowDirect) { progress ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) testResult.text = progress
                    }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    autoBtnRef?.isEnabled = true
                    testResult.text = res.message
                    val foundCfg = res.config
                    if (foundCfg != null) {
                        val merged = foundCfg.copy(
                            fallbackDirect = fallbackBox.isChecked,
                            simulatedRegion = simValues[simSpin.selectedItemPosition]
                        )
                        enableBox.isChecked = true
                        typeSpin.setSelection(if (merged.type.equals("SOCKS5", ignoreCase = true)) 1 else 0)
                        hostEdit.setText(merged.host)
                        portEdit.setText(merged.port.toString())
                        userEdit.setText("")
                        passEdit.setText("")
                        ProxyConfig.save(prefs, merged)
                        ProxyConfig.saveLastWorking(prefs, merged)
                        Tracker.proxyConfig = merged
                        if (res.ipInfo != null) {
                            Tracker.ip = res.ipInfo
                            Tracker.ipError = false
                        } else {
                            Tracker.service?.refreshIpNow()
                        }
                        render()
                        toast("تم تفعيل البروكسي الشغّال وتحديث الـ IP!")
                    } else if (res.usedDirectFallback && res.ipInfo != null) {
                        enableBox.isChecked = false
                        val directCfg = readForm().copy(enabled = false)
                        ProxyConfig.save(prefs, directCfg)
                        Tracker.proxyConfig = directCfg
                        Tracker.ip = res.ipInfo
                        Tracker.ipError = false
                        render()
                        toast("تعذّر البروكسي؛ تم الرجوع للاتصال المباشر.")
                    }
                }
            }.start()
        }
        autoBtnRef = autoBtn

        val testBtn = smallBtn("اختبار البروكسي اليدوي أعلاه") {
            val cfg = readForm()
            testResult.text = "جارٍ اختبار البروكسي..."
            Thread {
                val (_, msg) = ProxyClient.test(cfg)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) testResult.text = msg
                }
            }.start()
        }

        box.addView(enableBox)
        box.addView(fallbackBox)
        box.addView(label("محاكاة موقع/منطقة الشبكة في التقرير (عند غياب بروكسي محلي)"))
        box.addView(simSpin)
        box.addView(label("دولة البروكسي للبحث التلقائي"))
        box.addView(countrySpin)
        box.addView(autoBtn, btnLp)
        box.addView(testResult)
        box.addView(label("أو أدخل بروكسي يدويًا (النوع / الخادم / المنفذ)"))
        box.addView(typeSpin)
        box.addView(hostEdit)
        box.addView(portEdit)
        box.addView(label("بيانات الدخول (إن وُجدت)"))
        box.addView(userEdit)
        box.addView(passEdit)
        box.addView(testBtn, btnLp)

        val scroll = ScrollView(this)
        scroll.addView(box)

        AlertDialog.Builder(this)
            .setTitle("إعداد البروكسي الداخلي")
            .setView(scroll)
            .setPositiveButton("حفظ وتطبيق") { _, _ ->
                val cfg = readForm()
                ProxyConfig.save(prefs, cfg)
                if (cfg.isReady) ProxyConfig.saveLastWorking(prefs, cfg)
                Tracker.proxyConfig = cfg
                Tracker.service?.refreshIpNow()
                toast(if (cfg.isReady) "تم تفعيل البروكسي وتحديث الـ IP" else "تم حفظ إعدادات البروكسي")
                render()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun openDevOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun showMockSetupDialog() {
        AlertDialog.Builder(this)
            .setTitle("تفعيل الحاقن الثلاثي")
            .setMessage("لتشغيل تثبيت الموقع على مستوى النظام (ليخدع خرائط جوجل بدون ارتداد)، افتح خيارات المطور ← «تحديد تطبيق الموقع الوهمي» واختر Location Lab.")
            .setPositiveButton("فتح خيارات المطور") { _, _ -> openDevOptions() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showInjectorDialog() {
        if (!Tracker.running) {
            toast("شغّل التتبع أولًا لتجربة التثبيت والحقن الحي.")
            return
        }
        val modes = arrayOf(
            "إيقاف الحقن (الوضع الحقيقي)",
            "تمويه كامل بضغطة زر: مأرب + تفعيل البروكسي",
            "تمويه كامل بضغطة زر: برلين + تفعيل البروكسي",
            "حقن ثلاثي ثابت: مأرب، اليمن (بدون ارتداد)",
            "حقن ثلاثي ثابت: برلين، ألمانيا (بدون ارتداد)",
            "حقن ثلاثي: مسار متحرك Joystick (28 كم/س)",
            "حقن ثلاثي: قفزات Teleport (فرانكفورت ← برلين ← باريس)",
            "محاكاة تشويش لاسلكي (RF Spoofing)"
        )
        val keys = arrayOf("", "combo_marib", "combo_berlin", "marib", "berlin", "joystick", "teleport", "rf")
        val current = keys.indexOf(Tracker.injectMode).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("مختبر التثبيت والحقن الثلاثي")
            .setSingleChoiceItems(modes, current) { dialog, which ->
                val picked = keys[which]
                if (picked == "combo_berlin" || picked == "combo_marib") {
                    val cfg = ProxyConfig.load(prefs)
                    if (cfg.host.isBlank() || cfg.port !in 1..65535) {
                        dialog.dismiss()
                        toast("اجلب بروكسي شغّال أولًا من زر «بروكسي داخلي».")
                        showProxyDialog()
                        return@setSingleChoiceItems
                    }
                    val enabledCfg = cfg.copy(enabled = true)
                    ProxyConfig.save(prefs, enabledCfg)
                    Tracker.proxyConfig = enabledCfg
                    Tracker.service?.refreshIpNow()
                    Tracker.injectMode = if (picked == "combo_marib") "marib" else "berlin"
                } else {
                    Tracker.injectMode = picked
                }
                val ok = Tracker.service?.syncInjector() ?: true
                dialog.dismiss()
                if (!ok && Tracker.injectError == "NEED_MOCK_PERMISSION") {
                    showMockSetupDialog()
                } else if (Tracker.injectMode.isNotEmpty() && Tracker.injectMode != "rf") {
                    val place = if (Tracker.injectMode == "marib") "مأرب" else "الموقع المختار"
                    toast("تم تفعيل الحقن الثلاثي على $place (${Tracker.injectProvidersCount} مزوّدات)!")
                }
                render()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun confirm(msg: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton("حذف") { _, _ -> onYes() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun show(i: Int) {
        showingChart = false
        liveView.visibility = if (i == 0) View.VISIBLE else View.GONE
        histView.visibility = if (i == 1) View.VISIBLE else View.GONE
        mapBox.visibility = if (i == 2) View.VISIBLE else View.GONE
        chartBox.visibility = View.GONE
        tabBtns.forEachIndexed { k, b ->
            if (k == i) {
                b.background = roundedBg(cAccent(), 0, 10)
                b.setTextColor(0xFFFFFFFF.toInt())
            } else {
                b.background = roundedBg(0x00000000, 0, 10)
                b.setTextColor(cSub())
            }
        }
        if (i == 1) refreshHistory()
        if (i == 2) loadMap()
    }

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
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${packageName}")))
                } catch (e: Exception) { }
            }
        }
    }

    private fun coordLine(name: String, l: android.location.Location?): String {
        if (l == null) return "${rlm}${name}: لا قراءة بعد\n"
        return String.format(Locale.US, "%s%s: %.5f, %.5f (±%.0f م • قبل %d ث)\n",
            rlm, name, l.latitude, l.longitude, l.accuracy, Tracker.ageSec(l))
    }

    private fun render() {
        val t = Tracker
        if (t.running) {
            statusBadge.text = "● يعمل في الخلفية"
            statusBadge.setTextColor(cSuccess())
            statusBadge.background = roundedBg(if (isDark()) 0xFF142E20.toInt() else 0xFFDCFCE7.toInt(), 0, 20)
            startBtn.text = "إيقاف التتبع"
            startBtn.background = roundedBg(cDanger(), 0, 12)
            metricDur.text = fmtDur(System.currentTimeMillis() - t.sessionStart)
            metricDist.text = fmtDist(t.sessionDist)
            metricSpd.text = String.format(Locale.US, "%.1f كم/س", t.sessionMaxMs * 3.6f)
        } else {
            statusBadge.text = "○ متوقف"
            statusBadge.setTextColor(cSub())
            statusBadge.background = roundedBg(if (isDark()) 0xFF252E3B.toInt() else 0xFFE2E8F0.toInt(), 0, 20)
            startBtn.text = "بدء التتبع"
            startBtn.background = roundedBg(cAccent(), 0, 12)
            metricDur.text = "—"
            metricDist.text = "${t.savedCount} قراءة"
            metricSpd.text = "—"
        }

        val ir = t.integrity
        val (iColor, iBg) = when {
            ir.score >= 85 -> Pair(cSuccess(), if (isDark()) 0xFF142E20.toInt() else 0xFFDCFCE7.toInt())
            ir.score >= 60 -> Pair(cWarn(), if (isDark()) 0xFF332611.toInt() else 0xFFFEF3C7.toInt())
            else -> Pair(cDanger(), if (isDark()) 0xFF3B1B1F.toInt() else 0xFFFEE2E2.toInt())
        }
        integrityBadge.text = "${ir.score}% • ${ir.level}"
        integrityBadge.setTextColor(iColor)
        integrityBadge.background = roundedBg(iBg, 0, 20)

        val metaSb = StringBuilder("${rlm}الطبقات السليمة: ${ir.passedLayers} من ${ir.totalLayers}")
        if (t.injectMode.isNotEmpty()) {
            val tag = if (t.injectMode == "rf") "محاكاة RF" else "حقن ثلاثي نشط (${t.injectProvidersCount} مزوّدات)"
            metaSb.append("  •  ⚠ $tag")
        }
        if (ir.realRegionHint.isNotEmpty()) metaSb.append("\n${rlm}★ ${ir.realRegionHint}")
        integrityMeta.text = metaSb.toString()
        integrityText.text = ir.reasons.joinToString("\n") { "${rlm}• ${it}" }
        auditBtn.text = "الحوادث (${t.securityLog.size})"
        injectBtn.text = if (t.injectMode.isEmpty()) "تثبيت وحقن" else "إيقاف الحقن ●"
        proxyBtn.text = if (t.proxyConfig.isReady) "بروكسي ●" else "بروكسي داخلي"

        val gps = t.last[gpsP]
        val net = t.last[netP]
        val ref = t.fresh(gpsP, 30) ?: t.fresh(netP, 30)

        val posSb = StringBuilder()
        if (t.lastError.isNotEmpty()) posSb.append("${rlm}⚠ ${t.lastError}\n\n")
        if (t.running) {
            posSb.append(String.format(Locale.US, "%sجلسة #%d • %d نقطة • صعود %.0f م • تخطّي %d\n",
                rlm, t.session, t.sessionPoints, t.sessionAscent, t.skipped))
            posSb.append("${rlm}وضع التتبع: ${t.adaptiveMode}\n")
            if (t.firstGpsSec >= 0) posSb.append("${rlm}أول إشارة GPS: بعد ${t.firstGpsSec} ث\n")
        }
        posSb.append(coordLine("GPS", gps))
        t.filteredFix?.let { f ->
            posSb.append(String.format(Locale.US, "%sمرشح كالمان: %.5f, %.5f (±%.1f م)\n", rlm, f.lat, f.lng, f.acc))
        }
        if (gps != null && t.fresh(gpsP, 30) != null) {
            val parts = ArrayList<String>()
            if (gps.hasSpeed()) parts.add(String.format(Locale.US, "السرعة %.1f كم/س", gps.speed * 3.6f))
            if (gps.hasAltitude()) parts.add(String.format(Locale.US, "الارتفاع %.0f م", gps.altitude))
            if (parts.isNotEmpty()) posSb.append("${rlm}").append(parts.joinToString(" • ")).append("\n")
        }
        posSb.append(coordLine("الشبكة (Network)", net))
        if (gps != null && net != null) {
            posSb.append("${rlm}الفرق بين GPS والشبكة: ${fmtDist(gps.distanceTo(net))}\n")
        }
        val motionStr = when {
            !t.hasAccel -> "غير متاح"
            t.isMoving -> String.format(Locale.US, "حركة (شدة %.2f)", t.motionLevel)
            else -> "ثبات (يمنع انجراف GPS)"
        }
        posSb.append("${rlm}حساس الحركة: ${motionStr}\n")
        val baroStr = if (t.hasBaro) String.format(Locale.US, "نشط (تغيّر %+.1f م)", t.baroDelta) else "غير متوفر بالجهاز"
        posSb.append("${rlm}حساس البارومتر: ${baroStr}")
        sensorSummary.text = posSb.toString()

        val skySb = StringBuilder()
        skySb.append("${rlm}الأقمار: ${t.satsVisible} مرئي • ${t.satsUsed} مستخدم")
        if (t.satsUsed > 0) skySb.append(String.format(Locale.US, " • الإشارة %.0f dB-Hz", t.cn0))
        if (t.satsDetail.isNotEmpty()) skySb.append("\n${rlm}التوزيع: ${t.satsDetail}")
        skyInfo.text = skySb.toString()
        skyplot.setSatellites(t.satsList)

        val netSb = StringBuilder()
        netSb.append("${rlm}البروكسي الداخلي: ${t.proxyConfig.summary()}\n")
        if (t.wifiLine.isNotEmpty()) netSb.append("${rlm}الواي فاي: ${t.wifiLine}\n")
        val ip = t.ip
        if (ip != null) {
            netSb.append("${rlm}عنوان IP: ${ip.ip} (${ip.city}، ${ip.country})\n")
            netSb.append("${rlm}المزود: ${ip.org}\n")
            var farKm = -1f
            if (ip.lat != null && ip.lng != null && ref != null) {
                val d = meters(ref.latitude, ref.longitude, ip.lat, ip.lng)
                farKm = d / 1000f
                netSb.append("${rlm}بُعد موقع الـ IP عنك: ${fmtDist(d)}\n")
            }
            netSb.append("${rlm}حالة الـ VPN: ${if (t.vpn) "مفعّل" else "غير مفعّل"}\n")
            val localTz = TimeZone.getDefault().id
            if (ip.timezone.isNotEmpty()) {
                val match = if (localTz == ip.timezone) "متطابقة" else "مختلفة"
                netSb.append("${rlm}المنطقة الزمنية: ${match} (الجهاز ${localTz} | الـ IP ${ip.timezone})")
            }
            if (farKm > 50f) {
                netSb.append("\n${rlm}")
                netSb.append(when {
                    t.proxyConfig.isReady -> "التفسير: الـ IP يمر عبر البروكسي الداخلي الذي ضبطته."
                    t.vpn -> "التفسير: الفرق طبيعي لأن الـ IP يتبع سيرفر الـ VPN."
                    else -> "التفسير: لا يوجد VPN، فغالبًا مقر مزود الإنترنت بعيد عنك."
                })
            }
        } else {
            val reason = t.ipErrorReason.ifBlank { ProxyClient.lastFailureReason.ifBlank { "تأكد من الإنترنت أو البروكسي" } }
            netSb.append(
                if (t.ipError) "${rlm}عنوان IP: لا يوجد الآن ($reason)"
                else "${rlm}عنوان IP: جارٍ الجلب..."
            )
        }
        val sim = t.proxyConfig.simulatedRegion.trim()
        if (sim.isNotBlank()) {
            netSb.append("\n${rlm}محاكاة الشبكة في التقرير: $sim (للاختبار فقط — لا يغيّر IP الإنترنت)")
        }
        netSb.append("\n${rlm}ملاحظة: الـ IP يحدد بوابة المزود (مثل عدن/صنعاء) ولا يظهر كـ «مأرب»؛ الحقن الثلاثي يضبط المستشعرات فقط.")
        netInfo.text = netSb.toString()

        val cellSb = StringBuilder()
        if (t.cells.isEmpty()) {
            cellSb.append("${rlm}لا بيانات أبراج حالياً (تأكد من الشريحة والموقع الدقيق).")
        } else {
            t.cells.forEach { cellSb.append(it.text()).append("\n") }
        }
        val tp = t.towerPos
        if (tp != null) {
            cellSb.append(String.format(Locale.US, "%sموقع البرج (OpenCellID): %.5f, %.5f (نطاق ~%d م)\n", rlm, tp.first, tp.second, tp.third))
            if (ref != null) {
                cellSb.append("${rlm}يبعد البرج عنك: ${fmtDist(meters(ref.latitude, ref.longitude, tp.first, tp.second))}")
            }
        } else if (t.towerLine.isNotEmpty()) {
            cellSb.append("${rlm}${t.towerLine}")
        }
        cellInfo.text = cellSb.toString().trimEnd()
    }

    private fun hms(ts: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ts))
    private fun iso(ts: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(ts))

    private fun refreshHistory() {
        Thread {
            val rows = db.all(-1L)
            val sessions = summarize(rows)
            val accs = rows.mapNotNull { it.lastAcc }
            val total = sessions.sumOf { it.dist.toDouble() }.toFloat()
            val sb = StringBuilder()
            if (rows.isEmpty()) {
                sb.append("السجل فارغ. ابدأ التتبع مع تفعيل التسجيل.")
            } else {
                sb.append("${rlm}القراءات: ${rows.size} في ${sessions.size} جلسة • المسافة: ${fmtDist(total)}\n")
                val gpsRows = rows.count { it.isGps }
                sb.append("${rlm}GPS: ${gpsRows} • Network فقط: ${rows.size - gpsRows}")
                if (accs.isNotEmpty()) sb.append(String.format(Locale.US, " • متوسط دقة GPS: %.1f م", accs.average()))
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Tracker.savedCount = rows.size
                histText.text = sb.toString()
                fillSessions(sessions.take(30))
            }
        }.start()
    }

    private fun fillSessions(list: List<SessionInfo>) {
        sessionsBox.removeAllViews()
        for (s in list) {
            val c = card()
            val name = if (s.id == 0L) "جلسات قديمة" else "جلسة #${s.id}"
            c.addView(cardTitle("${name} (${s.activity})  •  ${hms(s.start)}"))
            val info = bodyText()
            info.text = "${rlm}المدة: ${fmtDur(s.end - s.start)} (حركة ${fmtDur(s.movingMs)} • توقف ${fmtDur(s.stoppedMs)})\n" +
                "${rlm}المسافة: ${fmtDist(s.dist)} • ${s.count} قراءة (GPS ${s.gpsCount}) • توقفات: ${s.stopsCount}\n" +
                String.format(Locale.US, "%sأقصى سرعة %.1f كم/س • متوسط الحركة %.1f كم/س • صعود %.0f م", rlm, s.maxKmh, s.avgKmh, s.ascent)
            info.setPadding(0, 0, 0, dp(10))
            c.addView(info)

            val row = LinearLayout(this)
            row.addView(smallBtn("خريطة") { mapSession = s.id; show(2) }, weighted(6))
            row.addView(smallBtn("رسم بياني") { openChart(s.id) }, weighted(6))
            row.addView(smallBtn("GPX") { gpxSession = s.id; gpxLauncher.launch("session_${s.id}.gpx") }, weighted(6))
            row.addView(smallBtn("حذف", danger = true) {
                confirm("حذف ${name}؟") { db.deleteSession(s.id); refreshHistory() }
            }, weighted())
            c.addView(row)
            sessionsBox.addView(c)
        }
    }

    private fun smooth5(values: List<Float>): FloatArray {
        val n = values.size
        val out = FloatArray(n)
        for (i in 0 until n) {
            val lo = maxOf(0, i - 2)
            val hi = minOf(n - 1, i + 2)
            var sum = 0f
            for (j in lo..hi) sum += values[j]
            out[i] = sum / (hi - lo + 1)
        }
        return out
    }

    private fun openChart(sessionId: Long) {
        showingChart = true
        liveView.visibility = View.GONE
        histView.visibility = View.GONE
        mapBox.visibility = View.GONE
        chartBox.visibility = View.VISIBLE
        tabBtns.forEachIndexed { k, b ->
            if (k == 1) {
                b.background = roundedBg(cAccent(), 0, 10)
                b.setTextColor(0xFFFFFFFF.toInt())
            } else {
                b.background = roundedBg(0x00000000, 0, 10)
                b.setTextColor(cSub())
            }
        }

        val name = if (sessionId == 0L) "جلسات قديمة" else "جلسة #${sessionId}"
        chartTitle.text = "تحليل ${name}"
        chartSummary.text = "جارٍ تحميل بيانات الجلسة..."
        speedChart.setData(emptyList(), "كم/س", cAccent(), true, 1, "جارٍ التحميل...")
        altChart.setData(emptyList(), "م", cSuccess(), false, 0, "جارٍ التحميل...")
        accChart.setData(emptyList(), "م", cWarn(), true, 0, "جارٍ التحميل...")

        Thread {
            val rows = db.all(sessionId)
            val info = summarize(rows).firstOrNull()

            val pts = rows.filter { it.best != null }
            val sp = if (pts.isNotEmpty()) speedsOf(pts) else emptyList()
            val speedRaw = ArrayList<ChartPoint>(pts.size)
            for (i in pts.indices) {
                speedRaw.add(ChartPoint(pts[i].ts, (sp[i] * 3.6f).coerceIn(0f, 250f)))
            }
            val speedPts = downsamplePoints(speedRaw, 800)

            val altRows = rows.filter { it.isGps && it.alt != null }
            val altRawVals = altRows.map { it.alt!!.toFloat() }
            val minAlt = altRawVals.minOrNull()
            val maxAlt = altRawVals.maxOrNull()
            val altSmoothed = if (altRawVals.isNotEmpty()) smooth5(altRawVals) else FloatArray(0)
            val altRawPts = ArrayList<ChartPoint>(altRows.size)
            for (i in altRows.indices) {
                altRawPts.add(ChartPoint(altRows[i].ts, altSmoothed[i]))
            }
            val altPts = downsamplePoints(altRawPts, 800)

            val accRows = rows.filter { it.isGps && it.lastAcc != null }
            val accRawPts = accRows.map { ChartPoint(it.ts, it.lastAcc!!) }
            val accPts = downsamplePoints(accRawPts, 800)

            val sb = StringBuilder()
            if (rows.isEmpty() || info == null) {
                sb.append("لا توجد قراءات في هذه الجلسة.")
            } else {
                sb.append("${rlm}النشاط: ${info.activity} • المدة: ${fmtDur(info.end - info.start)} (حركة ${fmtDur(info.movingMs)} • توقف ${fmtDur(info.stoppedMs)})\n")
                sb.append("${rlm}المسافة: ${fmtDist(info.dist)} • القراءات: ${info.count} • توقفات: ${info.stopsCount}\n")
                sb.append(String.format(Locale.US, "%sأقصى سرعة: %.1f كم/س • متوسط الحركة: %.1f كم/س\n", rlm, info.maxKmh, info.avgKmh))
                sb.append(String.format(Locale.US, "%sإجمالي الصعود: %.0f م", rlm, info.ascent))
                if (minAlt != null && maxAlt != null) {
                    sb.append(String.format(Locale.US, " • الارتفاع: %.0f م إلى %.0f م", minAlt, maxAlt))
                } else {
                    sb.append(" • لا توجد قراءات ارتفاع من GPS")
                }
            }
            val summaryStr = sb.toString()

            runOnUiThread {
                if (isFinishing || isDestroyed || !showingChart) return@runOnUiThread
                chartSummary.text = summaryStr
                speedChart.setData(
                    pts = speedPts,
                    unitLabel = "كم/س",
                    color = cAccent(),
                    zeroMin = true,
                    decimalPlaces = 1,
                    emptyMsg = "لا توجد نقاط كافية لعرض رسم السرعة\n(يلزم نقطتان على الأقل)"
                )
                altChart.setData(
                    pts = altPts,
                    unitLabel = "م",
                    color = cSuccess(),
                    zeroMin = false,
                    decimalPlaces = 0,
                    emptyMsg = "لا توجد قراءات ارتفاع كافية من GPS\nفي هذه الجلسة"
                )
                accChart.setData(
                    pts = accPts,
                    unitLabel = "م",
                    color = cWarn(),
                    zeroMin = true,
                    decimalPlaces = 0,
                    emptyMsg = "لا توجد قراءات GPS كافية\nلعرض منحنى الدقة"
                )
            }
        }.start()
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
                        w.write("<trkseg><!-- session ${id} -->\n")
                        for (r in rs) {
                            val b = r.best ?: continue
                            val ele = if (r.isGps && r.alt != null) "<ele>${r.alt}</ele>" else ""
                            w.write("<trkpt lat=\"${b.lat}\" lon=\"${b.lng}\">${ele}<time>${fmt.format(Date(r.ts))}</time></trkpt>\n")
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

    private fun loadLiveCompareMap() {
        val g = Tracker.last[gpsP]
        val n = Tracker.last[netP]
        val tp = Tracker.towerPos
        val ip = Tracker.ip

        val refLat = g?.latitude ?: n?.latitude
        val refLng = g?.longitude ?: n?.longitude

        val sb = StringBuilder("[")
        var count = 0
        fun addSrc(type: String, label: String, lat: Double, lng: Double, rad: Int, color: String, distStr: String) {
            if (count > 0) sb.append(",")
            count++
            sb.append("{\"type\":\"").append(type)
                .append("\",\"label\":\"").append(label.replace("\"", ""))
                .append("\",\"lat\":").append(lat)
                .append(",\"lng\":").append(lng)
                .append(",\"rad\":").append(rad)
                .append(",\"color\":\"").append(color)
                .append("\",\"dist\":\"").append(distStr)
                .append("\"}")
        }

        if (g != null) {
            addSrc("gps", "GPS (±${g.accuracy.toInt()} م)", g.latitude, g.longitude, g.accuracy.toInt(), "#2563eb", "")
        }
        if (n != null) {
            val d = if (refLat != null && refLng != null && g != null) fmtDist(meters(refLat, refLng, n.latitude, n.longitude)) else ""
            addSrc("net", "الشبكة Network (±${n.accuracy.toInt()} م)", n.latitude, n.longitude, n.accuracy.toInt(), "#d97706", d)
        }
        if (tp != null) {
            val d = if (refLat != null && refLng != null) fmtDist(meters(refLat, refLng, tp.first, tp.second)) else ""
            addSrc("tower", "برج الجوال (~${tp.third} م)", tp.first, tp.second, maxOf(tp.third, 50), "#64748b", d)
        }
        if (ip != null && ip.lat != null && ip.lng != null) {
            val d = if (refLat != null && refLng != null) fmtDist(meters(refLat, refLng, ip.lat, ip.lng)) else ""
            addSrc("ip", "موقع الـ IP (${ip.city})", ip.lat, ip.lng, 0, "#9333ea", d)
        }
        sb.append("]")

        val refJson = if (refLat != null && refLng != null) "[${refLat},${refLng}]" else "null"
        val html = LIVE_COMPARE_HTML
            .replace("__SOURCES__", sb.toString())
            .replace("__REF__", refJson)

        mapLabel.text = "مقارنة المصادر الحية — ${count} مصدر متاح الآن"
        mapView.loadDataWithBaseURL("https://appassets.local/", html, "text/html", "utf-8", null)
    }

    private fun loadMap() {
        val sel = mapSession
        if (sel == -3L) {
            loadLiveCompareMap()
            return
        }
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
            val title = (if (target >= 0) "جلسة #${target}" else "كل السجل") + " — ${pts.size} نقطة"
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                mapLabel.text = title
                mapView.loadDataWithBaseURL("https://appassets.local/", html, "text/html", "utf-8", null)
            }
        }.start()
    }

    companion object {
        private val LIVE_COMPARE_HTML = """
<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.css">
<style>html,body,#m{height:100%;margin:0}
.box{position:absolute;z-index:999;left:8px;right:8px;background:#fff;color:#222;padding:8px 10px;border-radius:8px;font:13px sans-serif;direction:rtl}
#e{top:8px;display:none}#lg{bottom:18px;display:flex;flex-wrap:wrap;justify-content:center;gap:12px}
.item{display:inline-flex;align-items:center;gap:5px}
.dot{display:inline-block;width:10px;height:10px;border-radius:50%}
#ipbtn{position:absolute;z-index:999;top:8px;right:8px;font:13px sans-serif;padding:6px 10px;border:0;border-radius:8px;background:#9333ea;color:#fff;display:none}</style>
</head><body><div id="e" class="box"></div><div id="m"></div>
<button id="ipbtn">إظهار موقع الـ IP</button>
<div id="lg" class="box">
<span class="item"><span class="dot" style="background:#2563eb"></span><span>GPS</span></span>
<span class="item"><span class="dot" style="background:#d97706"></span><span>Network</span></span>
<span class="item"><span class="dot" style="background:#64748b"></span><span>برج الجوال</span></span>
<span class="item"><span class="dot" style="background:#9333ea"></span><span>الـ IP</span></span>
</div>
<script src="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.js"></script>
<script>
var sources = __SOURCES__, ref = __REF__;
var e = document.getElementById('e');
function msg(t){ e.style.display='block'; e.textContent=t; }
if (typeof L === 'undefined') { msg('تعذّر تحميل الخريطة، تأكد من الإنترنت.'); }
else {
  var map = L.map('m').setView([20,20],2);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap'}).addTo(map);
  if (sources.length === 0) { msg('شغّل التتبع أولًا لقراءة المصادر الحية.'); }
  else {
    var localPts = [], allPts = [], hasIp = false;
    sources.forEach(function(s){
      var ll = [s.lat, s.lng];
      allPts.push(ll);
      if (s.type === 'ip') hasIp = true; else localPts.push(ll);
      if (s.rad > 0) {
        L.circle(ll, {radius: s.rad, color: s.color, weight: 1, fillOpacity: 0.08}).addTo(map);
      }
      var title = s.label + (s.dist ? ' — يبعد ' + s.dist : '');
      L.circleMarker(ll, {radius: 8, color: s.color, fillColor: s.color, fillOpacity: 0.9}).addTo(map).bindPopup(title).bindTooltip(title);
      if (ref && (ref[0] !== s.lat || ref[1] !== s.lng)) {
        L.polyline([ref, ll], {color: s.color, weight: 2, dashArray: '6,6'}).addTo(map);
      }
    });
    var fitTarget = localPts.length > 0 ? localPts : allPts;
    if (fitTarget.length === 1) map.setView(fitTarget[0], 16);
    else map.fitBounds(L.latLngBounds(fitTarget).pad(0.25), {maxZoom: 17});
    if (hasIp && localPts.length > 0) {
      var btn = document.getElementById('ipbtn');
      btn.style.display = 'block';
      var showingAll = false;
      btn.onclick = function(){
        showingAll = !showingAll;
        if (showingAll) {
          map.fitBounds(L.latLngBounds(allPts).pad(0.2));
          btn.textContent = 'العودة لموقعي';
        } else {
          if (localPts.length === 1) map.setView(localPts[0], 16);
          else map.fitBounds(L.latLngBounds(localPts).pad(0.25), {maxZoom: 17});
          btn.textContent = 'إظهار موقع الـ IP';
        }
      };
    }
  }
}
</script></body></html>
"""

        private val MAP_HTML = """
<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.css">
<style>html,body,#m{height:100%;margin:0}
.box{position:absolute;z-index:999;left:8px;right:8px;background:#fff;color:#333;padding:6px 10px;border-radius:8px;font:13px sans-serif}
#e{top:8px;display:none}#lg{bottom:22px}
#tg{position:absolute;z-index:999;top:8px;right:8px;font:13px sans-serif;padding:6px 10px;border:0;border-radius:8px;background:#2563eb;color:#fff}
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
    var line = L.polyline(ll,{color:'#2563eb',weight:4}).addTo(solid);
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
    L.circleMarker(ll[0],{radius:8,color:'#16a34a',fillColor:'#16a34a',fillOpacity:1}).addTo(map).bindTooltip('البداية');
    L.circleMarker(ll[ll.length-1],{radius:8,color:'#dc2626',fillColor:'#dc2626',fillOpacity:1}).addTo(map).bindTooltip('النهاية');
    map.fitBounds(line.getBounds().pad(0.2),{maxZoom:17});
  }
}
</script></body></html>
"""
    }

    private fun showSessionReportDialog() {
        val t = Tracker
        val snap = TrackerSnapshot(
            sessionId = t.session,
            points = t.sessionPoints,
            durationSec = if (t.sessionStart > 0L) ((System.currentTimeMillis() - t.sessionStart) / 1000L) else 0L,
            networkType = SessionTelemetryStore.networkType,
            vpn = t.vpn,
            injectMode = t.injectMode,
            injectActive = t.injectMode.isNotBlank(),
            stealthAttacker = t.ignoreMockForTest,
            injectError = t.injectError,
            gps = t.last,
            net = t.last,
            kalman = t.filteredFix,
            gapMeters = if (t.last != null && t.last != null) t.last!!.distTo(t.last!!).toDouble() else null,
            ip = t.ip,
            ipError = t.ipError,
            ipErrorReason = t.ipErrorReason,
            ipLastUpdatedAt = t.ipLastUpdatedAt,
            proxyConfig = t.proxyConfig,
            wifiSsid = t.wifiLine,
            wifiBssid = t.wifiBssid,
            cellsCount = t.cells.size,
            satsVisible = t.satsVisible,
            healthyLayers = (t.integrity / 10).coerceIn(0, 10),
            shieldScore = t.integrity,
            baseline = SessionTelemetryStore.baselineSummary,
            diffs = SessionTelemetryStore.snapshotDiffs().toList()
        )
        var redact = true
        var asJson = false
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val redactCb = CheckBox(this).apply {
            text = "إخفاء الحساسات (BSSID / IP / الأبراج)"
            isChecked = true
        }
        val jsonCb = CheckBox(this).apply {
            text = "صيغة JSON مختصرة (بدل الملخص النصي)"
            isChecked = false
        }
        val outEdit = EditText(this).apply {
            setText(TelemetryReporter.buildTextSummary(snap, redact = true))
            textSize = 12f
            minLines = 8
        }
        fun refreshText() {
            redact = redactCb.isChecked
            asJson = jsonCb.isChecked
            outEdit.setText(
                if (asJson) TelemetryReporter.buildJson(snap, redact)
                else TelemetryReporter.buildTextSummary(snap, redact)
            )
        }
        redactCb.setOnCheckedChangeListener { _, _ -> refreshText() }
        jsonCb.setOnCheckedChangeListener { _, _ -> refreshText() }
        box.addView(redactCb)
        box.addView(jsonCb)
        box.addView(outEdit)
        AlertDialog.Builder(this)
            .setTitle("تقرير الجلسة المضغوط (v4.8)")
            .setView(box)
            .setPositiveButton("نسخ") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("LocationLabReport", outEdit.text.toString()))
                toast("تم نسخ التقرير")
            }
            .setNeutralButton("مشاركة") { _, _ ->
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, outEdit.text.toString())
                }
                startActivity(Intent.createChooser(i, "مشاركة تقرير الجلسة"))
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

}
