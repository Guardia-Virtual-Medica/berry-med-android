// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import com.guardiavirtual.berrymed.protocol.WhoisId
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** El maletín simulado, con reloj propio: enchufar, desenchufar, medir y quedarse sin batería. */
class WhoisLinkTest {
    private val second = 1_000_000_000L
    private val reading = """{"valor_temperatura_ir": 36.6, "unit": "C"}"""

    private var now = 0L
    private val devices = ArrayList<Device>()
    private val log = ArrayList<String>()
    private val readings = ArrayList<String>()
    private var thermometersReady = 0

    /** Lo que se hace al llegar a cada instante, mientras alguien lee: medir, desenchufar, mirar la pantalla. */
    private val agenda = ArrayList<Pair<Long, () -> Unit>>()

    private fun at(seconds: Int, action: () -> Unit) {
        agenda += seconds * second to action
    }

    private fun advance(nanos: Long) {
        now += nanos
        // Un equipo que nadie reconoce ni desenchufa se escucharía para siempre: que el test falle, no que se cuelgue.
        if (now > LIMIT_HOURS * 3_600 * second) throw AssertionError("Nadie lo reconoció en $LIMIT_HOURS h simuladas: $log")
        val due = agenda.filter { it.first <= now }
        agenda.removeAll(due)
        due.forEach { it.second() }
    }

    /** Un ESP32-C3 enchufado. [whois] null: no contesta. [deaf]: además no lee, y el envío vence. */
    private inner class Device(
        override val id: Int,
        var whois: String? = null,
        val deaf: Boolean = false,
        override val serial: String? = "MAC-$id",
        val opens: Boolean = true,
    ) : UnknownPort, SerialIo {
        override val name = "/dev/$id"
        var plugged = true
        var busy = false
        var known: String? = null
        var opened = 0
        val asked = ArrayList<Long>()
        private val outbox = ArrayDeque<ByteArray>()

        fun send(text: String) = outbox.addLast(text.toByteArray())

        fun unplug() {
            plugged = false
            devices.remove(this)
        }

        override fun take(): Boolean = if (busy) false else true.also { busy = true }
        override fun release() {
            busy = false
        }

        override fun open(): SerialIo? {
            opened++
            return takeIf { opens }
        }

        override fun present() = plugged
        override fun isMonitor(whois: WhoisId) {
            known = "monitor"
        }

        override fun isNotMonitor(whois: WhoisId?) {
            known = if (whois?.isThermometer != false) "termómetro" else "otro"
        }

        override fun isNotBoard() = Unit
        override fun close() = Unit

        override fun write(bytes: ByteArray) {
            asked += now
            if (deaf) {
                advance(second)
                throw IOException("write timeout")
            }
            whois?.let { send("$it\r\n") }
        }

        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
            if (outbox.isEmpty()) advance(timeoutMs * 1_000_000L)
            if (!plugged) throw IOException("desenchufado")
            val chunk = outbox.removeFirstOrNull() ?: return 0
            chunk.copyInto(buffer)
            return chunk.size
        }
    }

    private val link = WhoisLink(
        ports = { devices.filter { !it.busy && it.known == null } },
        log = { log += it },
        onReading = { readings += it },
        onThermometer = { thermometersReady++ },
        clock = { now },
        pause = { advance(it * 1_000_000L) },
        spawn = { it() },
    )

    private fun plug(device: Device): Device = device.also { devices += it }

    @Test
    fun aThermometerPluggedWithTheMonitorAlreadyInUseIsRecognized() {
        val monitor = plug(Device(1, whois = "9342010100"))
        link.scan()
        assertEquals("monitor", monitor.known)
        monitor.busy = true // BatteryLink lo tiene abierto.
        val thermometer = plug(Device(2, whois = "0416010000"))
        link.scan()
        assertEquals("termómetro", thermometer.known)
        assertFalse(thermometer.busy)
        assertEquals(1, thermometersReady)
    }

    @Test
    fun aSilentThermometerIsUnconfirmedUntilItMeasuresAndThatReadingCounts() {
        val thermometer = plug(Device(1))
        val shown = ArrayList<Boolean>()
        at(20) { shown += link.thermometerUnconfirmed() }
        at(40) { shown += link.thermometerUnconfirmed() }
        at(45) { thermometer.send("$reading\n") }
        link.scan()
        assertEquals(listOf(false, true), shown)
        assertEquals(listOf(reading), readings)
        assertEquals("termómetro", thermometer.known)
        // Hasta que ThermometerLink lo toma no vuelve a «Desconectado».
        assertTrue(link.thermometerUnconfirmed())
        advance(5 * second)
        assertFalse(link.thermometerUnconfirmed())
    }

    @Test
    fun measuringRightAfterPluggingInAlsoCounts() {
        val thermometer = plug(Device(1))
        thermometer.send("$reading\n")
        link.scan()
        assertEquals(listOf(reading), readings)
        // Llegó antes de preguntar nada.
        assertEquals(0, thermometer.asked.size)
    }

    @Test
    fun unpluggingWhileItIsUnconfirmedClearsItAndPluggingItBackStartsOver() {
        val first = plug(Device(1, serial = "MAC-A"))
        at(40) { first.unplug() }
        link.scan()
        assertFalse(link.thermometerUnconfirmed())
        assertFalse(first.busy)
        assertEquals(0, thermometersReady)

        val second = plug(Device(2, serial = "MAC-A"))
        at(80) { second.send("$reading\n") }
        link.scan()
        assertEquals("termómetro", second.known)
    }

    @Test
    fun aThermometerThatAlreadyMeasuredIsRecognizedAtOnceWhenPluggedBack() {
        val first = plug(Device(1, serial = "MAC-A"))
        first.send("$reading\n")
        link.scan()
        first.unplug()
        repeat(3) { round ->
            val again = plug(Device(10 + round, serial = "MAC-A"))
            val before = now
            link.scan()
            assertEquals("termómetro", again.known)
            assertEquals(before, now)
            again.unplug()
        }
        assertEquals(4, thermometersReady)
        // Otro equipo mudo no se confunde con él.
        val other = plug(Device(20, serial = "MAC-B"))
        at((now / second).toInt() + 40) { other.unplug() }
        link.scan()
        assertEquals(null, other.known)
    }

    @Test
    fun unpluggingInTheMiddleOfAReadingInventsNothing() {
        val thermometer = plug(Device(1))
        thermometer.send("""{"valor_temperatura_ir": 3""")
        at(1) { thermometer.unplug() }
        link.scan()
        assertTrue(readings.isEmpty())
        assertEquals(null, thermometer.known)
        assertFalse(thermometer.busy)
    }

    @Test
    fun aThermometerWithoutBatteryStaysUnconfirmedWithoutNoise() {
        val thermometer = plug(Device(1))
        var shown = false
        at(3_600) {
            shown = link.thermometerUnconfirmed()
            thermometer.unplug()
        }
        link.scan()
        assertTrue(shown)
        // Nueve preguntas al principio y después una por minuto.
        assertTrue(thermometer.asked.size in 60..70, "${thermometer.asked.size}")
        assertEquals(1, log.size, "$log")
    }

    @Test
    fun aThermometerThatDoesNotEvenReadIsStillHeard() {
        val thermometer = plug(Device(1, deaf = true))
        var shown = false
        at(5) { shown = link.thermometerUnconfirmed() }
        at(20) { thermometer.send("$reading\n") }
        link.scan()
        assertTrue(shown)
        assertEquals(1, thermometer.asked.size)
        assertEquals(listOf(reading), readings)
    }

    @Test
    fun aReadingInPiecesOrWithoutALineBreakIsUnderstood() {
        val pieces = plug(Device(1))
        reading.chunked(10).forEach(pieces::send)
        pieces.send("\r\n")
        link.scan()
        val noBreak = plug(Device(2))
        noBreak.send(reading)
        link.scan()
        assertEquals(listOf(reading, reading), readings)
    }

    @Test
    fun aThermometerThatAnnouncesItsBootIsNotTakenForTheBattery() {
        val thermometer = plug(Device(1))
        thermometer.send("{\"event\":\"boot\"}\n")
        var shown = false
        at(40) { shown = link.thermometerUnconfirmed() }
        at(45) { thermometer.send("$reading\n") }
        link.scan()
        assertTrue(shown)
        assertEquals("termómetro", thermometer.known)
    }

    @Test
    fun aMonitorThatWakesUpLateIsStillTheMonitor() {
        val monitor = plug(Device(1))
        var shown = true
        at(35) { monitor.send("{\"event\":\"charger\",\"charger_plugged\":true}\n") }
        at(40) { shown = link.thermometerUnconfirmed() }
        at(50) { monitor.whois = "9342010100" }
        link.scan()
        assertFalse(shown)
        assertEquals("monitor", monitor.known)
        assertEquals(0, thermometersReady)
    }

    @Test
    fun anotherFormatReachesTheConsoleEvenAfterABootFullOfLines() {
        val thermometer = plug(Device(1))
        repeat(40) { thermometer.send("arranque $it\n") }
        at(30) { thermometer.send("TEMP=36.6C\n") }
        at(40) { thermometer.unplug() }
        link.scan()
        assertTrue(log.any { "TEMP=36.6C" in it }, "$log")
        assertTrue(log.count { "arranque" in it } <= 5)
    }

    @Test
    fun aPortThatDoesNotOpenIsReleasedAndSaidOnce() {
        val broken = plug(Device(1, opens = false))
        repeat(20) { link.scan() }
        assertEquals(20, broken.opened)
        assertFalse(broken.busy)
        assertEquals(1, log.size, "$log")
    }

    @Test
    fun whenTheSuitcaseRunsOutOfBatteryEverythingComesBack() {
        val monitor = plug(Device(1, whois = "9342010100"))
        val thermometer = plug(Device(2, serial = "MAC-T"))
        thermometer.send("$reading\n")
        link.scan()
        monitor.unplug()
        thermometer.unplug()
        link.scan()
        // Vuelve la energía: aparecen en otro orden y con otro número.
        val thermometerBack = plug(Device(3, serial = "MAC-T"))
        val monitorBack = plug(Device(4, whois = "9342010100"))
        link.scan()
        assertEquals("termómetro", thermometerBack.known)
        assertEquals("monitor", monitorBack.known)
    }

    @Test
    fun twoSilentDevicesAreHeardAtTheSameTime() {
        val tasks = ArrayList<() -> Unit>()
        val both = WhoisLink(
            ports = { devices.filter { !it.busy && it.known == null } },
            log = {}, onReading = { readings += it }, onThermometer = {},
            clock = { now }, pause = { advance(it * 1_000_000L) }, spawn = { tasks += it },
        )
        plug(Device(1))
        plug(Device(2))
        both.scan()
        both.scan()
        // Cada uno en su hilo, y la vuelta siguiente no los abre de nuevo.
        assertEquals(2, tasks.size)
    }

    private companion object {
        const val LIMIT_HOURS = 3L
    }
}
