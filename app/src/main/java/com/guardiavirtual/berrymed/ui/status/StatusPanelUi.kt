// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import androidx.annotation.StringRes
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.config.CALL_AUDIO_SPEAKER
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.raw
import com.guardiavirtual.berrymed.i18n.txt
import com.guardiavirtual.berrymed.net.ConnectionResult
import com.guardiavirtual.berrymed.net.Quality
import com.guardiavirtual.berrymed.net.WifiState
import com.guardiavirtual.berrymed.otoscope.OtoscopePower
import com.guardiavirtual.berrymed.service.AppPermission
import com.guardiavirtual.berrymed.service.BatteryCharge
import com.guardiavirtual.berrymed.service.BatteryLevel
import com.guardiavirtual.berrymed.service.BatteryPresence
import com.guardiavirtual.berrymed.service.BatteryView
import com.guardiavirtual.berrymed.service.StatusSnapshot
import com.guardiavirtual.berrymed.usb.UsbRole
import com.guardiavirtual.berrymed.ui.panel.PanelUi

/**
 * El color de un estado del panel lateral. OK es verde (punto lleno), WARN
 * ámbar y BAD rojo (aro hueco y fila con fondo): el rojo acá no es una alarma
 * clínica, es un instrumento para resolver antes de atender.
 */
enum class StatusTone { OK, WARN, BAD }

/**
 * Lo que hace tocar una fila del panel lateral. Sólo las filas a las que les
 * falta un permiso (y la del Wi-Fi, siempre) llevan una.
 */
enum class StatusAction {
    /** El panel de Wi-Fi de Android. */
    OPEN_WIFI,

    /** Volver a pedir, en fila, los permisos USB de la plaqueta, el hub y el termómetro. */
    USB_PERMISSION,

    /** El permiso USB del otoscopio, con el pedido de Android que trae «Usar de forma predeterminada». */
    OTOSCOPE_PERMISSION,

    /** Los permisos de la app: se piden o, si Android ya no deja, se abren los ajustes de la app. */
    CAMERA,
    MICROPHONE,
    LOCATION,
}

/** Una fila de Dispositivos: "Otoscopio", su tono, "Listo" y qué hace tocarla (null: nada). */
data class DeviceRow(val name: Txt, val tone: StatusTone, val text: Txt, val action: StatusAction? = null)

/** El ícono del Wi-Fi: con señal, con una barra o sin red. */
enum class WifiIcon { WIFI, WEAK, OFF }

/**
 * La cabecera: [name] es el SSID, «Wi-Fi conectado» sin el permiso de
 * ubicación o «Sin Wi-Fi»; [bars] de 0 a 4; [offline] es sin red. Se toca
 * siempre: [action] abre el panel de Wi-Fi de Android o, conectada sin el
 * permiso de ubicación, lo pide.
 */
data class WifiRow(
    val icon: WifiIcon,
    val name: Txt,
    val text: Txt,
    val tone: StatusTone,
    val bars: Int,
    val offline: Boolean,
    val action: StatusAction = StatusAction.OPEN_WIFI,
)

/** El color de la batería: el de siempre, naranja (≤ 25 %), rojo (≤ 10 %) o apagado sin datos. */
enum class BatteryTint { NORMAL, LOW, CRITICAL, NONE }

/**
 * La batería del maletín (plan 20) en el panel lateral, debajo del Wi-Fi, y
 * en el riel: sólo el ícono, el porcentaje («56%», o «—» sin datos: null) y
 * el rayito mientras carga ([bolt]), sin texto. [action] es el permiso USB,
 * si el monitor puede estar enchufado sin él.
 */
data class BatteryRow(
    val tint: BatteryTint,
    val percent: Txt?,
    val soc: Int?,
    val bolt: Boolean,
    val action: StatusAction? = null,
)

/** Por dónde va la llamada, como se muestra: el auricular del jack o la tablet. */
enum class CallRoute { HEADSET, SPEAKER }

/** En qué pantalla está el panel: el kiosco, el Panel Local, su pantalla de espera o Inicio. */
enum class PanelMode {
    REMOTE,
    LOCAL,
    LOCAL_LOCKED,

    /** Inicio: ni remoto ni local todavía. El panel no muestra Modo ni la casita. */
    HOME,
}

/** Todo lo que dibuja el panel lateral en un refresco. */
data class StatusPanelState(
    val wifi: WifiRow,
    val mode: PanelMode,
    /** El texto del botón bloqueado; null si se puede cambiar de modo. */
    val modeBlocked: Txt?,
    /** Las siete filas, en el orden fijo. */
    val devices: List<DeviceRow>,
    /** Cuántas filas están en verde, sobre [devices]. */
    val okCount: Int,
    val countTone: StatusTone,
    val jackPresent: Boolean,
    val callRoute: CallRoute,
    val callHelp: Txt,
    val battery: BatteryRow,
    /** La batería en palabras: sólo para el lector de pantalla. */
    val batteryText: Txt,
)

/**
 * El panel lateral sin Android: dado lo que lee el runtime, dice qué mostrar.
 * Muestra, no decide: no enciende ni cambia nada.
 */
object StatusPanelUi {
    val CONNECTED = txt(R.string.status_connected)
    val CONNECTING = txt(R.string.status_connecting)
    val DISCONNECTED = txt(R.string.status_disconnected)
    val READY = txt(R.string.status_ready)
    val UNCONFIRMED = txt(R.string.status_unconfirmed)
    val LIVE = txt(R.string.status_live)
    val WAITING_IMAGE = txt(R.string.status_waiting_image)
    val NO_HUB = txt(R.string.status_no_hub)
    val NO_PERMISSION = txt(R.string.status_no_permission)
    val WIFI_CONNECTED = txt(R.string.status_wifi_connected)
    val LEADS_OFF = txt(R.string.status_leads_off)

    fun build(s: StatusSnapshot, mode: PanelMode): StatusPanelState {
        // En Inicio, como en el Panel Local, el otoscopio y el estetoscopio están apagados en reposo:
        // «Listo» y no el rojo del kiosco, donde tendrían que estar encendidos.
        val rows = devices(s, localScreen = mode != PanelMode.REMOTE)
        val route = callRoute(s.callAudioChoice, s.jackPresent)
        return StatusPanelState(
            wifi = wifi(s.wifi, locationGranted = AppPermission.LOCATION !in s.appMissing, test = s.connection, now = s.now),
            mode = mode,
            // Volver a ONDOCTOR365 desde el Panel Local siempre se puede: el panel no deja empezar una consulta.
            modeBlocked = if (mode == PanelMode.REMOTE) StatusSnapshot.modeSwitchBlock(s.sessionActive, s.teleInRoom) else null,
            devices = rows,
            okCount = rows.count { it.tone == StatusTone.OK },
            countTone = countTone(rows),
            jackPresent = s.jackPresent,
            callRoute = route,
            callHelp = callHelp(route, s.jackPresent, speakerChosen = s.callAudioChoice == CALL_AUDIO_SPEAKER),
            battery = battery(s.battery, s.batteryPermissionMissing),
            batteryText = batteryText(s.battery, s.batteryPermissionMissing),
        )
    }

    /**
     * La batería: con datos que valen, el porcentaje en el color de su nivel
     * y el rayito cargando (o llena con el cargador). Sin pack, sin monitor,
     * con datos viejos o sin poder leerla, el ícono apagado y «—»: no se
     * muestra como actual un porcentaje que puede no serlo.
     */
    fun battery(b: BatteryView, permissionMissing: Boolean = false): BatteryRow {
        if (b.presence != BatteryPresence.OK) {
            val action = StatusAction.USB_PERMISSION.takeIf { b.presence == BatteryPresence.NO_LINK && permissionMissing }
            return BatteryRow(BatteryTint.NONE, percent = null, soc = null, bolt = false, action = action)
        }
        val bolt = b.charge == BatteryCharge.CHARGING || b.charge == BatteryCharge.FULL
        val tint = when (b.level) {
            BatteryLevel.NORMAL -> BatteryTint.NORMAL
            BatteryLevel.LOW -> BatteryTint.LOW
            BatteryLevel.CRITICAL -> BatteryTint.CRITICAL
        }
        return BatteryRow(tint, b.soc?.let { txt(R.string.status_battery_percent, it) }, b.soc, bolt)
    }

    /**
     * El estado en palabras, para Testing y para quien usa lector de
     * pantalla: el panel no lo muestra.
     */
    fun batteryText(b: BatteryView, permissionMissing: Boolean = false): Txt = when (b.presence) {
        BatteryPresence.NO_LINK ->
            if (permissionMissing) NO_PERMISSION else txt(R.string.status_battery_no_monitor)
        BatteryPresence.ABSENT ->
            txt(if (b.plugged) R.string.status_battery_absent_plugged else R.string.status_battery_absent)
        BatteryPresence.BUS_FAULT -> txt(R.string.status_battery_fault)
        BatteryPresence.STALE -> txt(R.string.status_battery_stale)
        BatteryPresence.OK -> when (b.charge) {
            BatteryCharge.CHARGING ->
                b.minutesToFull?.takeIf { it > 0 }?.let { txt(R.string.status_battery_charging_until, duration(it)) }
                    ?: txt(R.string.status_battery_charging)
            BatteryCharge.FULL -> txt(R.string.status_battery_full)
            BatteryCharge.PLUGGED_NOT_CHARGING -> txt(R.string.status_battery_plugged)
            BatteryCharge.DISCHARGING -> when {
                b.sleep -> txt(R.string.status_battery_empty)
                else -> b.minutesToEmpty?.takeIf { it > 0 }?.let { txt(R.string.status_battery_left, duration(it)) }
                    ?: txt(R.string.status_battery_in_use)
            }
        }
    }

    /** «45 min», «2 h» o «2 h 5 min». */
    fun duration(minutes: Int): Txt {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> txt(R.string.duration_minutes, m)
            m == 0 -> txt(R.string.duration_hours, h)
            else -> txt(R.string.duration_hours_minutes, h, m)
        }
    }

    /**
     * «Sin Wi-Fi» sin transporte Wi-Fi, «Sin internet» sin validar, «Falta
     * permiso» conectada sin la ubicación (sin ella Android no da el nombre),
     * «Señal débil» con una barra. Sin red siempre abre el panel de Wi-Fi.
     */
    fun wifi(w: WifiState, locationGranted: Boolean = true, test: ConnectionResult? = null, now: Long = 0L): WifiRow {
        if (!w.connected) {
            return WifiRow(
                WifiIcon.OFF,
                txt(R.string.status_wifi_off),
                txt(R.string.status_wifi_pick),
                StatusTone.BAD,
                bars = 0,
                offline = true,
            )
        }
        // El nombre de la red no se traduce.
        val name = w.ssid?.let(::raw) ?: WIFI_CONNECTED
        val bars = w.level
        val icon = if (bars == 1) WifiIcon.WEAK else WifiIcon.WIFI
        return when {
            !w.validated -> WifiRow(WifiIcon.WIFI, name, txt(R.string.status_wifi_no_internet), StatusTone.WARN, bars, offline = false)
            !locationGranted ->
                WifiRow(icon, name, NO_PERMISSION, StatusTone.WARN, bars, offline = false, action = StatusAction.LOCATION)
            // Una prueba reciente de esta red que dio amarilla o roja manda sobre la señal: el Wi-Fi puede
            // llegar bien al router y la conexión no alcanzar para la videollamada.
            test != null && test.freshFor(w.ssid, now) && test.quality == Quality.BAD ->
                WifiRow(WifiIcon.WEAK, name, txt(R.string.status_connection_bad, test.score), StatusTone.BAD, minOf(bars, 1), offline = false)
            test != null && test.freshFor(w.ssid, now) && test.quality == Quality.MEDIUM ->
                WifiRow(icon, name, txt(R.string.status_connection_medium, test.score), StatusTone.WARN, minOf(bars, 2), offline = false)
            bars == 1 -> WifiRow(WifiIcon.WEAK, name, txt(R.string.status_signal_weak), StatusTone.WARN, bars, offline = false)
            else -> WifiRow(WifiIcon.WIFI, name, txt(R.string.status_signal_good), StatusTone.OK, bars, offline = false)
        }
    }

    /**
     * Las siete filas: SpO2, ECG, Presión, Temperatura, Otoscopio, Estetoscopio
     * y Hub USB. [localScreen] es estar en el Panel Local (también en su
     * pantalla de espera, donde el modo local todavía no empezó) o en Inicio.
     */
    fun devices(s: StatusSnapshot, localScreen: Boolean = s.localMode): List<DeviceRow> {
        val local = s.local
        val berry = when {
            // Enchufada sin permiso no se abre: no es lo mismo que desenchufada.
            UsbRole.BOARD in s.usbMissing -> missing()
            PanelUi.berryLive(local) -> Pair(StatusTone.OK, CONNECTED)
            local.berryUp -> Pair(StatusTone.WARN, CONNECTING)
            else -> Pair(StatusTone.BAD, DISCONNECTED)
        }
        val ecg = if (berry.first == StatusTone.OK && PanelUi.heartNote(local) == PanelUi.LEADS_OFF) {
            Pair(StatusTone.WARN, LEADS_OFF)
        } else {
            berry
        }
        val thermo = when {
            local.thermoConnected -> Pair(StatusTone.OK, CONNECTED)
            UsbRole.THERMOMETER in s.usbMissing -> missing()
            // Está enchufado algo que no contestó whois: con una medición se sabe si es el termómetro.
            local.thermoUnconfirmed -> Pair(StatusTone.WARN, UNCONFIRMED)
            else -> Pair(StatusTone.BAD, DISCONNECTED)
        }
        return listOf(
            row(R.string.status_device_spo2, berry, StatusAction.USB_PERMISSION),
            row(R.string.status_device_ecg, ecg, StatusAction.USB_PERMISSION),
            row(R.string.status_device_pressure, berry, StatusAction.USB_PERMISSION),
            row(R.string.status_device_temperature, thermo, StatusAction.USB_PERMISSION),
            otoscope(s, localScreen),
            stethoscope(s, localScreen),
            hub(s),
        )
    }

    /** Un permiso faltante: ámbar (no el rojo de desconectado) y «Falta permiso». */
    private fun missing(): Pair<StatusTone, Txt> = Pair(StatusTone.WARN, NO_PERMISSION)

    /** Arma la fila; si dice «Falta permiso», con la acción que lo pide. */
    private fun row(@StringRes name: Int, state: Pair<StatusTone, Txt>, action: StatusAction? = null): DeviceRow =
        DeviceRow(txt(name), state.first, state.second, action.takeIf { state.second == NO_PERMISSION })

    /**
     * «En vivo» sólo con cuadros; abierto (en el Panel Local) o encendiéndose
     * para la teleconsulta sin imagen todavía, «Esperando imagen», como el
     * encabezado del Panel Local. Sin el permiso USB del otoscopio, o sin el
     * de la cámara de la app, no hay imagen: «Falta permiso», salvo que ya
     * esté en vivo o encendiéndose.
     */
    private fun otoscope(s: StatusSnapshot, localScreen: Boolean): DeviceRow {
        val state = s.local.otoscopeState
        val needs = when {
            UsbRole.OTOSCOPE in s.usbMissing -> StatusAction.OTOSCOPE_PERMISSION
            AppPermission.CAMERA in s.appMissing -> StatusAction.CAMERA
            else -> null
        }
        val pair = when {
            s.otoscopeImage -> Pair(StatusTone.OK, LIVE)
            state == OtoscopePower.State.ON || s.otoscopeWaitingImage -> Pair(StatusTone.WARN, WAITING_IMAGE)
            state == OtoscopePower.State.POWERING_PORT || state == OtoscopePower.State.WAITING_CAMERA ->
                Pair(StatusTone.WARN, CONNECTING)
            needs != null -> missing()
            s.local.otoscopePlugged -> Pair(StatusTone.OK, CONNECTED)
            else -> unplugged(s, localScreen)
        }
        return row(R.string.status_device_otoscope, pair, needs)
    }

    /** El estetoscopio es audio USB, sin permiso USB: lo que le puede faltar es el micrófono. */
    private fun stethoscope(s: StatusSnapshot, localScreen: Boolean): DeviceRow {
        val pair = when {
            s.local.stethoRunning -> Pair(StatusTone.OK, LIVE)
            s.local.stethoStarting -> Pair(StatusTone.WARN, CONNECTING)
            AppPermission.MICROPHONE in s.appMissing -> missing()
            s.local.stethoPlugged -> Pair(StatusTone.OK, CONNECTED)
            else -> unplugged(s, localScreen)
        }
        return row(R.string.status_device_stethoscope, pair, StatusAction.MICROPHONE)
    }

    /**
     * Otoscopio o estetoscopio sin enchufar: en Local con el YKUSH3 el puerto
     * arranca apagado y se enciende al abrirlo, así que está «Listo», no en
     * rojo. Sin YKUSH3, «Sin hub».
     */
    private fun unplugged(s: StatusSnapshot, localScreen: Boolean): Pair<StatusTone, Txt> = when {
        !s.ykushPlugged -> Pair(StatusTone.BAD, NO_HUB)
        localScreen || s.localMode -> Pair(StatusTone.OK, READY)
        else -> Pair(StatusTone.BAD, DISCONNECTED)
    }

    private fun hub(s: StatusSnapshot): DeviceRow = when {
        !s.ykushPlugged -> DeviceRow(txt(R.string.status_device_hub), StatusTone.BAD, DISCONNECTED)
        UsbRole.HUB in s.usbMissing -> row(R.string.status_device_hub, missing(), StatusAction.USB_PERMISSION)
        else -> DeviceRow(txt(R.string.status_device_hub), StatusTone.OK, CONNECTED)
    }

    /** El conteo: verde con todo verde, rojo con algún rojo y ámbar si sólo hay ámbar. */
    fun countTone(rows: List<DeviceRow>): StatusTone = when {
        rows.any { it.tone == StatusTone.BAD } -> StatusTone.BAD
        rows.any { it.tone == StatusTone.WARN } -> StatusTone.WARN
        else -> StatusTone.OK
    }

    /**
     * Lo que se ve elegido: Altavoz con «parlante» o sin nada en el jack, y si
     * no Auricular. No reescribe el ajuste: cuando vuelve el auricular, vuelve solo.
     */
    fun callRoute(choice: String, jackPresent: Boolean): CallRoute =
        if (choice == CALL_AUDIO_SPEAKER || !jackPresent) CallRoute.SPEAKER else CallRoute.HEADSET

    /**
     * La ayuda debajo del segmentado de Sonido, igual en los dos modos.
     * Altavoz mueve la llamada al parlante y al micrófono de la tablet, pero el
     * estetoscopio sigue sólo en el auricular: por el parlante se acopla
     * ([com.guardiavirtual.berrymed.audio.AudioPick.stethoOutput]).
     */
    fun callHelp(route: CallRoute, jackPresent: Boolean, speakerChosen: Boolean = false): Txt = when {
        // Altavoz elegido a propósito: todo por el parlante, también el estetoscopio.
        speakerChosen -> txt(R.string.status_call_help_speaker)
        !jackPresent -> txt(R.string.status_call_help_no_jack)
        route == CallRoute.HEADSET -> txt(R.string.status_call_help_headset)
        else -> txt(R.string.status_call_help_speaker)
    }
}
