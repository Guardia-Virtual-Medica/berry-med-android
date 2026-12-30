// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import com.guardiavirtual.berrymed.protocol.WhoisId
import java.io.IOException

/** Leer y escribir un puerto serie abierto: [SerialHandle], o un equipo simulado en los tests. */
interface SerialIo {
    fun write(bytes: ByteArray)

    /** Cuántos bytes llegaron; 0 si venció la espera. Con el equipo desenchufado, [IOException]. */
    fun read(buffer: ByteArray, timeoutMs: Int): Int
    fun close()
}

/**
 * Un ESP32-C3 abierto, desde que se le pregunta quién es hasta que se sabe o
 * se desenchufa. Las reglas están en [WhoisSession]; acá van la lectura y la
 * escritura, sin Android: el reloj y la pausa vienen de afuera.
 */
class WhoisListener(
    private val io: SerialIo,
    private val name: String,
    private val session: WhoisSession,
    private val present: () -> Boolean,
    private val clock: () -> Long,
    private val pause: (Long) -> Unit,
    private val log: (String) -> Unit,
) {
    sealed interface Outcome {
        data class Answered(val id: WhoisId) : Outcome

        /** Mandó una medición: [line] ya vale. */
        data class Thermometer(val line: String) : Outcome

        /** Manda tramas de la plaqueta. */
        data object Board : Outcome

        /** Se desenchufó sin que se supiera qué es. */
        data object Gone : Outcome
    }

    private var told = false
    private var logged = 0
    private var logWindow = clock()
    private var lastLogged = ""

    fun run(): Outcome {
        val lines = LineBuffer(MAX_PENDING)
        val buffer = ByteArray(256)
        while (present()) {
            ask()
            val readStartedAt = clock()
            val count = try {
                io.read(buffer, READ_MS)
            } catch (_: IOException) {
                return Outcome.Gone
            }
            val now = clock()
            if (count <= 0) {
                lines.idle(now)?.let { line -> understand(line)?.let { return it } }
                // Un endpoint trabado puede devolver 0 sin esperar: sin esto el hilo gira sin pausa.
                if (now - readStartedAt < BerryLink.EMPTY_READ_PAUSE_MS * 1_000_000L) pause(BerryLink.EMPTY_READ_PAUSE_MS)
                continue
            }
            val chunk = buffer.copyOf(count)
            if (BerryLink.hasHeader(chunk)) return Outcome.Board
            for (line in lines.add(chunk, now)) understand(line)?.let { return it }
        }
        return Outcome.Gone
    }

    private fun ask() {
        val now = clock()
        if (session.due(now)) {
            try {
                io.write("whois\n".toByteArray())
                session.sent(now)
            } catch (_: IOException) {
                // No lee lo que le mandan: es no contestar, y se lo sigue escuchando. Si se desenchufó, lo dice la lectura.
                session.deaf(clock())
            }
        }
        if (!told && session.unconfirmed(now)) {
            told = true
            log("[USB] $name (303A:1001) no respondió whois: queda por confirmar hasta que mande una medición")
        }
    }

    private fun understand(line: String): Outcome? = when (val verdict = session.line(line)) {
        is WhoisSession.Verdict.Answered -> Outcome.Answered(verdict.id)
        WhoisSession.Verdict.Thermometer -> Outcome.Thermometer(line)
        null -> {
            logUnknown(line.trim())
            null
        }
    }

    /**
     * Lo que manda y no se entiende va a la consola: puede ser un termómetro
     * con otro formato. Con tope por ventana, no en total: el arranque de un
     * ESP32 escribe varias líneas y taparía la medición que viene después.
     */
    private fun logUnknown(line: String) {
        if (line.isEmpty() || line == lastLogged) return
        val now = clock()
        if (now - logWindow >= LOG_WINDOW_NANOS) {
            logWindow = now
            logged = 0
        }
        if (logged >= LOG_LINES) return
        logged++
        lastLogged = line
        log("[USB] $name mandó: ${line.take(LOG_CHARS)}")
    }

    companion object {
        private const val READ_MS = 200
        private const val MAX_PENDING = 32_768
        private const val LOG_LINES = 5
        private const val LOG_WINDOW_NANOS = 10L * 1_000_000_000L
        private const val LOG_CHARS = 200
    }
}
