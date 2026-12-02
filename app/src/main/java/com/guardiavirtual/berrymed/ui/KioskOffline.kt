// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.net.WifiState

/**
 * Qué decir cuando el kiosco no pudo abrir su página. No es lo mismo que la
 * tablet no tenga Wi-Fi, que el Wi-Fi no llegue a internet o que haya
 * internet y el que no contesta sea ONDOCTOR365: cada caso dice qué pasa y
 * qué hacer. Sin Android, para probar la regla sola.
 */
enum class KioskOffline(val title: Int, val body: Int, val pickNetwork: Boolean) {
    /** La tablet no está en ninguna red Wi-Fi. */
    NO_WIFI(R.string.kiosk_offline_no_wifi_title, R.string.kiosk_offline_no_wifi_body, pickNetwork = true),

    /** Está en el Internet del maletín y no llega a internet: puede faltar saldo o señal del módem. */
    SUITCASE_NO_SERVICE(R.string.conn_suitcase_no_service_title, R.string.conn_suitcase_no_service_body, pickNetwork = true),

    /** Está en una red, pero Android comprobó que esa red no llega a internet. */
    NO_INTERNET(R.string.kiosk_offline_no_internet_title, R.string.kiosk_offline_no_internet_body, pickNetwork = true),

    /** Hay internet: el que no contesta es el servidor del kiosco. */
    SERVER(R.string.kiosk_offline_server_title, R.string.kiosk_offline_server_body, pickNetwork = false);

    companion object {
        fun of(wifi: WifiState, suitcaseSsid: String = ""): KioskOffline = when {
            !wifi.connected -> NO_WIFI
            !wifi.validated && suitcaseSsid.isNotBlank() && wifi.ssid == suitcaseSsid.trim() -> SUITCASE_NO_SERVICE
            !wifi.validated -> NO_INTERNET
            else -> SERVER
        }
    }
}
