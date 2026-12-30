// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

/**
 * Arma líneas con los pedazos que van llegando por un puerto serie. Lo que
 * queda sin salto de línea cuenta como línea si el equipo calla [IDLE_NANOS]:
 * un termómetro que no lo manda no se reconocería nunca.
 */
class LineBuffer(private val maxChars: Int) {
    private val pending = StringBuilder()
    private var lastAt = 0L

    fun add(chunk: ByteArray, now: Long): List<String> {
        lastAt = now
        pending.append(String(chunk, Charsets.UTF_8))
        val lines = BatteryLink.takeLines(pending)
        // Algo muy largo sin salto de línea es basura.
        if (pending.length > maxChars) pending.setLength(0)
        return lines
    }

    /** Lo que quedó sin salto de línea, si el equipo ya calló; null si no hay nada o puede seguir llegando. */
    fun idle(now: Long): String? {
        if (pending.isEmpty() || now - lastAt < IDLE_NANOS) return null
        val line = pending.toString()
        pending.setLength(0)
        return line.takeIf { it.isNotBlank() }
    }

    companion object {
        const val IDLE_NANOS = 1_000_000_000L
    }
}
