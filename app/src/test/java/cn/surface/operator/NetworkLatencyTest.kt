package cn.surface.operator

import cn.surface.operator.core.*
import org.junit.Assert.*
import org.junit.Test

class NetworkLatencyTest {
    private var now=0L
    private fun monitor()=NetworkLatency {now}.apply {connect()}
    private fun ms(value:Double) {now=(value*1_000_000).toLong()}

    @Test fun thresholdsUseMonotonicRoundTripTimeAndIgnoreDuplicateReplies() {
        for((delay,level) in listOf(20.0 to LatencyLevel.HEALTHY,99.9 to LatencyLevel.HEALTHY,
            100.0 to LatencyLevel.ACCEPTABLE,249.9 to LatencyLevel.ACCEPTABLE,
            250.0 to LatencyLevel.SLOW,400.0 to LatencyLevel.SLOW)) {
            now=0;val monitor=monitor();val token=monitor.probe()!!
            ms(delay);assertTrue(monitor.pong(token))
            assertEquals(LatencySnapshot(level,delay),monitor.snapshot())
            assertFalse(monitor.pong(token))
        }
    }
    @Test fun timeoutRemainsRedUntilCurrentProbeRepliesAndOldRepliesCannotRefreshIt() {
        val monitor=monitor();val first=monitor.probe()!!
        assertEquals(LatencyLevel.WAITING,monitor.snapshot().level)
        ms(20.0);assertTrue(monitor.pong(first));assertNull(monitor.probe())
        ms(500.0);val lost=monitor.probe()!!
        ms(749.9);assertEquals(LatencyLevel.HEALTHY,monitor.snapshot().level)
        ms(750.0);assertEquals(LatencySnapshot(LatencyLevel.TIMEOUT),monitor.snapshot())
        ms(1000.0);val current=monitor.probe()!!
        assertEquals(LatencyLevel.TIMEOUT,monitor.snapshot().level)
        assertFalse(monitor.pong(lost));assertFalse(monitor.pong("unrelated"))
        ms(1020.0);assertTrue(monitor.pong(current))
        assertEquals(LatencySnapshot(LatencyLevel.HEALTHY,20.0),monitor.snapshot())
    }
    @Test fun reconnectAndDisconnectDiscardValuesAndOutstandingTokens() {
        val monitor=monitor();val old=monitor.probe()!!
        monitor.disconnect();assertEquals(LatencySnapshot(),monitor.snapshot())
        assertNull(monitor.probe());assertFalse(monitor.pong(old))
        ms(1000.0);monitor.connect();val current=monitor.probe()!!
        assertNotEquals(old,current);assertFalse(monitor.pong(old))
        assertEquals(LatencySnapshot(LatencyLevel.WAITING),monitor.snapshot())
        ms(1030.0);assertTrue(monitor.pong(current))
        assertEquals(30.0,monitor.snapshot().rttMs!!,0.0001)
    }
    @Test fun stalledWriterExpiresBothWaitingAndHealthyReadings() {
        val monitor=monitor();ms(750.0)
        assertEquals(LatencySnapshot(LatencyLevel.STALE),monitor.snapshot())
        val token=monitor.probe()!!;ms(770.0);monitor.pong(token)
        ms(1500.0);assertEquals(LatencySnapshot(LatencyLevel.STALE),monitor.snapshot())
    }
    @Test fun linksAreIndependentAndLatencyDoesNotGrantControl() {
        val surface=monitor();val under=monitor();val a=surface.probe()!!;val b=under.probe()!!
        ms(25.0);surface.pong(a);ms(150.0);under.pong(b)
        assertEquals(LatencyLevel.HEALTHY,surface.snapshot().level)
        assertEquals(LatencyLevel.ACCEPTABLE,under.snapshot().level)
        assertFalse(OperatorState(networkLatency=surface.snapshot()).manualAllowed)
        assertFalse(UnderwaterState(networkLatency=under.snapshot()).canDrive)
        under.disconnect();assertEquals(LatencyLevel.HEALTHY,surface.snapshot().level)
        assertNull(LatencySnapshot.MOCK.rttMs)
        assertEquals("网络 RTT：模拟模式",LatencySnapshot.MOCK.text)
    }
}
