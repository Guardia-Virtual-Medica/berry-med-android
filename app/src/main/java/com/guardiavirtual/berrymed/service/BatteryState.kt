// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

import com.guardiavirtual.berrymed.protocol.BatteryEvent
import com.guardiavirtual.berrymed.protocol.BatteryReading

/** Si hay datos de la batería del maletín que se puedan mostrar (plan 20). */
enum class BatteryPresence {
    /** No hay monitor, no contesta, o todavía no respondió ningún `status`. */
    NO_LINK,

    /** El monitor contesta y no hay pack. Es normal, no un error. */
    ABSENT,

    /** Pack puesto pero el bus no responde, o SDA/SCL trabadas. */
    BUS_FAULT,

    /** La última respuesta es vieja, o la tensión no se refresca hace más de 15 s. */
    STALE,
    OK,
}

enum class BatteryCharge { CHARGING, FULL, PLUGGED_NOT_CHARGING, DISCHARGING }

/** El nivel para el color y los avisos: hasta 25 % naranja, hasta 10 % rojo. */
enum class BatteryLevel { NORMAL, LOW, CRITICAL }

/** Lo que muestran el panel lateral y los avisos, en un instante. */
data class BatteryView(
    val presence: BatteryPresence,
    val charge: BatteryCharge,
    val level: BatteryLevel,
    val soc: Int?,
    val minutesToEmpty: Int?,
    val minutesToFull: Int?,
    /** Llegó el aviso `sleep` (≤ 2 %) y sigue valiendo: sin cargador y por debajo de 5 %. */
    val sleep: Boolean,
    /** La última respuesta, para Uso de batería y Testing; null si no hay o si no hay pack. */
    val reading: BatteryReading?,
) {
    /** Enchufado, cargando o no. */
    val plugged: Boolean get() = charge != BatteryCharge.DISCHARGING

    companion object {
        val NONE = BatteryView(
            BatteryPresence.NO_LINK,
            BatteryCharge.DISCHARGING,
            BatteryLevel.NORMAL,
            soc = null,
            minutesToEmpty = null,
            minutesToFull = null,
            sleep = false,
            reading = null,
        )
    }
}

/**
 * El nivel con histéresis: entra en LOW con ≤ 25 % y sale con ≥ 28 %; entra en
 * CRITICAL con ≤ 10 % y sale con ≥ 13 %. Así no cambia de color (ni repite un
 * aviso) cuando la carga oscila en el borde. [critical] fuerza CRITICAL (la
 * batería pide dejar de usarla, o llegó `sleep`) y [low] fuerza al menos LOW
 * (la batería baja del equipo, que es ≤ 15 % o tensión baja, o la alarma de
 * capacidad de la propia batería). Sin porcentaje ni alarmas queda como estaba.
 */
class LevelTracker {
    var level: BatteryLevel = BatteryLevel.NORMAL
        private set

    fun update(soc: Int?, critical: Boolean = false, low: Boolean = false): BatteryLevel {
        level = when {
            critical -> BatteryLevel.CRITICAL
            soc == null -> if (low && level == BatteryLevel.NORMAL) BatteryLevel.LOW else level
            soc <= CRITICAL_ENTER -> BatteryLevel.CRITICAL
            level == BatteryLevel.CRITICAL && soc < CRITICAL_EXIT -> BatteryLevel.CRITICAL
            soc <= LOW_ENTER || low -> BatteryLevel.LOW
            level != BatteryLevel.NORMAL && soc < LOW_EXIT -> BatteryLevel.LOW
            else -> BatteryLevel.NORMAL
        }
        return level
    }

    fun reset() {
        level = BatteryLevel.NORMAL
    }

    companion object {
        const val LOW_ENTER = 25
        const val LOW_EXIT = 28
        const val CRITICAL_ENTER = 10
        const val CRITICAL_EXIT = 13
    }
}

/**
 * Lo que se sabe de la batería del maletín, desde las respuestas a `status`
 * y los avisos del monitor. Lo alimenta [com.guardiavirtual.berrymed.usb.BatteryLink]
 * desde su hilo y lo leen las pantallas: todo bajo el mismo lock. Los instantes
 * son de `System.nanoTime()` y entran como parámetro, para probarlo sin reloj.
 */
class BatteryTracker {
    private var linkUp = false
    private var reading: BatteryReading? = null
    private var readingAt = 0L

    /** El cargador según el último aviso, si es más nuevo que [reading]. */
    private var chargerEvent: Boolean? = null
    private var chargerEventAt = 0L

    /** El pack según el último aviso `battery`, si es más nuevo que [reading]. */
    private var batteryEvent: Boolean? = null
    private var batteryEventAt = 0L

    /** Desde cuándo está enchufado el cargador: para no decir «no carga» en los primeros segundos. */
    private var pluggedSince: Long? = null
    private var chargeComplete = false
    private var sleep = false
    private val level = LevelTracker()

    @Synchronized
    fun onLink(up: Boolean) {
        if (up == linkUp) return
        linkUp = up
        if (!up) clear()
    }

    @Synchronized
    fun onStatus(r: BatteryReading, now: Long) {
        reading = r
        readingAt = now
        // La respuesta es lo último que se sabe: manda sobre los avisos anteriores.
        chargerEvent = null
        batteryEvent = null
        setPlugged(r.chargerPlugged, now)
        if (!r.present) {
            forgetPack()
            return
        }
        val soc = r.soc
        if (sleep && soc != null && soc >= SLEEP_REARM) sleep = false
        if (!r.chargerPlugged) chargeComplete = false
        level.update(soc, critical = sleep || r.dischargeAlarm, low = r.lowBattery == true || r.capacityAlarm)
    }

    @Synchronized
    fun onEvent(event: BatteryEvent, now: Long) {
        when (event) {
            is BatteryEvent.Boot -> {
                clear()
                event.chargerPlugged?.let { plugged ->
                    chargerEvent = plugged
                    chargerEventAt = now
                    setPlugged(plugged, now)
                }
            }
            is BatteryEvent.Charger -> {
                chargerEvent = event.plugged
                chargerEventAt = now
                setPlugged(event.plugged, now)
                if (!event.plugged) chargeComplete = false
            }
            is BatteryEvent.Battery -> {
                batteryEvent = event.present
                batteryEventAt = now
                if (!event.present) forgetPack()
            }
            is BatteryEvent.Sleep -> {
                sleep = true
                level.update(event.soc, critical = true)
            }
            is BatteryEvent.ChargeComplete -> chargeComplete = true
            is BatteryEvent.Other -> Unit
        }
    }

    /** [staleNanos]: después de cuánto sin respuesta los datos ya no valen (2,5 consultas). */
    @Synchronized
    fun view(now: Long, staleNanos: Long): BatteryView {
        val r = reading
        if (!linkUp || r == null) return BatteryView.NONE.copy(charge = charge(r, now))
        val absent = (batteryEvent == false) || (batteryEvent == null && !r.present)
        val presence = when {
            absent -> BatteryPresence.ABSENT
            // Se puso el pack y todavía no llegó la respuesta: lo de antes era «sin batería».
            batteryEvent == true && !r.present -> BatteryPresence.STALE
            now - readingAt > staleNanos -> BatteryPresence.STALE
            (r.voltageAgeMs ?: 0L) > VOLTAGE_STALE_MS -> BatteryPresence.STALE
            r.busOk == false || r.busStuck -> BatteryPresence.BUS_FAULT
            else -> BatteryPresence.OK
        }
        val withPack = presence != BatteryPresence.ABSENT
        return BatteryView(
            presence = presence,
            charge = charge(r, now),
            level = if (withPack) level.level else BatteryLevel.NORMAL,
            soc = r.soc.takeIf { withPack },
            minutesToEmpty = r.minutesToEmpty.takeIf { withPack },
            minutesToFull = r.minutesToFull.takeIf { withPack },
            sleep = sleep && withPack,
            reading = r.takeIf { withPack },
        )
    }

    private fun charge(r: BatteryReading?, now: Long): BatteryCharge {
        val plugged = chargerEvent ?: r?.chargerPlugged ?: false
        if (!plugged) return BatteryCharge.DISCHARGING
        if (chargeComplete || (r != null && r.fullyCharged && readingAt >= chargerEventAt)) return BatteryCharge.FULL
        // La corriente de una respuesta anterior al aviso es la de antes de enchufar.
        val current = r?.currentMa?.takeIf { readingAt >= chargerEventAt }
        if (current != null && current > 0) return BatteryCharge.CHARGING
        val since = pluggedSince
        if (since != null && now - since < PLUG_GRACE_NANOS) return BatteryCharge.CHARGING
        // Enchufado sin corriente que entre (o sin pack): el cargador está, pero no carga.
        return BatteryCharge.PLUGGED_NOT_CHARGING
    }

    private fun setPlugged(plugged: Boolean, now: Long) {
        if (plugged) {
            if (pluggedSince == null) pluggedSince = now
            sleep = false
        } else {
            pluggedSince = null
        }
    }

    private fun forgetPack() {
        sleep = false
        chargeComplete = false
        level.reset()
    }

    private fun clear() {
        reading = null
        chargerEvent = null
        batteryEvent = null
        pluggedSince = null
        forgetPack()
    }

    companion object {
        /** Lo que se da por «cargando» después de enchufar, mientras la corriente cambia de signo. */
        const val PLUG_GRACE_NANOS = 10L * 1_000_000_000L

        /** La especificación: no mostrar como actual una tensión de más de ~15 s. */
        const val VOLTAGE_STALE_MS = 15_000L

        /** El equipo rearma `sleep` con ≥ 5 %. */
        const val SLEEP_REARM = 5
    }
}

/** Lo que muestra Testing del monitor de la batería. */
data class BatteryLinkInfo(
    val connected: Boolean,
    val port: String?,
    val whois: String?,
    val lastLine: String,
)
