// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import com.guardiavirtual.berrymed.i18n.es
import com.guardiavirtual.berrymed.i18n.inLanguage
import com.guardiavirtual.berrymed.service.BatteryCharge
import com.guardiavirtual.berrymed.service.BatteryLevel
import com.guardiavirtual.berrymed.service.BatteryPresence
import com.guardiavirtual.berrymed.service.BatteryView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BatteryRowTest {
    private fun ok(
        soc: Int,
        level: BatteryLevel = BatteryLevel.NORMAL,
        charge: BatteryCharge = BatteryCharge.DISCHARGING,
        toEmpty: Int? = null,
        toFull: Int? = null,
        sleep: Boolean = false,
    ) = BatteryView(BatteryPresence.OK, charge, level, soc, toEmpty, toFull, sleep, reading = null)

    @Test
    fun thePanelShowsOnlyThePercent() {
        val row = StatusPanelUi.battery(ok(56, toEmpty = 200))
        assertEquals("56%", es(row.percent!!))
        assertEquals("56%", row.percent!!.inLanguage("en"))
        assertEquals(BatteryTint.NORMAL, row.tint)
        assertFalse(row.bolt)
    }

    @Test
    fun lowIsOrangeAndCriticalIsRed() {
        assertEquals(BatteryTint.LOW, StatusPanelUi.battery(ok(22, BatteryLevel.LOW)).tint)
        assertEquals(BatteryTint.CRITICAL, StatusPanelUi.battery(ok(8, BatteryLevel.CRITICAL)).tint)
    }

    @Test
    fun theBoltWhileChargingOrFullButNotPluggedWithoutCurrent() {
        val charging = StatusPanelUi.battery(ok(8, BatteryLevel.CRITICAL, BatteryCharge.CHARGING))
        assertTrue(charging.bolt)
        // El color sigue al nivel hasta salir de él, aunque esté cargando.
        assertEquals(BatteryTint.CRITICAL, charging.tint)
        assertTrue(StatusPanelUi.battery(ok(100, charge = BatteryCharge.FULL)).bolt)
        assertFalse(StatusPanelUi.battery(ok(60, charge = BatteryCharge.PLUGGED_NOT_CHARGING)).bolt)
    }

    @Test
    fun withoutValidDataNoPercentAndNoBolt() {
        val none = StatusPanelUi.battery(BatteryView.NONE)
        assertNull(none.percent)
        assertEquals(BatteryTint.NONE, none.tint)
        assertFalse(none.bolt)
        assertNull(none.action)
        assertEquals(StatusAction.USB_PERMISSION, StatusPanelUi.battery(BatteryView.NONE, permissionMissing = true).action)
        val stale = StatusPanelUi.battery(ok(40, charge = BatteryCharge.CHARGING).copy(presence = BatteryPresence.STALE))
        assertNull(stale.percent)
        assertFalse(stale.bolt)
    }

    @Test
    fun theStateInWordsIsForTestingAndTheScreenReader() {
        assertEquals("Quedan 3 h 20 min", es(StatusPanelUi.batteryText(ok(43, toEmpty = 200))))
        assertEquals("Cargando · llena en 2 h", es(StatusPanelUi.batteryText(ok(8, charge = BatteryCharge.CHARGING, toFull = 120))))
        assertEquals("Carga completa", es(StatusPanelUi.batteryText(ok(100, charge = BatteryCharge.FULL))))
        assertEquals("Agotada: enchufá el cargador", es(StatusPanelUi.batteryText(ok(2, BatteryLevel.CRITICAL, sleep = true))))
        assertEquals("Sin monitor de batería", es(StatusPanelUi.batteryText(BatteryView.NONE)))
        assertEquals("Falta permiso", es(StatusPanelUi.batteryText(BatteryView.NONE, permissionMissing = true)))
        assertEquals("3 h 20 min left", StatusPanelUi.batteryText(ok(43, toEmpty = 200)).inLanguage("en"))
    }

    @Test
    fun durations() {
        assertEquals("45 min", es(StatusPanelUi.duration(45)))
        assertEquals("2 h", es(StatusPanelUi.duration(120)))
        assertEquals("2 h 5 min", es(StatusPanelUi.duration(125)))
    }
}
