// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import com.guardiavirtual.berrymed.protocol.ThermoReading
import com.guardiavirtual.berrymed.protocol.ThermoSample
import com.guardiavirtual.berrymed.protocol.VitalSigns
import com.guardiavirtual.berrymed.protocol.applyThermometer
import com.guardiavirtual.berrymed.protocol.parseThermometerLine
import com.guardiavirtual.berrymed.protocol.thermoFresh
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Termómetro infrarrojo en otro puerto serie. Cada línea es un JSON con la lectura,
 * y sólo llega cuando alguien mide: el puerto se deja abierto esperando, como
 * hace el monitor de Windows. Qué puerto puede tomar lo decide [UsbHub.thermometerCandidates].
 */
class ThermometerLink(
    private val hub: UsbHub,
    private val berryUp: () -> Boolean,
    private val log: (String) -> Unit,
) {
    @Volatile var running: Boolean = true
    @Volatile var connected: Boolean = false
    @Volatile var measured: Boolean = false

    /** Para la pantalla de Testing: el puerto y la última línea cruda. */
    @Volatile var portName: String? = null
    @Volatile var lastLine: String = ""

    /** La última lectura con su instante: se guardan y se borran juntos, bajo [lock]. */
    private var latest: ThermoSample? = null
    private val lock = Any()
    private val wakeUp = Semaphore(0)

    /** Hay un termómetro recién reconocido: tomarlo sin esperar la vuelta siguiente. */
    fun wake() = wakeUp.release()

    fun latest(): ThermoReading? = synchronized(lock) { latest?.reading }

    /** La última lectura con el instante en que llegó, o null si no hay. */
    fun sample(): ThermoSample? = synchronized(lock) { latest }

    fun resetLatest() {
        synchronized(lock) { latest = null }
    }

    /**
     * Borra la lectura si no es reciente en [nowNano] (ver [thermoFresh]). En
     * el mismo paso del lock, así una medición que llega justo ahora no se pierde.
     */
    fun resetLatestIfStale(nowNano: Long) {
        synchronized(lock) {
            val current = latest ?: return
            if (!thermoFresh(current.atNano, nowNano)) latest = null
        }
    }

    fun postedTemperature(berry: String): String {
        val reading = latest() ?: return berry
        val vitals = VitalSigns(temperature = berry)
        applyThermometer(vitals, reading)
        return vitals.temperature
    }

    fun run() {
        while (running) {
            // Una excepción que escape mata este hilo y, en Android, la app entera.
            try {
                connectAndRead()
            } catch (error: Exception) {
                log("[THERM] Error inesperado: $error")
                sleep(2_000)
            }
        }
    }

    private fun connectAndRead() {
        val handle = acquire()
        if (handle == null) {
            waitForPort()
            return
        }
        try {
            readLines(handle)
        } finally {
            connected = false
            measured = false
            portName = null
            try {
                handle.close()
            } catch (_: Exception) {
            }
            hub.unmark(handle.device.deviceId)
        }
        if (running) waitForPort()
    }

    /** Hasta 2 s, o hasta que [WhoisLink] suelte uno recién reconocido ([wake]). */
    private fun waitForPort() {
        try {
            wakeUp.tryAcquire(2_000, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        wakeUp.drainPermits()
    }

    private fun acquire(): SerialHandle? {
        for (driver in hub.thermometerCandidates(berryUp())) {
            val id = driver.device.deviceId
            if (!hub.mark(id)) continue
            val handle = hub.open(driver)
            if (handle == null) {
                hub.unmark(id)
                continue
            }
            connected = true
            portName = driver.device.deviceName
            log("[THERM] Esperando mediciones en ${driver.device.deviceName}")
            return handle
        }
        return null
    }

    private fun readLines(handle: SerialHandle) {
        val lines = LineBuffer(maxChars = 4_096)
        val buffer = ByteArray(256)
        while (running && hub.isPresent(handle.device)) {
            val readStartedAt = System.nanoTime()
            val count = try {
                handle.read(buffer, 500)
            } catch (_: IOException) {
                break
            }
            if (count <= 0) {
                lines.idle(System.nanoTime())?.let(::store)
                // Un endpoint trabado puede devolver 0 sin esperar: sin esto el hilo gira sin pausa.
                if (System.nanoTime() - readStartedAt < BerryLink.EMPTY_READ_PAUSE_MS * 1_000_000L) {
                    sleep(BerryLink.EMPTY_READ_PAUSE_MS)
                }
                continue
            }
            val chunk = buffer.copyOf(count)
            if (BerryLink.hasHeader(chunk)) {
                // Tramas 55 AA: es una plaqueta. Se le devuelve a BerryLink.
                log("[THERM] ${handle.device.deviceName} manda tramas de la plaqueta; se libera")
                hub.clearNotBerry(handle.device.deviceId)
                break
            }
            lines.add(chunk, System.nanoTime()).forEach(::store)
        }
        log("[THERM] Lectura detenida")
    }

    /** La medición con la que [WhoisLink] reconoció al termómetro: vale como cualquier otra. */
    fun accept(line: String) = store(line)

    private fun store(line: String) {
        if (line.isNotBlank()) lastLine = line.trim()
        val reading = parseThermometerLine(line) ?: return
        synchronized(lock) { latest = ThermoSample(reading, System.nanoTime()) }
        if (!measured) log("[THERM] Primera medición: ${reading.value} ${reading.unit}")
        measured = true
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
