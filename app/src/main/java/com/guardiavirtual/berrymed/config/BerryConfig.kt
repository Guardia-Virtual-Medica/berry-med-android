// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.config

import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.txt
import com.guardiavirtual.berrymed.protocol.DeviceTuning
import java.net.URI

data class BerryConfig(
    val environment: String = Environment.Prod.key,
    val apiBaseUrl: String = Environment.Prod.apiBaseUrl,
    val totemId: String = "",
    val apiEndpoint: String = "metrics",
    val apiUsername: String = "",
    val apiPassword: String = "",
    val pusherKey: String = Environment.Prod.pusherKey,
    val pusherCluster: String = Environment.Prod.pusherCluster,
    val publicChannel: String = "",
    val startEventName: String = "start-monitoring",
    val stopEventName: String = "stop-monitoring",
    val ecgGain: String = "x1",
    val ecgMode: String = "monitor",
    val respGain: String = "x1",
    val nibpMode: String = "adulto",
    val nibpTargetPressureMmhg: String = "",
    /**
     * En qué puerto del hub YKUSH3 va cada equipo (1 a 3). El del termómetro
     * queda siempre encendido (ver HubRestState).
     */
    val ykushOtoscopePort: Int = 1,
    val ykushStethoscopePort: Int = 2,
    val ykushThermometerPort: Int = 3,
    /** El PIN que pide Inicio para entrar a la configuración (se llama así desde que lo pedía el Panel Local). */
    val localPanelPin: String = DEFAULT_LOCAL_PIN,
    /**
     * Cómo se llaman, para Android, el adaptador del estetoscopio y un
     * auricular USB de respaldo (Testing → Dispositivos). El Panel Local los
     * elige por nombre y nunca usa el micrófono ni el parlante por defecto.
     * Con auriculares en el jack de la tablet no hace falta ningún nombre.
     */
    val stethoInputName: String = DEFAULT_STETHO_INPUT,
    val headsetName: String = DEFAULT_HEADSET,
    /**
     * La dirección del kiosco de OnDoctor que muestra la pantalla del kiosco
     * de Berry Med (la misma que abría Chrome, con el slug de la organización).
     */
    val kioskUrl: String = "",
    /**
     * Por dónde se escucha la videollamada del kiosco: de fábrica el parlante
     * de la tablet, porque los auriculares del jack son para el estetoscopio.
     * No alcanza al estetoscopio del Panel Local, que sale sólo por el jack.
     */
    val callAudioOutput: String = CALL_AUDIO_SPEAKER,
    /**
     * Cuándo se guardó por última vez con Guardar de USB-config (milisegundos
     * desde 1970); 0 si nunca. El sonido del panel lateral no lo cambia.
     */
    val savedAt: Long = 0L,
    /**
     * El Internet del maletín: la red del módem Wi-Fi que viene adentro de
     * cada maletín (cada uno con su nombre y su clave). Se carga en
     * Configuración → Conexión y redes y no la pisa el Guardar de USB-config
     * (ver [ConfigStore.saveSuitcaseWifi]). Vacío: sin configurar.
     */
    val suitcaseSsid: String = "",
    val suitcasePassword: String = "",
    /** Si Android ya aceptó guardar esa red (su ventana «¿Guardar esta red?»). */
    val suitcaseSavedInAndroid: Boolean = false,
) {
    /** Si hay un Internet del maletín cargado. */
    fun suitcaseConfigured(): Boolean = suitcaseSsid.isNotBlank()

    /** Los puertos del otoscopio, el estetoscopio y el termómetro, para saber si un guardado los cambió. */
    fun ykushPorts(): List<Int> = listOf(ykushOtoscopePort, ykushStethoscopePort, ykushThermometerPort)

    /** Qué equipo va en cada puerto del YKUSH3, para la pantalla. Un puerto sin equipo queda "libre". */
    fun ykushPortRoles(): List<Txt> = (1..YKUSH_PORTS).map { port ->
        val roles = listOfNotNull(
            txt(R.string.device_role_otoscope).takeIf { ykushOtoscopePort == port },
            txt(R.string.device_role_stethoscope).takeIf { ykushStethoscopePort == port },
            txt(R.string.device_role_thermometer).takeIf { ykushThermometerPort == port },
        )
        when (roles.size) {
            0 -> txt(R.string.rt_port_free)
            1 -> roles[0]
            2 -> txt(R.string.rt_port_roles_two, roles[0], roles[1])
            else -> txt(R.string.rt_port_roles_three, roles[0], roles[1], roles[2])
        }
    }

    /**
     * Cada equipo va en su propio puerto del YKUSH3. Si dos comparten, el
     * Panel Local los mezcla: apagar el otoscopio al salir cortaría el
     * estetoscopio, y al revés, y el termómetro, que queda siempre encendido,
     * no dejaría apagar al que comparte su puerto.
     */
    fun ykushPortsShared(): Boolean =
        anyPortRepeated(ykushOtoscopePort, ykushStethoscopePort, ykushThermometerPort)

    fun tuning(): DeviceTuning = DeviceTuning(
        ecgGain = ecgGain,
        ecgMode = ecgMode,
        respGain = respGain,
        nibpMode = nibpMode,
        nibpTargetPressureMmhg = nibpTargetPressureMmhg,
    )

    fun metricsUrl(): String? {
        if (apiBaseUrl.isBlank() || totemId.isBlank() || !hasWebScheme(apiBaseUrl)) return null
        return buildMetricsUrl(apiBaseUrl, totemId, apiEndpoint)
    }

    fun pusherReady(): Boolean = pusherKey.isNotBlank() && publicChannel.isNotBlank() && channelIsPublic()

    /** La librería tira una excepción al suscribirse a un canal privado o de presencia sin autenticación. */
    fun channelIsPublic(): Boolean =
        !publicChannel.startsWith("private-") && !publicChannel.startsWith("presence-")

    /** OnDoctor no pide usuario ni contraseña: si están vacíos, el POST va sin autenticación. */
    fun postReady(): Boolean = metricsUrl() != null

    /** Lo que falta para enviar, para «Falta configurar: a, b, c.» de la pantalla principal. */
    fun missingFields(): List<Txt> {
        val missing = ArrayList<Txt>()
        if (apiBaseUrl.isBlank()) missing += txt(R.string.rt_missing_api_url)
        if (apiBaseUrl.isNotBlank() && !hasWebScheme(apiBaseUrl)) missing += txt(R.string.rt_missing_api_scheme)
        if (totemId.isBlank()) missing += txt(R.string.rt_missing_totem)
        if (pusherKey.isBlank()) missing += txt(R.string.rt_missing_pusher_key)
        if (publicChannel.isBlank()) missing += txt(R.string.rt_missing_channel)
        if (!channelIsPublic()) missing += txt(R.string.rt_missing_public_channel)
        if (ykushPortsShared()) missing += txt(R.string.rt_missing_distinct_ports)
        return missing
    }
}

const val YKUSH_PORTS = 3
const val DEFAULT_LOCAL_PIN = "1515"

/** El nombre que declara el adaptador de audio TTGK (3302:29E3). */
const val DEFAULT_STETHO_INPUT = "USB Audio"
const val DEFAULT_HEADSET = "H390"

const val CALL_AUDIO_HEADSET = "auricular"
const val CALL_AUDIO_SPEAKER = "parlante"

/** La salida guardada: un valor vacío o desconocido se lee como parlante, el de fábrica. */
fun callAudioOutputOrDefault(saved: String?): String =
    if (saved == CALL_AUDIO_HEADSET) CALL_AUDIO_HEADSET else CALL_AUDIO_SPEAKER

/** Un PIN vacío en la configuración vuelve al de fábrica; los espacios no cuentan. */
fun pinAccepted(entered: String?, configured: String?): Boolean {
    val expected = configured?.trim().orEmpty().ifEmpty { DEFAULT_LOCAL_PIN }
    return entered?.trim() == expected
}

/** Lo que pasa con un PIN escrito en el Panel Local o en el kiosco. */
enum class PinCheck { ACCEPTED, WRONG, LOADING }

/**
 * El PIN contra la configuración, sabiendo si ya se leyó lo guardado. Hasta
 * leerla, la configuración en memoria es la de fábrica y el PIN valdría 1515
 * aunque haya otro guardado: nunca se acepta, ni se dice que está mal.
 */
fun checkPin(entered: String?, configured: String?, loaded: Boolean): PinCheck = when {
    !loaded -> PinCheck.LOADING
    pinAccepted(entered, configured) -> PinCheck.ACCEPTED
    else -> PinCheck.WRONG
}

/** Un número de puerto del YKUSH3 escrito a mano: fuera de 1 a 3 vuelve al valor por defecto. */
fun ykushPortOrDefault(text: String?, default: Int): Int {
    val port = text?.trim()?.toIntOrNull() ?: return default
    return if (port in 1..YKUSH_PORTS) port else default
}

/** Si alguno de los puertos del YKUSH3 se repite entre el otoscopio, el estetoscopio y el termómetro. */
fun anyPortRepeated(vararg ports: Int): Boolean = ports.distinct().size != ports.size

/** Sin http:// o https:// el POST no puede armar la dirección y no sale nunca. */
fun hasWebScheme(url: String): Boolean {
    val clean = url.trim().lowercase()
    return clean.startsWith("https://") || clean.startsWith("http://")
}

/**
 * La URL del kiosco puede quedar vacía (el kiosco lo dice y ofrece abrir la
 * configuración); si no, tiene que ser http(s) con dominio: sin eso el
 * `WebView` no tiene origen al que darle cámara y micrófono.
 */
fun kioskUrlAccepted(url: String): Boolean {
    val clean = url.trim()
    if (clean.isEmpty()) return true
    if (!hasWebScheme(clean)) return false
    return try {
        !URI(clean).host.isNullOrBlank()
    } catch (_: Exception) {
        false
    }
}

fun buildMetricsUrl(base: String, totemId: String, endpoint: String = "metrics"): String {
    fun clean(value: String) = value.trim().trim('/')
    val path = clean(endpoint).ifBlank { "metrics" }
    return "${clean(base)}/${clean(totemId)}/$path"
}
