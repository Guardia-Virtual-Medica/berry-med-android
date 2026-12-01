// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * Claro u oscuro, para toda la app: oscuro por defecto, como siempre, y
 * claro para leer con mucha luz. Se elige en Inicio (junto al idioma) o en
 * el Panel Local y queda guardado en la tablet. La paleta clara está en
 * `values-notnight/colors.xml`; la web del kiosco no cambia.
 */
object UiMode {
    private const val PREFS = "panel_ui"
    private const val KEY_LIGHT = "light"

    fun isLight(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LIGHT, false)

    /** Al arrancar la app: el modo guardado, antes de cualquier pantalla. */
    fun apply(context: Context) {
        AppCompatDelegate.setDefaultNightMode(
            if (isLight(context)) AppCompatDelegate.MODE_NIGHT_NO else AppCompatDelegate.MODE_NIGHT_YES,
        )
    }

    /**
     * Pasa al otro modo y lo recuerda. Android rearma las pantallas abiertas
     * con los colores nuevos: en el Panel Local eso es volver a empezar, como
     * al salir y entrar.
     */
    fun toggle(context: Context) {
        val light = !isLight(context)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LIGHT, light).apply()
        apply(context)
    }
}
