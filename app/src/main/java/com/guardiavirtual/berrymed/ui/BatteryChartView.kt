// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.service.BatterySample
import com.guardiavirtual.berrymed.service.BatteryUsage
import com.guardiavirtual.berrymed.service.ChargeSpan
import com.guardiavirtual.berrymed.service.LevelTracker

/**
 * El gráfico de Uso de batería (plan 20): la carga de 0 a 100 % en el tiempo,
 * dibujada a mano con `Canvas` como el ECG. Una sola serie, en `primary`; las
 * líneas de 25 % (`warn`) y 10 % (`alarm`) punteadas y con su número; los
 * tramos con el cargador enchufado, con fondo verde tenue y un rayito arriba. Los huecos (la
 * tablet apagada o sin monitor) quedan sin línea. Tocar o arrastrar muestra
 * la hora y el porcentaje del punto más cercano.
 *
 * Los textos los pone la pantalla: [timeLabel] para las marcas del eje X y
 * [pointLabel] para el cartel del punto tocado.
 */
class BatteryChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val font = ResourcesCompat.getFont(context, R.font.barlow_semi_condensed_medium)

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = color(R.color.primary)
    }
    private val grid = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = color(R.color.line)
    }
    private val lowLine = dashed(R.color.warn)
    private val criticalLine = dashed(R.color.alarm)
    private val charge = Paint().apply {
        style = Paint.Style.FILL
        color = color(R.color.ok)
        alpha = 0x24
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.muted)
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = font
    }
    private val cross = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = color(R.color.muted)
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.primary) }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = color(R.color.surface)
    }
    private val tipBox = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.surface2) }
    private val tipEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = color(R.color.line3)
    }
    private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.text)
        textSize = 14f * resources.displayMetrics.scaledDensity
        typeface = font
    }
    private val bolt = ContextCompat.getDrawable(context, R.drawable.ic_bolt)?.mutate()?.apply { setTint(color(R.color.ok)) }
    private val path = Path()
    private val plot = RectF()
    private val tip = RectF()

    private var fromMs = 0L
    private var toMs = 1L
    private var stepMs = 3_600_000L
    private var offsetMs = 0L
    private var segments: List<List<BatterySample>> = emptyList()
    private var spans: List<ChargeSpan> = emptyList()
    private var selected: BatterySample? = null

    /** El texto de una marca del eje X (una hora o un día). */
    var timeLabel: (Long) -> String = { "" }

    /** El cartel del punto tocado: «10:32 · 56%». */
    var pointLabel: (BatterySample) -> String = { "" }

    /** Lo que se dibuja sin muestras. */
    var emptyText: String = ""

    /**
     * Las muestras de [fromMs] a [toMs], ya en orden; [stepMs] es cada cuánto
     * va una marca en el eje X (las marcas caen en múltiplos de [stepMs] en la
     * hora local, que corre [offsetMs] respecto de UTC).
     */
    fun setData(samples: List<BatterySample>, fromMs: Long, toMs: Long, stepMs: Long, offsetMs: Long) {
        this.fromMs = fromMs
        this.toMs = maxOf(toMs, fromMs + 1)
        this.stepMs = stepMs
        this.offsetMs = offsetMs
        segments = BatteryUsage.segments(samples)
        spans = BatteryUsage.chargeSpans(samples)
        selected = null
        contentDescription = emptyText.takeIf { segments.isEmpty() }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val left = 40f * density
        val right = 12f * density
        // Arriba queda una franja para el rayito de los tramos enchufada.
        val top = 20f * density
        val bottom = 26f * density
        plot.set(left, top, width - right, height - bottom)
        if (plot.width() <= 0f || plot.height() <= 0f) return

        spans.forEach { span ->
            val a = x(span.fromMs.coerceAtLeast(fromMs))
            val b = x(span.toMs.coerceAtMost(toMs))
            if (b > a) canvas.drawRect(a, plot.top, b, plot.bottom, charge)
            drawBolt(canvas, a, b)
        }
        // Las líneas de fondo, discretas: 0, 50 y 100 %.
        for (level in listOf(0, 50, 100)) {
            val y = y(level)
            canvas.drawLine(plot.left, y, plot.right, y, grid)
        }
        canvas.drawLine(plot.left, y(LevelTracker.LOW_ENTER), plot.right, y(LevelTracker.LOW_ENTER), lowLine)
        canvas.drawLine(plot.left, y(LevelTracker.CRITICAL_ENTER), plot.right, y(LevelTracker.CRITICAL_ENTER), criticalLine)
        label.textAlign = Paint.Align.RIGHT
        for (level in listOf(0, LevelTracker.CRITICAL_ENTER, LevelTracker.LOW_ENTER, 50, 100)) {
            canvas.drawText(context.getString(R.string.status_battery_percent, level), plot.left - 6f * density, y(level) + label.textSize / 3f, label)
        }
        drawTimeMarks(canvas)

        if (segments.isEmpty()) {
            label.textAlign = Paint.Align.CENTER
            canvas.drawText(emptyText, plot.centerX(), plot.centerY(), label)
            return
        }
        for (segment in segments) {
            path.reset()
            segment.forEachIndexed { i, s ->
                val px = x(s.atMs)
                val py = y(s.soc ?: 0)
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            if (segment.size == 1) {
                // Una muestra sola es un punto: si no, no se ve.
                canvas.drawCircle(x(segment[0].atMs), y(segment[0].soc ?: 0), line.strokeWidth, dot)
            } else {
                canvas.drawPath(path, line)
            }
        }
        selected?.let { drawSelection(canvas, it) }
    }

    /** El rayito arriba de un tramo enchufada, si el tramo es más ancho que el rayito. */
    private fun drawBolt(canvas: Canvas, a: Float, b: Float) {
        val d = bolt ?: return
        val size = 14f * density
        if (b - a < size) return
        val cx = (a + b) / 2f
        val bottom = plot.top - 2f * density
        d.setBounds((cx - size / 2f).toInt(), (bottom - size).toInt(), (cx + size / 2f).toInt(), bottom.toInt())
        d.draw(canvas)
    }

    private fun drawTimeMarks(canvas: Canvas) {
        label.textAlign = Paint.Align.CENTER
        // La primera marca: el primer múltiplo de stepMs en hora local después del comienzo.
        var mark = Math.floorDiv(fromMs + offsetMs, stepMs) * stepMs - offsetMs
        if (mark < fromMs) mark += stepMs
        val baseline = plot.bottom + 18f * density
        while (mark <= toMs) {
            val px = x(mark)
            canvas.drawLine(px, plot.bottom, px, plot.bottom + 4f * density, grid)
            val text = timeLabel(mark)
            val half = label.measureText(text) / 2f
            if (px - half >= 0f && px + half <= width) canvas.drawText(text, px, baseline, label)
            mark += stepMs
        }
    }

    private fun drawSelection(canvas: Canvas, s: BatterySample) {
        val px = x(s.atMs)
        val py = y(s.soc ?: 0)
        canvas.drawLine(px, plot.top, px, plot.bottom, cross)
        canvas.drawCircle(px, py, 5f * density, dot)
        canvas.drawCircle(px, py, 5f * density, dotRing)
        val text = pointLabel(s)
        val padH = 10f * density
        val boxW = tipText.measureText(text) + padH * 2
        val boxH = 30f * density
        var boxLeft = px + 10f * density
        if (boxLeft + boxW > plot.right) boxLeft = px - 10f * density - boxW
        val boxTop = (py - boxH - 10f * density).coerceAtLeast(plot.top)
        tip.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
        canvas.drawRoundRect(tip, 6f * density, 6f * density, tipBox)
        canvas.drawRoundRect(tip, 6f * density, 6f * density, tipEdge)
        tipText.textAlign = Paint.Align.LEFT
        canvas.drawText(text, tip.left + padH, tip.centerY() + tipText.textSize / 3f, tipText)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (segments.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                // Mientras se arrastra sobre el gráfico, la pantalla no scrollea.
                parent?.requestDisallowInterceptTouchEvent(true)
                selected = nearest(event.x)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** La muestra más cercana en el tiempo al dedo; null si queda en un hueco de más de un paso de muestras. */
    private fun nearest(px: Float): BatterySample? {
        val at = fromMs + ((px - plot.left) / plot.width() * (toMs - fromMs)).toLong()
        val best = segments.asSequence().flatten().minByOrNull { kotlin.math.abs(it.atMs - at) } ?: return null
        val slack = maxOf(BatteryUsage.GAP_MS, (toMs - fromMs) / 200)
        return best.takeIf { kotlin.math.abs(it.atMs - at) <= slack }
    }

    private fun x(ms: Long): Float = plot.left + (ms - fromMs).toFloat() / (toMs - fromMs) * plot.width()

    private fun y(percent: Int): Float = plot.bottom - percent.coerceIn(0, 100) / 100f * plot.height()

    private fun dashed(res: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = color(res)
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
    }

    private fun color(res: Int): Int = ContextCompat.getColor(context, res)
}
