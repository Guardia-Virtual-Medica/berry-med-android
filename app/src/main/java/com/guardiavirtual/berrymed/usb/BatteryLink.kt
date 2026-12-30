// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import com.guardiavirtual.berrymed.protocol.BatteryEvent
import com.guardiavirtual.berrymed.protocol.BatteryLine
import com.guardiavirtual.berrymed.protocol.BatteryProtocol
import com.guardiavirtual.berrymed.service.BatteryTracker
import com.guardiavirtual.berrymed.service.BatteryUsage
import java.io.IOException

/**
 * El monitor de la batería del maletín (plan 20), en su propio hilo. Toma el
 * puerto que [WhoisLink] ya reconoció como el monitor (respondió `934201…` a
 * `whois`) y lo abre con DTR = 1 y RTS = 0.
 *
 * Con el puerto tomado, un solo hilo lee y escribe: manda `status` cuando toca
 * ([BatteryPollSchedule], cada [interval] ms) y clasifica cada línea que llega
 * ([BatteryProtocol.classify]). Los avisos `charger` y `battery` cambian el
 * estado en el momento y piden `status` enseguida; `boot` quiere decir que la
 * placa se reinició. Tres consultas seguidas sin respuesta: «sin comunicación»,
 * se cierra y se vuelve a abrir.
 */
class BatteryLink(
    private val hub: UsbHub,
    private val interval: () -> Long,
    private val log: (String) -> Unit,
    /** Después de cada respuesta (null) y de cada aviso (su nombre en el historial): para anotar el historial. */
    private val onUpdate: (event: String?) -> Unit = {},
) {
    @Volatile var running: Boolean = true

    /** Si hay un monitor confirmado y abierto. */
    @Volatile var connected: Boolean = false

    val tracker = BatteryTracker()

    /** Para Testing: el puerto, la respuesta a `whois` y la última línea cruda. */
    @Volatile var portName: String? = null
    @Volatile var whois: String? = null
    @Volatile var lastLine: String = ""

    @Volatile private var pollRequested = false

    /** Una consulta ya: al volver la app a primer plano y al abrir Uso de batería. */
    fun pollNow() {
        pollRequested = true
    }

    fun run() {
        while (running) {
            // Una excepción que escape mata este hilo y, en Android, la app entera.
            try {
                connectAndRead()
            } catch (error: Exception) {
                log("[BATERIA] Error inesperado: $error")
                sleep(RETRY_MS)
            }
        }
    }

    private fun connectAndRead() {
        val handle = acquire()
        if (handle == null) {
            sleep(SEARCH_MS)
            return
        }
        try {
            connected = true
            tracker.onLink(true)
            readLoop(handle)
        } finally {
            connected = false
            tracker.onLink(false)
            portName = null
            handle.close()
            hub.unmark(handle.device.deviceId)
        }
        if (running) sleep(RETRY_MS)
    }

    private fun acquire(): SerialHandle? {
        for (driver in hub.batteryCandidates()) {
            val id = driver.device.deviceId
            if (!hub.mark(id)) continue
            val handle = hub.open(driver, dtr = true, rts = false)
            if (handle == null) {
                hub.unmark(id)
                continue
            }
            portName = driver.device.deviceName
            whois = hub.batteryMonitorWhois(id)?.digits
            log("[BATERIA] Monitor de batería en ${driver.device.deviceName} (whois $whois)")
            sleep(WhoisLink.OPEN_SETTLE_MS)
            return handle
        }
        return null
    }

    private fun readLoop(handle: SerialHandle) {
        val schedule = BatteryPollSchedule(System.nanoTime())
        val pending = StringBuilder()
        val buffer = ByteArray(1024)
        while (running && hub.isPresent(handle.device)) {
            val now = System.nanoTime()
            if (pollRequested) {
                pollRequested = false
                schedule.soon(now)
            }
            if (schedule.timedOut(now)) {
                if (schedule.lost) {
                    log("[BATERIA] El monitor no responde a status (${schedule.misses} veces): se vuelve a abrir")
                    return
                }
            }
            if (schedule.due(now)) {
                try {
                    handle.write("status\n".toByteArray())
                } catch (_: IOException) {
                    log("[BATERIA] No se pudo escribir al monitor")
                    return
                }
                schedule.sent(now, interval())
            }
            val readStartedAt = System.nanoTime()
            val count = try {
                handle.read(buffer, READ_MS)
            } catch (_: IOException) {
                return
            }
            if (count <= 0) {
                // Un endpoint trabado puede devolver 0 sin esperar: sin esto el hilo gira sin pausa.
                if (System.nanoTime() - readStartedAt < BerryLink.EMPTY_READ_PAUSE_MS * 1_000_000L) {
                    sleep(BerryLink.EMPTY_READ_PAUSE_MS)
                }
                continue
            }
            pending.append(String(buffer, 0, count, Charsets.UTF_8))
            for (line in takeLines(pending)) handle(line, schedule)
            // Una respuesta completa ronda los 6 KB; algo mucho más largo sin salto de línea es basura.
            if (pending.length > MAX_PENDING) pending.setLength(0)
        }
        log("[BATERIA] Lectura detenida")
    }

    private fun handle(line: String, schedule: BatteryPollSchedule) {
        if (line.isNotBlank()) lastLine = line.trim().take(LAST_LINE_CHARS)
        val now = System.nanoTime()
        when (val parsed = BatteryProtocol.classify(line)) {
            is BatteryLine.Status -> {
                schedule.answered()
                tracker.onStatus(parsed.reading, now)
                onUpdate(null)
            }
            is BatteryLine.Event -> {
                val event = parsed.event
                tracker.onEvent(event, now)
                when (event) {
                    is BatteryEvent.Boot -> {
                        log("[BATERIA] El monitor se reinició")
                        schedule.soon(now, BOOT_SETTLE_NANOS)
                    }
                    is BatteryEvent.Charger -> {
                        log(if (event.plugged) "[BATERIA] Se enchufó el cargador" else "[BATERIA] Se desenchufó el cargador")
                        schedule.soon(now)
                        if (event.plugged) schedule.followUp(now, BatteryPoll.AFTER_CHARGER_NANOS)
                    }
                    is BatteryEvent.Battery -> {
                        log(if (event.present) "[BATERIA] Se puso la batería" else "[BATERIA] Se sacó la batería")
                        schedule.soon(now)
                    }
                    is BatteryEvent.Sleep -> log("[BATERIA] Aviso del monitor: carga en ${event.soc ?: "?"} %")
                    is BatteryEvent.ChargeComplete -> log("[BATERIA] Carga completa")
                    is BatteryEvent.Other -> Unit
                }
                historyEvent(event)?.let(onUpdate)
            }
            is BatteryLine.Whois, is BatteryLine.Other -> Unit
        }
    }

    /** El nombre del aviso en el historial; null si no se anota. */
    private fun historyEvent(event: BatteryEvent): String? = when (event) {
        is BatteryEvent.Charger -> if (event.plugged) BatteryUsage.EVENT_CHARGER_ON else BatteryUsage.EVENT_CHARGER_OFF
        is BatteryEvent.Battery -> if (event.present) BatteryUsage.EVENT_BATTERY_IN else BatteryUsage.EVENT_BATTERY_OUT
        is BatteryEvent.ChargeComplete -> BatteryUsage.EVENT_FULL
        is BatteryEvent.Sleep -> BatteryUsage.EVENT_SLEEP
        is BatteryEvent.Boot, is BatteryEvent.Other -> null
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        private const val SEARCH_MS = 2_000L
        private const val RETRY_MS = 5_000L

        private const val BOOT_SETTLE_NANOS = 500_000_000L
        private const val READ_MS = 200
        private const val MAX_PENDING = 32_768
        private const val LAST_LINE_CHARS = 2_000

        /** Saca de [pending] las líneas completas (terminadas en `\n`), sin el `\r`. */
        fun takeLines(pending: StringBuilder): List<String> {
            val lines = ArrayList<String>()
            while (true) {
                val newline = pending.indexOf("\n")
                if (newline < 0) return lines
                lines.add(pending.substring(0, newline).trimEnd('\r'))
                pending.delete(0, newline + 1)
            }
        }
    }
}
