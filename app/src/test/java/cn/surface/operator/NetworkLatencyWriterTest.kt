package cn.surface.operator

import cn.surface.operator.connection.ObservedWebSocket
import cn.surface.operator.core.*
import okhttp3.*
import okhttp3.internal.concurrent.TaskRunner
import okhttp3.internal.ws.RealWebSocket
import okhttp3.internal.ws.WebSocketExtensions
import okio.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NetworkLatencyWriterTest {
    @Test fun queuedControlAndStopDrainBeforeProbeAndStalledWriterExpiresTheReading() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val bytes=Buffer()
        val sink=object:Sink {
            override fun write(source:Buffer,byteCount:Long) {
                entered.countDown();check(release.await(3,TimeUnit.SECONDS))
                synchronized(bytes) {bytes.write(source,byteCount)}
            }
            override fun flush() {}
            override fun close() {}
            override fun timeout()=Timeout.NONE
        }.buffer()
        val monitor=NetworkLatency().apply {connect()}
        val socket=ObservedWebSocket(TaskRunner.INSTANCE,Request.Builder().url("http://localhost/").build(),
            object:WebSocketListener(){},Random(),3000,WebSocketExtensions(),1024,monitor)
        val streams=object:RealWebSocket.Streams(true,Buffer(),sink) {override fun close() {}}
        try {
            assertTrue(socket.send("manual_input"))
            socket.initReaderAndWriter("writer-priority-test",streams)
            assertTrue(entered.await(1,TimeUnit.SECONDS))
            assertTrue(socket.send("manual_stop"))
            Thread.sleep(800)
            assertEquals(LatencyLevel.STALE,monitor.snapshot().level)
            release.countDown()
            val deadline=System.nanoTime()+2_000_000_000L
            while(System.nanoTime()<deadline && monitor.snapshot().level==LatencyLevel.STALE) Thread.sleep(5)
            Thread.sleep(30)
            val frames=mutableListOf<Pair<Int,String>>()
            val data=synchronized(bytes) {bytes.clone()}
            while(!data.exhausted()) {
                val opcode=data.readByte().toInt() and 15
                val size=data.readByte().toInt() and 127
                val mask=data.readByteArray(4);val payload=data.readByteArray(size.toLong())
                for(i in payload.indices) payload[i]=(payload[i].toInt() xor mask[i%4].toInt()).toByte()
                frames.add(opcode to payload.toString(Charsets.UTF_8))
            }
            assertEquals(listOf(1 to "manual_input",1 to "manual_stop"),frames.take(2))
            assertEquals(9,frames[2].first)
            assertTrue(frames[2].second.startsWith("f1-rtt:"))
            assertEquals(0L,socket.queueSize()) // RTT is not counted as a queued app command.
        } finally {
            release.countDown();socket.failWebSocket(IOException("test complete"),null);socket.tearDown()
        }
    }
}
