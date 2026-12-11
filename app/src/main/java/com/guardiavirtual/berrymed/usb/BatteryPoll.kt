// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

/**
 * Cada cuánto se le pide `status` al monitor de la batería (plan 20). El
 * cargador y el pack avisan solos (`charger`, `battery`), así que lo que se
 * consulta es lo que cambia despacio, el porcentaje: cada [FOREGROUND_MS] con
 * una pantalla de la app adelante y la pantalla encendida, cada
 * [BACKGROUND_MS] si no. Con Uso de batería abierta, cada [DETAIL_MS], para
 * ver moverse la corriente y los tiempos. Es un mensaje por el USB a la placa,
 * no tráfico de red. Sin Android.
 */
object BatteryPoll {
    const val FOREGROUND_MS = 30_000L
    const val BACKGROUND_MS = 60_000L
    const val DETAIL_MS = 5_000L

    /** Lo que se espera la respuesta: el equipo contesta en milisegundos. */
    const val TIMEOUT_NANOS = 1_000_000_000L

    /** Sin respuesta tantas veces seguidas, «sin comunicación»: se cierra el puerto y se vuelve a abrir. */
    const val MAX_MISSES = 3

    /** La segunda consulta después de un aviso `charger`: la corriente tarda un refresco del equipo (2 s) en cambiar de signo. */
    const val AFTER_CHARGER_NANOS = 3L * 1_000_000_000L

    fun intervalMs(foreground: Boolean, screenOn: Boolean, detailOpen: Boolean = false): Long = when {
        detailOpen && foreground && screenOn -> DETAIL_MS
        foreground && screenOn -> FOREGROUND_MS
        else -> BACKGROUND_MS
    }

    /** Los datos dejan de valer después de dos consultas y media sin respuesta. */
    fun staleNanos(intervalMs: Long): Long = intervalMs * 5 / 2 * 1_000_000L
}

/**
 * El turno de las consultas en un puerto abierto: cuándo va la próxima, si
 * hay una esperando respuesta y cuántas seguidas quedaron sin contestar. Los
 * instantes son de `System.nanoTime()`. Sin Android, para probarla sola.
 */
class BatteryPollSchedule(start: Long) {
    private var nextAt = start
    private var followUpAt: Long? = null
    private var awaitingSince: Long? = null

    var misses = 0
        private set

    /** Si toca mandar `status` ahora. Con uno esperando respuesta, no. */
    fun due(now: Long): Boolean {
        if (awaitingSince != null) return false
        val followUp = followUpAt
        return now >= nextAt || (followUp != null && now >= followUp)
    }

    fun sent(now: Long, intervalMs: Long) {
        awaitingSince = now
        nextAt = now + intervalMs * 1_000_000L
        if (followUpAt?.let { now >= it } == true) followUpAt = null
    }

    fun answered() {
        awaitingSince = null
        misses = 0
    }

    /** Si la consulta en curso venció: cuenta una sin respuesta y la próxima sale ya. */
    fun timedOut(now: Long): Boolean {
        val since = awaitingSince ?: return false
        if (now - since < BatteryPoll.TIMEOUT_NANOS) return false
        awaitingSince = null
        misses++
        nextAt = now
        return true
    }

    val lost: Boolean get() = misses >= BatteryPoll.MAX_MISSES

    /** Que la próxima salga a más tardar en [delayNanos]. */
    fun soon(now: Long, delayNanos: Long = 0L) {
        nextAt = minOf(nextAt, now + delayNanos)
    }

    /** Una consulta más, aparte de la de siempre (la de 3 s después de un `charger`). */
    fun followUp(now: Long, delayNanos: Long) {
        followUpAt = now + delayNanos
    }
}
