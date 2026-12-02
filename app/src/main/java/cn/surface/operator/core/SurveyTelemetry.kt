package cn.surface.operator.core

import java.util.Locale

private val fixes = mapOf("fixed" to "固定解", "float" to "浮点解", "single" to "单点",
    "differential" to "差分定位", "none" to "无解", "disconnected" to "串口断开", "other" to "其他解", "stale" to "数据过期")
private val corrections = mapOf("streaming" to "正常写入", "delayed" to "写入或接收延迟", "disabled" to "未启用",
    "waiting_receiver" to "等待接收机", "waiting_gga" to "等待定位", "connecting" to "连接中", "connected" to "等待差分流",
    "retrying" to "重连中", "auth_error" to "鉴权失败", "config_error" to "配置异常", "stale" to "数据过期")
val OperatorState.rtkText:String get() {
    if(!fresh) return "RTK 与千寻差分 · 无实时遥测"
    val rtk=telemetry.obj("rtk")
    return "RTK 定位 · ${fixes[rtk.str("fix")] ?: "未上报"}　千寻差分 · ${corrections[rtk.str("corrections")] ?: "未上报"}"
}

private val sources=mapOf("lidar" to "岸线扫描", "gnss_imu" to "湖面 RTK＋IMU 推算",
    "new_shore" to "按推算船位接入新岸线", "unavailable" to "位姿不可用")
val OperatorState.localizationSource:String? get() =
    if(fresh && localization.flag("fresh")) sources[localization.str("pose_source")] else null
val OperatorState.surveyText:String? get() {
    val survey=runtime.obj("survey")
    if(!fresh || survey.isEmpty()) return null
    return listOfNotNull(sources[survey.str("source")] ?: "未知位姿来源",
        if(survey.flag("registered")) "地理参考已建立" else "等待岸边移动配准",
        "等待有效 GGA".takeIf {survey.flag("registered") && !survey.flag("position_fresh")},
        "等待连续航向参考".takeUnless {survey.flag("heading_valid")}).joinToString(" · ")
}

internal fun Double.decimal(places:Int) = String.format(Locale.ROOT,"%.${places}f",this)
