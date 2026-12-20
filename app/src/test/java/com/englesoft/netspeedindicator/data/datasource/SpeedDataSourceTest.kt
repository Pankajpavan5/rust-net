package com.englesoft.netspeedindicator.data.datasource

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedDataSourceTest {

    @Test
    fun `loopback-only traffic becomes zero speed`() {
        // T03-BUG-031 regression: radios off, totals moved only via lo.
        val (rx, tx) = excludingLoopback(
            rxDelta = 5_000L,
            txDelta = 5_000L,
            loopbackRxDelta = 5_000L,
            loopbackTxDelta = 5_000L
        )
        assertEquals(0L, rx)
        assertEquals(0L, tx)
    }

    @Test
    fun `real traffic keeps the non-loopback remainder`() {
        val (rx, tx) = excludingLoopback(
            rxDelta = 105_000L,
            txDelta = 55_000L,
            loopbackRxDelta = 5_000L,
            loopbackTxDelta = 5_000L
        )
        assertEquals(100_000L, rx)
        assertEquals(50_000L, tx)
    }

    @Test
    fun `loopback larger than total clamps to zero`() {
        val (rx, tx) = excludingLoopback(
            rxDelta = 1_000L,
            txDelta = 2_000L,
            loopbackRxDelta = 9_000L,
            loopbackTxDelta = 9_000L
        )
        assertEquals(0L, rx)
        assertEquals(0L, tx)
    }
}
