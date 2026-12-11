// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

import com.guardiavirtual.berrymed.protocol.BatteryEvent
import com.guardiavirtual.berrymed.protocol.BatteryReading
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class BatteryStateTest {
    private val s = 1_000_000_000L
    private val stale = 75 * s

    private fun pack(soc: Int, current: Int = -800, plugged: Boolean = false, full: Boolean = false) = BatteryReading(
        present = true,
        chargerPlugged = plugged,
        busOk = true,
        soc = soc,
        currentMa = current,
        voltageMv = 15_000,
        voltageAgeMs = 100,
        fullyCharged = full,
        minutesToEmpty = 120,
    )

    private fun linked(): BatteryTracker = BatteryTracker().apply { onLink(true) }

    @Test
    fun levelEntersAndLeavesWithHysteresis() {
        val level = LevelTracker()
        assertEquals(BatteryLevel.NORMAL, level.update(26))
        assertEquals(BatteryLevel.LOW, level.update(25))
        // En el borde no vuelve a normal: hace falta 28.
        assertEquals(BatteryLevel.LOW, level.update(26))
        assertEquals(BatteryLevel.LOW, level.update(27))
        assertEquals(BatteryLevel.NORMAL, level.update(28))
        assertEquals(BatteryLevel.LOW, level.update(25))
        assertEquals(BatteryLevel.LOW, level.update(11))
        assertEquals(BatteryLevel.CRITICAL, level.update(10))
        assertEquals(BatteryLevel.CRITICAL, level.update(11))
        assertEquals(BatteryLevel.CRITICAL, level.update(12))
        assertEquals(BatteryLevel.LOW, level.update(13))
        // Sin porcentaje queda como estaba.
        assertEquals(BatteryLevel.LOW, level.update(null))
    }

    @Test
    fun theDeviceLowBatteryIsAtLeastLowAndADischargeAlarmIsCritical() {
        val level = LevelTracker()
        assertEquals(BatteryLevel.LOW, level.update(40, low = true))
        assertEquals(BatteryLevel.CRITICAL, level.update(40, critical = true))
    }

    @Test
    fun withoutMonitorOrResponseThereIsNoLink() {
        val tracker = BatteryTracker()
        assertEquals(BatteryPresence.NO_LINK, tracker.view(0, stale).presence)
        tracker.onLink(true)
        assertEquals(BatteryPresence.NO_LINK, tracker.view(0, stale).presence)
        tracker.onStatus(pack(50), 0)
        assertEquals(BatteryPresence.OK, tracker.view(0, stale).presence)
        tracker.onLink(false)
        assertEquals(BatteryPresence.NO_LINK, tracker.view(0, stale).presence)
    }

    @Test
    fun anOldResponseOrAnOldVoltageIsStale() {
        val tracker = linked()
        tracker.onStatus(pack(50), 0)
        assertEquals(BatteryPresence.OK, tracker.view(74 * s, stale).presence)
        assertEquals(BatteryPresence.STALE, tracker.view(76 * s, stale).presence)
        tracker.onStatus(pack(50).copy(voltageAgeMs = 16_000), 80 * s)
        assertEquals(BatteryPresence.STALE, tracker.view(80 * s, stale).presence)
    }

    @Test
    fun aBusFaultIsShownApartFromNoBattery() {
        val tracker = linked()
        tracker.onStatus(pack(50).copy(busOk = false), 0)
        assertEquals(BatteryPresence.BUS_FAULT, tracker.view(0, stale).presence)
        tracker.onStatus(pack(50).copy(busStuck = true), 0)
        assertEquals(BatteryPresence.BUS_FAULT, tracker.view(0, stale).presence)
    }

    @Test
    fun takingThePackOutShowsNoBatteryAtOnceAndForgetsItsData() {
        val tracker = linked()
        tracker.onStatus(pack(20), 0)
        assertEquals(BatteryLevel.LOW, tracker.view(0, stale).level)
        tracker.onEvent(BatteryEvent.Battery(false), s)
        val view = tracker.view(s, stale)
        assertEquals(BatteryPresence.ABSENT, view.presence)
        assertNull(view.soc)
        assertEquals(BatteryLevel.NORMAL, view.level)
        // Al volver a ponerlo, hasta la respuesta no se muestra lo de antes como actual.
        tracker.onStatus(BatteryReading(present = false), 2 * s)
        tracker.onEvent(BatteryEvent.Battery(true), 3 * s)
        assertEquals(BatteryPresence.STALE, tracker.view(3 * s, stale).presence)
        tracker.onStatus(pack(80), 4 * s)
        assertEquals(BatteryPresence.OK, tracker.view(4 * s, stale).presence)
    }

    @Test
    fun pluggingTheChargerShowsChargingAtOnceBeforeTheResponse() {
        val tracker = linked()
        tracker.onStatus(pack(40), 0)
        assertEquals(BatteryCharge.DISCHARGING, tracker.view(0, stale).charge)
        tracker.onEvent(BatteryEvent.Charger(true), s)
        // La respuesta anterior tenía la corriente de antes de enchufar: no cuenta.
        assertEquals(BatteryCharge.CHARGING, tracker.view(s, stale).charge)
        tracker.onStatus(pack(40, current = 2_700, plugged = true), 4 * s)
        assertEquals(BatteryCharge.CHARGING, tracker.view(30 * s, stale).charge)
    }

    @Test
    fun pluggedWithoutCurrentAfterTheGraceIsPluggedNotCharging() {
        val tracker = linked()
        tracker.onStatus(pack(40), 0)
        tracker.onEvent(BatteryEvent.Charger(true), s)
        tracker.onStatus(pack(40, current = 0, plugged = true), 4 * s)
        assertEquals(BatteryCharge.CHARGING, tracker.view(10 * s, stale).charge)
        assertEquals(BatteryCharge.PLUGGED_NOT_CHARGING, tracker.view(11 * s, stale).charge)
    }

    @Test
    fun fullByTheFlagOrByTheEventUntilUnplugged() {
        val tracker = linked()
        tracker.onStatus(pack(100, current = 0, plugged = true, full = true), 0)
        assertEquals(BatteryCharge.FULL, tracker.view(0, stale).charge)

        val other = linked()
        other.onStatus(pack(99, current = 50, plugged = true), 0)
        other.onEvent(BatteryEvent.ChargeComplete(100), s)
        assertEquals(BatteryCharge.FULL, other.view(s, stale).charge)
        other.onEvent(BatteryEvent.Charger(false), 2 * s)
        assertEquals(BatteryCharge.DISCHARGING, other.view(2 * s, stale).charge)
        other.onEvent(BatteryEvent.Charger(true), 3 * s)
        assertEquals(BatteryCharge.CHARGING, other.view(3 * s, stale).charge)
    }

    @Test
    fun sleepIsCriticalUntilPluggedOrAboveFive() {
        val tracker = linked()
        tracker.onStatus(pack(3), 0)
        tracker.onEvent(BatteryEvent.Sleep(2), s)
        val view = tracker.view(s, stale)
        assertTrue(view.sleep)
        assertEquals(BatteryLevel.CRITICAL, view.level)
        tracker.onEvent(BatteryEvent.Charger(true), 2 * s)
        assertFalse(tracker.view(2 * s, stale).sleep)
    }

    @Test
    fun bootForgetsEverythingButTheCharger() {
        val tracker = linked()
        tracker.onStatus(pack(30), 0)
        tracker.onEvent(BatteryEvent.Boot(batteryPresent = true, chargerPlugged = true), s)
        val view = tracker.view(s, stale)
        assertEquals(BatteryPresence.NO_LINK, view.presence)
        assertTrue(view.plugged)
    }
}
