// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed

import android.app.Application
import com.guardiavirtual.berrymed.i18n.AppLocale
import com.guardiavirtual.berrymed.otoscope.NativeHeap
import com.guardiavirtual.berrymed.ui.TouchSound
import com.guardiavirtual.berrymed.ui.UiMode
import com.guardiavirtual.berrymed.service.TotemRuntime

class BerryMedApp : Application() {
    lateinit var runtime: TotemRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        // Oscuro por defecto, o claro si se eligió en Inicio o en el Panel Local (ver UiMode).
        UiMode.apply(this)
        // El «pic» al tocar un botón, por el parlante (ver TouchSound).
        TouchSound.install(this)
        // Sin idioma elegido, español: antes de cualquier pantalla y del runtime (ver AppLocale).
        val spanishByDefault = AppLocale.init(this)
        runtime = TotemRuntime(this)
        if (spanishByDefault) runtime.log("[IDIOMA] Nadie eligió idioma: la app queda en español")
        when (NativeHeap.zeroed()) {
            true -> runtime.log("[OTOSCOPIO] La memoria nativa llega en cero: cerrar una imagen que no arrancó no tira la app")
            false -> runtime.log("[OTOSCOPIO] La memoria nativa NO llega en cero: cerrar una imagen que no arrancó puede tirar la app")
            null -> runtime.log("[OTOSCOPIO] No se pudo comprobar si la memoria nativa llega en cero")
        }
    }
}
