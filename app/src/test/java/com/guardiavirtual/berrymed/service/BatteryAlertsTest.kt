// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class BatteryAlertsTest {
    private val s = 1_000_000_000L
    private val min = 60 * s

    private fun view(
        level: BatteryLevel,
        charge: BatteryCharge = BatteryCharge.DISCHARGING,
        presence: BatteryPresence = BatteryPresence.OK,
        sleep: Boolean = false,
    ) = BatteryView(presence, charge, level, soc = 20, minutesToEmpty = 40, minutesToFull = null, sleep = sleep, reading = null)

    @Test
    fun enteringLowShowsOneAlertAndOscillatingDoesNotRepeatIt() {
        val alerts = BatteryAlerts()
        assertNull(alerts.next(view(BatteryLevel.NORMAL), 0).show)
        assertEquals(BatteryAlertKind.LOW, alerts.next(view(BatteryLevel.LOW), s).show)
        assertNull(alerts.next(view(BatteryLevel.LOW), 2 * s).show)
        assertNull(alerts.next(view(BatteryLevel.LOW), 10 * min).show)
        // Volver a normal y entrar de nuevo sí avisa otra vez.
        assertNull(alerts.next(view(BatteryLevel.NORMAL), 11 * min).show)
        assertEquals(BatteryAlertKind.LOW, alerts.next(view(BatteryLevel.LOW), 12 * min).show)
    }

    @Test
    fun criticalRepeatsEveryFiveMinutesAndNotBefore() {
        val alerts = BatteryAlerts()
        assertEquals(BatteryAlertKind.CRITICAL, alerts.next(view(BatteryLevel.CRITICAL), 0).show)
        assertNull(alerts.next(view(BatteryLevel.CRITICAL), 4 * min).show)
        assertEquals(BatteryAlertKind.CRITICAL, alerts.next(view(BatteryLevel.CRITICAL), 5 * min).show)
        assertNull(alerts.next(view(BatteryLevel.CRITICAL), 6 * min).show)
    }

    @Test
    fun sleepShowsTheCriticalAlertAtOnce() {
        val alerts = BatteryAlerts()
        alerts.next(view(BatteryLevel.CRITICAL), 0)
        assertEquals(BatteryAlertKind.CRITICAL, alerts.next(view(BatteryLevel.CRITICAL, sleep = true), min).show)
        assertNull(alerts.next(view(BatteryLevel.CRITICAL, sleep = true), 2 * min).show)
    }

    @Test
    fun pluggingTheChargerClosesTheAlertAndShowsNone() {
        val alerts = BatteryAlerts()
        alerts.next(view(BatteryLevel.CRITICAL), 0)
        val step = alerts.next(view(BatteryLevel.CRITICAL, charge = BatteryCharge.CHARGING), s)
        assertTrue(step.close)
        assertNull(step.show)
        // Mientras carga, nada, aunque pasen los cinco minutos.
        assertEquals(BatteryAlertStep.NOTHING, alerts.next(view(BatteryLevel.CRITICAL, charge = BatteryCharge.CHARGING), 10 * min))
    }

    @Test
    fun noAlertWhileChargingEvenWhenEnteringLow() {
        val alerts = BatteryAlerts()
        alerts.next(view(BatteryLevel.NORMAL, charge = BatteryCharge.CHARGING), 0)
        assertNull(alerts.next(view(BatteryLevel.LOW, charge = BatteryCharge.CHARGING), s).show)
        // Desenchufar en LOW no es entrar a LOW.
        assertNull(alerts.next(view(BatteryLevel.LOW), 2 * s).show)
    }

    @Test
    fun unpluggingWithTheBatteryCriticalWarnsAgain() {
        val alerts = BatteryAlerts()
        alerts.next(view(BatteryLevel.CRITICAL), 0)
        alerts.next(view(BatteryLevel.CRITICAL, charge = BatteryCharge.CHARGING), s)
        assertEquals(BatteryAlertKind.CRITICAL, alerts.next(view(BatteryLevel.CRITICAL), 2 * s).show)
    }

    @Test
    fun withoutValidDataThereIsNoAlert() {
        val alerts = BatteryAlerts()
        assertNull(alerts.next(view(BatteryLevel.CRITICAL, presence = BatteryPresence.STALE), 0).show)
        assertNull(alerts.next(view(BatteryLevel.CRITICAL, presence = BatteryPresence.NO_LINK), s).show)
        assertEquals(BatteryAlertKind.CRITICAL, alerts.next(view(BatteryLevel.CRITICAL), 2 * s).show)
    }
}
