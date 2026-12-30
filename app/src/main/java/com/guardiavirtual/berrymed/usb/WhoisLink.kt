// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import com.guardiavirtual.berrymed.protocol.WhoisId
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Un `303A:1001` que todavía no se sabe qué es. Lo da [UsbHub.unidentified]; en los tests, uno simulado. */
interface UnknownPort {
    val id: Int
    val name: String

    /** El número de serie USB (en un ESP32-C3, su MAC): el mismo aunque se lo desenchufe. null si no lo dice. */
    val serial: String?

    /** Lo reserva para quien llama; false si ya lo tiene otro. */
    fun take(): Boolean
    fun release()
    fun open(): SerialIo?
    fun present(): Boolean
    fun isMonitor(whois: WhoisId)

    /** No es el monitor: lo que contestó, o null si se supo por lo que mandó. */
    fun isNotMonitor(whois: WhoisId?)

    /** No es la plaqueta: el termómetro lo toma aunque ella no esté conectada. */
    fun isNotBoard()
}

/**
 * Reconoce los ESP32-C3 (`303A:1001`) del maletín, que por USB son todos
 * iguales: el monitor de la batería, el termómetro y otros. Cada uno que
 * aparece se abre en su propio hilo y se le pregunta `whois`, siempre, aunque
 * el monitor o el termómetro ya estén andando: antes preguntaba [BatteryLink]
 * y, con el monitor tomado, el que se enchufaba después no se probaba nunca.
 *
 * Al que contesta se lo anota y se lo suelta, para que lo tome quien
 * corresponda. El que no contesta sigue abierto y se lo escucha ([WhoisListener]):
 * si manda una temperatura es el termómetro. Con un hilo por equipo se puede
 * escuchar a dos mudos a la vez. A un termómetro mudo ya confirmado se lo
 * recuerda por su número de serie, para no pedir otra medición cada vez que se
 * lo desenchufa y se lo vuelve a enchufar; se olvida al reiniciar la app.
 */
class WhoisLink(
    private val ports: () -> List<UnknownPort>,
    private val log: (String) -> Unit,
    /** La línea con la temperatura que delató al termómetro: esa medición ya vale. */
    private val onReading: (String) -> Unit,
    /** El termómetro quedó libre para que lo tome [ThermometerLink]. */
    private val onThermometer: () -> Unit,
    private val clock: () -> Long = System::nanoTime,
    private val pause: (Long) -> Unit = ::sleepQuietly,
    private val spawn: (() -> Unit) -> Unit = { task -> thread(name = "berry-whois", isDaemon = true) { task() } },
) {
    @Volatile var running: Boolean = true

    private val sessions = ConcurrentHashMap<Int, WhoisSession>()
    private val knownThermometers = ConcurrentHashMap.newKeySet<String>()

    /** Los que no se pudieron abrir y ya se dijo en la consola: se los reintenta callado. */
    private val complained = ConcurrentHashMap.newKeySet<Int>()

    /** Hasta cuándo se espera que [ThermometerLink] tome el termómetro recién reconocido. */
    @Volatile private var handoverUntil: Long? = null

    /** Hay un equipo que no contesta `whois` y puede ser el termómetro: falta una medición para saberlo. */
    fun thermometerUnconfirmed(): Boolean {
        val now = clock()
        val handover = handoverUntil
        return (handover != null && now < handover) || sessions.values.any { it.unconfirmed(now) }
    }

    fun run() {
        while (running) {
            // Una excepción que escape mata este hilo y, en Android, la app entera.
            try {
                scan()
            } catch (error: Exception) {
                log("[USB] Error al buscar equipos sin reconocer: $error")
            }
            pause(SEARCH_MS)
        }
    }

    /** Una vuelta: abre los que aparecieron desde la anterior. */
    fun scan() {
        for (port in ports()) {
            if (port.take()) spawn { identify(port) }
        }
    }

    /** Un equipo, desde que se abre hasta que se sabe qué es o se desenchufa. */
    private fun identify(port: UnknownPort) {
        var io: SerialIo? = null
        var thermometer = false
        try {
            val serial = port.serial?.takeIf { it.isNotBlank() }
            if (serial != null && serial in knownThermometers) {
                port.isNotBoard()
                port.isNotMonitor(null)
                thermometer = true
                log("[USB] ${port.name} es el termómetro que ya había medido")
                return
            }
            io = port.open()
            if (io == null) {
                if (complained.add(port.id)) log("[USB] ${port.name} (303A:1001) no se pudo abrir: se reintenta")
                return
            }
            // La especificación del monitor: al abrir, ~0,5 s antes de pedir nada. Mientras tanto ya se escucha.
            val session = WhoisSession(clock() + OPEN_SETTLE_MS * 1_000_000L)
            sessions[port.id] = session
            val outcome = WhoisListener(io, port.name, session, { running && port.present() }, clock, pause, log).run()
            thermometer = settle(port, serial, outcome)
        } catch (error: Exception) {
            if (complained.add(port.id)) log("[USB] Error al reconocer ${port.name}: $error")
        } finally {
            sessions.remove(port.id)
            io?.close()
            // Al final: hasta acá nadie más puede tomar el puerto.
            port.release()
            if (thermometer) onThermometer()
        }
    }

    /** Anota qué es el equipo; devuelve si es el termómetro. */
    private fun settle(port: UnknownPort, serial: String?, outcome: WhoisListener.Outcome): Boolean {
        val name = port.name
        when (outcome) {
            is WhoisListener.Outcome.Answered -> {
                val whois = outcome.id
                if (whois.isBatteryMonitor) {
                    port.isMonitor(whois)
                    log("[USB] $name respondió whois $whois: es el monitor de batería")
                    return false
                }
                port.isNotMonitor(whois)
                if (!whois.isThermometer) {
                    log("[USB] $name respondió whois $whois: es otro equipo, no se usa")
                    return false
                }
                port.isNotBoard()
                log("[USB] $name respondió whois $whois: es un termómetro")
                return true
            }
            is WhoisListener.Outcome.Thermometer -> {
                handoverUntil = clock() + HANDOVER_NANOS
                port.isNotBoard()
                port.isNotMonitor(null)
                if (serial != null) knownThermometers.add(serial)
                log("[USB] $name mandó una medición: es el termómetro")
                onReading(outcome.line)
                return true
            }
            WhoisListener.Outcome.Board -> {
                port.isNotMonitor(null)
                log("[USB] $name manda tramas de la plaqueta: se libera")
            }
            // Se desenchufó; si sigue enchufado, la lectura falla y se lo abre de nuevo.
            WhoisListener.Outcome.Gone ->
                if (port.present() && complained.add(port.id)) log("[USB] $name (303A:1001) corta la lectura: se reintenta")
        }
        return false
    }

    companion object {
        private const val SEARCH_MS = 2_000L
        const val OPEN_SETTLE_MS = 500L

        /** Con margen para que [ThermometerLink] abra el puerto. */
        private const val HANDOVER_NANOS = 4L * 1_000_000_000L

        private fun sleepQuietly(ms: Long) {
            try {
                Thread.sleep(ms)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}
