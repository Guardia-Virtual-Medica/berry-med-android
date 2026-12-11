// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.protocol

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * El monitor de la batería del maletín (plan 20): un ESP32-C3 en el bus SMBus
 * del pack, por USB. Manda una línea por mensaje: el número de `whois`, la
 * respuesta a `status` (un JSON con todo) o un aviso espontáneo (un JSON con
 * `event`). Un aviso puede llegar entre un `status` y su respuesta, así que la
 * respuesta se reconoce por la forma y no por el orden. La especificación es el
 * PDF del electrónico (segunda versión, 11 dic 2026). Sin Android.
 */
object BatteryProtocol {
    fun classify(raw: String): BatteryLine {
        val line = raw.trim()
        if (line.isEmpty()) return BatteryLine.Other(line)
        // Los ESP32-C3 del maletín responden `whois` cada uno con su número: el monitor y cualquier otro.
        WhoisId.parse(line)?.let { return BatteryLine.Whois(it) }
        if (!line.startsWith("{")) return BatteryLine.Other(line)
        val obj = try {
            JsonParser.parseString(line).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return BatteryLine.Other(line)
        val event = obj.str("event")
        if (event != null) return BatteryLine.Event(parseEvent(event, obj))
        if (!obj.has("battery_present")) return BatteryLine.Other(line)
        return BatteryLine.Status(parseStatus(obj))
    }

    private fun parseEvent(name: String, obj: JsonObject): BatteryEvent = when (name) {
        "boot" -> BatteryEvent.Boot(obj.bool("battery_present"), obj.bool("charger_plugged"))
        "charger" -> obj.bool("charger_plugged")?.let(BatteryEvent::Charger) ?: BatteryEvent.Other(name)
        "battery" -> obj.bool("battery_present")?.let(BatteryEvent::Battery) ?: BatteryEvent.Other(name)
        "sleep" -> BatteryEvent.Sleep(obj.int("soc_pct"))
        "charge_complete" -> BatteryEvent.ChargeComplete(obj.int("soc_pct"))
        else -> BatteryEvent.Other(name)
    }

    private fun parseStatus(obj: JsonObject): BatteryReading {
        val regs = obj.objOrNull("regs")
        val status = regs?.objOrNull("BatteryStatus")?.objOrNull("flags")
        val mode = regs?.objOrNull("BatteryMode")?.objOrNull("flags")
        val alarm = obj.objOrNull("bcast")?.objOrNull("AlarmWarning_broadcast")?.objOrNull("flags")
        fun flag(name: String) = status?.bool(name) == true || alarm?.bool(name) == true
        fun reg(name: String) = regs?.objOrNull(name)
        val bcast = obj.objOrNull("bcast")
        // Lo que la batería le pide al cargador: el registro si se leyó, si no lo que difundió por el bus.
        fun charging(name: String) = reg(name)?.int("value") ?: bcast?.objOrNull("${name}_broadcast")?.int("value")
        val cells = listOf("CellVoltage1", "CellVoltage2", "CellVoltage3", "CellVoltage4").mapNotNull { reg(it)?.int("value") }
        return BatteryReading(
            tsMs = obj.long("ts_ms"),
            present = obj.bool("battery_present") == true,
            chargerPlugged = obj.bool("charger_plugged") == true,
            source = obj.str("source"),
            lowBattery = obj.bool("low_battery"),
            busOk = obj.bool("bus_ok"),
            busStuck = obj.bool("sda_stuck_low") == true || obj.bool("scl_stuck_low") == true,
            soc = reg("RelativeStateOfCharge")?.int("value"),
            voltageMv = reg("Voltage")?.int("value"),
            voltageAgeMs = reg("Voltage")?.long("age_ms"),
            currentMa = reg("Current")?.int("value"),
            averageCurrentMa = reg("AverageCurrent")?.int("value"),
            temperatureC = reg("Temperature")?.double("value"),
            minutesToEmpty = reg("AverageTimeToEmpty")?.int("value") ?: reg("RunTimeToEmpty")?.int("value"),
            minutesToFull = reg("AverageTimeToFull")?.int("value"),
            fullyCharged = status?.bool("FULLY_CHARGED") == true,
            dischargeAlarm = flag("TERMINATE_DISCHARGE_ALARM") || flag("FULLY_DISCHARGED"),
            capacityAlarm = flag("REMAINING_CAPACITY_ALARM"),
            capacityIn10mWh = mode?.bool("CAPACITY_MODE") == true,
            remainingCapacity = reg("RemainingCapacity")?.int("value"),
            fullChargeCapacity = reg("FullChargeCapacity")?.int("value"),
            designCapacity = reg("DesignCapacity")?.int("value"),
            cycleCount = reg("CycleCount")?.int("value"),
            deviceName = reg("DeviceName")?.str("value"),
            manufacturer = reg("ManufacturerName")?.str("value"),
            manufactureDate = reg("ManufacturerDate")?.str("value"),
            cellsMv = cells,
            chargingVoltageMv = charging("ChargingVoltage"),
            chargingCurrentMa = charging("ChargingCurrent"),
            stats = obj.objOrNull("stats")?.entrySet()
                ?.mapNotNull { (name, v) -> v.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.let { name to it.asLong } }
                ?.toMap()
                .orEmpty(),
        )
    }

    private fun JsonObject.value(name: String): JsonElement? = get(name)?.takeUnless { it.isJsonNull }

    private fun JsonObject.objOrNull(name: String): JsonObject? = value(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.str(name: String): String? =
        value(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.bool(name: String): Boolean? =
        value(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

    private fun JsonObject.double(name: String): Double? =
        value(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.long(name: String): Long? = double(name)?.toLong()

    private fun JsonObject.int(name: String): Int? = double(name)?.toInt()
}

/** Una línea del monitor, ya clasificada. */
sealed interface BatteryLine {
    /** La respuesta a `whois`: el monitor ([WhoisId.isBatteryMonitor]) u otro equipo del maletín. */
    data class Whois(val id: WhoisId) : BatteryLine

    /** La respuesta a `status`. */
    data class Status(val reading: BatteryReading) : BatteryLine

    /** Un aviso espontáneo o la confirmación de un comando. */
    data class Event(val event: BatteryEvent) : BatteryLine

    /** Cualquier otra cosa: basura, una línea cortada, otro número. Se ignora. */
    data class Other(val text: String) : BatteryLine
}

/** Los avisos de la sección 4 de la especificación que le importan a la app. */
sealed interface BatteryEvent {
    /** La placa arrancó: lo que se sabía de antes ya no vale. */
    data class Boot(val batteryPresent: Boolean?, val chargerPlugged: Boolean?) : BatteryEvent

    /** Cambió el cargador (filtrado 300 ms en el equipo). */
    data class Charger(val plugged: Boolean) : BatteryEvent

    /** Se puso o se sacó el pack (filtrado 1 s en el equipo). */
    data class Battery(val present: Boolean) : BatteryEvent

    /** La carga llegó a ≤ 2 % descargando. Una vez; el equipo no se apaga. */
    data class Sleep(val soc: Int?) : BatteryEvent

    /** Terminó de cargar. Una vez por enchufada. */
    data class ChargeComplete(val soc: Int?) : BatteryEvent

    /** `refresh`, `active_with_charger`, `error`, `help`, `deep_sleep` o uno nuevo: no cambian nada. */
    data class Other(val name: String) : BatteryEvent
}

/**
 * Lo que la app usa de la respuesta a `status`. Sin batería todo lo del pack
 * viene en null. Las capacidades van en mAh, o en 10 mWh si [capacityIn10mWh].
 */
data class BatteryReading(
    val tsMs: Long? = null,
    val present: Boolean = false,
    val chargerPlugged: Boolean = false,
    /** "active" (lee el equipo) o "sniff" (sólo escucha); null sin batería. */
    val source: String? = null,
    /** La batería baja del equipo: ≤ 15 %, tensión baja o alarma (fijo en el firmware). */
    val lowBattery: Boolean? = null,
    val busOk: Boolean? = null,
    /** SDA o SCL trabada en bajo más de 2 s. */
    val busStuck: Boolean = false,
    /** RelativeStateOfCharge: el «porcentaje de batería». */
    val soc: Int? = null,
    val voltageMv: Int? = null,
    val voltageAgeMs: Long? = null,
    /** Con signo: positiva cargando, negativa descargando. */
    val currentMa: Int? = null,
    val averageCurrentMa: Int? = null,
    val temperatureC: Double? = null,
    val minutesToEmpty: Int? = null,
    val minutesToFull: Int? = null,
    val fullyCharged: Boolean = false,
    /** TERMINATE_DISCHARGE_ALARM o FULLY_DISCHARGED: la batería pide dejar de usarla. */
    val dischargeAlarm: Boolean = false,
    /** REMAINING_CAPACITY_ALARM: la capacidad bajó del umbral de la propia batería. */
    val capacityAlarm: Boolean = false,
    val capacityIn10mWh: Boolean = false,
    val remainingCapacity: Int? = null,
    val fullChargeCapacity: Int? = null,
    val designCapacity: Int? = null,
    val cycleCount: Int? = null,
    val deviceName: String? = null,
    val manufacturer: String? = null,
    val manufactureDate: String? = null,
    /** Las tensiones de celda informadas (hasta 4), sin las null. */
    val cellsMv: List<Int> = emptyList(),
    /** ChargingVoltage: la tensión que la batería le pide al cargador. */
    val chargingVoltageMv: Int? = null,
    /** ChargingCurrent: la corriente que la batería le pide al cargador; 0 es «no cargar». */
    val chargingCurrentMa: Int? = null,
    /** Los contadores de diagnóstico del bus (`stats`), en el orden del equipo, sin los null. */
    val stats: Map<String, Long> = emptyMap(),
)
