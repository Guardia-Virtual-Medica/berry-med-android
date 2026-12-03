// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.raw
import com.guardiavirtual.berrymed.i18n.txt
import com.guardiavirtual.berrymed.net.ConnectionResult
import com.guardiavirtual.berrymed.net.Quality
import com.guardiavirtual.berrymed.net.WifiState

/** Cómo está la conexión, para el cartel. */
enum class ConnectionCase {
    /** Sin Wi-Fi. */
    OFFLINE,

    /** En un Wi-Fi que no es el del maletín y no llega a internet. */
    NO_INTERNET,

    /** En el Internet del maletín, sin internet o con una prueba roja: falta saldo o señal del módem. */
    SUITCASE_NO_SERVICE,

    /** Con internet. */
    ONLINE,
}

/** El Internet del maletín, visto desde el cartel. */
enum class SuitcaseState { NOT_CONFIGURED, CURRENT, CURRENT_NO_SERVICE, SAVED, NOT_SAVED }

/** Cuál de las dos opciones va primero y resaltada; ninguna con internet. */
enum class PrimaryOption { SUITCASE, OTHER, NONE }

/** El cartel de conexión: qué dice y en qué orden van las opciones. */
data class ConnectionChoice(
    val case: ConnectionCase,
    val suitcase: SuitcaseState,
    val primary: PrimaryOption,
    val title: Txt,
    val body: Txt,
    /** El renglón chico de la opción Internet del maletín. */
    val suitcaseDetail: Txt,
)

/**
 * Qué muestra el cartel de conexión, sin Android: lo usan Inicio al abrir la
 * app, la pantalla de sin conexión de ONDOCTOR365 y el Wi-Fi del panel lateral.
 *
 * Sin internet va primero el Internet del maletín, si está cargado. Si el
 * que falla es justamente el del maletín (conectado sin internet, o con una
 * prueba roja reciente), va primero «otra red»: puede faltar saldo o señal.
 */
object ConnectionChoices {
    fun of(
        wifi: WifiState,
        suitcaseSsid: String,
        savedInAndroid: Boolean,
        test: ConnectionResult? = null,
        now: Long = 0L,
    ): ConnectionChoice {
        val configured = suitcaseSsid.isNotBlank()
        val onSuitcase = configured && wifi.connected && wifi.ssid == suitcaseSsid.trim()
        val redTest = test != null && test.freshFor(wifi.ssid, now) && test.quality == Quality.BAD
        val case = when {
            !wifi.connected -> ConnectionCase.OFFLINE
            onSuitcase && (!wifi.validated || redTest) -> ConnectionCase.SUITCASE_NO_SERVICE
            !wifi.validated -> ConnectionCase.NO_INTERNET
            else -> ConnectionCase.ONLINE
        }
        val suitcase = when {
            !configured -> SuitcaseState.NOT_CONFIGURED
            onSuitcase && case == ConnectionCase.SUITCASE_NO_SERVICE -> SuitcaseState.CURRENT_NO_SERVICE
            onSuitcase -> SuitcaseState.CURRENT
            savedInAndroid -> SuitcaseState.SAVED
            else -> SuitcaseState.NOT_SAVED
        }
        val primary = when (case) {
            ConnectionCase.ONLINE -> PrimaryOption.NONE
            ConnectionCase.SUITCASE_NO_SERVICE -> PrimaryOption.OTHER
            else -> if (configured) PrimaryOption.SUITCASE else PrimaryOption.OTHER
        }
        val name = wifi.ssid?.let(::raw)
        val title = when (case) {
            ConnectionCase.OFFLINE -> txt(R.string.conn_offline_title)
            ConnectionCase.NO_INTERNET -> txt(R.string.conn_no_internet_title)
            ConnectionCase.SUITCASE_NO_SERVICE -> txt(R.string.conn_suitcase_no_service_title)
            ConnectionCase.ONLINE -> name?.let { txt(R.string.conn_online_title, it) } ?: txt(R.string.conn_online_title_unnamed)
        }
        val tested = test?.takeIf { it.freshFor(wifi.ssid, now) }
        val body = when (case) {
            ConnectionCase.OFFLINE -> txt(R.string.conn_offline_body)
            ConnectionCase.NO_INTERNET ->
                name?.let { txt(R.string.conn_no_internet_body, it) } ?: txt(R.string.conn_no_internet_body_unnamed)
            ConnectionCase.SUITCASE_NO_SERVICE -> txt(R.string.conn_suitcase_no_service_body, raw(suitcaseSsid.trim()))
            ConnectionCase.ONLINE ->
                tested?.let { txt(R.string.conn_online_body_tested, it.score) } ?: txt(R.string.conn_online_body)
        }
        val ssid = raw(suitcaseSsid.trim())
        val detail = when (suitcase) {
            SuitcaseState.NOT_CONFIGURED -> txt(R.string.conn_suitcase_not_configured)
            SuitcaseState.CURRENT -> txt(R.string.conn_suitcase_current, ssid)
            SuitcaseState.CURRENT_NO_SERVICE -> txt(R.string.conn_suitcase_current_no_service, ssid)
            SuitcaseState.SAVED -> txt(R.string.conn_suitcase_saved, ssid)
            SuitcaseState.NOT_SAVED -> txt(R.string.conn_suitcase_not_saved, ssid)
        }
        return ConnectionChoice(case, suitcase, primary, title, body, detail)
    }
}
