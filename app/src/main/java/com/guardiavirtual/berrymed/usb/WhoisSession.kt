// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import com.guardiavirtual.berrymed.protocol.BatteryEvent
import com.guardiavirtual.berrymed.protocol.BatteryLine
import com.guardiavirtual.berrymed.protocol.BatteryProtocol
import com.guardiavirtual.berrymed.protocol.WhoisId
import com.guardiavirtual.berrymed.protocol.parseThermometerLine

/**
 * Las reglas para reconocer un ESP32-C3 (`303A:1001`) recién aparecido, sin
 * Android. Se le pregunta `whois` en [ROUNDS] rondas de [TRIES]; si no contesta
 * ninguna queda por confirmar ([unconfirmed]): puede ser un termómetro que no
 * conoce `whois`. Desde ahí se le pregunta una vez por minuto y lo decide lo
 * que mande: una temperatura dice que es el termómetro; un aviso o un estado de
 * batería, que no lo es, pero el monitor se usa recién cuando contesta `whois`.
 *
 * Escribe un solo hilo, el del puerto ([WhoisLink]); la pantalla sólo lee [unconfirmed].
 */
class WhoisSession(start: Long) {
    /** Qué es el equipo, cuando ya se sabe. */
    sealed interface Verdict {
        /** Contestó `whois`: el monitor de la batería, un termómetro u otro equipo. */
        data class Answered(val id: WhoisId) : Verdict

        /** Mandó una temperatura: es el termómetro, y esa medición ya vale. */
        data object Thermometer : Verdict
    }

    /** Cuándo venció la espera de la última ronda sin respuesta; null mientras falten rondas. */
    @Volatile private var silentAt: Long? = null
    @Volatile private var battery = false
    private var rounds = 0
    private var tries = 0
    private var next = start

    fun due(now: Long): Boolean = now >= next

    /** Se mandó un `whois`: cuándo va el siguiente. */
    fun sent(now: Long) {
        if (rounds >= ROUNDS) {
            next = now + SLOW_NANOS
            return
        }
        tries++
        if (tries < TRIES) {
            next = now + ANSWER_NANOS
            return
        }
        tries = 0
        rounds++
        if (rounds < ROUNDS) {
            next = now + ANSWER_NANOS + ROUND_NANOS
        } else {
            silentAt = now + ANSWER_NANOS
            next = now + SLOW_NANOS
        }
    }

    /**
     * No se le pudo mandar: el equipo no lee lo que recibe, así que no va a
     * contestar. Cada intento traba la lectura un segundo; no se insiste con
     * las rondas y queda por confirmar enseguida.
     */
    fun deaf(now: Long) {
        rounds = ROUNDS
        if (silentAt == null) silentAt = now
        next = now + SLOW_NANOS
    }

    /** No contestó ninguna ronda y nada dice que sea la batería: puede ser el termómetro. */
    fun unconfirmed(now: Long): Boolean {
        val since = silentAt ?: return false
        return !battery && now >= since
    }

    /** Una línea que mandó el equipo; null si todavía no dice qué es. */
    fun line(line: String): Verdict? {
        if (parseThermometerLine(line) != null) return Verdict.Thermometer
        when (val parsed = BatteryProtocol.classify(line)) {
            is BatteryLine.Whois -> return Verdict.Answered(parsed.id)
            is BatteryLine.Status -> battery = true
            is BatteryLine.Event -> if (fromBattery(parsed.event)) battery = true
            is BatteryLine.Other -> Unit
        }
        return null
    }

    /**
     * Un aviso que sólo puede ser del monitor. `boot` y `sleep` también los
     * puede mandar un termómetro con un firmware parecido: cuentan sólo si
     * traen datos de la batería.
     */
    private fun fromBattery(event: BatteryEvent): Boolean = when (event) {
        is BatteryEvent.Charger, is BatteryEvent.Battery, is BatteryEvent.ChargeComplete -> true
        is BatteryEvent.Boot -> event != BatteryEvent.Boot(null, null)
        is BatteryEvent.Sleep -> event.soc != null
        is BatteryEvent.Other -> false
    }

    companion object {
        const val ROUNDS = 3
        const val TRIES = 3

        /** Lo que se espera cada respuesta. */
        const val ANSWER_NANOS = 1_000_000_000L

        /** Entre una ronda sin respuesta y la siguiente. */
        const val ROUND_NANOS = 10L * 1_000_000_000L

        /** Entre preguntas, una vez que quedó por confirmar. */
        const val SLOW_NANOS = 60L * 1_000_000_000L
    }
}
