// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.protocol

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class BatteryProtocolTest {
    /** La respuesta real de la sección 10.1 de la especificación, en una línea y con los registros que usa la app. */
    private val present = """{"ts_ms":36276,"battery_present":true,"charger_plugged":false,"refresh_ms":2000,""" +
        """"active_with_charger":false,"source":"active","low_battery":false,"bus_ok":true,"sda_stuck_low":false,""" +
        """"scl_stuck_low":false,"stats":{"sniff_ok":21,"sniff_err":1},"sniff_other_detail":[],"sniff_other_lost":21,""" +
        """"regs":{"Temperature":{"cmd":"0x08","raw":2909,"hex":"0x0B5D","value":17.75,"unit":"C","age_ms":166,"src":"active"},""" +
        """"Voltage":{"cmd":"0x09","raw":14786,"hex":"0x39C2","value":14786,"unit":"mV","age_ms":136,"src":"active"},""" +
        """"Current":{"cmd":"0x0A","raw":0,"hex":"0x0000","value":0,"unit":"mA","age_ms":106,"src":"active"},""" +
        """"AverageCurrent":{"cmd":"0x0B","raw":1062,"hex":"0x0426","value":1062,"unit":"mA","age_ms":76,"src":"active"},""" +
        """"RelativeStateOfCharge":{"cmd":"0x0D","raw":43,"hex":"0x002B","value":43,"unit":"%","age_ms":16,"src":"active"},""" +
        """"FullChargeCapacity":{"cmd":"0x10","raw":6758,"hex":"0x1A66","value":6758,"unit":"mAh","age_ms":13926,"src":"active"},""" +
        """"RunTimeToEmpty":{"cmd":"0x11","raw":65535,"hex":"0xFFFF","value":null,"unit":"min","age_ms":1896,"src":"active"},""" +
        """"AverageTimeToFull":{"cmd":"0x13","raw":246,"hex":"0x00F6","value":246,"unit":"min","age_ms":1836,"src":"active"},""" +
        """"BatteryStatus":{"cmd":"0x16","raw":128,"hex":"0x0080","flags":{"OVER_CHARGED_ALARM":false,""" +
        """"TERMINATE_CHARGE_ALARM":false,"OVER_TEMP_ALARM":false,"TERMINATE_DISCHARGE_ALARM":false,""" +
        """"REMAINING_CAPACITY_ALARM":false,"REMAINING_TIME_ALARM":false,"INITIALIZED":true,"DISCHARGING":false,""" +
        """"FULLY_CHARGED":false,"FULLY_DISCHARGED":false,"error_code":0},"age_ms":1746,"src":"active"},""" +
        """"CycleCount":{"cmd":"0x17","raw":1,"hex":"0x0001","value":1,"unit":"cycles","age_ms":13716,"src":"active"},""" +
        """"ManufacturerDate":{"cmd":"0x1B","raw":23826,"hex":"0x5D12","value":"2026-08-18","age_ms":13596,"src":"active"},""" +
        """"DeviceName":{"cmd":"0x21","value":"NH2054HD34","len":10,"age_ms":13506,"src":"active"},""" +
        """"CellVoltage1":{"cmd":"0x3F","raw":3699,"hex":"0x0E73","value":3699,"unit":"mV","age_ms":1416,"src":"active"},""" +
        """"CellVoltage2":null,"CellVoltage3":null,""" +
        """"CellVoltage4":{"cmd":"0x3C","raw":3695,"hex":"0x0E6F","value":3695,"unit":"mV","age_ms":1326,"src":"active"}},""" +
        """"bcast":{"ChargingCurrent_broadcast":{"cmd":"0xC0","raw":3000,"value":3000,"unit":"mA","age_ms":15129,"src":"bcast"},""" +
        """"AlarmWarning_broadcast":null},"regs_present":36,"regs_total":36,"complete":true}"""

    /** La sección 10.2: sin batería, con el cargador enchufado. */
    private val absent = """{"ts_ms":10365,"battery_present":false,"charger_plugged":true,"refresh_ms":2000,""" +
        """"active_with_charger":true,"source":null,"low_battery":null,"bus_ok":null,"sda_stuck_low":null,""" +
        """"scl_stuck_low":null,"stats":{"sniff_ok":null},"sniff_other_detail":null,""" +
        """"regs":{"RemainingCapacityAlarm":null,"CellVoltage4":null},""" +
        """"bcast":{"ChargingCurrent_broadcast":null,"ChargingVoltage_broadcast":null,"AlarmWarning_broadcast":null},""" +
        """"regs_present":null,"regs_total":36,"complete":null}"""

    private fun status(line: String): BatteryReading = (BatteryProtocol.classify(line) as BatteryLine.Status).reading

    private fun event(line: String): BatteryEvent = (BatteryProtocol.classify(line) as BatteryLine.Event).event

    @Test
    fun readsTheRealResponseOfTheSpecification() {
        val r = status(present)
        assertTrue(r.present)
        assertFalse(r.chargerPlugged)
        assertEquals(43, r.soc)
        assertEquals(14786, r.voltageMv)
        assertEquals(136L, r.voltageAgeMs)
        assertEquals(0, r.currentMa)
        assertEquals(17.75, r.temperatureC!!, 0.001)
        assertEquals(246, r.minutesToFull)
        // RunTimeToEmpty viene en null (65535: no está descargando) y no hay AverageTimeToEmpty.
        assertNull(r.minutesToEmpty)
        assertEquals(6758, r.fullChargeCapacity)
        assertEquals(1, r.cycleCount)
        assertEquals("NH2054HD34", r.deviceName)
        assertEquals("2026-08-18", r.manufactureDate)
        // Las celdas en null no son un error: son las que el pack no informa.
        assertEquals(listOf(3699, 3695), r.cellsMv)
        assertFalse(r.fullyCharged)
        assertFalse(r.dischargeAlarm)
        assertEquals(true, r.busOk)
        assertFalse(r.busStuck)
        assertEquals("active", r.source)
        // Sin el registro ChargingCurrent, vale lo que la batería difundió al cargador.
        assertEquals(3000, r.chargingCurrentMa)
        assertNull(r.chargingVoltageMv)
        assertEquals(mapOf("sniff_ok" to 21L, "sniff_err" to 1L), r.stats)
    }

    @Test
    fun theChargingRegisterWinsOverTheBroadcast() {
        val read = present.replace(
            """"CycleCount":""",
            """"ChargingCurrent":{"cmd":"0x14","value":2500,"unit":"mA"},"ChargingVoltage":{"cmd":"0x15","value":16800,"unit":"mV"},"CycleCount":""",
        )
        assertEquals(2500, status(read).chargingCurrentMa)
        assertEquals(16800, status(read).chargingVoltageMv)
    }

    @Test
    fun withoutBatteryEverythingOfThePackIsNullButTheCharger() {
        val r = status(absent)
        assertFalse(r.present)
        assertTrue(r.chargerPlugged)
        assertNull(r.soc)
        assertNull(r.busOk)
        assertNull(r.lowBattery)
        assertEquals(emptyList<Int>(), r.cellsMv)
        assertNull(r.chargingCurrentMa)
        assertEquals(emptyMap(), r.stats)
    }

    @Test
    fun theAlarmsOfTheBatteryAndItsBroadcastCount() {
        val dying = present
            .replace(""""TERMINATE_DISCHARGE_ALARM":false""", """"TERMINATE_DISCHARGE_ALARM":true""")
        assertTrue(status(dying).dischargeAlarm)
        val broadcast = present.replace(
            """"AlarmWarning_broadcast":null""",
            """"AlarmWarning_broadcast":{"cmd":"0xC2","raw":512,"flags":{"REMAINING_CAPACITY_ALARM":true},"age_ms":5,"src":"bcast"}""",
        )
        assertTrue(status(broadcast).capacityAlarm)
        assertFalse(status(broadcast).dischargeAlarm)
    }

    @Test
    fun eachSpontaneousEventOfSectionFourIsAnEventNeverAResponse() {
        assertEquals(
            BatteryEvent.Boot(batteryPresent = true, chargerPlugged = false),
            event("""{"event":"boot","fw":"smbus_monitor","battery_present":true,"charger_plugged":false}"""),
        )
        assertEquals(BatteryEvent.Charger(true), event("""{"event":"charger","charger_plugged":true}"""))
        assertEquals(BatteryEvent.Battery(false), event("""{"event":"battery","battery_present":false}"""))
        assertEquals(BatteryEvent.Sleep(2), event("""{"event":"sleep","reason":"soc_low","soc_pct":2}"""))
        assertEquals(BatteryEvent.ChargeComplete(100), event("""{"event":"charge_complete","soc_pct":100}"""))
        assertEquals(BatteryEvent.ChargeComplete(null), event("""{"event":"charge_complete","soc_pct":null}"""))
        assertEquals(BatteryEvent.Other("refresh"), event("""{"event":"refresh","refresh_ms":1000}"""))
        // Un aviso sin el dato que tiene que traer no cambia nada.
        assertEquals(BatteryEvent.Other("charger"), event("""{"event":"charger"}"""))
    }

    @Test
    fun whoisIsTenDigitsAndOnlyTheMonitorIsTheMonitor() {
        assertEquals(BatteryLine.Whois(WhoisId("9342010100")), BatteryProtocol.classify("9342010100\r"))
        assertEquals(BatteryLine.Whois(WhoisId("9342010100")), BatteryProtocol.classify("  9342010100  "))
        assertTrue(WhoisId("9342010100").isBatteryMonitor)
        // Otra versión del firmware del mismo monitor sigue siendo el monitor.
        assertTrue(WhoisId.parse("9342010200")!!.isBatteryMonitor)
        assertTrue(BatteryProtocol.classify("12") is BatteryLine.Other)
        assertTrue(BatteryProtocol.classify("93420101000") is BatteryLine.Other)
    }

    @Test
    fun theOtherEsp32OfTheSuitcaseAreNotTheMonitor() {
        // Los números que pasó el electrónico (11 dic 2026).
        val bblove = WhoisId.parse("0417010100")!!
        val viproud = WhoisId.parse("0416010000")!!
        val femmto = WhoisId.parse("0141011300")!!
        val berry = WhoisId.parse("0100000400")!!
        listOf(bblove, viproud, femmto, berry).forEach { assertFalse(it.isBatteryMonitor, it.digits) }
        assertTrue(bblove.isThermometer)
        assertTrue(viproud.isThermometer)
        assertFalse(femmto.isThermometer)
        assertFalse(berry.isThermometer)
        assertFalse(WhoisId("9342010100").isThermometer)
        assertEquals("13", femmto.firmware)
    }

    @Test
    fun garbageACutLineAndOtherJsonAreIgnored() {
        assertTrue(BatteryProtocol.classify("") is BatteryLine.Other)
        assertTrue(BatteryProtocol.classify("ets Jun  8 2016 00:22:57") is BatteryLine.Other)
        assertTrue(BatteryProtocol.classify(present.take(300)) is BatteryLine.Other)
        assertTrue(BatteryProtocol.classify("""{"valor_temperatura_ir":36.5,"unit":"C"}""") is BatteryLine.Other)
        assertTrue(BatteryProtocol.classify("[1,2,3]") is BatteryLine.Other)
    }
}
