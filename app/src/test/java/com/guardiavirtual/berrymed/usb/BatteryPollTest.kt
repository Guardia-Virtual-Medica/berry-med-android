// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class BatteryPollTest {
    private val s = 1_000_000_000L

    @Test
    fun theIntervalDependsOnWhatIsInFront() {
        assertEquals(30_000L, BatteryPoll.intervalMs(foreground = true, screenOn = true))
        assertEquals(60_000L, BatteryPoll.intervalMs(foreground = false, screenOn = true))
        assertEquals(60_000L, BatteryPoll.intervalMs(foreground = true, screenOn = false))
        assertEquals(5_000L, BatteryPoll.intervalMs(foreground = true, screenOn = true, detailOpen = true))
        assertEquals(60_000L, BatteryPoll.intervalMs(foreground = false, screenOn = false, detailOpen = true))
        assertEquals(75 * s, BatteryPoll.staleNanos(30_000L))
    }

    @Test
    fun theFirstGoesAtOnceAndTheNextAfterTheInterval() {
        val schedule = BatteryPollSchedule(start = 0)
        assertTrue(schedule.due(0))
        schedule.sent(0, 30_000)
        assertFalse(schedule.due(s))
        schedule.answered()
        assertFalse(schedule.due(29 * s))
        assertTrue(schedule.due(30 * s))
    }

    @Test
    fun withARequestWaitingNoOtherGoesOut() {
        val schedule = BatteryPollSchedule(start = 0)
        schedule.sent(0, 1_000)
        assertFalse(schedule.due(2 * s / 3))
        schedule.soon(2 * s / 3)
        assertFalse(schedule.due(2 * s / 3))
    }

    @Test
    fun threeUnansweredInARowAreLostAndAnAnswerResetsTheCount() {
        val schedule = BatteryPollSchedule(start = 0)
        var now = 0L
        repeat(2) {
            schedule.sent(now, 30_000)
            assertFalse(schedule.timedOut(now + s / 2))
            assertTrue(schedule.timedOut(now + s))
            // La siguiente sale ya, sin esperar el intervalo.
            assertTrue(schedule.due(now + s))
            now += s
        }
        assertEquals(2, schedule.misses)
        assertFalse(schedule.lost)
        schedule.sent(now, 30_000)
        schedule.answered()
        assertEquals(0, schedule.misses)
        repeat(3) {
            schedule.sent(now, 30_000)
            schedule.timedOut(now + s)
            now += s
        }
        assertTrue(schedule.lost)
    }

    @Test
    fun anEventAsksAtOnceAndTheChargerAgainThreeSecondsLater() {
        val schedule = BatteryPollSchedule(start = 0)
        schedule.sent(0, 30_000)
        schedule.answered()
        schedule.soon(5 * s)
        schedule.followUp(5 * s, BatteryPoll.AFTER_CHARGER_NANOS)
        assertTrue(schedule.due(5 * s))
        schedule.sent(5 * s, 30_000)
        schedule.answered()
        assertFalse(schedule.due(7 * s))
        assertTrue(schedule.due(8 * s))
        schedule.sent(8 * s, 30_000)
        schedule.answered()
        // Hecha la segunda, vuelve al intervalo de siempre.
        assertFalse(schedule.due(20 * s))
        assertTrue(schedule.due(38 * s))
    }

    @Test
    fun linesAreSplitOnNewlineWithoutTheCarriageReturn() {
        val pending = StringBuilder("9342010100\r\n{\"event\":\"boot\"}\r\n{\"ts_ms\":")
        assertEquals(listOf("9342010100", "{\"event\":\"boot\"}"), BatteryLink.takeLines(pending))
        assertEquals("{\"ts_ms\":", pending.toString())
    }
}
