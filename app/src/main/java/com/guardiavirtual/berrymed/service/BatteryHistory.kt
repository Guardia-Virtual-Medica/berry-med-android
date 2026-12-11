// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Una muestra del historial de la batería (plan 20, punto 6): el instante en
 * ms de época, si había pack, el porcentaje, la carga, la corriente, la
 * temperatura y, si la muestra la escribió un aviso del monitor, cuál.
 */
data class BatterySample(
    val atMs: Long,
    val present: Boolean,
    val soc: Int?,
    val charge: BatteryCharge,
    val currentMa: Int? = null,
    val temperatureC: Double? = null,
    val event: String? = null,
) {
    /** Con el cargador enchufado, cargue o no. */
    val plugged: Boolean get() = charge != BatteryCharge.DISCHARGING
}

/**
 * Una línea de texto por muestra, separada por comas, sin encabezado:
 * `instante,P|A,porcentaje,C|F|P|D,corriente,temperatura,aviso`. Un campo sin
 * dato va vacío. Sin Android, para probarlo solo.
 */
object BatteryHistoryFormat {
    fun line(s: BatterySample): String = listOf(
        s.atMs.toString(),
        if (s.present) "P" else "A",
        s.soc?.toString().orEmpty(),
        code(s.charge),
        s.currentMa?.toString().orEmpty(),
        s.temperatureC?.let { String.format(Locale.ROOT, "%.1f", it) }.orEmpty(),
        s.event.orEmpty(),
    ).joinToString(",")

    /** Una línea rota (cortada por un apagón, por ejemplo) da null y se saltea. */
    fun parse(line: String): BatterySample? {
        val f = line.trim().split(',')
        if (f.size < 7) return null
        val at = f[0].toLongOrNull() ?: return null
        val present = when (f[1]) {
            "P" -> true
            "A" -> false
            else -> return null
        }
        val charge = when (f[3]) {
            "C" -> BatteryCharge.CHARGING
            "F" -> BatteryCharge.FULL
            "P" -> BatteryCharge.PLUGGED_NOT_CHARGING
            "D" -> BatteryCharge.DISCHARGING
            else -> return null
        }
        return BatterySample(
            atMs = at,
            present = present,
            soc = f[2].toIntOrNull()?.takeIf { it in 0..100 },
            charge = charge,
            currentMa = f[4].toIntOrNull(),
            temperatureC = f[5].toDoubleOrNull(),
            event = f[6].takeIf { it.isNotBlank() },
        )
    }

    private fun code(c: BatteryCharge): String = when (c) {
        BatteryCharge.CHARGING -> "C"
        BatteryCharge.FULL -> "F"
        BatteryCharge.PLUGGED_NOT_CHARGING -> "P"
        BatteryCharge.DISCHARGING -> "D"
    }
}

/**
 * El historial de la batería, sólo en la tablet: un archivo por día en
 * [dir] (`2026-12-11.csv`), con una muestra por minuto y una más con cada
 * aviso del monitor (enchufar, sacar el pack, carga completa, agotada). Se
 * guardan [KEEP_DAYS] días; una semana son unas 10 000 líneas, menos de 1 MB.
 * Lo escribe el hilo del monitor ([com.guardiavirtual.berrymed.usb.BatteryLink])
 * y lo lee Uso de batería, desde otro hilo: todo bajo el mismo lock.
 */
class BatteryHistory(
    private val dir: File,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val log: (String) -> Unit = {},
) {
    private var lastAtMs = 0L
    private var lastDay: LocalDate? = null

    /**
     * Anota la batería como se ve ahora, si toca: con un aviso siempre; si no,
     * una vez por minuto. Sin monitor, o con datos viejos o sin poder leerlos,
     * no anota nada: eso es un hueco en el gráfico.
     */
    @Synchronized
    fun record(view: BatteryView, atMs: Long, event: String? = null) {
        val present = when (view.presence) {
            BatteryPresence.OK -> true
            BatteryPresence.ABSENT -> false
            else -> return
        }
        if (event == null && atMs - lastAtMs < MIN_STEP_MS) return
        val sample = BatterySample(
            atMs = atMs,
            present = present,
            soc = view.soc.takeIf { present },
            charge = view.charge,
            currentMa = view.reading?.currentMa,
            temperatureC = view.reading?.temperatureC,
            event = event,
        )
        val day = dayOf(atMs)
        if (day != lastDay) {
            lastDay = day
            prune(day)
        }
        try {
            dir.mkdirs()
            File(dir, fileName(day)).appendText(BatteryHistoryFormat.line(sample) + "\n")
            lastAtMs = atMs
        } catch (error: IOException) {
            log("[BATERIA] No se pudo guardar el historial: $error")
        }
    }

    /** Las muestras entre [fromMs] y [toMs], en orden. */
    @Synchronized
    fun read(fromMs: Long, toMs: Long): List<BatterySample> {
        val samples = ArrayList<BatterySample>()
        var day = dayOf(fromMs)
        val last = dayOf(toMs)
        while (!day.isAfter(last)) {
            val file = File(dir, fileName(day))
            if (file.exists()) {
                try {
                    file.forEachLine { line ->
                        BatteryHistoryFormat.parse(line)?.takeIf { it.atMs in fromMs..toMs }?.let(samples::add)
                    }
                } catch (error: IOException) {
                    log("[BATERIA] No se pudo leer el historial de $day: $error")
                }
            }
            day = day.plusDays(1)
        }
        samples.sortBy { it.atMs }
        return samples
    }

    /** Borra los días de antes de los últimos [KEEP_DAYS] (hoy incluido). */
    @Synchronized
    fun prune(today: LocalDate = dayOf(System.currentTimeMillis())) {
        val oldest = today.minusDays(KEEP_DAYS - 1L)
        dir.listFiles()?.forEach { file ->
            val day = dayOfFile(file.name) ?: return@forEach
            if (day.isBefore(oldest) && !file.delete()) log("[BATERIA] No se pudo borrar ${file.name}")
        }
    }

    private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    companion object {
        const val KEEP_DAYS = 7

        /** Una por minuto: un poco menos, porque la consulta de 60 s no llega siempre a los 60 s justos. */
        const val MIN_STEP_MS = 55_000L

        fun fileName(day: LocalDate): String = "$day.csv"

        fun dayOfFile(name: String): LocalDate? =
            if (name.endsWith(".csv")) runCatching { LocalDate.parse(name.removeSuffix(".csv")) }.getOrNull() else null
    }
}
