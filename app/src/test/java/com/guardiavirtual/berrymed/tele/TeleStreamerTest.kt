// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.tele

import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.es
import com.guardiavirtual.berrymed.i18n.inLanguage
import com.guardiavirtual.berrymed.i18n.raw
import com.guardiavirtual.berrymed.i18n.txt
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TeleStreamerTest {
    /** Anota cada llamada; las respuestas se cambian por prueba. */
    private class FakeBackend : TeleBackend {
        val calls = ArrayList<String>()
        var blockedReason: Txt? = null
        var connectError: Txt? = null
        var publishError: Txt? = null

        /** Lo que hace la publicación mientras "espera": para simular un corte que llega de otro hilo. */
        var duringPublish: (Instrument) -> Unit = {}
        var sawWaitingImage = false
        var sawCancelled = false
        lateinit var streamer: TeleStreamer

        override fun blocked(instrument: Instrument): Txt? = blockedReason

        override fun connect(credentials: TeleCredentials): Txt? {
            calls += "connect ${credentials.serverUrl}"
            return connectError
        }

        override fun publish(instrument: Instrument, cancelled: () -> Boolean): Txt? {
            calls += "publish ${instrument.logName}"
            sawWaitingImage = streamer.status.waitingImage
            duringPublish(instrument)
            sawCancelled = cancelled()
            if (sawCancelled) return FirstFrame.CANCELLED
            return publishError
        }

        override fun unpublish(instrument: Instrument) {
            calls += "unpublish ${instrument.logName}"
        }

        override fun disconnect() {
            calls += "disconnect"
        }
    }

    private var now = 1_000_000L
    private val backend = FakeBackend()
    private val logs = ArrayList<String>()
    private val streamer = TeleStreamer(backend, log = { logs += it }, logText = ::es, executor = { it.run() }, clock = { now }).also {
        backend.streamer = it
    }

    /** Un JWT de mentira (sin firma válida): sólo importan la sala y el vencimiento. */
    private fun jwt(room: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val body = """{"exp":2000,"video":{"room":"$room","roomJoin":true}}"""
        return "${encoder.encodeToString("{}".toByteArray())}.${encoder.encodeToString(body.toByteArray())}.firma"
    }

    private val first = TeleCredentials("wss://gvm.livekit.cloud", jwt("encounter-e1"))
    private val second = TeleCredentials("wss://gvm.livekit.cloud", jwt("encounter-e2"))

    private fun start(instrument: Instrument, encounter: String = "e1") = streamer.order(TeleOrder(instrument, true, encounter))

    private fun stop(instrument: Instrument, encounter: String = "e1") = streamer.order(TeleOrder(instrument, false, encounter))

    @Test
    fun theTokenOfTheKioskEntersTheRoomWithoutPublishing() {
        streamer.onKioskToken(first)
        assertEquals(listOf("connect wss://gvm.livekit.cloud"), backend.calls)
        assertEquals(RoomState.CONNECTED, streamer.status.room)
        assertEquals("encounter-e1", streamer.status.roomName)
        assertNull(streamer.status.instrument)
        assertEquals(now, streamer.status.tokenSeenAtMillis)
        assertEquals(2_000_000L, streamer.status.tokenExpiresAtMillis)
    }

    @Test
    fun theSameTokenSeenAgainDoesNothing() {
        streamer.onKioskToken(first)
        backend.calls.clear()
        streamer.onKioskToken(first)
        assertEquals(emptyList(), backend.calls)
    }

    @Test
    fun theTokenNeverGoesToTheLog() {
        streamer.onKioskToken(first)
        start(Instrument.OTOSCOPE)
        assertTrue(logs.none { it.contains(first.token) }, logs.joinToString("\n"))
    }

    @Test
    fun ordersPublishAndUnpublishInsideTheRoom() {
        streamer.onKioskToken(first)
        backend.calls.clear()
        start(Instrument.OTOSCOPE)
        start(Instrument.STETHOSCOPE)
        stop(Instrument.STETHOSCOPE)
        assertEquals(listOf("publish otoscopio", "unpublish otoscopio", "publish estetoscopio", "unpublish estetoscopio"), backend.calls)
        // Apagar el último no sale de la sala.
        assertEquals(RoomState.CONNECTED, streamer.status.room)
        assertNull(streamer.status.instrument)
    }

    @Test
    fun stoppingTheInstrumentThatIsNotPublishedLeavesItAlone() {
        streamer.onKioskToken(first)
        start(Instrument.OTOSCOPE)
        backend.calls.clear()
        stop(Instrument.STETHOSCOPE)
        assertEquals(emptyList(), backend.calls)
        assertEquals(Instrument.OTOSCOPE, streamer.status.instrument)
    }

    @Test
    fun anOrderWithoutARoomIsIgnored() {
        start(Instrument.OTOSCOPE)
        assertEquals(emptyList(), backend.calls)
        assertEquals(RoomState.DISCONNECTED, streamer.status.room)
    }

    @Test
    fun anOrderOfAnotherEncounterIsIgnored() {
        streamer.onKioskToken(first)
        backend.calls.clear()
        start(Instrument.OTOSCOPE, "e2")
        assertEquals(emptyList(), backend.calls)
    }

    @Test
    fun theEndOfTheVitalSignsOnlyUnpublishes() {
        streamer.onKioskToken(first)
        start(Instrument.STETHOSCOPE)
        backend.calls.clear()
        streamer.unpublishAll("fin de la toma de signos")
        assertEquals(listOf("unpublish estetoscopio"), backend.calls)
        assertEquals(RoomState.CONNECTED, streamer.status.room)
    }

    @Test
    fun aNewTokenLeavesTheOldRoomAndEntersTheNewOne() {
        streamer.onKioskToken(first)
        start(Instrument.OTOSCOPE)
        backend.calls.clear()
        streamer.onKioskToken(second)
        assertEquals(listOf("unpublish otoscopio", "disconnect", "connect wss://gvm.livekit.cloud"), backend.calls)
        assertEquals("encounter-e2", streamer.status.roomName)
    }

    @Test
    fun theKioskBackHomeLeavesTheRoom() {
        streamer.onKioskToken(first)
        start(Instrument.STETHOSCOPE)
        backend.calls.clear()
        streamer.onKioskHome()
        assertEquals(listOf("unpublish estetoscopio", "disconnect"), backend.calls)
        assertEquals(TeleStatus(), streamer.status)
        // Otra vez en el inicio, nada.
        backend.calls.clear()
        streamer.onKioskHome()
        assertEquals(emptyList(), backend.calls)
    }

    @Test
    fun afterThreeHoursTheRoomCloses() {
        streamer.onKioskToken(first)
        backend.calls.clear()
        now += TeleStreamer.MAX_ROOM_MILLIS - 1
        streamer.tick()
        assertEquals(emptyList(), backend.calls)
        now += 1
        streamer.tick()
        assertEquals(listOf("disconnect"), backend.calls)
        assertEquals(RoomState.DISCONNECTED, streamer.status.room)
    }

    @Test
    fun anOrderWithTheLocalPanelOpenIsIgnoredAndTheRoomStays() {
        streamer.onKioskToken(first)
        backend.calls.clear()
        backend.blockedReason = txt(R.string.rt_tele_local_open)
        start(Instrument.OTOSCOPE)
        assertEquals(emptyList(), backend.calls)
        assertEquals(RoomState.CONNECTED, streamer.status.room)
        assertEquals("el Panel Local está abierto", streamer.status.message?.let(::es))
    }

    @Test
    fun anInstrumentThatDoesNotOpenKeepsTheRoom() {
        streamer.onKioskToken(first)
        backend.publishError = raw("El otoscopio no aparece")
        start(Instrument.OTOSCOPE)
        assertEquals(RoomState.CONNECTED, streamer.status.room)
        assertNull(streamer.status.instrument)
        assertEquals("El otoscopio no aparece", streamer.status.message?.let(::es))
    }

    @Test
    fun aRoomThatDoesNotOpenIsNotRetriedOnEveryLoadOfTheSamePage() {
        backend.connectError = raw("No se pudo entrar a la sala")
        streamer.onKioskToken(first)
        streamer.onKioskToken(first)
        assertEquals(listOf("connect wss://gvm.livekit.cloud"), backend.calls)
        assertEquals(RoomState.ERROR, streamer.status.room)
    }

    @Test
    fun aLostRoomIsEnteredAgainOnceWhileTheTokenStillServes() {
        streamer.onKioskToken(first)
        start(Instrument.STETHOSCOPE)
        backend.calls.clear()
        now += 60_000
        streamer.roomLost("signal_close")
        assertEquals(listOf("unpublish estetoscopio", "disconnect", "connect wss://gvm.livekit.cloud"), backend.calls)
        assertEquals(RoomState.CONNECTED, streamer.status.room)
        // La segunda caída ya no reintenta.
        backend.calls.clear()
        streamer.roomLost("signal_close")
        assertEquals(listOf("disconnect"), backend.calls)
        assertEquals(RoomState.ERROR, streamer.status.room)
    }

    @Test
    fun aLostRoomWithAnOldTokenIsNotEnteredAgain() {
        streamer.onKioskToken(first)
        backend.calls.clear()
        now += TeleStreamer.TOKEN_ENTRY_MILLIS
        streamer.roomLost("signal_close")
        assertEquals(listOf("disconnect"), backend.calls)
        assertEquals(RoomState.ERROR, streamer.status.room)
    }

    @Test
    fun theManualTestIsNotTouchedByOrdersAndTheKioskTokenReplacesIt() {
        streamer.startManual(" ws://10.0.2.2:7880 ", jwt("prueba"), Instrument.STETHOSCOPE)
        assertEquals(listOf("connect ws://10.0.2.2:7880", "publish estetoscopio"), backend.calls)
        assertTrue(streamer.status.manual)
        backend.calls.clear()
        start(Instrument.OTOSCOPE)
        streamer.unpublishAll("fin de la toma de signos")
        streamer.onKioskHome()
        assertEquals(emptyList(), backend.calls)
        streamer.onKioskToken(first)
        assertEquals(listOf("unpublish estetoscopio", "disconnect", "connect wss://gvm.livekit.cloud"), backend.calls)
        assertEquals(false, streamer.status.manual)
    }

    @Test
    fun theManualTestNeedsServerAndToken() {
        streamer.startManual("", "jwt", Instrument.OTOSCOPE)
        assertEquals(emptyList(), backend.calls)
        assertEquals("Faltan el servidor o el token", streamer.status.message?.let(::es))
    }

    @Test
    fun theLocalPanelCutsTheManualTestToo() {
        streamer.startManual("ws://10.0.2.2:7880", jwt("prueba"), Instrument.OTOSCOPE)
        backend.calls.clear()
        streamer.unpublishAll("se abrió el Panel Local", includeManual = true)
        assertEquals(listOf("unpublish otoscopio"), backend.calls)
        streamer.stopManual()
        assertEquals(listOf("unpublish otoscopio", "disconnect"), backend.calls)
    }

    @Test
    fun anExceptionDoesNotEscapeAndReleasesEverything() {
        val failing = object : TeleBackend by backend {
            override fun publish(instrument: Instrument, cancelled: () -> Boolean): Txt? = throw IllegalStateException("roto")
        }
        val logs = ArrayList<String>()
        val streamer = TeleStreamer(failing, log = { logs += it }, logText = ::es, executor = { it.run() }, clock = { now })
        streamer.onKioskToken(first)
        streamer.order(TeleOrder(Instrument.OTOSCOPE, true, "e1"))
        assertEquals(RoomState.ERROR, streamer.status.room)
        assertEquals("disconnect", backend.calls.last())
        // El log lleva el nombre interno de la tarea; Testing, la frase entera de esa tarea.
        assertEquals("[TELE] Falló orden otoscopio: IllegalStateException", logs.last())
        assertEquals("Falló orden otoscopio", streamer.status.message?.let(::es))
    }

    /** Lo que muestra Testing cuando falla una tarea es lo de antes: «Falló» y el nombre de la tarea del log. */
    @Test
    fun eachTaskThatFailsShowsTheSameSentenceAsBefore() {
        for (task in TeleTask.entries) {
            assertEquals("Falló ${task.logName}", es(txt(task.failed)), task.name)
        }
        assertEquals(TeleTask.ORDER_OTOSCOPE, TeleTask.order(Instrument.OTOSCOPE))
        assertEquals("orden ${Instrument.STETHOSCOPE.logName}", TeleTask.order(Instrument.STETHOSCOPE).logName)
    }

    /** A17: el motivo es un texto sin idioma; la línea de log lo escribe en español con el resolvedor que recibe. */
    @Test
    fun aReasonGoesToTheLogInSpanish() {
        streamer.onKioskToken(first)
        backend.blockedReason = txt(R.string.rt_tele_local_open)
        start(Instrument.OTOSCOPE)
        assertEquals("[TELE] No se publica el otoscopio: el Panel Local está abierto", logs.last())
        backend.blockedReason = null
        backend.connectError = txt(R.string.rt_tele_join_failed, "Failed to connect to localhost/127.0.0.1:1")
        streamer.onKioskToken(second)
        assertEquals("[TELE] No se pudo entrar a la sala: Failed to connect to localhost/127.0.0.1:1", logs.last())
        assertEquals("No se pudo entrar a la sala: Failed to connect to localhost/127.0.0.1:1", streamer.status.message?.let(::es))
    }

    /** A17: con la pantalla en inglés, Testing muestra el mensaje en inglés y el log lo sigue escribiendo en español. */
    @Test
    fun theScreenInEnglishTheLogInSpanish() {
        backend.connectError = txt(R.string.rt_tele_join_failed, "timeout")
        streamer.onKioskToken(first)
        assertEquals("Couldn't join the room: timeout", streamer.status.message?.inLanguage("en"))
        assertEquals("Não foi possível entrar na sala: timeout", streamer.status.message?.inLanguage("pt"))
        assertEquals("[TELE] No se pudo entrar a la sala: timeout", logs.last())
    }

    @Test
    fun aLostRoomShowsWhy() {
        streamer.onKioskToken(first)
        now += TeleStreamer.TOKEN_ENTRY_MILLIS
        streamer.roomLost("signal_close")
        assertEquals("Se cortó la sala: signal_close", streamer.status.message?.let(::es))
        assertTrue("[TELE] Se cortó la sala: signal_close" in logs, logs.joinToString("\n"))
    }

    @Test
    fun theOtoscopeWaitsForItsImageWithTheNoticeAndTheStethoscopeDoesNot() {
        streamer.onKioskToken(first)
        start(Instrument.OTOSCOPE)
        assertTrue(backend.sawWaitingImage)
        assertEquals(false, streamer.status.waitingImage)
        assertEquals(Instrument.OTOSCOPE, streamer.status.instrument)
        start(Instrument.STETHOSCOPE)
        assertEquals(false, backend.sawWaitingImage)
    }

    @Test
    fun aStopWhileWaitingCutsTheWaitAtOnce() {
        streamer.onKioskToken(first)
        // El stop llega mientras la publicación espera: corta antes de que le toque su turno.
        backend.duringPublish = { stop(Instrument.OTOSCOPE) }
        start(Instrument.OTOSCOPE)
        assertTrue(backend.sawCancelled)
        assertNull(streamer.status.instrument)
        assertEquals(false, streamer.status.waitingImage)
    }

    @Test
    fun theKioskBackHomeCutsTheWaitToo() {
        streamer.onKioskToken(first)
        backend.duringPublish = { streamer.onKioskHome() }
        start(Instrument.OTOSCOPE)
        assertTrue(backend.sawCancelled)
    }

    @Test
    fun theSameStartAgainDoesNotCutTheWait() {
        streamer.onKioskToken(first)
        var again = true
        backend.duringPublish = {
            if (again) {
                again = false
                start(Instrument.OTOSCOPE)
            }
        }
        start(Instrument.OTOSCOPE)
        assertEquals(false, backend.sawCancelled)
    }
}
