// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.panel

import com.guardiavirtual.berrymed.audio.StethoFilter
import com.guardiavirtual.berrymed.audio.StethoRecording
import com.guardiavirtual.berrymed.i18n.es
import com.guardiavirtual.berrymed.i18n.inLanguage
import com.guardiavirtual.berrymed.i18n.panelFormatIn
import com.guardiavirtual.berrymed.otoscope.OtoscopePower
import com.guardiavirtual.berrymed.protocol.EcgInfo
import com.guardiavirtual.berrymed.protocol.LiveFeed
import com.guardiavirtual.berrymed.protocol.NO_PAIR
import com.guardiavirtual.berrymed.protocol.Pm6750Protocol
import com.guardiavirtual.berrymed.protocol.VitalSigns
import com.guardiavirtual.berrymed.service.LocalSnapshot
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PanelUiTest {
    private val zone = ZoneId.of("America/Argentina/Buenos_Aires")

    /** Los formatos del español, leídos del diccionario como los arma la pantalla. */
    private val format = panelFormatIn()

    /** Un estado como se lee en español: el texto y su tono. */
    private fun Status.read() = Pair(es(text), tone)
    private fun shown(text: String, tone: Tone) = Pair(text, tone)

    /** Un tile como se lee en español. */
    private fun Tile.read() = Pair(enabled, status.read())

    private fun at(hour: Int, minute: Int): Long =
        LocalDateTime.of(2026, 10, 29, hour, minute).atZone(zone).toInstant().toEpochMilli()

    /** Una plaqueta transmitiendo con todo en orden y nada más enchufado. */
    private fun snapshot(
        berryUp: Boolean = true,
        lastDataAge: Double? = 0.2,
        vitals: VitalSigns = VitalSigns(heartRate = "71", spo2Pulse = "98/73", respRate = "17"),
        ecgInfo: EcgInfo = EcgInfo(leadOff = false, weakSignal = false),
        thermoConnected: Boolean = false,
        thermoUnconfirmed: Boolean = false,
        thermoReading: String? = null,
        thermoAtMillis: Long? = null,
        nibpRunning: Boolean = false,
        nibp: LiveFeed.NibpState = LiveFeed.NibpState(status = -1, cuffMmhg = 0),
        nibpAsked: Boolean = true,
        nibpAtMillis: Long? = null,
        stethoPlugged: Boolean = false,
        stethoAvailable: Boolean = false,
        stethoStarting: Boolean = false,
        stethoRunning: Boolean = false,
        stethoFilter: StethoFilter = StethoFilter.DEFAULT,
        stethoRecordingSeconds: Double? = null,
        stethoRecordings: List<StethoRecording> = emptyList(),
        stethoReplaying: Int? = null,
        otoscopePlugged: Boolean = false,
        otoscopeAvailable: Boolean = false,
        otoscopeState: OtoscopePower.State = OtoscopePower.State.OFF,
    ) = LocalSnapshot(
        berryUp = berryUp,
        lastDataAge = lastDataAge,
        vitals = vitals,
        ecgInfo = ecgInfo,
        thermoConnected = thermoConnected,
        thermoUnconfirmed = thermoUnconfirmed,
        thermoReading = thermoReading,
        thermoAtMillis = thermoAtMillis,
        nibpRunning = nibpRunning,
        nibp = nibp,
        nibpAsked = nibpAsked,
        nibpAtMillis = nibpAtMillis,
        stethoPlugged = stethoPlugged,
        stethoAvailable = stethoAvailable,
        stethoStarting = stethoStarting,
        stethoRunning = stethoRunning,
        stethoPlaying = false,
        stethoFilter = stethoFilter,
        stethoRecordingSeconds = stethoRecordingSeconds,
        stethoRecordings = stethoRecordings,
        stethoReplaying = stethoReplaying,
        otoscopePlugged = otoscopePlugged,
        otoscopeAvailable = otoscopeAvailable,
        otoscopeState = otoscopeState,
    )

    /** Una presión medida como se lee en español: valor, media y hora. */
    private fun PressureCard.read(): Triple<String, String, String> {
        this as PressureCard.Result
        return Triple(value, mean, es(at))
    }

    private fun build(s: LocalSnapshot, now: Long = at(10, 12), screen: ScreenState = ScreenState()) =
        PanelUi(format).build(s, now, screen, zone)

    @Test
    fun ecgSignal() {
        assertEquals(shown("Señal buena", Tone.OK), PanelUi.signal(snapshot()).read())
        assertEquals(shown("Señal débil", Tone.WARN), PanelUi.signal(snapshot(ecgInfo = EcgInfo(leadOff = false, weakSignal = true))).read())
        assertEquals(Tone.FAINT, PanelUi.signal(snapshot(ecgInfo = EcgInfo(leadOff = true))).tone)
        assertEquals("Sin señal", es(PanelUi.signal(snapshot(ecgInfo = EcgInfo())).text))
        assertEquals("Sin señal", es(PanelUi.signal(snapshot(lastDataAge = 7.0)).text))
        assertEquals("Sin señal", es(PanelUi.signal(snapshot(berryUp = false)).text))
    }

    @Test
    fun heartNoteTellsLooseElectrodesOrArrhythmia() {
        assertEquals("", es(PanelUi.heartNote(snapshot())))
        assertEquals("Electrodos sueltos", es(PanelUi.heartNote(snapshot(ecgInfo = EcgInfo(leadOff = true)))))
        assertEquals("taquicardia", es(PanelUi.heartNote(snapshot(ecgInfo = EcgInfo(leadOff = false, hrv = "taquicardia")))))
        // Las reglas comparan el texto sin idioma: el panel lateral pregunta si son los electrodos sueltos.
        assertEquals(PanelUi.LEADS_OFF, PanelUi.heartNote(snapshot(ecgInfo = EcgInfo(leadOff = true))))
    }

    @Test
    fun pressureResultCarriesMeanAndTime() {
        val s = snapshot(
            vitals = VitalSigns(nibp = "120/80"),
            nibp = LiveFeed.NibpState(status = 0, cuffMmhg = 0),
            nibpAtMillis = at(10, 7),
        )
        assertEquals(Triple("120/80", "(93)", "10:07 · hace 5 min"), build(s).pressure.read())
        assertEquals(Triple("120/80", "(93)", "10:07 · recién"), build(s, now = at(10, 7)).pressure.read())
        // Una presión de antes de abrir el panel, sin hora conocida.
        assertEquals(Triple("120/80", "(93)", ""), build(s.copy(nibpAtMillis = null)).pressure.read())
    }

    @Test
    fun pressureNeverMeasuredOrWithoutResult() {
        assertEquals(PressureCard.Empty, build(snapshot(vitals = VitalSigns(nibp = NO_PAIR))).pressure)
        // BIT5~2 = 0x4: manguito flojo, un final de la plaqueta sin presión.
        val looseCuff = LiveFeed.NibpState(status = 0x4 shl 2, cuffMmhg = 0)
        assertTrue(Pm6750Protocol.nibpIsTerminal(looseCuff.status))
        assertEquals(PressureCard.NoResult, build(snapshot(nibp = looseCuff)).pressure)
        // Cancelada mientras inflaba: la plaqueta no llegó a mandar un final.
        val inflating = LiveFeed.NibpState(status = 0x1 shl 2, cuffMmhg = 120)
        assertEquals(PressureCard.NoResult, build(snapshot(nibp = inflating)).pressure)
    }

    @Test
    fun pressureStaysEmptyUntilMeasuredInThisOpening() {
        // El parser trae la presión de la persona anterior, con su final y su hora: no se ve.
        val before = snapshot(
            vitals = VitalSigns(nibp = "120/80"),
            nibp = LiveFeed.NibpState(status = 0, cuffMmhg = 0),
            nibpAsked = false,
            nibpAtMillis = at(10, 7),
        )
        assertEquals(PressureCard.Empty, build(before).pressure)
        // Tampoco "sin resultado" por un final viejo.
        val looseCuff = LiveFeed.NibpState(status = 0x4 shl 2, cuffMmhg = 0)
        assertEquals(PressureCard.Empty, build(snapshot(nibp = looseCuff, nibpAsked = false)).pressure)
        // Con Medir, la de ahora se ve como siempre.
        assertEquals(Triple("120/80", "(93)", "10:07 · hace 5 min"), build(before.copy(nibpAsked = true)).pressure.read())
    }

    @Test
    fun theEcgStartsAt25MmPerSecond10MmPerMvAndSevenLeads() {
        assertEquals(PanelUi.DEFAULT_SPEED, PanelUi.SPEEDS[PanelUi.START_SPEED])
        assertEquals(PanelUi.DEFAULT_GAIN, PanelUi.GAINS[PanelUi.START_GAIN])
        assertEquals(EcgLeads.SEVEN, EcgLeads.entries[PanelUi.START_LEADS])
    }

    @Test
    fun theLockShowsTheSessionNoticeWithoutTypingAnything() {
        val session = "Hay una consulta enviando: el Panel Local espera a que termine."
        assertEquals(session, PanelUi.lockMessage(sessionActive = true, pinNotice = "", sessionNotice = session))
        assertEquals("", PanelUi.lockMessage(sessionActive = false, pinNotice = "", sessionNotice = session))
        // Sin consulta, un "PIN incorrecto" recién mostrado queda.
        assertEquals("PIN incorrecto", PanelUi.lockMessage(sessionActive = false, pinNotice = "PIN incorrecto", sessionNotice = session))
    }

    @Test
    fun pressureMeasuringShowsCuffAndProgress() {
        val card = build(snapshot(nibpRunning = true, nibp = LiveFeed.NibpState(status = 4, cuffMmhg = 129))).pressure
        card as PressureCard.Measuring
        assertEquals("129", card.cuff)
        assertEquals(PanelUi.MEASURING, card.phase)
        assertEquals("Midiendo…", es(card.phase))
        assertEquals(129f / 175f, card.progress, 0.001f)
        val over = build(snapshot(nibpRunning = true, nibp = LiveFeed.NibpState(status = 4, cuffMmhg = 200))).pressure
        assertEquals(1f, (over as PressureCard.Measuring).progress)
        val none = build(snapshot(nibpRunning = true, nibp = LiveFeed.NibpState(status = -1, cuffMmhg = 0))).pressure
        assertEquals("—", (none as PressureCard.Measuring).cuff)
    }

    @Test
    fun phaseInflatesWhileRisingAndMeasuresWhileFalling() {
        val ui = PanelUi(format)
        assertEquals(PanelUi.MEASURING, ui.phase(true, 0))
        assertEquals(PanelUi.MEASURING, ui.phase(true, 20))
        assertEquals(PanelUi.INFLATING, ui.phase(true, 60))
        assertEquals("Inflando…", es(ui.phase(true, 60)))
        assertEquals(PanelUi.INFLATING, ui.phase(true, 170))
        assertEquals(PanelUi.MEASURING, ui.phase(true, 160))
        assertEquals(PanelUi.MEASURING, ui.phase(true, 160))
        assertEquals("", es(ui.phase(false, 0)))
        // La medición siguiente arranca sin el valor de la anterior.
        assertEquals(PanelUi.MEASURING, ui.phase(true, 150))
    }

    @Test
    fun temperatureCard() {
        assertEquals(TempCard.Disconnected, PanelUi.temperature(snapshot(), format, zone))
        // Desconectado manda aunque haya quedado una lectura.
        assertEquals(TempCard.Disconnected, PanelUi.temperature(snapshot(thermoReading = "36.6"), format, zone))
        // Un equipo que no contestó whois: una medición lo confirma. Con el termómetro conectado no cuenta.
        assertEquals(TempCard.Unconfirmed, PanelUi.temperature(snapshot(thermoUnconfirmed = true), format, zone))
        assertEquals(TempCard.Waiting, PanelUi.temperature(snapshot(thermoConnected = true, thermoUnconfirmed = true), format, zone))
        assertEquals(TempCard.Waiting, PanelUi.temperature(snapshot(thermoConnected = true), format, zone))
        assertEquals(TempCard.Waiting, PanelUi.temperature(snapshot(thermoConnected = true, thermoReading = "-"), format, zone))
        val reading = PanelUi.temperature(snapshot(thermoConnected = true, thermoReading = "36.6", thermoAtMillis = at(10, 12)), format, zone)
        reading as TempCard.Reading
        assertEquals(Pair("36,6", "IR · 10:12"), Pair(reading.value, es(reading.at)))
        val noTime = PanelUi.temperature(snapshot(thermoConnected = true, thermoReading = "36.6"), format, zone) as TempCard.Reading
        assertEquals("IR", es(noTime.at))
    }

    @Test
    fun dockTilesWithoutHardwareSayDisconnectedAndDoNotOpen() {
        val state = build(snapshot(), screen = ScreenState(camera = CameraState.LIVE))
        assertEquals(Pair(false, shown("desconectado", Tone.FAINT)), state.otoscopeTile.read())
        assertEquals(Pair(false, shown("desconectado", Tone.FAINT)), state.stethoscopeTile.read())
        assertEquals(Pair(true, shown("Lista", Tone.MUTED)), state.cameraTile.read())
        val noCamera = build(snapshot(), screen = ScreenState(camera = CameraState.MISSING))
        assertEquals(Pair(false, shown("desconectado", Tone.FAINT)), noCamera.cameraTile.read())
    }

    @Test
    fun dockTilesWithHardware() {
        val off = build(snapshot(otoscopeAvailable = true, stethoAvailable = true))
        assertTrue(off.otoscopeTile.enabled)
        assertEquals("Apagado", es(off.otoscopeTile.status.text))
        assertEquals(shown("Conectado", Tone.MUTED), off.stethoscopeTile.status.read())
        val on = build(
            snapshot(otoscopeAvailable = true, otoscopeState = OtoscopePower.State.ON, stethoAvailable = true, stethoRunning = true),
            screen = ScreenState(otoscopePath = OtoscopePower.Path.UVC, camera = CameraState.PAUSED),
        )
        // Abierto y sin cuadros todavía (falta elegir «Computer» en el otoscopio): no dice "En vivo".
        assertEquals(shown("Esperando imagen", Tone.WARN), on.otoscopeTile.status.read())
        assertEquals(shown("Esperando imagen", Tone.WARN), on.otoscopeStatus.read())
        val measured = build(
            snapshot(otoscopeAvailable = true, otoscopeState = OtoscopePower.State.ON),
            screen = ScreenState(otoscopePath = OtoscopePower.Path.UVC, otoscopeFps = 29),
        )
        assertEquals(shown("En vivo · UVC · 29 cuadros/s", Tone.OK), measured.otoscopeStatus.read())
        assertEquals(shown("En vivo", Tone.OK), measured.otoscopeTile.status.read())
        assertEquals(shown("Escuchando", Tone.OK), on.stethoscopeTile.status.read())
        assertEquals(shown("En pausa", Tone.WARN), on.cameraTile.status.read())
        // Por Camera2, el mismo texto con su nombre.
        val camera2 = build(
            snapshot(otoscopeAvailable = true, otoscopeState = OtoscopePower.State.ON),
            screen = ScreenState(otoscopePath = OtoscopePower.Path.CAMERA2, otoscopeFps = 30),
        )
        assertEquals(shown("En vivo · Camera2 · 30 cuadros/s", Tone.OK), camera2.otoscopeStatus.read())
        val waiting = build(snapshot(otoscopeAvailable = true, otoscopeState = OtoscopePower.State.WAITING_CAMERA))
        assertEquals(shown("Conectando", Tone.WARN), waiting.otoscopeTile.status.read())
    }

    @Test
    fun anOpenDeviceCanAlwaysBeClosedFromItsTile() {
        val state = build(snapshot(), screen = ScreenState(openDevice = PanelDevice.OTOSCOPE))
        assertTrue(state.otoscopeTile.enabled)
        assertFalse(state.stethoscopeTile.enabled)
    }

    @Test
    fun cameraHeaderSaysWhichLens() {
        assertEquals("En vivo · trasera", es(PanelUi.cameraStatus(ScreenState(camera = CameraState.LIVE)).text))
        assertEquals("En vivo · frontal", es(PanelUi.cameraStatus(ScreenState(camera = CameraState.LIVE, cameraFront = true)).text))
    }

    @Test
    fun measureNeedsTheBoardAndNoMeasurementRunning() {
        assertTrue(build(snapshot()).canMeasure)
        assertFalse(build(snapshot(berryUp = false)).canMeasure)
        assertFalse(build(snapshot(nibpRunning = true)).canMeasure)
    }

    @Test
    fun vitalsUseLongDashesAndComma() {
        val state = build(snapshot(vitals = VitalSigns(heartRate = "- -", spo2Pulse = "97/-", respRate = "16")))
        assertEquals("—", state.heartRate)
        assertEquals("97 %", es(state.saturation))
        assertEquals("—", state.pulse)
        assertEquals("16", state.respiration)
    }

    @Test
    fun gainAndSpeedSegments() {
        assertEquals(0.5f, PanelUi.gainFactor(5f))
        assertEquals(1f, PanelUi.gainFactor(EcgPaperView.MM_PER_MV))
        assertEquals(2f, PanelUi.gainFactor(20f))
        assertEquals(listOf("12,5", "25", "50"), PanelUi.SPEEDS.map { PanelUi.speedLabel(it, format) })
        // 100 mm de pantalla: 8 s a 12,5 mm/s, 4 s a 25 y 2 s a 50, a 250 muestras por segundo.
        val samples = PanelUi.SPEEDS.map { SweepTrace.samplesPerScreen(1000f, 10f, it, 250f) }
        assertEquals(listOf(2000, 1000, 500), samples)
    }

    @Test
    fun leadModes() {
        assertEquals(listOf("II"), EcgLeads.II.leads)
        assertEquals(listOf("I", "II", "III"), EcgLeads.THREE.leads)
        assertEquals(7, EcgLeads.SEVEN.leads.size)
    }

    @Test
    fun stethoscopeVolumeStepsByOneBetweenZeroAndTen() {
        assertEquals(7, PanelUi.stethoVolumeStep(6, up = true))
        assertEquals(5, PanelUi.stethoVolumeStep(6, up = false))
        assertEquals(10, PanelUi.stethoVolumeStep(10, up = true))
        assertEquals(0, PanelUi.stethoVolumeStep(0, up = false))
        assertEquals(1, PanelUi.stethoVolumeStep(0, up = true))
    }

    @Test
    fun heartNoteAsksForAttentionWithLeadsOffOrAnArrhythmia() {
        assertTrue(PanelUi.heartNoteAlert(snapshot(ecgInfo = EcgInfo(leadOff = true))))
        assertTrue(PanelUi.heartNoteAlert(snapshot(ecgInfo = EcgInfo(leadOff = false, hrv = "taquicardia"))))
        assertTrue(PanelUi.heartNoteAlert(snapshot(ecgInfo = EcgInfo(leadOff = false, hrv = "paro"))))
        assertFalse(PanelUi.heartNoteAlert(snapshot(ecgInfo = EcgInfo(leadOff = false, hrv = "normal"))))
        assertFalse(PanelUi.heartNoteAlert(snapshot(ecgInfo = EcgInfo(leadOff = false, hrv = "analizando"))))
        assertFalse(PanelUi.heartNoteAlert(snapshot(ecgInfo = EcgInfo(leadOff = false))))
    }

    @Test
    fun stethoscopePrimaryOnlyListensWhileRecordingIsUnavailable() {
        assertFalse(PanelUi.RECORDING_AVAILABLE)
        val idle = PanelUi.stethoButtons(snapshot(stethoAvailable = true))
        assertEquals(StethoButtons(StethoPrimary.LISTEN, primaryEnabled = true, stopEnabled = false, remaining = 15, filters = true), idle)
        assertFalse(PanelUi.stethoButtons(snapshot()).primaryEnabled)
        // Encendiendo: ya es Parar, para poder cortar la espera.
        assertEquals(StethoPrimary.STOP, PanelUi.stethoButtons(snapshot(stethoAvailable = true, stethoStarting = true)).primary)
        val listening = PanelUi.stethoButtons(snapshot(stethoAvailable = true, stethoRunning = true))
        // Sin Grabar: un solo botón, que mientras escucha es Parar.
        assertEquals(StethoButtons(StethoPrimary.STOP, primaryEnabled = true, stopEnabled = true, remaining = 15, filters = true), listening)
    }

    @Test
    fun recordingCountsDownAndLocksTheFilter() {
        val s = snapshot(stethoAvailable = true, stethoRunning = true, stethoRecordingSeconds = 2.0)
        assertEquals(
            StethoButtons(StethoPrimary.RECORDING, primaryEnabled = true, stopEnabled = true, remaining = 13, filters = false),
            PanelUi.stethoButtons(s),
        )
        assertEquals(15, PanelUi.recordingRemaining(0.0))
        assertEquals(15, PanelUi.recordingRemaining(0.5))
        assertEquals(1, PanelUi.recordingRemaining(14.2))
        assertEquals(0, PanelUi.recordingRemaining(15.0))
        val state = build(s)
        assertEquals(shown("Grabando", Tone.RECORDING), state.stethoscopeStatus.read())
        assertEquals(shown("Grabando · 13 s", Tone.RECORDING), state.stethoscopeTile.status.read())
    }

    @Test
    fun recordingsShowNewestFirstWithTheirTimeAndWhichOneIsPlaying() {
        val list = listOf(
            StethoRecording(1, StethoFilter.HEART, at(10, 5), ShortArray(0)),
            StethoRecording(2, StethoFilter.LUNG, at(10, 9), ShortArray(0)),
        )
        val rows = build(snapshot(stethoAvailable = true, stethoRecordings = list, stethoReplaying = 1)).recordings
        assertEquals(
            listOf(
                RecordingRow(2, StethoFilter.LUNG, "10:09", playing = false),
                RecordingRow(1, StethoFilter.HEART, "10:05", playing = true),
            ),
            rows,
        )
        assertTrue(build(snapshot()).recordings.isEmpty())
        val replaying = build(snapshot(stethoAvailable = true, stethoRecordings = list, stethoReplaying = 2))
        assertEquals(shown("Reproduciendo", Tone.OK), replaying.stethoscopeStatus.read())
    }

    @Test
    fun theFilterComesFromTheRuntime() {
        assertEquals(StethoFilter.HEART, build(snapshot()).stethoFilter)
        assertEquals(StethoFilter.WIDE, build(snapshot(stethoFilter = StethoFilter.WIDE)).stethoFilter)
    }

    @Test
    fun liveVideoFreezesWithHelpAndItsOwnButton() {
        assertEquals(VideoButtons(VideoPrimary.FREEZE, discard = false, help = true), PanelUi.videoButtons(VideoMode.LIVE))
    }

    @Test
    fun frozenVideoSavesOrDiscards() {
        assertEquals(VideoButtons(VideoPrimary.SAVE, discard = true, help = false), PanelUi.videoButtons(VideoMode.FROZEN))
    }

    @Test
    fun aSavedCaptureIsNotSavedAgain() {
        assertEquals(VideoButtons(null, discard = true, help = false, backToLive = true), PanelUi.videoButtons(VideoMode.REVIEW))
        // Congelado sin guardar sí se descarta: el botón sigue diciendo "Descartar y volver".
        assertFalse(PanelUi.videoButtons(VideoMode.FROZEN).backToLive)
    }

    /** El mismo Panel Local leído en inglés y en portugués, con los formatos de cada diccionario. */
    @Test
    fun theSamePanelInOtherLanguages() {
        assertEquals("Weak signal", PanelUi.signal(snapshot(ecgInfo = EcgInfo(leadOff = false, weakSignal = true))).text.inLanguage("en"))
        assertEquals("Sinal fraco", PanelUi.signal(snapshot(ecgInfo = EcgInfo(leadOff = false, weakSignal = true))).text.inLanguage("pt"))
        assertEquals("Leads off", PanelUi.heartNote(snapshot(ecgInfo = EcgInfo(leadOff = true))).inLanguage("en"))
        assertEquals("Eletrodos soltos", PanelUi.heartNote(snapshot(ecgInfo = EcgInfo(leadOff = true))).inLanguage("pt"))
        assertEquals("tachycardia", PanelUi.heartNote(snapshot(ecgInfo = EcgInfo(leadOff = false, hrv = "taquicardia"))).inLanguage("en"))
        assertEquals("Inflating…", PanelUi.INFLATING.inLanguage("en"))
        assertEquals("Insuflando…", PanelUi.INFLATING.inLanguage("pt"))

        val s = snapshot(vitals = VitalSigns(nibp = "120/80", spo2Pulse = "97/72"), nibp = LiveFeed.NibpState(status = 0, cuffMmhg = 0), nibpAtMillis = at(10, 7))
        for ((language, ago, percent) in listOf(Triple("en", "10:07 · 5 min ago", "97%"), Triple("pt", "10:07 · há 5 min", "97%"))) {
            val state = PanelUi(panelFormatIn(language)).build(s, at(10, 12), ScreenState(), zone)
            val pressure = state.pressure as PressureCard.Result
            assertEquals(ago, pressure.at.inLanguage(language))
            assertEquals(percent, state.saturation.inLanguage(language))
        }
    }
}
