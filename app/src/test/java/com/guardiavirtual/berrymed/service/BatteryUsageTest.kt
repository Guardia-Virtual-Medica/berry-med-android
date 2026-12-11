// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BatteryUsageTest {
    private val min = 60_000L

    private fun d(atMin: Long, soc: Int) = BatterySample(atMin * min, true, soc, BatteryCharge.DISCHARGING)

    private fun c(atMin: Long, soc: Int, charge: BatteryCharge = BatteryCharge.CHARGING, event: String? = null) =
        BatterySample(atMin * min, true, soc, charge, event = event)

    @Test
    fun theLineIsCutAtEveryGapAndWithoutTheBattery() {
        val samples = listOf(
            d(0, 50), d(1, 50), d(2, 49),
            // 10 minutos sin muestras: la tablet estaba apagada.
            d(12, 47), d(13, 47),
            BatterySample(14 * min, false, null, BatteryCharge.DISCHARGING),
            d(15, 46),
        )
        val segments = BatteryUsage.segments(samples)
        assertEquals(listOf(3, 2, 1), segments.map { it.size })
    }

    @Test
    fun chargeSpansJoinWhileItStaysPlugged() {
        val samples = listOf(d(0, 20), c(1, 20), c(2, 22), c(3, 24), d(4, 24))
        assertEquals(listOf(ChargeSpan(1 * min, 4 * min)), BatteryUsage.chargeSpans(samples))
    }

    @Test
    fun totalsSplitBatteryPluggedAndNoData() {
        // 0-60 min con batería, 60-90 enchufado, y después nada hasta las 2 h.
        val samples = (0L until 60L).map { d(it, 80) } + (60L until 90L).map { c(it, 80) }
        val totals = BatteryUsage.totals(samples, 0, 120 * min)
        assertEquals(60 * min, totals.batteryMs)
        assertEquals(30 * min, totals.chargingMs)
        assertEquals(30 * min, totals.noDataMs)
    }

    @Test
    fun lastFullChargeIsWhenItBecameFull() {
        val samples = listOf(c(0, 98), c(1, 99), c(2, 100, BatteryCharge.FULL), c(3, 100, BatteryCharge.FULL), d(4, 100))
        assertEquals(2 * min, BatteryUsage.lastFullAt(samples))
        assertNull(BatteryUsage.lastFullAt(listOf(d(0, 50), d(1, 49))))
    }

    @Test
    fun useSinceUnpluggedSkipsTheGaps() {
        val samples = listOf(c(0, 100, BatteryCharge.FULL)) +
            (1L..30L).map { d(it, 99) } +
            // Hueco de 20 minutos: no cuenta como uso.
            (51L..60L).map { d(it, 95) }
        assertEquals((30 + 10) * min, BatteryUsage.useSinceCharge(samples, 61 * min))
        // Enchufado ahora: no hay «desde que se desenchufó».
        assertNull(BatteryUsage.useSinceCharge(samples + c(61, 95), 62 * min))
        // Nunca se enchufó en el historial.
        assertNull(BatteryUsage.useSinceCharge(listOf(d(0, 50)), min))
    }

    @Test
    fun eventsComeFromTheHistoryNewestFirst() {
        val samples = listOf(
            d(0, 27), d(1, 25),
            d(2, 11), d(3, 10),
            c(4, 10, event = BatteryUsage.EVENT_CHARGER_ON),
            c(5, 100, BatteryCharge.FULL, BatteryUsage.EVENT_FULL),
            d(6, 100),
            BatterySample(7 * min, false, null, BatteryCharge.DISCHARGING),
            d(8, 3),
            BatterySample(9 * min, true, 2, BatteryCharge.DISCHARGING, event = BatteryUsage.EVENT_SLEEP),
        )
        assertEquals(
            listOf(
                UsageEventKind.EMPTY,
                UsageEventKind.BATTERY_IN,
                UsageEventKind.BATTERY_OUT,
                UsageEventKind.CHARGER_OFF,
                UsageEventKind.FULL,
                UsageEventKind.CHARGER_ON,
                UsageEventKind.BELOW_CRITICAL,
                UsageEventKind.BELOW_LOW,
            ),
            BatteryUsage.events(samples).map { it.kind },
        )
        assertEquals(2, BatteryUsage.events(samples, limit = 2).size)
    }
}
