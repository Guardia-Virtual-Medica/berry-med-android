// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.txt
import com.guardiavirtual.berrymed.net.ConnectionResult
import com.guardiavirtual.berrymed.net.WifiState
import com.guardiavirtual.berrymed.usb.UsbRole

/**
 * Lo que dibuja el panel lateral en cada refresco. Lo arma
 * [TotemRuntime.statusSnapshot] sin efectos: sólo lee lo que la app ya sabe.
 */
data class StatusSnapshot(
    val local: LocalSnapshot,
    val wifi: WifiState,
    /** Si está enchufado el YKUSH3, tenga permiso o no. */
    val ykushPlugged: Boolean,
    /** Los equipos del tótem enchufados sin permiso USB. */
    val usbMissing: Set<UsbRole>,
    /** Los permisos de la app que no están dados: cámara, micrófono, ubicación. */
    val appMissing: Set<AppPermission>,
    val localMode: Boolean,
    val sessionActive: Boolean,
    /** Si la teleconsulta está en una sala de LiveKit (conectando, conectada o con error). */
    val teleInRoom: Boolean,
    /** El ajuste guardado: "auricular" o "parlante". */
    val callAudioChoice: String,
    /** Si hay algo enchufado en el jack de la tablet. */
    val jackPresent: Boolean,
    /** Si llegan cuadros del otoscopio: en el Panel Local o publicándose en la teleconsulta. */
    val otoscopeImage: Boolean = false,
    /** Si la teleconsulta está encendiendo el otoscopio y espera su imagen. */
    val otoscopeWaitingImage: Boolean = false,
    /** La última «Probar conexión», si hubo. */
    val connection: ConnectionResult? = null,
    /** Ahora, en `elapsedRealtime`: para saber si [connection] sigue valiendo. */
    val now: Long = 0L,
    /** La batería del maletín (plan 20). */
    val battery: BatteryView = BatteryView.NONE,
    /** Sin monitor y con un ESP32-C3 sin permiso USB: puede ser él. */
    val batteryPermissionMissing: Boolean = false,
) {
    companion object {
        val MODE_SWITCH_BLOCKED = txt(R.string.status_mode_blocked)

        /** Con una consulta enviando o la teleconsulta en una sala no se cambia de modo. */
        fun modeSwitchBlock(sessionActive: Boolean, teleInRoom: Boolean): Txt? =
            if (sessionActive || teleInRoom) MODE_SWITCH_BLOCKED else null
    }
}
