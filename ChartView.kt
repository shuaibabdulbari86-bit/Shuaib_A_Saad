package com.example.locationlab

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class ChartPoint(val ts: Long, val value: Float)

fun downsamplePoints(points: List<ChartPoint>, maxPoints: Int = 800): List<ChartPoint> {
    if (points.size <= maxPoints || maxPoints < 4) return points
    val out = ArrayList<ChartPoint>(maxPoints)
    out.add(points.first())
    val innerCount = points.size - 2
    val buckets = (maxPoints - 2) / 2
    val bucketSize = innerCount.toDouble() / buckets.toDouble()
    for (b in 0 until buckets) {
        val start = 1 + (b * bucketSize).toInt()
        val end = minOf(points.size - 1, 1 + ((b + 1) * bucketSize).toInt())
        if (start >= end) continue
        var minIdx = start
        var maxIdx = start
        for (i in start until end) {
            if (points[i].value < points[minIdx].value) minIdx = i
            if (points[i].value > points[maxIdx].value) maxIdx = i
        }
        if (minIdx == maxIdx) {
            out.add(points[minIdx])
        } else if (minIdx < maxIdx) {
            out.add(points[minIdx])
            out.add(points[maxIdx])
        } else {
            out.add(points[maxIdx])
            out.add(points[minIdx])
        }
    }
    out.add(points.last())
    return out
}

class ChartView(context: Context) : View(context) {

    private var points: List<ChartPoint> = emptyList()
    private var unit: String = ""
    private var emptyMessage: String = "لا توجد بيانات كافية."
    private var forceZeroMin: Boolean = false
    private var decimals: Int = 1
    private var lineColor: Int = 0xFF2563EB.toInt()
    private var selectedIdx: Int = -1

    private var plotL = 0f
    private var plotR = 0f
    private var plotT = 0f
    private var plotB = 0f
    private var minT = 0L
    private var spanT = 1L
    private var yMin = 0f
    private var yMax = 1f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val linePath = Path()
    private val fillPath = Path()
    private val cardRect = RectF()
    private val tipRect = RectF()

    private val hmFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val hmsFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    init {
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = dp(2.2f)
        linePaint.strokeJoin = Paint.Join.ROUND
        linePaint.strokeCap = Paint.Cap.ROUND

        fillPaint.style = Paint.Style.FILL

        gridPaint.style = Paint.Style.STROKE
        gridPaint.strokeWidth = dp(1f)

        guidePaint.style = Paint.Style.STROKE
        guidePaint.strokeWidth = dp(1.2f)
        guidePaint.pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)

        axisTextPaint.textSize = sp(11f)
        unitPaint.textSize = sp(11.5f)
        unitPaint.isFakeBoldText = true

        emptyPaint.textSize = sp(12.5f)
        emptyPaint.textAlign = Paint.Align.CENTER

        tipTextPaint.textSize = sp(11.5f)
        tipTextPaint.isFakeBoldText = true

        applyThemeColors()
    }

    private fun isDarkTheme(): Boolean {
        val mode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun applyThemeColors() {
        if (isDarkTheme()) {
            bgPaint.color = 0xFF1A1F27.toInt()
            gridPaint.color = 0xFF2D3542.toInt()
            axisTextPaint.color = 0xFF9CA6B5.toInt()
            unitPaint.color = 0xFFE5E9F0.toInt()
            emptyPaint.color = 0xFF9CA6B5.toInt()
            guidePaint.color = 0xFF8C97A8.toInt()
            dotOuterPaint.color = 0xFF1A1F27.toInt()
            tipBgPaint.color = 0xEEF1F5F9.toInt()
            tipTextPaint.color = 0xFF111827.toInt()
        } else {
            bgPaint.color = 0xFFF8FAFC.toInt()
            gridPaint.color = 0xFFE2E8F0.toInt()
            axisTextPaint.color = 0xFF475569.toInt()
            unitPaint.color = 0xFF0F172A.toInt()
            emptyPaint.color = 0xFF64748B.toInt()
            guidePaint.color = 0xFF64748B.toInt()
            dotOuterPaint.color = 0xFFFFFFFF.toInt()
            tipBgPaint.color = 0xEE0F172A.toInt()
            tipTextPaint.color = 0xFFFFFFFF.toInt()
        }
        linePaint.color = lineColor
        dotInnerPaint.color = lineColor
        fillPaint.color = (lineColor and 0x00FFFFFF) or 0x24000000
    }

    fun setData(
        pts: List<ChartPoint>,
        unitLabel: String,
        color: Int,
        zeroMin: Boolean,
        decimalPlaces: Int,
        emptyMsg: String
    ) {
        points = pts
        unit = unitLabel
        lineColor = color
        forceZeroMin = zeroMin
        decimals = decimalPlaces
        emptyMessage = emptyMsg
        selectedIdx = -1
        applyThemeColors()
        computeBounds()
        invalidate()
    }

    private fun computeBounds() {
        if (points.size < 2) {
            minT = 0L
            spanT = 1L
            yMin = 0f
            yMax = 1f
            return
        }
        minT = points.first().ts
        spanT = maxOf(1L, points.last().ts - minT)
        var lo = Float.POSITIVE_INFINITY
        var hi = Float.NEGATIVE_INFINITY
        for (p in points) {
            if (p.value < lo) lo = p.value
            if (p.value > hi) hi = p.value
        }
        if (forceZeroMin) {
            yMin = 0f
            yMax = if (hi <= 0.1f) 1f else hi * 1.12f
        } else {
            val diff = hi - lo
            if (diff < 2f) {
                yMin = lo - 2f
                yMax = hi + 2f
            } else {
                val pad = diff * 0.12f
                yMin = lo - pad
                yMax = hi + pad
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = dp(210f).toInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    private fun xOf(ts: Long): Float {
        val ratio = (ts - minT).toDouble() / spanT.toDouble()
        return plotL + (ratio * (plotR - plotL)).toFloat()
    }

    private fun yOf(v: Float): Float {
        val ratio = ((v - yMin) / (yMax - yMin)).coerceIn(0f, 1f)
        return plotB - ratio * (plotB - plotT)
    }

    private fun fmtVal(v: Float): String =
        if (decimals <= 0) String.format(Locale.US, "%.0f", v)
        else String.format(Locale.US, "%.${decimals}f", v)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val margin = dp(2f)
        cardRect.set(margin, margin, w - margin, h - margin)
        canvas.drawRoundRect(cardRect, dp(12f), dp(12f), bgPaint)

        if (points.size < 2) {
            val lines = emptyMessage.split("\n")
            val lineH = emptyPaint.fontSpacing
            var cy = h / 2f - ((lines.size - 1) * lineH) / 2f
            for (ln in lines) {
                canvas.drawText(ln, w / 2f, cy, emptyPaint)
                cy += lineH
            }
            return
        }

        plotL = dp(48f)
        plotR = w - dp(14f)
        plotT = dp(28f)
        plotB = h - dp(28f)
        if (plotR <= plotL + 10f || plotB <= plotT + 10f) return

        val ySteps = 4
        axisTextPaint.textAlign = Paint.Align.RIGHT
        for (i in 0..ySteps) {
            val frac = i.toFloat() / ySteps.toFloat()
            val y = plotB - frac * (plotB - plotT)
            val v = yMin + frac * (yMax - yMin)
            canvas.drawLine(plotL, y, plotR, y, gridPaint)
            canvas.drawText(fmtVal(v), plotL - dp(6f), y + dp(4f), axisTextPaint)
        }

        unitPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(unit, plotL, plotT - dp(10f), unitPaint)

        val xSteps = 3
        val timeFmt = if (spanT < 300_000L) hmsFmt else hmFmt
        for (i in 0..xSteps) {
            val frac = i.toFloat() / xSteps.toFloat()
            val x = plotL + frac * (plotR - plotL)
            val ts = minT + (frac.toDouble() * spanT.toDouble()).toLong()
            canvas.drawLine(x, plotT, x, plotB, gridPaint)
            axisTextPaint.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                xSteps -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(timeFmt.format(Date(ts)), x, plotB + dp(17f), axisTextPaint)
        }

        linePath.reset()
        fillPath.reset()
        var firstX = 0f
        var lastX = 0f
        for (i in points.indices) {
            val p = points[i]
            val px = xOf(p.ts)
            val py = yOf(p.value)
            if (i == 0) {
                firstX = px
                linePath.moveTo(px, py)
                fillPath.moveTo(px, plotB)
                fillPath.lineTo(px, py)
            } else {
                linePath.lineTo(px, py)
                fillPath.lineTo(px, py)
            }
            lastX = px
        }
        fillPath.lineTo(lastX, plotB)
        fillPath.lineTo(firstX, plotB)
        fillPath.close()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)

        if (selectedIdx in points.indices) {
            val p = points[selectedIdx]
            val sx = xOf(p.ts)
            val sy = yOf(p.value)
            canvas.drawLine(sx, plotT, sx, plotB, guidePaint)
            canvas.drawCircle(sx, sy, dp(5.5f), dotOuterPaint)
            canvas.drawCircle(sx, sy, dp(3.6f), dotInnerPaint)

            val label = "${hmsFmt.format(Date(p.ts))}  •  ${fmtVal(p.value)} ${unit}"
            val tw = tipTextPaint.measureText(label)
            val padH = dp(8f)
            val boxW = tw + padH * 2f
            val boxH = dp(24f)
            val bx = (sx - boxW / 2f).coerceIn(plotL, maxOf(plotL, plotR - boxW))
            val by = dp(3f)
            tipRect.set(bx, by, bx + boxW, by + boxH)
            canvas.drawRoundRect(tipRect, dp(6f), dp(6f), tipBgPaint)
            tipTextPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(label, bx + padH, by + dp(16f), tipTextPaint)
        }
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.size < 2 || plotR <= plotL) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                selectNear(event.x)
                if (event.actionMasked == MotionEvent.ACTION_DOWN) performClick()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun selectNear(touchX: Float) {
        val clamped = touchX.coerceIn(plotL, plotR)
        val ratio = ((clamped - plotL) / (plotR - plotL)).toDouble()
        val targetTs = minT + (ratio * spanT.toDouble()).toLong()
        var best = 0
        var bestDiff = Long.MAX_VALUE
        for (i in points.indices) {
            val d = abs(points[i].ts - targetTs)
            if (d < bestDiff) {
                bestDiff = d
                best = i
            }
        }
        if (best != selectedIdx) {
            selectedIdx = best
            invalidate()
        }
    }
}
