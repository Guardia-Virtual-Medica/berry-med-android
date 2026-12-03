// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import com.guardiavirtual.berrymed.net.WifiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KioskOfflineTest {
    @Test
    fun `sin red wifi pide elegir una`() {
        val cause = KioskOffline.of(WifiState(connected = false))
        assertEquals(KioskOffline.NO_WIFI, cause)
        assertTrue(cause.pickNetwork)
    }

    @Test
    fun `con wifi pero sin internet tambien deja cambiar de red`() {
        val cause = KioskOffline.of(WifiState(connected = true, validated = false, ssid = "Valija"))
        assertEquals(KioskOffline.NO_INTERNET, cause)
        assertTrue(cause.pickNetwork)
    }

    @Test
    fun `el internet del maletin sin internet es falta de servicio y ofrece otra red`() {
        val cause = KioskOffline.of(WifiState(connected = true, validated = false, ssid = "NTGR_7384"), suitcaseSsid = "NTGR_7384")
        assertEquals(KioskOffline.SUITCASE_NO_SERVICE, cause)
        assertTrue(cause.pickNetwork)
    }

    @Test
    fun `con internet el problema es el servidor y no se ofrece cambiar de red`() {
        val cause = KioskOffline.of(WifiState(connected = true, validated = true))
        assertEquals(KioskOffline.SERVER, cause)
        assertFalse(cause.pickNetwork)
    }
}
