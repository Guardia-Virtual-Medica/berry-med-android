// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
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

    /** Tapa la pantalla de [activity] y recién entonces hace [change], que la rearma. */
    fun run(activity: Activity, change: () -> Unit) {
        this.change = change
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
        arriving = false
    }

    /** Desde `onCreate`, con el contenido ya puesto: si viene de [run], se saca la tapa cuando esto se dibujó. */
    fun arrive(activity: Activity) {
        if (!arriving) return
        arriving = false
        val color = activity.getColor(R.color.bg)
        val decor = activity.window.decorView
        decor.post { decor.postDelayed({ cover?.reveal(color) }, SETTLE_MS) }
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
        sheet = View(this).apply {
            setBackgroundColor(intent.getIntExtra(EXTRA_COLOR, 0))
            alpha = 0f
            // Los toques no pasan a la pantalla que se está rearmando debajo.
            isClickable = true
        }
        setContentView(sheet, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        sheet.animate().alpha(1f).setDuration(SoftSwitch.IN_MS).withEndAction { SoftSwitch.covered(this) }.start()
        sheet.postDelayed({ reveal(null) }, SoftSwitch.GIVE_UP_MS)
    }

    /** Se va de a poco, con el fondo de la pantalla nueva ([color]) si se sabe. */
    fun reveal(color: Int?) {
        if (leaving) return
        leaving = true
        color?.let(sheet::setBackgroundColor)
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
