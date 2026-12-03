// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.tele

import androidx.annotation.StringRes
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.txt
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Cómo está la sala de LiveKit. Testing arma su texto («desconectada», «conectada»…). */
enum class RoomState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

/**
 * Lo que hace el streamer en su hilo. [logName] es el nombre de la tarea en
 * el log `[TELE] Falló …`; si falla, Testing muestra [failed], la frase
 * entera, igual a la de antes («Falló prueba manual»).
 */
enum class TeleTask(val logName: String, @StringRes val failed: Int) {
    KIOSK_TOKEN("token del kiosco", R.string.rt_tele_failed_kiosk_token),
    KIOSK_HOME("kiosco al inicio", R.string.rt_tele_failed_kiosk_home),
    ORDER_OTOSCOPE("orden otoscopio", R.string.rt_tele_failed_order_otoscope),
    ORDER_STETHOSCOPE("orden estetoscopio", R.string.rt_tele_failed_order_stethoscope),
    UNPUBLISH("despublicar", R.string.rt_tele_failed_unpublish),
    MANUAL("prueba manual", R.string.rt_tele_failed_manual),
    STOP_MANUAL("cortar la prueba", R.string.rt_tele_failed_stop_manual),
    ROOM_LOST("sala perdida", R.string.rt_tele_failed_room_lost),
    ROOM_LIMIT("tope de la sala", R.string.rt_tele_failed_room_limit),
    ;

    companion object {
        fun order(instrument: Instrument): TeleTask = when (instrument) {
            Instrument.OTOSCOPE -> ORDER_OTOSCOPE
            Instrument.STETHOSCOPE -> ORDER_STETHOSCOPE
        }
    }
}

data class TeleStatus(
    val room: RoomState = RoomState.DISCONNECTED,
    /** La sala del token, como `encounter-{id}`; null si no se pudo leer. */
    val roomName: String? = null,
    /** El instrumento que se está publicando; uno solo a la vez, como en el kiosco. */
    val instrument: Instrument? = null,
    /** Si la sala la abrió la prueba manual de Testing (servidor y token a mano). */
    val manual: Boolean = false,
    /** Cuándo se vio el token en el kiosco, en hora de la tablet; 0 si no hay. */
    val tokenSeenAtMillis: Long = 0L,
    /** Cuándo vence el token para entrar, del JWT; null si no se pudo leer. */
    val tokenExpiresAtMillis: Long? = null,
    /** El último error, o null. */
    val message: Txt? = null,
    /** Encendiendo el otoscopio, todavía sin imagen: el kiosco muestra el cartel de espera. */
    val waitingImage: Boolean = false,
)

/**
 * Lo que el streamer le pide al mundo: LiveKit y los equipos. Todo bloquea y
 * se llama desde el hilo del streamer. Así la máquina de estados se prueba
 * sola, con un falso.
 */
interface TeleBackend {
    /** null si [instrument] se puede usar ahora; si no, el motivo (Panel Local abierto, sin permiso). */
    fun blocked(instrument: Instrument): Txt?

    /** Entra a la sala. null si entró; si no, el motivo (y no queda nada abierto). */
    fun connect(credentials: TeleCredentials): Txt?

    /**
     * Enciende el instrumento y publica su pista. null si quedó publicando; si
     * no, el motivo (y el instrumento queda suelto). Las esperas miran
     * [cancelled] seguido y, si da true, sueltan todo y vuelven enseguida.
     */
    fun publish(instrument: Instrument, cancelled: () -> Boolean): Txt?

    /** Despublica y suelta el instrumento (y apaga el puerto si lo encendió el streamer). */
    fun unpublish(instrument: Instrument)

    /** Sale de la sala y suelta todo. */
    fun disconnect()
}

/**
 * Dueño de la sala de LiveKit de la teleconsulta, como la app del proveedor:
 * el kiosco corre dentro de Berry Med y, al crear el encuentro, navega a una
 * dirección con `serverUrl` y `token`. Apenas aparece el token se entra a la
 * sala, sin publicar nada, y se queda: el token vence a los 15 minutos para
 * entrar, pero LiveKit lo renueva mientras está conectado, y los instrumentos
 * se encienden más tarde. `start_oth`/`start_steth` publican y `stop_*`
 * despublican, uno a la vez. Se sale con un token nuevo (otro paciente),
 * cuando el kiosco vuelve al inicio o a las [MAX_ROOM_MILLIS] en la sala.
 *
 * Todo pasa en un solo hilo ([executor]), en el orden en que llegan las
 * cosas. Publicar el otoscopio puede esperar hasta un minuto la imagen: un
 * `stop`, otra orden, el inicio del kiosco o el Panel Local cortan esa espera
 * desde el hilo que los avisa ([cut]), sin esperar su turno. Los errores van
 * al log `[TELE]` y a [status]; nunca el token. Los motivos llegan como
 * [Txt]: [status] los guarda así, para la pantalla, y el log los escribe en
 * español con [logText].
 */
class TeleStreamer(
    private val backend: TeleBackend,
    private val log: (String) -> Unit,
    private val logText: (Txt) -> String,
    private val executor: Executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "berry-tele").apply { isDaemon = true }
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile var status: TeleStatus = TeleStatus()
        private set

    /** Encendiendo un instrumento: todavía no figura en [status], pero el puerto ya es de la teleconsulta. */
    @Volatile private var publishing = false

    /** El instrumento que se está encendiendo, o null. */
    @Volatile private var waitingFor: Instrument? = null

    /** Si la teleconsulta tiene un instrumento en uso o lo está encendiendo. */
    val usingInstrument: Boolean get() = publishing || status.instrument != null

    /** Cambia con cada corte: una publicación que empezó con otro valor abandona su espera. */
    private val cuts = AtomicLong()

    /** Corta, en el acto, la espera de una publicación en curso o encolada. */
    private fun cut(): Long = cuts.incrementAndGet()

    // Sólo desde el hilo del streamer.
    private var credentials: TeleCredentials? = null
    private var joinedAtMillis = 0L
    private var retried = false

    /** El kiosco cargó una dirección con `serverUrl` y `token`. */
    fun onKioskToken(found: TeleCredentials) {
        run(TeleTask.KIOSK_TOKEN) {
            if (found == credentials) {
                if (status.room == RoomState.CONNECTING || status.room == RoomState.CONNECTED) return@run
                // La misma dirección se avisa más de una vez por carga: un error reciente no se reintenta enseguida.
                if (status.room == RoomState.ERROR && clock() - status.tokenSeenAtMillis < SAME_TOKEN_PAUSE_MILLIS) return@run
            }
            if (status.manual) {
                log("[TELE] El kiosco abrió un encuentro con la prueba de Testing en la sala: se corta la prueba")
            }
            if (status.room != RoomState.DISCONNECTED || status.instrument != null) closeAll("llegó un token nuevo")
            join(found, manual = false)
        }
    }

    /** El kiosco volvió al inicio, al login o al setup: el encuentro terminó. */
    fun onKioskHome() {
        if (!status.manual) cut()
        run(TeleTask.KIOSK_HOME) {
            if (status.manual || credentials == null) return@run
            closeAll("el kiosco volvió al inicio")
            credentials = null
        }
    }

    /** Una orden de Pusher. Sólo publica o despublica: la sala la maneja el token del kiosco. */
    fun order(order: TeleOrder) {
        // Cualquier orden corta la espera en curso, salvo encender otra vez lo mismo.
        if (!status.manual && !(order.start && order.instrument == waitingFor)) cut()
        val ticket = cuts.get()
        run(TeleTask.order(order.instrument)) {
            if (status.manual) {
                log("[TELE] Llegó ${describe(order)} con la prueba de Testing en la sala: se ignora")
                return@run
            }
            if (status.room != RoomState.CONNECTED) {
                log("[TELE] Llegó ${describe(order)} sin sala (el kiosco no mostró un token): se ignora")
                return@run
            }
            val encounter = KioskUrls.encounterOf(status.roomName)
            if (encounter != null && encounter != order.encounterId) {
                log("[TELE] Llegó ${describe(order)} de otro encuentro: se ignora")
                return@run
            }
            if (order.start) {
                publishOnly(order.instrument, ticket)
            } else if (status.instrument == order.instrument) {
                unpublishCurrent("se apagó el ${order.instrument.logName}")
            }
        }
    }

    /**
     * Despublica lo que haya y sigue en la sala: el `stop-monitoring` (llega
     * también al completar los signos, antes de la videollamada) y el Panel
     * Local que se abre. La prueba de Testing sólo con [includeManual].
     */
    fun unpublishAll(reason: String, includeManual: Boolean = false) {
        if (!status.manual || includeManual) cut()
        run(TeleTask.UNPUBLISH) {
            if (status.manual && !includeManual) return@run
            if (status.instrument != null) unpublishCurrent(reason)
        }
    }

    /** La prueba manual de Testing: un servidor y un token hechos a mano, como si los hubiera mostrado el kiosco. */
    fun startManual(serverUrl: String, token: String, instrument: Instrument) {
        val ticket = cut()
        run(TeleTask.MANUAL) {
            val server = serverUrl.trim()
            val jwt = token.trim()
            if (server.isEmpty() || jwt.isEmpty()) {
                status = status.copy(message = txt(R.string.rt_tele_missing_credentials))
                return@run
            }
            val wanted = TeleCredentials(KioskUrls.serverFor(server), jwt)
            if (wanted != credentials || status.room != RoomState.CONNECTED) {
                if (status.room != RoomState.DISCONNECTED || status.instrument != null) closeAll("se abrió la prueba manual de Testing")
                if (!join(wanted, manual = true)) return@run
            }
            publishOnly(instrument, ticket)
        }
    }

    /** Cortar la prueba manual: lo que esté publicando y la sala. */
    fun stopManual() {
        if (status.manual) cut()
        run(TeleTask.STOP_MANUAL) {
            if (!status.manual) return@run
            closeAll("se cortó la prueba de Testing")
            credentials = null
        }
    }

    /**
     * LiveKit avisa que la sala se cayó y no pudo volver. Se suelta todo y,
     * una sola vez y si el token todavía sirve para entrar, se vuelve a entrar.
     */
    fun roomLost(reason: String) {
        cut()
        run(TeleTask.ROOM_LOST) {
            if (status.room != RoomState.CONNECTED) return@run
            log("[TELE] Se cortó la sala: $reason")
            status.instrument?.let(backend::unpublish)
            backend.disconnect()
            val again = credentials
            val fresh = clock() - status.tokenSeenAtMillis < TOKEN_ENTRY_MILLIS
            status = status.copy(room = RoomState.ERROR, instrument = null, message = txt(R.string.rt_tele_room_lost, reason))
            if (again != null && fresh && !retried && !status.manual) {
                retried = true
                log("[TELE] Se vuelve a entrar con el mismo token")
                join(again, manual = false, keepRetry = true)
            }
        }
    }

    /** Se llama seguido (una vez por segundo): el tope de tiempo en la sala. */
    fun tick() {
        run(TeleTask.ROOM_LIMIT) {
            if (status.room != RoomState.CONNECTED || joinedAtMillis == 0L) return@run
            if (clock() - joinedAtMillis < MAX_ROOM_MILLIS) return@run
            closeAll("pasaron ${MAX_ROOM_MILLIS / 3_600_000L} h en la sala")
            credentials = null
        }
    }

    private fun join(found: TeleCredentials, manual: Boolean, keepRetry: Boolean = false): Boolean {
        val info = KioskUrls.tokenInfo(found.token)
        val seenAt = if (keepRetry) status.tokenSeenAtMillis else clock()
        credentials = found
        if (!keepRetry) retried = false
        status = TeleStatus(
            room = RoomState.CONNECTING,
            roomName = info.room,
            manual = manual,
            tokenSeenAtMillis = seenAt,
            tokenExpiresAtMillis = info.expiresAtMillis,
        )
        log("[TELE] Token visto para la sala ${info.room ?: "(sin nombre)"} en ${found.serverUrl}: se entra")
        val reason = backend.connect(found)
        if (reason != null) {
            log("[TELE] ${logText(reason)}")
            status = status.copy(room = RoomState.ERROR, message = reason)
            return false
        }
        joinedAtMillis = clock()
        status = status.copy(room = RoomState.CONNECTED, message = null)
        log("[TELE] En la sala ${info.room ?: "(sin nombre)"}, sin publicar")
        return true
    }

    /**
     * Con la sala abierta: publica [instrument] y, si había otro, primero lo
     * despublica. [ticket] es el valor de los cortes cuando llegó la orden: si
     * cambió, la espera se abandona.
     */
    private fun publishOnly(instrument: Instrument, ticket: Long) {
        publishing = true
        waitingFor = instrument
        try {
            replaceWith(instrument, ticket)
        } finally {
            publishing = false
            waitingFor = null
            if (status.waitingImage) status = status.copy(waitingImage = false)
        }
    }

    private fun replaceWith(instrument: Instrument, ticket: Long) {
        val current = status.instrument
        if (current == instrument) {
            log("[TELE] El ${instrument.logName} ya se está publicando")
            return
        }
        if (current != null) unpublishCurrent("se enciende el ${instrument.logName}")
        val reason = backend.blocked(instrument) ?: publishCuttable(instrument, ticket)
        if (reason != null) {
            // Sigue en la sala: la próxima orden del kiosco vuelve a probar.
            log("[TELE] No se publica el ${instrument.logName}: ${logText(reason)}")
            status = status.copy(instrument = null, message = reason)
            return
        }
        status = status.copy(instrument = instrument, message = null)
        log("[TELE] Publicando el ${instrument.logName}")
    }

    /** El otoscopio espera la imagen con el cartel puesto; cualquier corte posterior a [ticket] la abandona. */
    private fun publishCuttable(instrument: Instrument, ticket: Long): Txt? {
        if (instrument == Instrument.OTOSCOPE) status = status.copy(waitingImage = true)
        return backend.publish(instrument) { cuts.get() != ticket }
    }

    private fun unpublishCurrent(reason: String) {
        val current = status.instrument ?: return
        backend.unpublish(current)
        status = status.copy(instrument = null)
        log("[TELE] Se despublica el ${current.logName}: $reason")
    }

    /** Despublica lo que haya y sale de la sala. */
    private fun closeAll(reason: String) {
        status.instrument?.let(backend::unpublish)
        backend.disconnect()
        joinedAtMillis = 0L
        status = TeleStatus()
        log("[TELE] Sala cerrada: $reason")
    }

    private fun describe(order: TeleOrder) =
        "${if (order.start) "encender" else "apagar"} el ${order.instrument.logName}"

    /** Ningún error del streamer cierra la app: queda en el log y en el estado. */
    private fun run(task: TeleTask, block: () -> Unit) {
        executor.execute {
            try {
                block()
            } catch (error: Throwable) {
                log("[TELE] Falló ${task.logName}: ${error.javaClass.simpleName}")
                try {
                    status.instrument?.let(backend::unpublish)
                } catch (_: Throwable) {
                }
                try {
                    backend.disconnect()
                } catch (_: Throwable) {
                }
                status = status.copy(room = RoomState.ERROR, instrument = null, message = txt(task.failed))
            }
        }
    }

    companion object {
        /** Lo que dura el token para entrar a la sala. */
        const val TOKEN_ENTRY_MILLIS = 15L * 60L * 1_000L

        /** Una dirección con el mismo token que falló hace menos que esto no vuelve a intentar. */
        const val SAME_TOKEN_PAUSE_MILLIS = 10_000L

        /** Tope de seguridad por si el kiosco nunca vuelve al inicio. */
        const val MAX_ROOM_MILLIS = 3L * 60L * 60L * 1_000L
    }
}
