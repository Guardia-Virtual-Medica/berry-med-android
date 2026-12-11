// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.protocol

/**
 * La respuesta a `whois\n` de los equipos ESP32-C3 del maletín: diez dígitos
 * `TTBBMMFFRR`, dos por campo. TT es el tipo de equipo (01 oxímetro, 04
 * termómetro, 93 monitor de batería), BB la marca, MM el modelo, FF la versión
 * del firmware y RR el registro regulatorio (00: sin dato). Es un código de
 * catálogo, no un número de serie: dos equipos iguales responden lo mismo.
 *
 * Los conocidos (11 dic 2026): monitor SMBus del CH1000 `9342010100`,
 * termómetro BBLove AET-R1D1/R1B1 `0417010100`, termómetro Viproud FC-IR209
 * `0416010000`, oxímetro Femmto OHT80 `0141011300`, oxímetro Berry BM1000D
 * `0100000400`. El tensiómetro U90B todavía no tiene.
 */
data class WhoisId(val digits: String) {
    val type: String get() = digits.substring(0, 2)
    val brand: String get() = digits.substring(2, 4)
    val model: String get() = digits.substring(4, 6)
    val firmware: String get() = digits.substring(6, 8)

    /**
     * El monitor de la batería por tipo, marca y modelo: no por el número
     * entero, que cambia con cada versión del firmware.
     */
    val isBatteryMonitor: Boolean get() = digits.startsWith(BATTERY_MONITOR)

    val isThermometer: Boolean get() = type == TYPE_THERMOMETER

    override fun toString(): String = digits

    companion object {
        /** Tipo 93 (monitor de batería), marca 42, modelo 01: el monitor SMBus del CH1000. */
        const val BATTERY_MONITOR = "934201"
        const val TYPE_THERMOMETER = "04"

        /** Una línea con exactamente diez dígitos (y espacios o `\r` alrededor); si no, null. */
        fun parse(line: String): WhoisId? {
            val text = line.trim()
            return if (text.length == 10 && text.all { it in '0'..'9' }) WhoisId(text) else null
        }
    }
}
