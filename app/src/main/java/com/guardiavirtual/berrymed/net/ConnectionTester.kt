// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.net

import android.os.SystemClock
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * «Probar conexión»: mide en unos 15 segundos, en su propio hilo, y le pasa
 * el resultado a [ConnectionScore].
 *
 * 1. El Wi-Fi: la señal y el enlace, de lo que ya sabe [WifiWatch].
 * 2. La demora hasta ONDOCTOR365: [PINGS] pedidos cortos a [target] (el
 *    origen del kiosco), uno detrás del otro sobre la misma conexión; los que
 *    no vuelven en [PING_TIMEOUT_MS] cuentan como perdidos.
 * 3. La bajada y la subida contra el medidor público de Cloudflare, cortadas
 *    a los [TRANSFER_MS]: unos MB que no llevan nada del maletín.
 *
 * [onStep] y [onDone] llegan en el hilo de la prueba: la pantalla los pasa al
 * principal. [cancel] la corta entre un paso y otro.
 */
class ConnectionTester(
    private val target: String,
    private val wifi: () -> WifiState,
    private val log: (String) -> Unit,
) {
    enum class Step { WIFI, LATENCY, DOWNLOAD, UPLOAD }

    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    fun start(onStep: (Step) -> Unit, onDone: (ConnectionResult?) -> Unit) {
        thread(name = "berry-connection-test") {
            val result = try {
                run(onStep)
            } catch (error: Exception) {
                log("[RED] La prueba de conexión falló: ${error.javaClass.simpleName}")
                null
            }
            if (!cancelled) onDone(result)
        }
    }

    private fun run(onStep: (Step) -> Unit): ConnectionResult? {
        onStep(Step.WIFI)
        val network = wifi()
        if (cancelled) return null
        onStep(Step.LATENCY)
        val samples = ArrayList<Double>()
        ping(target) // La primera abre la conexión (DNS, TLS): no cuenta.
        repeat(PINGS) {
            if (cancelled) return null
            ping(target)?.let(samples::add)
        }
        val reached = samples.isNotEmpty()
        val loss = 100.0 * (PINGS - samples.size) / PINGS
        var down: Double? = null
        var up: Double? = null
        if (reached) {
            if (cancelled) return null
            onStep(Step.DOWNLOAD)
            down = download()
            if (cancelled) return null
            onStep(Step.UPLOAD)
            up = upload()
        }
        val measures = Measures(
            rssi = network.rssi,
            linkMbps = network.linkMbps,
            latencyMs = ConnectionScore.median(samples),
            jitterMs = ConnectionScore.jitter(samples),
            lossPct = loss,
            downMbps = down,
            upMbps = up,
            reached = reached,
        )
        val result = ConnectionScore.result(measures, network.ssid, SystemClock.elapsedRealtime())
        val name = network.ssid ?: "?"
        val latency = measures.latencyMs?.toInt() ?: "?"
        val jitter = measures.jitterMs?.toInt() ?: "?"
        val downText = down?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "?"
        val upText = up?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "?"
        log("[RED] Prueba de conexión en $name: ${result.score}/100 (${result.quality}); señal ${network.rssi ?: "?"} dBm, demora $latency ms, variación $jitter ms, pérdida ${loss.toInt()} %, bajada $downText Mbps, subida $upText Mbps")
        return result
    }

    /**
     * Un pedido corto: cualquier respuesta HTTP, también un 4xx, cuenta como
     * que llegó. Devuelve la demora en ms. Sin `disconnect`, para que el
     * próximo vaya por la misma conexión y no mida otra vez el TLS.
     */
    private fun ping(address: String): Double? {
        val started = SystemClock.elapsedRealtimeNanos()
        val connection = open(address, "HEAD", PING_TIMEOUT_MS) ?: return null
        return try {
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            stream?.close()
            (SystemClock.elapsedRealtimeNanos() - started) / 1e6
        } catch (_: IOException) {
            null
        }
    }

    private fun download(): Double? {
        val connection = open("$SPEED/__down?bytes=$DOWNLOAD_BYTES", "GET", TRANSFER_TIMEOUT_MS) ?: return null
        val started = SystemClock.elapsedRealtimeNanos()
        var bytes = 0L
        return try {
            connection.inputStream.use { input ->
                val buffer = ByteArray(32 * 1024)
                while (!cancelled) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    bytes += read
                    if (elapsedMs(started) > TRANSFER_MS) break
                }
            }
            mbps(bytes, started)
        } catch (_: IOException) {
            if (bytes > 0) mbps(bytes, started) else null
        } finally {
            connection.disconnect()
        }
    }

    private fun upload(): Double? {
        val connection = open("$SPEED/__up", "POST", TRANSFER_TIMEOUT_MS) ?: return null
        val chunk = Random.nextBytes(32 * 1024)
        var bytes = 0L
        val started = SystemClock.elapsedRealtimeNanos()
        return try {
            connection.doOutput = true
            connection.setChunkedStreamingMode(chunk.size)
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.outputStream.use { output ->
                while (!cancelled && bytes < UPLOAD_BYTES && elapsedMs(started) < TRANSFER_MS) {
                    output.write(chunk)
                    bytes += chunk.size
                }
            }
            // Hasta que contesta: lo escrito puede estar todavía en el buffer de la tablet.
            connection.responseCode
            mbps(bytes, started)
        } catch (_: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun open(address: String, method: String, timeoutMs: Int): HttpURLConnection? = try {
        (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Cache-Control", "no-cache")
        }
    } catch (_: Exception) {
        null
    }

    private fun elapsedMs(startedNanos: Long) = (SystemClock.elapsedRealtimeNanos() - startedNanos) / 1_000_000

    private fun mbps(bytes: Long, startedNanos: Long): Double? {
        val seconds = (SystemClock.elapsedRealtimeNanos() - startedNanos) / 1e9
        if (bytes <= 0 || seconds <= 0) return null
        return bytes * 8 / seconds / 1e6
    }

    companion object {
        const val PINGS = 10
        const val PING_TIMEOUT_MS = 2_000
        const val TRANSFER_MS = 5_000L
        private const val TRANSFER_TIMEOUT_MS = 6_000
        private const val DOWNLOAD_BYTES = 10_000_000
        private const val UPLOAD_BYTES = 4_000_000L
        private const val SPEED = "https://speed.cloudflare.com"
        private const val USER_AGENT = "BerryMed-ConnectionTest"

        /** A dónde medir la demora: el origen del kiosco, si no el de la API, si no uno público. */
        fun target(kioskUrl: String, apiBaseUrl: String): String =
            listOf(kioskUrl, apiBaseUrl).firstNotNullOfOrNull(::origin) ?: FALLBACK

        private fun origin(url: String): String? = try {
            val uri = URI(url.trim())
            if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
                null
            } else {
                val port = if (uri.port > 0) ":${uri.port}" else ""
                "${uri.scheme}://${uri.host}$port/"
            }
        } catch (_: Exception) {
            null
        }

        private const val FALLBACK = "https://www.google.com/generate_204"
    }
}
