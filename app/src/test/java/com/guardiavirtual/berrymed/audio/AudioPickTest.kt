// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.audio

import com.guardiavirtual.berrymed.config.CALL_AUDIO_HEADSET
import com.guardiavirtual.berrymed.config.CALL_AUDIO_SPEAKER
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioPickTest {
    private fun input(id: Int, name: String, usb: Boolean = true) =
        AudioPick.Device(id = id, type = 0, name = name, isSource = true, isSink = false, usb = usb)

    private fun output(id: Int, name: String, usb: Boolean = true) =
        AudioPick.Device(id = id, type = 0, name = name, isSource = false, isSink = true, usb = usb)

    private val speaker = AudioPick.Device(
        id = 1, type = AudioPick.TYPE_BUILTIN_SPEAKER, name = "Tablet", isSource = false, isSink = true, usb = false,
    )
    private val h390 = output(2, "USB-Audio - Logitech USB Headset H390")
    private val adapter = output(3, "USB Audio Device")

    @Test
    fun theCallGoesToTheHeadsetWhenItIsThere() {
        val devices = listOf(speaker, adapter, h390)
        assertEquals(2, AudioPick.callOutput(devices, CALL_AUDIO_HEADSET, "H390")?.id)
    }

    @Test
    fun withoutTheHeadsetTheCallFallsBackToTheSpeakerAndNeverTheAdapter() {
        val devices = listOf(adapter, speaker)
        assertEquals(1, AudioPick.callOutput(devices, CALL_AUDIO_HEADSET, "H390")?.id)
    }

    @Test
    fun theSpeakerWinsWhenChosenEvenWithTheHeadsetPlugged() {
        val devices = listOf(h390, adapter, speaker)
        assertEquals(1, AudioPick.callOutput(devices, CALL_AUDIO_SPEAKER, "H390")?.id)
    }

    @Test
    fun theSpeakerWinsWhenChosenEvenWithSomethingInTheJack() {
        val jack = AudioPick.Device(
            id = 4, type = AudioPick.TYPE_WIRED_HEADPHONES, name = "", isSource = false, isSink = true, usb = false,
        )
        val devices = listOf(jack, adapter, speaker)
        assertEquals(1, AudioPick.callOutput(devices, CALL_AUDIO_SPEAKER, "H390")?.id)
        // Con Auricular, el jack.
        assertEquals(4, AudioPick.callOutput(devices, CALL_AUDIO_HEADSET, "H390")?.id)
    }

    @Test
    fun theAdapterAloneIsNeverTheCallDevice() {
        assertNull(AudioPick.callOutput(listOf(adapter), CALL_AUDIO_HEADSET, "H390"))
        assertNull(AudioPick.callOutput(listOf(adapter), CALL_AUDIO_SPEAKER, "H390"))
    }

    @Test
    fun theAdapterIsChosenByNameAmongSeveralUsbDevices() {
        val devices = listOf(
            input(1, "Built-in mic", usb = false),
            input(2, "HD video"),
            input(3, "USB Audio Device"),
            input(4, "Logitech USB Headset H390"),
        )
        assertEquals(3, AudioPick.stethoInput(devices, "USB Audio", "H390")?.id)
    }

    @Test
    fun whenTheHeadsetAlsoMatchesTheOtherOneWins() {
        val devices = listOf(
            input(4, "USB Audio - Logitech USB Headset H390"),
            input(5, "USB Audio"),
        )
        assertEquals(5, AudioPick.stethoInput(devices, "usb audio", "H390")?.id)
    }

    @Test
    fun withoutTheAdapterTheHeadsetMicIsNeverTheStethoscope() {
        val devices = listOf(
            input(1, "Built-in mic", usb = false),
            input(4, "USB Audio - Logitech USB Headset H390"),
            output(6, "USB Audio - Logitech USB Headset H390"),
        )
        assertNull(AudioPick.stethoInput(devices, "USB Audio", "H390"))
        assertNull(AudioPick.stethoInput(listOf(input(7, "Logitech USB Audio")), "USB Audio", ""))
    }

    @Test
    fun withoutAMatchThereIsNoInputAndNeverTheBuiltInMic() {
        val devices = listOf(input(1, "USB Audio", usb = false), input(2, "HD video"), output(3, "USB Audio"))
        assertNull(AudioPick.stethoInput(devices, "USB Audio", "H390"))
        assertNull(AudioPick.stethoInput(listOf(input(5, "USB Audio")), "  ", "H390"))
    }

    @Test
    fun theHeadsetIsFoundByNameAndFallsBackToLogitech() {
        val devices = listOf(
            output(1, "Speaker", usb = false),
            output(2, "USB Audio"),
            output(3, "Logitech USB Headset"),
            output(4, "H390 Headset"),
        )
        assertEquals(4, AudioPick.headsetOutput(devices, "H390")?.id)
        assertEquals(3, AudioPick.headsetOutput(devices.take(3), "H390")?.id)
        assertNull(AudioPick.headsetOutput(devices.take(2), "H390"))
        assertNull(AudioPick.headsetOutput(listOf(input(9, "Logitech USB Headset")), "H390"))
    }

    // Lo que Android lista mientras hay algo enchufado en el jack de la tablet.
    private val headphones = AudioPick.Device(
        id = 10, type = AudioPick.TYPE_WIRED_HEADPHONES, name = "Tablet", isSource = false, isSink = true, usb = false,
    )
    private val wiredHeadset = AudioPick.Device(
        id = 11, type = AudioPick.TYPE_WIRED_HEADSET, name = "Tablet", isSource = false, isSink = true, usb = false,
    )
    private val wiredHeadsetMic = AudioPick.Device(
        id = 12, type = AudioPick.TYPE_WIRED_HEADSET, name = "Tablet", isSource = true, isSink = false, usb = false,
    )

    @Test
    fun theStethoscopeSoundsThroughTheTabletJackBeforeTheH390() {
        val devices = listOf(speaker, h390, adapter, headphones)
        assertEquals(10, AudioPick.stethoOutput(devices, "H390")?.id)
    }

    @Test
    fun aWiredHeadsetWithMicInTheJackAlsoWins() {
        val devices = listOf(h390, wiredHeadsetMic, wiredHeadset, speaker)
        assertEquals(11, AudioPick.stethoOutput(devices, "H390")?.id)
    }

    @Test
    fun withoutTheJackTheStethoscopeSoundsThroughTheH390() {
        val devices = listOf(speaker, adapter, h390)
        assertEquals(2, AudioPick.stethoOutput(devices, "H390")?.id)
    }

    @Test
    fun withoutHeadphonesTheStethoscopeNeverUsesTheSpeakerNorTheAdapter() {
        assertNull(AudioPick.stethoOutput(listOf(speaker, adapter), "H390"))
        assertNull(AudioPick.stethoOutput(listOf(speaker), "H390"))
        // Con Altavoz elegido en Sonido sí va al parlante, aunque haya otra salida.
        assertEquals(speaker.id, AudioPick.stethoOutput(listOf(speaker, adapter), "H390", speaker = true)?.id)
        assertNull(AudioPick.stethoOutput(listOf(adapter), "H390", speaker = true))
        assertNull(AudioPick.stethoOutput(listOf(adapter), "H390"))
        // El micrófono del jack es una entrada: no es por dónde suena.
        assertNull(AudioPick.stethoOutput(listOf(wiredHeadsetMic, speaker), "H390"))
    }

    @Test
    fun theJackMicIsNeverTheStethoscope() {
        assertNull(AudioPick.stethoInput(listOf(wiredHeadsetMic), "Tablet", "H390"))
        assertNull(AudioPick.stethoInput(listOf(wiredHeadsetMic, h390), "USB Audio", "H390"))
    }

    @Test
    fun withHeadphonesChosenTheCallGoesToTheJackBeforeTheH390() {
        val devices = listOf(speaker, h390, adapter, headphones)
        assertEquals(10, AudioPick.callOutput(devices, CALL_AUDIO_HEADSET, "H390")?.id)
        assertEquals(11, AudioPick.callOutput(listOf(h390, wiredHeadset, speaker), CALL_AUDIO_HEADSET, "H390")?.id)
    }

    @Test
    fun theSpeakerWinsWhenChosenEvenWithTheJackPlugged() {
        val devices = listOf(headphones, h390, speaker)
        assertEquals(1, AudioPick.callOutput(devices, CALL_AUDIO_SPEAKER, "H390")?.id)
    }

    @Test
    fun withoutTheJackTheCallGoesToTheH390AndThenTheSpeaker() {
        assertEquals(2, AudioPick.callOutput(listOf(speaker, adapter, h390), CALL_AUDIO_HEADSET, "H390")?.id)
        assertEquals(1, AudioPick.callOutput(listOf(adapter, speaker), CALL_AUDIO_HEADSET, "H390")?.id)
        // El micrófono del jack solo no es una salida: la llamada va al parlante.
        assertEquals(1, AudioPick.callOutput(listOf(wiredHeadsetMic, speaker), CALL_AUDIO_HEADSET, "H390")?.id)
        assertNull(AudioPick.callOutput(listOf(adapter), CALL_AUDIO_HEADSET, "H390"))
    }
}
