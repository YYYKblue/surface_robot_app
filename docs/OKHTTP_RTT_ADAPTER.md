# OkHttp 4.12.0 RTT 适配维护说明

Android 现用 OkHttp 4.12.0 的公开 `WebSocketListener` 不提供 Pong 回调，也没有公开的带载荷 Ping 发送接口。仅调整 `pingInterval` 不能测得可匹配的 RTT；应用 JSON 请求往返时间也不能替代本次上游定义的标准 WebSocket Ping/Pong。

`ObservedWebSocket.kt` 基于 [OkHttp 4.12.0 RealWebSocket](https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/internal/ws/RealWebSocket.kt)，保留 Apache-2.0 版权头；完整许可证附于 [源码许可证](licenses/OkHttp-4.12.0-LICENSE.txt) 和 APK 的 `assets/licenses/OkHttp-4.12.0.txt`。

适配仅由两条真实连接的工厂使用，仍实现相同 `WebSocket` 接口。没有替换依赖内同名类，没有反射，也没有关闭 Kotlin 可见性检查。现有 framing、压缩、TLS、连接池、网络线程和任务调度继续使用固定版本依赖。

相对官方实现的修改：

1. 类名和包名改为本项目的 `ObservedWebSocket`；复用官方 `RealWebSocket.Streams`。`OkHttpExchange.java` 通过该固定版本实际公开的 JVM 方法取得升级连接，隔离 Kotlin `internal` 属性的访问。
2. 使用本地 RFC 6455 常量、线程名与等效断言，去掉无法跨模块访问的 Kotlin 内部符号及不必要的类型转换。
3. 同一串行 writer task queue 增加 50 ms 检查：仅当控制消息／关闭队列、待回 Pong 队列均空时询问 `NetworkLatency.probe()`；500 ms 到期才实际发送。探测不进入应用队列，也不增加 `queueSize()`。
4. 收包线程的 Pong 回调将载荷交给匹配器。仅匹配当前探测的回复更新 RTT；使用 `System.nanoTime()`，不经过界面或遥测解码队列。

原有 3 秒 WebSocket 保活、发送队列上限、压缩协商、关闭及失败处理保留。250 ms RTT 超时仅改变显示，不触发新增断连，也不改变控制门控。发送控制与停止会继续按既有积压规则关闭连接；探测最多一个且不积累。已开始写入的一帧无法被后续停止抢占，这与原有套接字边界一致。

尽管访问的是 JVM 可见符号，`okhttp3.internal` 仍不承诺跨版本 ABI 稳定。**升级 OkHttp 时必须重新核对官方源码和此适配，运行真实 WebSocket、压缩地图、积压、并发收发、关闭、RTT 匹配与优先级回归**。不要仅修改依赖版本。当前依赖锁定为 `4.12.0`，没有新增第三方依赖。

针对测试：`NetworkLatencyTest`、`NetworkLatencyConnectionTest`、`NetworkLatencyWriterTest`、`NetworkLatencyUiTest`。完整回归同时覆盖原有 `GatewayConnectionTest`、`GatewayBackpressureTest`、`ManualDuplexConnectionTest` 和水下连接／发送器／生命周期测试。
