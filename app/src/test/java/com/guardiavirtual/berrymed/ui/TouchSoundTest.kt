// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TouchSoundTest {
    @Test
    fun aShortStillTouchIsATap() {
        assertTrue(TouchSound.isTap(dx = 3f, dy = -4f, millis = 120, slop = 8))
    }

    @Test
    fun aSwipeOrALongPressIsNotATap() {
        assertEquals(false, TouchSound.isTap(dx = 40f, dy = 0f, millis = 120, slop = 8))
        assertEquals(false, TouchSound.isTap(dx = 0f, dy = -9f, millis = 120, slop = 8))
        assertEquals(false, TouchSound.isTap(dx = 0f, dy = 0f, millis = 900, slop = 8))
    }

    @Test
    fun theSoundIsShortAndFadesOut() {
        val samples = TouchSound.samples()
        // Menos de 50 ms a 48 kHz: no tapa lo que se está escuchando.
        assertTrue(samples.size < 2_400, "${samples.size}")
        val start = samples.take(200).maxOf { abs(it.toInt()) }
        val end = samples.takeLast(200).maxOf { abs(it.toInt()) }
        assertTrue(start > 10_000, "$start")
        assertTrue(end < start / 100, "$end")
    }
}
