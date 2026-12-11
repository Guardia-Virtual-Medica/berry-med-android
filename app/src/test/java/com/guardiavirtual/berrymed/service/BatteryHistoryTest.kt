// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

import com.guardiavirtual.berrymed.protocol.BatteryReading
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BatteryHistoryTest {
    private val dir: File = Files.createTempDirectory("battery").toFile()
    private val min = 60_000L

    /** 11 dic 2026, 00:00 UTC. */
    private val day0 = LocalDate.of(2026, 12, 11).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun history() = BatteryHistory(dir, ZoneOffset.UTC)

    private fun view(
        soc: Int,
        charge: BatteryCharge = BatteryCharge.DISCHARGING,
        presence: BatteryPresence = BatteryPresence.OK,
    ) = BatteryView(
        presence,
        charge,
        BatteryLevel.NORMAL,
        soc.takeIf { presence == BatteryPresence.OK },
        null,
        null,
        false,
        BatteryReading(present = true, currentMa = -800, temperatureC = 24.5),
    )

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun aLineGoesAndComesBack() {
        val sample = BatterySample(day0, true, 56, BatteryCharge.CHARGING, 2700, 24.5, "charger_on")
        val line = BatteryHistoryFormat.line(sample)
        assertEquals("$day0,P,56,C,2700,24.5,charger_on", line)
        assertEquals(sample, BatteryHistoryFormat.parse(line))
        val absent = BatterySample(day0, false, null, BatteryCharge.PLUGGED_NOT_CHARGING)
        assertEquals(absent, BatteryHistoryFormat.parse(BatteryHistoryFormat.line(absent)))
    }

    @Test
    fun aBrokenLineIsSkipped() {
        assertNull(BatteryHistoryFormat.parse(""))
        assertNull(BatteryHistoryFormat.parse("1765411200000,P,5"))
        assertNull(BatteryHistoryFormat.parse("abc,P,56,C,,,"))
        assertNull(BatteryHistoryFormat.parse("1765411200000,X,56,C,,,"))
    }

    @Test
    fun oneSampleAMinuteAndEveryEventAtOnce() {
        val h = history()
        h.record(view(80), day0)
        h.record(view(80), day0 + 30_000)
        h.record(view(79), day0 + min)
        h.record(view(79, BatteryCharge.CHARGING), day0 + min + 5_000, BatteryUsage.EVENT_CHARGER_ON)
        val read = h.read(day0, day0 + 10 * min)
        assertEquals(listOf(day0, day0 + min, day0 + min + 5_000), read.map { it.atMs })
        assertEquals(BatteryUsage.EVENT_CHARGER_ON, read.last().event)
        assertEquals(-800, read.first().currentMa)
    }

    @Test
    fun withoutMonitorOrWithOldDataNothingIsWritten() {
        val h = history()
        h.record(BatteryView.NONE, day0)
        h.record(view(50, presence = BatteryPresence.STALE), day0 + min)
        h.record(view(50, presence = BatteryPresence.BUS_FAULT), day0 + 2 * min)
        assertTrue(h.read(day0, day0 + 10 * min).isEmpty())
        h.record(view(50, presence = BatteryPresence.ABSENT), day0 + 3 * min)
        val absent = h.read(day0, day0 + 10 * min).single()
        assertFalse(absent.present)
        assertNull(absent.soc)
    }

    @Test
    fun oneFilePerDayAndOnlySevenDaysAreKept() {
        val h = history()
        for (d in 0..9) h.record(view(50), day0 + d * 24 * 60 * min)
        val names = dir.list()!!.sorted()
        assertEquals(7, names.size)
        assertEquals("2026-12-14.csv", names.first())
        assertEquals("2026-12-20.csv", names.last())
        // Leer una semana cruza los días.
        assertEquals(7, h.read(day0, day0 + 10 * 24 * 60 * min).size)
    }
}
