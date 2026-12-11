// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

/** Qué aviso de batería mostrar. */
enum class BatteryAlertKind { LOW, CRITICAL }

/**
 * Lo que tiene que hacer la pantalla en este refresco: mostrar un aviso
 * ([show]) y/o cerrar el que está abierto ([close], al enchufar el cargador).
 */
data class BatteryAlertStep(val show: BatteryAlertKind? = null, val close: Boolean = false) {
    companion object {
        val NOTHING = BatteryAlertStep()
    }
}

/**
 * Cuándo avisar que la batería del maletín se está acabando (plan 20). Vive en
 * el runtime, así un aviso cerrado en el kiosco no vuelve a salir al pasar al
 * Panel Local: las pantallas llaman a [next] en su refresco, como con
 * `SuitcaseJoin`.
 *
 * - **LOW** (≤ 25 %): una vez por cada entrada a LOW, sin cargador.
 * - **CRITICAL** (≤ 10 %, o la batería lo pide): al entrar y, mientras siga
 *   en CRITICAL sin cargador, cada [repeatNanos]. El aviso `sleep` (≤ 2 %)
 *   lo muestra en el momento, aunque no haya pasado el tiempo.
 * - Al enchufar el cargador se cierra el que esté abierto.
 *
 * Sólo cuenta con datos que valen ([BatteryPresence.OK]): sin pack, sin
 * monitor o con datos viejos no avisa, y el nivel de antes queda guardado.
 */
class BatteryAlerts(private val repeatNanos: Long = REPEAT_NANOS) {
    private var lastLevel = BatteryLevel.NORMAL
    private var lastCriticalAt: Long? = null
    private var sleepShown = false
    private var wasPlugged = false

    @Synchronized
    fun next(view: BatteryView, now: Long): BatteryAlertStep {
        val plugged = view.plugged
        val justPlugged = plugged && !wasPlugged
        wasPlugged = plugged
        if (plugged) {
            // Enchufado no se avisa. Al desenchufar con la batería crítica, el aviso sale de nuevo.
            lastCriticalAt = null
            sleepShown = false
            if (view.presence == BatteryPresence.OK) lastLevel = view.level
            return BatteryAlertStep(close = justPlugged)
        }
        if (view.presence != BatteryPresence.OK) return BatteryAlertStep.NOTHING
        val level = view.level
        val entered = level != lastLevel && level.ordinal > lastLevel.ordinal
        lastLevel = level
        if (!view.sleep) sleepShown = false
        return when (level) {
            BatteryLevel.NORMAL -> {
                lastCriticalAt = null
                BatteryAlertStep.NOTHING
            }
            BatteryLevel.LOW -> {
                lastCriticalAt = null
                if (entered) BatteryAlertStep(show = BatteryAlertKind.LOW) else BatteryAlertStep.NOTHING
            }
            BatteryLevel.CRITICAL -> {
                val last = lastCriticalAt
                val sleepNew = view.sleep && !sleepShown
                if (entered || sleepNew || last == null || now - last >= repeatNanos) {
                    lastCriticalAt = now
                    if (view.sleep) sleepShown = true
                    BatteryAlertStep(show = BatteryAlertKind.CRITICAL)
                } else {
                    BatteryAlertStep.NOTHING
                }
            }
        }
    }

    companion object {
        const val REPEAT_NANOS = 5L * 60 * 1_000_000_000L
    }
}
