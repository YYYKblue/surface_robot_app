package cn.surface.operator.core

enum class RobotProfile(val label:String, host:String) {
    A("机器人 A · F103", "192.168.1.188"),
    B("机器人 B · H7", "192.168.1.189");

    val surfaceUrl="ws://$host:8765"
    val underwaterUrl="ws://$host:8766"
}
