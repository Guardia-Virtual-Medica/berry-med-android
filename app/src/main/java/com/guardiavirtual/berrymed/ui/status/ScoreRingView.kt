// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.guardiavirtual.berrymed.R

/**
 * El anillo del puntaje de «Probar conexión»: la pista gris y, encima, el
 * arco del color del resultado, que se llena hasta el puntaje. Mientras
 * mide ([measuring]) gira un tramo corto. El número va en una vista encima.
 */
class ScoreRingView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val stroke = 12 * resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        color = ContextCompat.getColor(context, R.color.surface2)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.primary)
    }
    private val box = RectF()
    private var score = 0
    private var spin = 0f
    private var spinner: ValueAnimator? = null

    fun show(score: Int, color: Int) {
        stopSpin()
        this.score = score.coerceIn(0, 100)
        arc.color = color
        invalidate()
    }

    fun measuring() {
        score = 0
        arc.color = ContextCompat.getColor(context, R.color.primary)
        if (spinner?.isRunning == true) return
        spinner = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = SPIN_MS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                spin = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopSpin() {
        spinner?.cancel()
        spinner = null
    }

    override fun onDetachedFromWindow() {
        stopSpin()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val half = stroke / 2
        box.set(half, half, width - half, height - half)
        canvas.drawArc(box, 0f, 360f, false, track)
        if (spinner != null) {
            canvas.drawArc(box, spin - 90f, SPIN_SWEEP, false, arc)
        } else if (score > 0) {
            canvas.drawArc(box, -90f, 360f * score / 100f, false, arc)
        }
    }

    private companion object {
        const val SPIN_MS = 1_100L
        const val SPIN_SWEEP = 80f
    }
}
