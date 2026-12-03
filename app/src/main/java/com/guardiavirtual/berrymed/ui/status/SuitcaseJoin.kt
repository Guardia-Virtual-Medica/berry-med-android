// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import com.guardiavirtual.berrymed.net.WifiState

/**
 * Cuándo avisar «Conectado al Internet del maletín», sin Android: una vez
 * cada vez que la tablet llega a esa red y ya tiene internet, viniendo de
 * otra red o de ninguna (Android se pasó solo, o se tocó en su lista).
 *
 * Si la app arranca ya conectada al maletín no avisa: no hubo cambio. Un
 * corte de la validación sin cambiar de red tampoco vuelve a avisar.
 * Vive en el runtime: las pantallas preguntan en su refresco y la primera
 * que lo ve lo muestra.
 */
class SuitcaseJoin {
    private var started = false
    /** Se vio la tablet fuera de la red del maletín desde que arrancó. */
    private var wasAway = false
    private var announced = false

    fun next(wifi: WifiState, suitcaseSsid: String): Boolean {
        val ssid = suitcaseSsid.trim()
        val onSuitcase = ssid.isNotEmpty() && wifi.connected && wifi.ssid == ssid
        if (!started) {
            started = true
            wasAway = !onSuitcase
            announced = onSuitcase
            return false
        }
        if (!onSuitcase) {
            wasAway = true
            announced = false
            return false
        }
        if (!wifi.validated || announced || !wasAway) return false
        announced = true
        return true
    }
}
