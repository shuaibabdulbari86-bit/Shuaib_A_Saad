package com.example.locationlab

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.location.GnssStatus
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class SkyplotView(context: Context) : View(context) {

    private var sats: List<SatInfo> = emptyList()

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val svidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    init {
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = dp(1f)

        dotFillPaint.style = Paint.Style.FILL
        dotStrokePaint.style = Paint.Style.STROKE
        dotStrokePaint.strokeWidth = dp(1.8f)

        labelPaint.textSize = sp(11f)
        labelPaint.textAlign = Paint.Align.CENTER
        labelPaint.isFakeBoldText = true

        svidPaint.textSize = sp(8.5f)
        svidPaint.textAlign = Paint.Align.CENTER

        legendPaint.textSize = sp(10.5f)
        legendPaint.textAlign = Paint.Align.LEFT

        emptyPaint.textSize = sp(12f)
        emptyPaint.textAlign = Paint.Align.CENTER

        applyTheme()
    }

    private fun isDark(): Boolean {
        val mode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun applyTheme() {
        if (isDark()) {
            ringPaint.color = 0xFF3A424E.toInt()
            labelPaint.color = 0xFFB8C0CC.toInt()
            svidPaint.color = 0xFFFFFFFF.toInt()
            legendPaint.color = 0xFFB8C0CC.toInt()
            emptyPaint.color = 0xFF9AA4B2.toInt()
        } else {
            ringPaint.color = 0xFFD0D7E2.toInt()
            labelPaint.color = 0xFF4B5563.toInt()
            svidPaint.color = 0xFFFFFFFF.toInt()
            legendPaint.color = 0xFF4B5563.toInt()
            emptyPaint.color = 0xFF6B7280.toInt()
        }
    }

    fun setSatellites(list: List<SatInfo>) {
        sats = list
        applyTheme()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = dp(240f).toInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    private fun colorOf(constellation: Int): Int = when (constellation) {
        GnssStatus.CONSTELLATION_GPS -> 0xFF2563EB.toInt()
        GnssStatus.CONSTELLATION_GLONASS -> 0xFFDC2626.toInt()
        GnssStatus.CONSTELLATION_GALILEO -> 0xFF16A34A.toInt()
        GnssStatus.CONSTELLATION_BEIDOU -> 0xFFD97706.toInt()
        else -> 0xFF7C3AED.toInt()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val legendH = dp(24f)
        val pad = dp(20f)
        val availH = h - legendH - pad * 2f
        val availW = w - pad * 2f
        val r = (minOf(availW, availH) / 2f).coerceAtLeast(20f)
        val cx = w / 2f
        val cy = pad + availH / 2f

        canvas.drawCircle(cx, cy, r, ringPaint)
        canvas.drawCircle(cx, cy, r * (2f / 3f), ringPaint)
        canvas.drawCircle(cx, cy, r * (1f / 3f), ringPaint)
        canvas.drawLine(cx - r, cy, cx + r, cy, ringPaint)
        canvas.drawLine(cx, cy - r, cx, cy + r, ringPaint)

        canvas.drawText("ش", cx, cy - r - dp(5f), labelPaint)
        canvas.drawText("ج", cx, cy + r + dp(13f), labelPaint)
        canvas.drawText("ق", cx + r + dp(10f), cy + dp(4f), labelPaint)
        canvas.drawText("غ", cx - r - dp(10f), cy + dp(4f), labelPaint)

        if (sats.isEmpty()) {
            canvas.drawText("بانتظار إشارات الأقمار...", cx, cy + dp(4f), emptyPaint)
        } else {
            for (s in sats) {
                val elev = s.elevation.coerceIn(0f, 90f)
                val dist = r * (1f - elev / 90f)
                val rad = s.azimuth * PI / 180.0
                val px = cx + (dist * sin(rad)).toFloat()
                val py = cy - (dist * cos(rad)).toFloat()
                val col = colorOf(s.constellation)
                if (s.used) {
                    dotFillPaint.color = col
                    canvas.drawCircle(px, py, dp(7.5f), dotFillPaint)
                    canvas.drawText(s.svid.toString(), px, py + dp(3f), svidPaint)
                } else {
                    dotStrokePaint.color = (col and 0x00FFFFFF) or 0xAA000000.toInt()
                    canvas.drawCircle(px, py, dp(4.5f), dotStrokePaint)
                }
            }
        }

        val items = listOf(
            Pair("GPS", 0xFF2563EB.toInt()),
            Pair("GLONASS", 0xFFDC2626.toInt()),
            Pair("Galileo", 0xFF16A34A.toInt()),
            Pair("BeiDou", 0xFFD97706.toInt())
        )
        val stepW = w / items.size
        val ly = h - dp(8f)
        items.forEachIndexed { idx, (name, col) ->
            val sx = idx * stepW + dp(10f)
            dotFillPaint.color = col
            canvas.drawCircle(sx, ly - dp(3.5f), dp(4f), dotFillPaint)
            canvas.drawText(name, sx + dp(8f), ly, legendPaint)
        }
    }
}
