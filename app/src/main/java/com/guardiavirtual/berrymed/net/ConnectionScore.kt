// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.net

import kotlin.math.roundToInt

/** Cada cosa que mide «Probar conexión». */
enum class Metric { WIFI, LATENCY, JITTER, LOSS, DOWNLOAD, UPLOAD }

/** El semáforo de cada medición: alcanza para una videollamada en HD, justo, o no alcanza. */
enum class Grade { GOOD, FAIR, BAD }

/** El resultado entero: verde de 70 a 100, amarillo de 40 a 69, rojo de 1 a 39. */
enum class Quality { STABLE, MEDIUM, BAD }

/** Lo que midió la prueba; null es que no se pudo medir. */
data class Measures(
    /** La señal del Wi-Fi en dBm. */
    val rssi: Int?,
    /** La velocidad del enlace con el router, en Mbps. */
    val linkMbps: Int?,
    /** La demora típica (mediana) de un pedido a ONDOCTOR365, en ms. */
    val latencyMs: Double?,
    /** Cuánto varía la demora de un pedido al siguiente, en ms. */
    val jitterMs: Double?,
    /** Los pedidos que no volvieron, en %. */
    val lossPct: Double,
    val downMbps: Double?,
    val upMbps: Double?,
    /** Si algún pedido llegó a ONDOCTOR365: sin eso no hay internet. */
    val reached: Boolean,
)

data class MetricResult(val metric: Metric, val grade: Grade)

data class ConnectionResult(
    val score: Int,
    val quality: Quality,
    val metrics: List<MetricResult>,
    val measures: Measures,
    /** La red que se probó; null si Android no da el nombre. */
    val ssid: String?,
    /** Cuándo terminó, en `elapsedRealtime`. */
    val at: Long,
) {
    fun grade(metric: Metric): Grade = metrics.first { it.metric == metric }.grade

    /** Si todavía dice algo de la red de ahora: la misma red y menos de [FRESH_MS]. */
    fun freshFor(ssid: String?, now: Long): Boolean = ssid != null && ssid == this.ssid && now - at in 0..FRESH_MS

    companion object {
        /** Lo que dura una prueba en las barritas del panel lateral. */
        const val FRESH_MS = 15 * 60_000L
    }
}

/**
 * El puntaje de «Probar conexión», sin Android.
 *
 * Los cortes salen de lo que pide una videollamada uno a uno (lo que publica
 * Zoom, que usa el kiosco): 1,2 Mbps de subida para HD y 0,6 como mínimo,
 * demora por debajo de 150 ms, variación por debajo de 40 ms y menos de 2 %
 * de pérdida. La subida pesa más porque el maletín es el que manda el video.
 *
 * Cada medición se lleva a un número de 0 a 1 por tramos: en el peor valor
 * 0, en el corte de «justo» 0,4, en el de «bien» 0,75 y en el excelente 1.
 * Así, todo justo da 40 (amarillo) y todo bien da 75 (verde). Si la subida,
 * la demora o la pérdida no alcanzan, la videollamada no anda aunque lo demás
 * sobre: el puntaje queda en rojo. Sin llegar a ONDOCTOR365 es 1.
 */
object ConnectionScore {
    /** [worst], [fair], [good] y [excellent] en las unidades de cada medición; [weight] sobre 100. */
    private class Scale(val worst: Double, val fair: Double, val good: Double, val excellent: Double, val weight: Int) {
        private val higherIsBetter = excellent > worst

        fun grade(value: Double?): Grade = when {
            value == null -> Grade.BAD
            atLeast(value, good) -> Grade.GOOD
            atLeast(value, fair) -> Grade.FAIR
            else -> Grade.BAD
        }

        fun points(value: Double?): Double {
            if (value == null) return 0.0
            val steps = listOf(worst to 0.0, fair to 0.4, good to 0.75, excellent to 1.0)
            if (!atLeast(value, worst)) return 0.0
            if (atLeast(value, excellent)) return 1.0
            for (i in 0 until steps.size - 1) {
                val (from, fromPoints) = steps[i]
                val (to, toPoints) = steps[i + 1]
                if (atLeast(value, from) && !atLeast(value, to)) {
                    return fromPoints + (toPoints - fromPoints) * (value - from) / (to - from)
                }
            }
            return 1.0
        }

        private fun atLeast(value: Double, mark: Double) = if (higherIsBetter) value >= mark else value <= mark
    }

    private val SCALES = mapOf(
        Metric.WIFI to Scale(worst = -85.0, fair = -75.0, good = -67.0, excellent = -55.0, weight = 10),
        Metric.LATENCY to Scale(worst = 600.0, fair = 300.0, good = 150.0, excellent = 50.0, weight = 20),
        Metric.JITTER to Scale(worst = 150.0, fair = 80.0, good = 40.0, excellent = 10.0, weight = 15),
        Metric.LOSS to Scale(worst = 10.0, fair = 5.0, good = 2.0, excellent = 0.0, weight = 15),
        Metric.DOWNLOAD to Scale(worst = 0.3, fair = 1.0, good = 2.0, excellent = 8.0, weight = 15),
        Metric.UPLOAD to Scale(worst = 0.2, fair = 0.6, good = 1.2, excellent = 3.0, weight = 25),
    )

    /** Sin éstas la videollamada se corta, aunque lo demás esté bien. */
    private val ESSENTIAL = setOf(Metric.UPLOAD, Metric.LATENCY, Metric.LOSS)

    const val STABLE_FROM = 70
    const val MEDIUM_FROM = 40

    fun quality(score: Int): Quality = when {
        score >= STABLE_FROM -> Quality.STABLE
        score >= MEDIUM_FROM -> Quality.MEDIUM
        else -> Quality.BAD
    }

    fun result(m: Measures, ssid: String?, at: Long): ConnectionResult {
        val values = mapOf(
            Metric.WIFI to m.rssi?.toDouble(),
            Metric.LATENCY to m.latencyMs,
            Metric.JITTER to m.jitterMs,
            Metric.LOSS to m.lossPct,
            Metric.DOWNLOAD to m.downMbps,
            Metric.UPLOAD to m.upMbps,
        )
        val metrics = Metric.entries.map { MetricResult(it, SCALES.getValue(it).grade(values[it])) }
        val score = if (!m.reached) {
            1
        } else {
            val total = Metric.entries.sumOf { SCALES.getValue(it).points(values[it]) * SCALES.getValue(it).weight }
            val raw = (1 + 99 * total / 100).roundToInt().coerceIn(1, 100)
            val broken = metrics.any { it.metric in ESSENTIAL && it.grade == Grade.BAD }
            if (broken) raw.coerceAtMost(MEDIUM_FROM - 1) else raw
        }
        return ConnectionResult(score, quality(score), metrics, m, ssid, at)
    }

    /** La mediana de las demoras que volvieron; null si no volvió ninguna. */
    fun median(samples: List<Double>): Double? {
        if (samples.isEmpty()) return null
        val sorted = samples.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }

    /** La variación: el promedio de la diferencia entre una demora y la siguiente. */
    fun jitter(samples: List<Double>): Double? {
        if (samples.size < 2) return null
        return samples.zipWithNext { a, b -> kotlin.math.abs(b - a) }.average()
    }
}
