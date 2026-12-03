// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import com.guardiavirtual.berrymed.net.WifiState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SuitcaseJoinTest {
    private val ssid = "NTGR_7384"
    private val other = WifiState(connected = true, validated = true, ssid = "Rumba 2.4")
    private val offline = WifiState()
    private val joining = WifiState(connected = true, validated = false, ssid = ssid)
    private val joined = joining.copy(validated = true)

    @Test
    fun switchingFromAnotherNetworkAnnouncesOnceItHasInternet() {
        val j = SuitcaseJoin()
        assertFalse(j.next(other, ssid))
        assertFalse(j.next(offline, ssid))
        assertFalse(j.next(joining, ssid))
        assertTrue(j.next(joined, ssid))
        assertFalse(j.next(joined, ssid))
    }

    @Test
    fun startingAlreadyOnTheSuitcaseSaysNothing() {
        val j = SuitcaseJoin()
        assertFalse(j.next(joined, ssid))
        assertFalse(j.next(joined, ssid))
    }

    @Test
    fun aValidationBlipOnTheSameNetworkDoesNotRepeat() {
        val j = SuitcaseJoin()
        j.next(other, ssid)
        assertTrue(j.next(joined, ssid))
        assertFalse(j.next(joining, ssid))
        assertFalse(j.next(joined, ssid))
    }

    @Test
    fun leavingAndComingBackAnnouncesAgain() {
        val j = SuitcaseJoin()
        j.next(other, ssid)
        assertTrue(j.next(joined, ssid))
        assertFalse(j.next(offline, ssid))
        assertTrue(j.next(joined, ssid))
    }

    @Test
    fun withoutASuitcaseNetworkItNeverAnnounces() {
        val j = SuitcaseJoin()
        j.next(offline, "")
        assertFalse(j.next(joined, ""))
    }
}
