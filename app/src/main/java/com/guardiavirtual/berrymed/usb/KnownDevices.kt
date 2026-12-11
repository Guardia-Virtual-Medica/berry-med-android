// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.txt

/**
 * Los equipos del tótem que se reconocen por fabricante y producto USB. Los
 * identificadores salen de los dumps que se tomaron en Windows con cada uno.
 */
object KnownDevices {
    const val YKUSH_VENDOR = 0x04D8
    const val YKUSH3_PRODUCT = 0xF11B

    const val OTOSCOPE_VENDOR = 0x349C
    const val OTOSCOPE_PRODUCT = 0x3301

    const val STETHO_ADAPTER_VENDOR = 0x3302
    const val STETHO_ADAPTER_PRODUCT = 0x29E3

    const val LOGITECH_VENDOR = 0x046D

    /**
     * El monitor de la batería del maletín: un ESP32-C3 con USB nativo (plan 20).
     * `303A:1001` es el USB de cualquier ESP32-C3, y del maletín lo son también
     * el termómetro (Viproud) y otros equipos: esto sólo dice que puede serlo.
     * Cuál es cuál lo dice `whois` ([BatteryLink]); por eso no tiene nombre en
     * [name] ni rol propio en [UsbRole].
     */
    const val BATTERY_MONITOR_VENDOR = 0x303A
    const val BATTERY_MONITOR_PRODUCT = 0x1001

    fun isYkush3(vendorId: Int, productId: Int): Boolean =
        vendorId == YKUSH_VENDOR && productId == YKUSH3_PRODUCT

    fun isOtoscope(vendorId: Int, productId: Int): Boolean =
        vendorId == OTOSCOPE_VENDOR && productId == OTOSCOPE_PRODUCT

    fun isStethoAdapter(vendorId: Int, productId: Int): Boolean =
        vendorId == STETHO_ADAPTER_VENDOR && productId == STETHO_ADAPTER_PRODUCT

    fun isBatteryMonitorCandidate(vendorId: Int, productId: Int): Boolean =
        vendorId == BATTERY_MONITOR_VENDOR && productId == BATTERY_MONITOR_PRODUCT

    /** Cómo se llama el equipo en el tótem, o null si no es uno conocido. */
    fun name(vendorId: Int, productId: Int): Txt? = when {
        isYkush3(vendorId, productId) -> txt(R.string.device_name_ykush3)
        vendorId == UsbHub.STM32_VENDOR -> txt(R.string.device_name_board)
        isOtoscope(vendorId, productId) -> txt(R.string.device_name_otoscope)
        isStethoAdapter(vendorId, productId) -> txt(R.string.device_name_stetho_adapter)
        vendorId == LOGITECH_VENDOR -> txt(R.string.device_name_logitech)
        else -> null
    }
}
