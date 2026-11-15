package cn.surface.operator.core

import java.util.Locale

enum class LatencyLevel(val label:String) {
    HEALTHY("健康"), ACCEPTABLE("可接受"), SLOW("超时"),
    TIMEOUT("超时（≥250 ms 未回复）"), STALE("测量已过期"),
    DISCONNECTED("未连接"), WAITING("测量中…"), MOCK("模拟模式")
}

data class LatencySnapshot(val level:LatencyLevel=LatencyLevel.DISCONNECTED,val rttMs:Double?=null) {
    val text:String get()="网络 RTT："+(rttMs?.let {String.format(Locale.ROOT,"%.1f ms · ",it)} ?: "")+level.label
    companion object { val MOCK=LatencySnapshot(LatencyLevel.MOCK) }
}

/** Display only. No control permission, telemetry timestamp or watchdog depends on RTT.
 * All timing is on the socket reader/writer with one local monotonic clock, never the UI queue. */
class NetworkLatency(private val clock:()->Long=System::nanoTime) {
    private var connected=false
    private var serial=0L
    private var startedAt=0L
    private var lastProbeAt:Long?=null
    private var pending:Pair<String,Long>?=null
    private var rttMs:Double?=null
    private var timedOut=false

    @Synchronized fun connect() {
        connected=true;startedAt=clock();lastProbeAt=null;pending=null;rttMs=null;timedOut=false
    }
    @Synchronized fun disconnect() {
        connected=false;lastProbeAt=null;pending=null;rttMs=null;timedOut=false
    }
    /** Called only when the writer can send now. Probes never enter the command queue. */
    @Synchronized fun probe():String? {
        val now=clock()
        if(!connected || lastProbeAt?.let {now-it<500_000_000L}==true) return null
        if(pending!=null) timedOut=true
        val token="f1-rtt:${++serial}"
        pending=token to now;lastProbeAt=now
        return token
    }
    @Synchronized fun pong(token:String,receivedAt:Long=clock()):Boolean {
        val probe=pending ?: return false
        if(!connected || token!=probe.first || receivedAt<probe.second) return false
        rttMs=(receivedAt-probe.second)/1_000_000.0
        pending=null;timedOut=false
        return true
    }
    @Synchronized fun snapshot():LatencySnapshot {
        if(!connected) return LatencySnapshot()
        val now=clock()
        if(pending?.let {now-it.second>=250_000_000L}==true) return LatencySnapshot(LatencyLevel.TIMEOUT)
        if(now-(lastProbeAt ?: startedAt)>=750_000_000L) return LatencySnapshot(LatencyLevel.STALE)
        if(timedOut) return LatencySnapshot(LatencyLevel.TIMEOUT)
        val rtt=rttMs ?: return LatencySnapshot(LatencyLevel.WAITING)
        return LatencySnapshot(when {rtt<100.0->LatencyLevel.HEALTHY;rtt<250.0->LatencyLevel.ACCEPTABLE;else->LatencyLevel.SLOW},rtt)
    }
}
