// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.service

/** Un evento de la lista de Uso de batería, sacado del historial (no se guarda aparte). */
enum class UsageEventKind { CHARGER_ON, CHARGER_OFF, FULL, BATTERY_OUT, BATTERY_IN, BELOW_LOW, BELOW_CRITICAL, EMPTY }

data class UsageEvent(val atMs: Long, val kind: UsageEventKind)

/** Cuánto tiempo hubo con batería, cargando (enchufado) y sin datos en una ventana. */
data class UsageTotals(val batteryMs: Long, val chargingMs: Long, val noDataMs: Long)

/** Un tramo [fromMs, toMs) con el cargador enchufado: el fondo verde del gráfico. */
data class ChargeSpan(val fromMs: Long, val toMs: Long)

/**
 * Lo que muestra Uso de batería a partir del historial (plan 20, punto 7).
 * Funciones puras sobre las muestras en orden.
 *
 * Una muestra vale desde su instante hasta la siguiente, si llega antes de
 * [GAP_MS]; si no, hay un hueco (la tablet apagada, o sin monitor) y la
 * muestra vale sólo [SAMPLE_MS]. Las líneas del gráfico no cruzan un hueco.
 */
object BatteryUsage {
    /** Más de 3 minutos sin muestras es un hueco. */
    const val GAP_MS = 3L * 60_000L

    /** Lo que vale una muestra sola: el paso de las muestras. */
    const val SAMPLE_MS = 60_000L

    /** Hasta cuándo vale la muestra [i]: la siguiente, o [SAMPLE_MS] si hay hueco o es la última. */
    private fun endOf(samples: List<BatterySample>, i: Int): Long {
        val at = samples[i].atMs
        val next = samples.getOrNull(i + 1)?.atMs
        return if (next != null && next - at <= GAP_MS) next else at + SAMPLE_MS
    }

    /** Los tramos de la línea del gráfico: con pack y porcentaje, cortados en cada hueco. */
    fun segments(samples: List<BatterySample>): List<List<BatterySample>> {
        val out = ArrayList<List<BatterySample>>()
        var current = ArrayList<BatterySample>()
        var previous: BatterySample? = null
        for (s in samples) {
            val joins = previous != null && s.atMs - previous.atMs <= GAP_MS
            if (!joins && current.isNotEmpty()) {
                out.add(current)
                current = ArrayList()
            }
            if (s.present && s.soc != null) {
                current.add(s)
            } else if (current.isNotEmpty()) {
                out.add(current)
                current = ArrayList()
            }
            previous = s
        }
        if (current.isNotEmpty()) out.add(current)
        return out
    }

    /** Los tramos con el cargador enchufado, unidos si se tocan. */
    fun chargeSpans(samples: List<BatterySample>): List<ChargeSpan> {
        val out = ArrayList<ChargeSpan>()
        samples.indices.forEach { i ->
            if (!samples[i].plugged) return@forEach
            val from = samples[i].atMs
            val to = endOf(samples, i)
            val last = out.lastOrNull()
            if (last != null && last.toMs >= from) out[out.size - 1] = last.copy(toMs = maxOf(last.toMs, to)) else out.add(ChargeSpan(from, to))
        }
        return out
    }

    /** Con batería (sin cargador), enchufado y sin datos entre [fromMs] y [toMs]. Sin pack cuenta como sin datos. */
    fun totals(samples: List<BatterySample>, fromMs: Long, toMs: Long): UsageTotals {
        var battery = 0L
        var charging = 0L
        samples.indices.forEach { i ->
            val s = samples[i]
            val from = maxOf(s.atMs, fromMs)
            val to = minOf(endOf(samples, i), toMs)
            if (to <= from || !s.present) return@forEach
            if (s.plugged) charging += to - from else battery += to - from
        }
        val total = (toMs - fromMs).coerceAtLeast(0L)
        return UsageTotals(battery, charging, (total - battery - charging).coerceAtLeast(0L))
    }

    /** Cuándo terminó la última carga completa: la primera muestra llena después de una que no lo estaba. */
    fun lastFullAt(samples: List<BatterySample>): Long? {
        var found: Long? = null
        samples.forEachIndexed { i, s ->
            val full = s.charge == BatteryCharge.FULL || s.event == EVENT_FULL
            val wasFull = i > 0 && samples[i - 1].charge == BatteryCharge.FULL
            if (full && !wasFull) found = s.atMs
        }
        return found
    }

    /**
     * El uso con batería desde que se desenchufó por última vez, sin contar
     * los huecos. Null si ahora está enchufado o si en el historial nunca se
     * enchufó.
     */
    fun useSinceCharge(samples: List<BatterySample>, nowMs: Long): Long? {
        val last = samples.lastOrNull() ?: return null
        if (last.plugged) return null
        val unplugged = samples.indexOfLast { it.plugged }
        if (unplugged < 0) return null
        var used = 0L
        for (i in unplugged + 1 until samples.size) {
            val s = samples[i]
            if (!s.present || s.plugged) continue
            used += minOf(endOf(samples, i), nowMs) - s.atMs
        }
        return used.coerceAtLeast(0L)
    }

    /** Los últimos [limit] eventos, del más nuevo al más viejo. */
    fun events(samples: List<BatterySample>, limit: Int = 20): List<UsageEvent> {
        val out = ArrayList<UsageEvent>()
        samples.forEachIndexed { i, b ->
            if (b.event == EVENT_SLEEP) out.add(UsageEvent(b.atMs, UsageEventKind.EMPTY))
            val a = samples.getOrNull(i - 1) ?: return@forEachIndexed
            if (a.present && !b.present) out.add(UsageEvent(b.atMs, UsageEventKind.BATTERY_OUT))
            if (!a.present && b.present) out.add(UsageEvent(b.atMs, UsageEventKind.BATTERY_IN))
            if (!a.plugged && b.plugged) out.add(UsageEvent(b.atMs, UsageEventKind.CHARGER_ON))
            if (a.plugged && !b.plugged) out.add(UsageEvent(b.atMs, UsageEventKind.CHARGER_OFF))
            if (a.charge != BatteryCharge.FULL && b.charge == BatteryCharge.FULL) out.add(UsageEvent(b.atMs, UsageEventKind.FULL))
            val from = a.soc
            val to = b.soc
            if (from != null && to != null && !b.plugged) {
                when {
                    from > LevelTracker.CRITICAL_ENTER && to <= LevelTracker.CRITICAL_ENTER ->
                        out.add(UsageEvent(b.atMs, UsageEventKind.BELOW_CRITICAL))
                    from > LevelTracker.LOW_ENTER && to <= LevelTracker.LOW_ENTER ->
                        out.add(UsageEvent(b.atMs, UsageEventKind.BELOW_LOW))
                }
            }
        }
        return out.asReversed().take(limit)
    }

    /** Los avisos del monitor que se anotan en el historial. */
    const val EVENT_CHARGER_ON = "charger_on"
    const val EVENT_CHARGER_OFF = "charger_off"
    const val EVENT_BATTERY_IN = "battery_in"
    const val EVENT_BATTERY_OUT = "battery_out"
    const val EVENT_FULL = "full"
    const val EVENT_SLEEP = "sleep"
}
