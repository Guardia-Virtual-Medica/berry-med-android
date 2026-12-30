// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WhoisSessionTest {
    private val s = 1_000_000_000L
    private val reading = """{"valor_temperatura_ir": 36.6, "unit": "C"}"""

    /** Pregunta cada vez que toca, sin respuesta, hasta [until]; devuelve en qué segundos preguntó. */
    private fun ask(session: WhoisSession, until: Long): List<Long> {
        val sent = ArrayList<Long>()
        for (second in 0..until) {
            if (session.due(second * s)) {
                session.sent(second * s)
                sent += second
            }
        }
        return sent
    }

    @Test
    fun itAsksThreeRoundsAndThenOncePerMinute() {
        assertEquals(listOf<Long>(0, 1, 2, 13, 14, 15, 26, 27, 28, 88, 148), ask(WhoisSession(0), until = 150))
    }

    @Test
    fun itIsUnconfirmedAfterTheLastRoundAndStaysSoWhileItIsAskedAgain() {
        val session = WhoisSession(0)
        ask(session, until = 28)
        assertFalse(session.unconfirmed(28 * s))
        assertTrue(session.unconfirmed(29 * s))
        ask(session, until = 90)
        assertTrue(session.unconfirmed(90 * s))
    }

    @Test
    fun whoisSaysWhatItIs() {
        val monitor = assertIs<WhoisSession.Verdict.Answered>(WhoisSession(0).line("9342010100"))
        assertTrue(monitor.id.isBatteryMonitor)
        val thermometer = assertIs<WhoisSession.Verdict.Answered>(WhoisSession(0).line("0416010000"))
        assertTrue(thermometer.id.isThermometer)
    }

    @Test
    fun aReadingIsTheThermometerWithoutWaitingForWhois() {
        assertEquals(WhoisSession.Verdict.Thermometer, WhoisSession(0).line(reading))
        val silent = WhoisSession(0)
        ask(silent, until = 30)
        assertEquals(WhoisSession.Verdict.Thermometer, silent.line(reading))
    }

    @Test
    fun aBatteryEventRulesOutTheThermometerButOnlyWhoisMakesItTheMonitor() {
        val session = WhoisSession(0)
        ask(session, until = 30)
        assertTrue(session.unconfirmed(30 * s))
        assertNull(session.line("""{"event":"charger","charger_plugged":true}"""))
        assertFalse(session.unconfirmed(30 * s))
        assertIs<WhoisSession.Verdict.Answered>(session.line("9342010100"))
    }

    @Test
    fun whatItDoesNotUnderstandDecidesNothing() {
        val session = WhoisSession(0)
        ask(session, until = 30)
        assertNull(session.line("comando desconocido"))
        assertNull(session.line("""{"event":"otra_cosa"}"""))
        assertTrue(session.unconfirmed(30 * s))
    }

    @Test
    fun aBootOrSleepWithoutBatteryDataDoesNotRuleOutTheThermometer() {
        val session = WhoisSession(0)
        ask(session, until = 30)
        assertNull(session.line("""{"event":"boot"}"""))
        assertNull(session.line("""{"event":"sleep"}"""))
        assertTrue(session.unconfirmed(30 * s))
        assertNull(session.line("""{"event":"boot","battery_present":true,"charger_plugged":false}"""))
        assertFalse(session.unconfirmed(30 * s))
    }
}
