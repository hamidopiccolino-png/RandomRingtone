package com.local.randomringtone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var peaks: FloatArray = FloatArray(72) { 0.28f }
    private var startFraction: Float = 0f
    private var endFraction: Float = 1f
    private var playbackFraction: Float = -1f

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.md_primary)
        style = Paint.Style.FILL
    }

    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.waveform_inactive)
        style = Paint.Style.FILL
    }

    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.md_secondary)
        strokeWidth = resources.displayMetrics.density * 2.5f
        strokeCap = Paint.Cap.ROUND
    }

    private val barRect = RectF()

    fun setPeaks(newPeaks: FloatArray) {
        if (newPeaks.isEmpty()) return
        peaks = newPeaks
        invalidate()
    }

    fun setSelection(start: Float, end: Float) {
        startFraction = start.coerceIn(0f, 1f)
        endFraction = end.coerceIn(startFraction, 1f)
        invalidate()
    }

    fun setPlaybackFraction(fraction: Float) {
        playbackFraction = fraction
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || peaks.isEmpty()) return

        val count = peaks.size
        val step = w / count
        val barW = (step * 0.6f).coerceAtLeast(2f)
        val corner = barW / 2f
        val centerY = h / 2f
        val maxBarH = h * 0.86f
        val minBarH = h * 0.14f

        for (i in 0 until count) {
            val frac = (i + 0.5f) / count
            val amp = peaks[i].coerceIn(0.08f, 1f)
            val barH = minBarH + (maxBarH - minBarH) * amp
            val left = i * step + (step - barW) / 2f
            val top = centerY - barH / 2f
            barRect.set(left, top, left + barW, top + barH)

            val paint = if (frac in startFraction..endFraction) activePaint else inactivePaint
            canvas.drawRoundRect(barRect, corner, corner, paint)
        }

        if (playbackFraction in 0f..1f) {
            val px = (playbackFraction * w).coerceIn(2f, w - 2f)
            canvas.drawLine(px, h * 0.06f, px, h * 0.94f, playheadPaint)
        }
    }
}