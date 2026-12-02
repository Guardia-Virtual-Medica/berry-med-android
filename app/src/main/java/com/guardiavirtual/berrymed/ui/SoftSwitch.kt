// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.guardiavirtual.berrymed.R

/**
 * Cambiar de idioma o entre claro y oscuro rearma la pantalla, y mientras
 * Android la rearma no hay nada dibujado: se veía la tablet en negro cerca de
 * un segundo (se midió con capturas seguidas). Acá se pone encima una tapa
 * del color de fondo ([SwitchCover]), el cambio se hace con la tapa puesta, y
 * cuando la pantalla nueva ya está dibujada la tapa se va de a poco. Se ve
 * como un fundido: pantalla, fondo, pantalla nueva.
 *
 * La tapa no queda lisa: quien la pide puede pasar su [Skeleton], la silueta
 * de lo que hay en pantalla (las tarjetas de Inicio, sus títulos y botones en
 * gris), que late mientras dura el cambio.
 */
object SoftSwitch {
    const val IN_MS = 140L
    const val OUT_MS = 260L

    /** Si la pantalla nueva no avisa en este tiempo, la tapa se va igual: nunca queda puesta. */
    const val GIVE_UP_MS = 3_000L

    /** Lo que la pantalla nueva tarda en dibujarse después de armarse, para no destapar un cuadro vacío. */
    private const val SETTLE_MS = 180L

    private var change: (() -> Unit)? = null
    private var arriving = false
    private var cover: SwitchCover? = null

    /** La silueta que dibuja la tapa que se está abriendo; null: lisa. */
    internal var skeleton: Skeleton? = null
        private set

    /** Tapa la pantalla de [activity] (con [skeleton], si se pasa) y recién entonces hace [change], que la rearma. */
    fun run(activity: Activity, skeleton: Skeleton? = null, change: () -> Unit) {
        this.change = change
        this.skeleton = skeleton
        arriving = true
        activity.startActivity(
            Intent(activity, SwitchCover::class.java).putExtra(SwitchCover.EXTRA_COLOR, activity.getColor(R.color.bg)),
        )
    }

    /** La tapa ya cubre todo: ahora sí, el cambio. */
    internal fun covered(by: SwitchCover) {
        cover = by
        val pending = change
        change = null
        pending?.invoke()
    }

    internal fun gone(which: SwitchCover) {
        if (cover === which) cover = null
        skeleton = null
        arriving = false
    }

    /** Desde `onCreate`, con el contenido ya puesto: si viene de [run], se saca la tapa cuando esto se dibujó. */
    fun arrive(activity: Activity) {
        if (!arriving) return
        arriving = false
        val decor = activity.window.decorView
        decor.post { decor.postDelayed({ cover?.reveal() }, SETTLE_MS) }
    }
}

/**
 * La tapa de [SoftSwitch]: una pantalla transparente con un solo rectángulo
 * del color de fondo, que aparece, espera el cambio y se va. El manifest le
 * deja pasar idioma y claro/oscuro sin rearmarla: es lo único que tiene que
 * quedar quieto mientras lo de abajo se rearma.
 */
class SwitchCover : Activity() {
    private lateinit var sheet: View
    private var leaving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        sheet = SkeletonView(this, intent.getIntExtra(EXTRA_COLOR, 0), SoftSwitch.skeleton).apply {
            alpha = 0f
            // Los toques no pasan a la pantalla que se está rearmando debajo.
            isClickable = true
        }
        setContentView(sheet, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        sheet.animate().alpha(1f).setDuration(SoftSwitch.IN_MS).withEndAction { SoftSwitch.covered(this) }.start()
        sheet.postDelayed({ reveal() }, SoftSwitch.GIVE_UP_MS)
    }

    /** Se va de a poco y deja ver la pantalla nueva. */
    fun reveal() {
        if (leaving) return
        leaving = true
        sheet.animate().alpha(0f).setDuration(SoftSwitch.OUT_MS).withEndAction {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }.start()
    }

    // La tapa no se cierra con atrás: se va sola.
    @Suppress("OVERRIDE_DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() = Unit

    override fun onDestroy() {
        SoftSwitch.gone(this)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_COLOR = "color"
    }
}

/**
 * La silueta de una pantalla, en píxeles de la pantalla entera: las tarjetas
 * ([cards], con su borde) y lo que tienen escrito o dibujado ([bones]: una
 * barra por renglón de texto, un bloque por ícono o botón).
 */
class Skeleton(
    val cards: List<RectF>,
    val bones: List<RectF>,
    val cardColor: Int,
    val lineColor: Int,
    val radius: Float,
) {
    companion object {
        /**
         * La silueta de lo que se ve bajo [root]: [cards] son las tarjetas,
         * [blocks] se dibujan como un bloque sin mirar adentro (el panel
         * lateral) y de todo lo demás salen los huesos.
         */
        fun of(root: View, cards: List<View>, blocks: List<View> = emptyList()): Skeleton {
            val context = root.context
            val bones = ArrayList<RectF>()
            collect(root, blocks.toSet(), bones)
            return Skeleton(
                cards = (cards + blocks).filter { it.isShown }.map(::onScreen),
                bones = bones,
                cardColor = context.getColor(R.color.surface),
                lineColor = context.getColor(R.color.line),
                radius = RADIUS_DP * context.resources.displayMetrics.density,
            )
        }

        private fun collect(view: View, skip: Set<View>, into: MutableList<RectF>) {
            if (view.visibility != View.VISIBLE || view in skip || view.width == 0 || view.height == 0) return
            if (view is TextView) {
                into += textLines(view)
            } else if (view is ViewGroup) {
                for (i in 0 until view.childCount) collect(view.getChildAt(i), skip, into)
            } else if (view !is android.widget.Space) {
                into += onScreen(view)
            }
        }

        /** Un botón es un bloque entero; un texto, una barra por renglón, del largo del renglón. */
        private fun textLines(text: TextView): List<RectF> {
            val layout = text.layout
            if (text.isClickable || layout == null || text.text.isNullOrEmpty()) {
                return if (text.isClickable) listOf(onScreen(text)) else emptyList()
            }
            val at = IntArray(2)
            text.getLocationOnScreen(at)
            val left = at[0] + text.totalPaddingLeft
            val top = at[1] + text.totalPaddingTop
            return (0 until layout.lineCount).map { line ->
                val height = (layout.getLineBottom(line) - layout.getLineTop(line)).toFloat()
                val inset = height * LINE_INSET
                RectF(
                    left + layout.getLineLeft(line),
                    top + layout.getLineTop(line) + inset,
                    left + layout.getLineRight(line),
                    top + layout.getLineBottom(line) - inset,
                )
            }
        }

        private fun onScreen(view: View): RectF {
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            return RectF(at[0].toFloat(), at[1].toFloat(), (at[0] + view.width).toFloat(), (at[1] + view.height).toFloat())
        }

        private const val RADIUS_DP = 14f

        /** Cuánto se achica cada renglón arriba y abajo, para que las barras no se toquen. */
        private const val LINE_INSET = 0.2f
    }
}

/** El fondo liso y, si hay, la [Skeleton] encima, latiendo. */
private class SkeletonView(context: Context, background: Int, private val skeleton: Skeleton?) : View(context) {
    private val card = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bone = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pulse: ValueAnimator? = null

    init {
        setBackgroundColor(background)
        if (skeleton != null) {
            card.color = skeleton.cardColor
            edge.color = skeleton.lineColor
            edge.strokeWidth = resources.displayMetrics.density
            bone.color = skeleton.lineColor
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (skeleton == null) return
        pulse = ValueAnimator.ofInt(PULSE_LOW, PULSE_HIGH).apply {
            duration = PULSE_MS
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                bone.alpha = it.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        pulse?.cancel()
        pulse = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val shape = skeleton ?: return
        for (rect in shape.cards) {
            canvas.drawRoundRect(rect, shape.radius, shape.radius, card)
            canvas.drawRoundRect(rect, shape.radius, shape.radius, edge)
        }
        val small = shape.radius / 2
        for (rect in shape.bones) canvas.drawRoundRect(rect, small, small, bone)
    }

    private companion object {
        const val PULSE_LOW = 110
        const val PULSE_HIGH = 255
        const val PULSE_MS = 600L
    }
}
