// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.i18n.raw
import com.guardiavirtual.berrymed.i18n.txt
import com.guardiavirtual.berrymed.net.ConnectionScore
import com.guardiavirtual.berrymed.net.Measures
import com.guardiavirtual.berrymed.net.WifiState
import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectionChoiceTest {
    private val suitcase = "NTGR_7384"
    private val offline = WifiState()
    private val onSuitcase = WifiState(connected = true, validated = true, ssid = suitcase, rssi = -50)
    private val onOther = WifiState(connected = true, validated = true, ssid = "Rumba 2.4", rssi = -50)

    @Test
    fun offlineOffersTheSuitcaseFirst() {
        val c = ConnectionChoices.of(offline, suitcase, savedInAndroid = true)
        assertEquals(ConnectionCase.OFFLINE, c.case)
        assertEquals(PrimaryOption.SUITCASE, c.primary)
        assertEquals(SuitcaseState.SAVED, c.suitcase)
        assertEquals(txt(R.string.conn_suitcase_saved, raw(suitcase)), c.suitcaseDetail)
    }

    @Test
    fun withoutASuitcaseNetworkTheOtherOneGoesFirst() {
        val c = ConnectionChoices.of(offline, "", savedInAndroid = false)
        assertEquals(PrimaryOption.OTHER, c.primary)
        assertEquals(SuitcaseState.NOT_CONFIGURED, c.suitcase)
    }

    @Test
    fun theSuitcaseWithoutInternetIsNoServiceAndOffersAnotherNetwork() {
        val c = ConnectionChoices.of(onSuitcase.copy(validated = false), suitcase, savedInAndroid = true)
        assertEquals(ConnectionCase.SUITCASE_NO_SERVICE, c.case)
        assertEquals(PrimaryOption.OTHER, c.primary)
        assertEquals(SuitcaseState.CURRENT_NO_SERVICE, c.suitcase)
    }

    @Test
    fun aRecentRedTestOnTheSuitcaseIsNoServiceToo() {
        val red = ConnectionScore.result(
            Measures(-50, 72, 500.0, 120.0, 20.0, 0.5, 0.1, reached = true),
            ssid = suitcase,
            at = 1_000L,
        )
        val c = ConnectionChoices.of(onSuitcase, suitcase, savedInAndroid = true, test = red, now = 2_000L)
        assertEquals(ConnectionCase.SUITCASE_NO_SERVICE, c.case)
    }

    @Test
    fun anotherNetworkWithoutInternetOffersTheSuitcase() {
        val c = ConnectionChoices.of(onOther.copy(validated = false), suitcase, savedInAndroid = false)
        assertEquals(ConnectionCase.NO_INTERNET, c.case)
        assertEquals(PrimaryOption.SUITCASE, c.primary)
        assertEquals(SuitcaseState.NOT_SAVED, c.suitcase)
        assertEquals(txt(R.string.conn_no_internet_body, raw("Rumba 2.4")), c.body)
    }

    @Test
    fun onlineHighlightsNothing() {
        val c = ConnectionChoices.of(onSuitcase, suitcase, savedInAndroid = true)
        assertEquals(ConnectionCase.ONLINE, c.case)
        assertEquals(PrimaryOption.NONE, c.primary)
        assertEquals(SuitcaseState.CURRENT, c.suitcase)
        assertEquals(txt(R.string.conn_online_title, raw(suitcase)), c.title)
    }
}
