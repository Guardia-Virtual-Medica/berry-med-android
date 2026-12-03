// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.net

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.Settings

/**
 * Pasarle a Android el Internet del maletín, sin que la app sea
 * administradora del dispositivo (la opción B): una app común no puede
 * conectarse sola a una red.
 *
 * - Desde Android 11 se abre la ventana del sistema «¿Guardar esta red?»
 *   ([saveIntent]). Aceptada, la red queda guardada como si se la hubiera
 *   cargado a mano: después alcanza un toque en la lista de Wi-Fi, sin clave.
 * - En Android 10 queda sólo la sugerencia ([suggest]): Android pide permiso
 *   una vez con una notificación y se conecta cuando le parece.
 * - Antes de Android 10 no hay ninguna de las dos: se carga a mano.
 *
 * La clave nunca va a los logs.
 */
object SuitcaseWifi {
    /** La clave WPA2 tiene de 8 a 63 caracteres; vacía es una red abierta. */
    fun passwordAccepted(password: String): Boolean = password.isEmpty() || password.length in 8..63

    fun canSave(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** La ventana de Android para guardar la red; null antes de Android 11. */
    fun saveIntent(ssid: String, password: String): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val suggestion = suggestion(ssid, password) ?: return null
        return Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
            .putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion))
    }

    /** Si Android guardó la red (o ya la tenía): lo que devuelve la ventana de [saveIntent]. */
    fun saved(resultCode: Int, data: Intent?): Boolean {
        if (resultCode != Activity.RESULT_OK) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val results = data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST) ?: return true
        return results.all {
            it == Settings.ADD_WIFI_RESULT_SUCCESS || it == Settings.ADD_WIFI_RESULT_ALREADY_EXISTS
        }
    }

    /** Android 10: la red como sugerencia. Devuelve si Android la tomó. */
    fun suggest(context: Context, ssid: String, password: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val suggestion = suggestion(ssid, password) ?: return false
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java) ?: return false
        return try {
            wifi.addNetworkSuggestions(listOf(suggestion)) == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS
        } catch (_: SecurityException) {
            false
        }
    }

    private fun suggestion(ssid: String, password: String): WifiNetworkSuggestion? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        if (ssid.isBlank() || !passwordAccepted(password)) return null
        val builder = WifiNetworkSuggestion.Builder().setSsid(ssid.trim())
        if (password.isNotEmpty()) builder.setWpa2Passphrase(password)
        return builder.build()
    }
}
