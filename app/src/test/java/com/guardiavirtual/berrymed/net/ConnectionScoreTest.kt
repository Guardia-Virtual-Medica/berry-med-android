// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionScoreTest {
    private fun measures(
        rssi: Int? = -67,
        latency: Double? = 150.0,
        jitter: Double? = 40.0,
        loss: Double = 2.0,
        down: Double? = 2.0,
        up: Double? = 1.2,
        reached: Boolean = true,
    ) = Measures(rssi, 72, latency, jitter, loss, down, up, reached)

    private fun score(m: Measures) = ConnectionScore.result(m, "NTGR_7384", 0L)

    @Test
    fun everythingExcellentIsOneHundred() {
        val r = score(measures(rssi = -50, latency = 30.0, jitter = 5.0, loss = 0.0, down = 20.0, up = 6.0))
        assertEquals(100, r.score)
        assertEquals(Quality.STABLE, r.quality)
        assertTrue(r.metrics.all { it.grade == Grade.GOOD })
    }

    @Test
    fun everythingJustGoodEnoughForHdIsGreen() {
        val r = score(measures())
        assertEquals(75, r.score)
        assertEquals(Quality.STABLE, r.quality)
    }

    @Test
    fun everythingAtTheMinimumIsYellow() {
        val r = score(measures(rssi = -75, latency = 300.0, jitter = 80.0, loss = 5.0, down = 1.0, up = 0.6))
        assertEquals(41, r.score)
        assertEquals(Quality.MEDIUM, r.quality)
        assertTrue(r.metrics.all { it.grade == Grade.FAIR })
    }

    @Test
    fun withoutUploadTheCallDoesNotWorkEvenIfTheRestIsGreat() {
        val r = score(measures(rssi = -50, latency = 30.0, jitter = 5.0, loss = 0.0, down = 50.0, up = 0.3))
        assertEquals(Grade.BAD, r.grade(Metric.UPLOAD))
        assertEquals(39, r.score)
        assertEquals(Quality.BAD, r.quality)
    }

    @Test
    fun heavyLossIsRedToo() {
        val r = score(measures(loss = 20.0))
        assertEquals(Quality.BAD, r.quality)
    }

    @Test
    fun withoutReachingOndoctorItIsOne() {
        val r = score(measures(latency = null, jitter = null, loss = 100.0, down = null, up = null, reached = false))
        assertEquals(1, r.score)
        assertEquals(Quality.BAD, r.quality)
    }

    @Test
    fun aWeakWifiAloneLowersButDoesNotBreak() {
        val r = score(measures(rssi = -88, latency = 30.0, jitter = 5.0, loss = 0.0, down = 20.0, up = 6.0))
        assertEquals(Grade.BAD, r.grade(Metric.WIFI))
        assertEquals(Quality.STABLE, r.quality)
    }

    @Test
    fun cutsAreSeventyAndForty() {
        assertEquals(Quality.STABLE, ConnectionScore.quality(70))
        assertEquals(Quality.MEDIUM, ConnectionScore.quality(69))
        assertEquals(Quality.MEDIUM, ConnectionScore.quality(40))
        assertEquals(Quality.BAD, ConnectionScore.quality(39))
    }

    @Test
    fun medianAndJitter() {
        assertEquals(20.0, ConnectionScore.median(listOf(30.0, 10.0, 20.0)))
        assertEquals(25.0, ConnectionScore.median(listOf(10.0, 20.0, 30.0, 40.0)))
        assertNull(ConnectionScore.median(emptyList()))
        assertEquals(15.0, ConnectionScore.jitter(listOf(10.0, 30.0, 20.0)))
        assertNull(ConnectionScore.jitter(listOf(10.0)))
    }

    @Test
    fun aResultCountsForTheSameNetworkForFifteenMinutes() {
        val r = ConnectionScore.result(measures(), "NTGR_7384", 1_000L)
        assertTrue(r.freshFor("NTGR_7384", 1_000L + ConnectionResult.FRESH_MS))
        assertTrue(!r.freshFor("NTGR_7384", 1_001L + ConnectionResult.FRESH_MS))
        assertTrue(!r.freshFor("Rumba 2.4", 2_000L))
        assertTrue(!r.freshFor(null, 2_000L))
    }
}
