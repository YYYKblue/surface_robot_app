package cn.surface.operator.connection

import cn.surface.operator.core.NetworkLatency
import okhttp3.*
import okhttp3.internal.concurrent.TaskRunner
import java.util.Random

/** Keep the OkHttp WebSocket contract and its 3 s keepalive; add display-only RTT. */
internal class ObservedWebSocketFactory(
    private val client:OkHttpClient,private val latency:NetworkLatency
):WebSocket.Factory {
    override fun newWebSocket(request:Request,listener:WebSocketListener):WebSocket =
        ObservedWebSocket(TaskRunner.INSTANCE,request,listener,Random(),client.pingIntervalMillis.toLong(),
            null,client.minWebSocketMessageToCompress,latency).also {it.connect(client)}
}
