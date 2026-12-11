// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * La batería del maletín, dibujada (plan 20): el contorno y el relleno según
 * el porcentaje, en el color de su nivel. Sin porcentaje, sólo el contorno.
 * El rayito de la carga va aparte, al lado del número. Ocupa todo su tamaño:
 * el tamaño lo pone el layout (unos 26 × 14 dp).
 */
class BatteryIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val body = RectF()
    private val tip = RectF()
    private val inner = RectF()
    private var soc: Int? = null

    /** [outline] es el contorno y el borne; [level], el relleno. */
    fun setColors(outline: Int, level: Int) {
        if (stroke.color == outline && fill.color == level) return
        stroke.color = outline
        tipPaint.color = outline
        fill.color = level
        invalidate()
    }

    fun setLevel(soc: Int?) {
        val value = soc?.coerceIn(0, 100)
        if (value == this.soc) return
        this.soc = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val half = stroke.strokeWidth / 2f
        val tipWidth = h * 0.18f
        val radius = h * 0.22f
        body.set(half, half, w - tipWidth - half, h - half)
        tip.set(w - tipWidth, h * 0.32f, w, h * 0.68f)
        canvas.drawRoundRect(tip, tipWidth / 2f, tipWidth / 2f, tipPaint)
        val level = soc
        if (level != null && level > 0) {
            val gap = stroke.strokeWidth + density * 0.75f
            inner.set(body.left + gap, body.top + gap, body.right - gap, body.bottom - gap)
            val edge = (inner.left + inner.width() * level / 100f).coerceAtLeast(inner.left + density)
            canvas.drawRoundRect(inner.left, inner.top, edge, inner.bottom, radius * 0.6f, radius * 0.6f, fill)
        }
        canvas.drawRoundRect(body, radius, radius, stroke)
    }
}
