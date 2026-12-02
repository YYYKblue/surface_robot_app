package cn.surface.operator

import cn.surface.operator.connection.*
import cn.surface.operator.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A real RFC 6455 peer: controlled matching / late / missing Pong frames, no GUI clock. */
class NetworkLatencyConnectionTest {
    private class Peer:AutoCloseable {
        val server=ServerSocket(0)
        val url="ws://127.0.0.1:${server.localPort}/"
        val pings=CopyOnWriteArrayList<ByteArray>()
        val messages=CopyOnWriteArrayList<String>()
        val accepted=CountDownLatch(1)
        @Volatile var autoPong=true
        @Volatile private var socket:Socket?=null
        @Volatile private var closing=false
        @Volatile var failure:Throwable?=null
        private val writerLock=Any()
        private val thread=Thread({
            try {
                val client=server.accept();socket=client;client.tcpNoDelay=true
                val input=DataInputStream(client.getInputStream())
                val header=StringBuilder()
                while(!header.endsWith("\r\n\r\n")) header.append(input.readUnsignedByte().toChar())
                val key=header.lines().first {it.startsWith("Sec-WebSocket-Key:",true)}.substringAfter(':').trim()
                val accept=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                client.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"+
                    "Connection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray())
                accepted.countDown()
                while(!closing) {
                    val opcode=input.readUnsignedByte() and 15
                    val sizeByte=input.readUnsignedByte()
                    var length=(sizeByte and 127).toLong()
                    if(length==126L) length=input.readUnsignedShort().toLong()
                    if(length==127L) length=input.readLong()
                    check(length in 0..4_000_000)
                    val mask=if(sizeByte and 128!=0) ByteArray(4).also {input.readFully(it)} else null
                    val payload=ByteArray(length.toInt());input.readFully(payload)
                    if(mask!=null) for(i in payload.indices) payload[i]=(payload[i].toInt() xor mask[i%4].toInt()).toByte()
                    when(opcode) {
                        1->messages.add(payload.toString(Charsets.UTF_8))
                        9->{pings.add(payload);if(autoPong) pong(payload)}
                        8->return@Thread
                    }
                }
            } catch(e:Throwable) {if(!closing && e !is java.io.EOFException && e !is java.net.SocketException) failure=e}
        },"rtt-test-peer").apply {isDaemon=true;start()}
        fun pong(payload:ByteArray)=frame(10,payload)
        fun frame(opcode:Int,payload:ByteArray)=synchronized(writerLock) {
            val output=java.io.DataOutputStream(socket!!.getOutputStream())
            output.writeByte(128 or opcode)
            if(payload.size<126) output.writeByte(payload.size)
            else {output.writeByte(126);output.writeShort(payload.size)}
            output.write(payload);output.flush()
        }
        fun slowMessage(started:CountDownLatch,finish:CountDownLatch):Thread=Thread({
            synchronized(writerLock) {
                val output=java.io.DataOutputStream(socket!!.getOutputStream())
                val payload="x".repeat(32_000).toByteArray()
                output.writeByte(129);output.writeByte(126);output.writeShort(payload.size)
                output.write(payload,0,100);output.flush();started.countDown()
                check(finish.await(4,TimeUnit.SECONDS))
                output.write(payload,100,payload.size-100);output.flush()
            }
        },"rtt-test-slow-message").apply {isDaemon=true;start()}
        override fun close() {closing=true;socket?.close();server.close();thread.join(1000);failure?.let {throw AssertionError(it)}}
    }
    private fun until(description:String,condition:()->Boolean) {
        val deadline=System.nanoTime()+4_000_000_000L
        while(System.nanoTime()<deadline) {if(condition()) return;Thread.sleep(5)}
        fail("Timed out: $description")
    }
    private fun gateway(peer:Peer,under:Boolean,onPacket:(String)->Unit={}):GatewayConnection =
        if(under) UnderwaterGateway(peer.url,onPacket,{_,_->}) else RealGateway(peer.url,onPacket,{_,_->})

    @Test fun bothActualControlSocketsMeasureAndClearIndependently() {
        Peer().use {surface->Peer().use {under->
            val a=gateway(surface,false);val b=gateway(under,true)
            try {
                a.connect();b.connect()
                until("both RTT values") {a.networkLatency.rttMs!=null && b.networkLatency.rttMs!=null}
                assertTrue(surface.messages.first().contains("\"op\":\"hello\""))
                assertTrue(under.messages.first().contains(UNDERWATER_PROTOCOL))
                assertTrue(surface.pings.first().toString(Charsets.UTF_8).startsWith("f1-rtt:"))
                // Pings are WebSocket control frames and do not renew manual leases.
                assertEquals(1,surface.messages.size);assertEquals(1,under.messages.size)
                b.close();assertEquals(LatencySnapshot(),b.networkLatency)
                assertNotNull(a.networkLatency.rttMs)
            } finally {a.close();b.close()}
        }}
    }
    @Test fun timeoutLateReplyAndReconnectDoNotRetainOldGreenValues() {
        for(under in listOf(false,true)) Peer().use {peer->
            peer.autoPong=false
            val client=gateway(peer,under)
            try {
                client.connect();until("first probe") {peer.pings.isNotEmpty()}
                val old=peer.pings.first()
                until("250 ms timeout") {client.networkLatency.level==LatencyLevel.TIMEOUT}
                until("replacement probe") {peer.pings.size>=2}
                peer.pong(old);Thread.sleep(15)
                assertEquals(LatencySnapshot(LatencyLevel.TIMEOUT),client.networkLatency)
                peer.pong(peer.pings.last())
                until("matching recovery") {client.networkLatency.rttMs!=null}
                assertEquals(1,peer.messages.size)
                client.close();assertEquals(LatencySnapshot(),client.networkLatency)
                Peer().use {next->
                    next.autoPong=false;val replacement=gateway(next,under)
                    try {
                        replacement.connect();until("new probe") {next.pings.isNotEmpty()}
                        assertNull(replacement.networkLatency.rttMs)
                        assertEquals(LatencyLevel.WAITING,replacement.networkLatency.level)
                    } finally {replacement.close()}
                }
            } finally {client.close()}
        }
    }
    @Test fun slowIncomingMessageDoesNotBlockManualOrStopWriter() {
        for(under in listOf(false,true)) Peer().use {peer->
            peer.autoPong=false
            val received=CopyOnWriteArrayList<String>()
            val client=gateway(peer,under,received::add)
            val started=CountDownLatch(1);val finish=CountDownLatch(1)
            try {
                client.connect();until("hello") {peer.messages.isNotEmpty()}
                (client as? UnderwaterGateway)?.acceptDevice(UNDERWATER_DEVICE)
                val writer=peer.slowMessage(started,finish)
                assertTrue(started.await(1,TimeUnit.SECONDS))
                val input=if(under) UnderwaterIntent("FORWARD",25,1).encode(1) else ManualIntent("FORWARD").encode(1)
                assertTrue(client.send(input));until("manual while incoming frame incomplete") {peer.messages.size>=2}
                val stop=if(under) underwaterPacket("op" to "manual_stop") else packet("op" to "manual_stop")
                // queueSize is cleared after the write; reading at the peer can win this race.
                Thread.sleep(20)
                assertTrue(client.send(stop));until("stop while incoming frame incomplete") {peer.messages.size>=3}
                assertTrue(received.isEmpty())
                until("RTT red during incomplete incoming frame") {client.networkLatency.level==LatencyLevel.TIMEOUT}
                finish.countDown();writer.join(1000)
                until("complete incoming message") {received.size==1}
            } finally {finish.countDown();client.close()}
        }
    }
    @Test fun measurementRunsWithoutPumpingAnApplicationOrUiQueue() {
        Peer().use {peer->
            val client=gateway(peer,false)
            try {
                client.connect();until("first RTT") {client.networkLatency.rttMs!=null}
                val count=peer.pings.size
                // No UI loop or telemetry callback is pumped during measurement.
                Thread.sleep(650)
                assertTrue(peer.pings.size>count)
                assertNotNull(client.networkLatency.rttMs)
                assertTrue(client.networkLatency.rttMs!!<250)
            } finally {client.close()}
        }
    }
}
