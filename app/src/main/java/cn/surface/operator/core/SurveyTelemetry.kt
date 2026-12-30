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
    if(!fresh || survey.isEmpty() || runtime.waterMode==WaterMode.INDOOR) return null
    if(runtime.waterMode==WaterMode.OUTDOOR) {
        val mapping=runtime.str("mode")=="mapping"
        val registered=survey.flag("registered")
        return listOfNotNull(
            sources[survey.str("source")] ?: "等待位姿",
            when {
                !registered && mapping -> "等待岸边移动配准"
                !registered -> "等待初始位姿和固定解"
                survey.flag("position_fresh") -> "地理参考已建立 · 固定解有效"
                else -> "地理参考已建立 · 等待固定解"
            },
            if(survey.flag("heading_valid")) "连续航向有效" else "等待连续航向参考",
            if(!mapping) null else if(survey.flag("gyro_calibrated")) "陀螺已校准" else "建议靠岸静止校准"
        ).joinToString(" · ")
    }
    return listOfNotNull(sources[survey.str("source")] ?: "未知位姿来源",
        if(survey.flag("registered")) "地理参考已建立" else "等待岸边移动配准",
        "等待有效 GGA".takeIf {survey.flag("registered") && !survey.flag("position_fresh")},
        "等待连续航向参考".takeUnless {survey.flag("heading_valid")}).joinToString(" · ")
}

val OperatorState.waterUpdateText:String? get() {
    if(!fresh || runtime.waterMode!=WaterMode.OUTDOOR || runtime.str("mode")!="mapping") return null
    val survey=runtime.obj("survey")
    val updating=survey.flag("water_updating")
    val ranging=when {
        runtime.flag("scan_fresh") -> "有测距"
        updating -> "无回波"
        else -> "无有效测距"
    }
    val count=survey.waterObservations?.let {"已写入 $it 帧"} ?: "观测数未上报"
    val status=if(updating) "水域图更新中" else "水域图等待有效观测"
    return "$status · $ranging · $count"
}

/** The first line stays visible while the operator steers with the manual controls. */
data class MappingNotice(val text:String,val warning:Boolean)

val OperatorState.mappingNotice:MappingNotice? get() {
    if(robot!=RobotProfile.A || h7Navigation || runtime.str("mode")!="mapping") return null
    val mode=runtime.waterMode ?: return null
    if(!fresh) return MappingNotice("建图状态过期，等待最新遥测",true)
    if(mode==WaterMode.INDOOR) {
        val block=snapshotBlockReason
        return MappingNotice("室内建图 · "+(block ?: "已确认空闲栅格"),block!=null)
    }
    val survey=runtime.obj("survey")
    val issue=when {
        survey.flag("water_capacity_exceeded") -> "地图容量超限，部分区域未记录"
        !survey.flag("gyro_calibrated") -> "建议靠岸静止 3–5 秒校准陀螺"
        !survey.flag("registered") -> "等待岸边移动配准"
        !survey.flag("position_fresh") -> "等待固定解"
        !survey.flag("heading_valid") -> "等待连续航向"
        !runtime.flag("pose_fresh") -> "等待有效位姿"
        else -> null
    }
    val updating=survey.flag("water_updating") && (survey.waterObservations ?: 0)>0
    val detail=issue ?: "已配准，固定解和航向有效"
    return MappingNotice("室外建图 · $detail · $waterUpdateText",issue!=null || !updating)
}

val OperatorState.patrolOnlyReady get()=supportsTaskKind(AREA_PATROL) && localizedFor(AREA_PATROL) && !localizedFor("rectangle")
val OperatorState.localizationText:String get() {
    val loc=localization
    if(!fresh) return "定位状态未知或过期"
    if(onDemandTasks && runtime.str("phase")=="MAP_LOADED") return "定位尚未启动"
    if(onDemandTasks && runtime.str("mode")=="localization" && runtime.str("phase")=="STARTING") return "正在启动定位"
    if(!loc.flag("fresh")) return "定位状态未知或过期"
    val patrol=taskKind==AREA_PATROL
    val state=if(patrol) loc.str("patrol_state",loc.str("state")) else loc.str("state")
    val reason=if(patrol && "patrol_reason" in loc) loc.str("patrol_reason") else loc.str("reason")
    val status=when {
        !loc.flag("initial_pose_received") -> "尚未设置初始位姿"
        patrolOnlyReady -> "可巡游，沿墙清洗等待可靠雷达匹配"
        localizationReady -> "定位已就绪"
        state=="PAUSED" -> "定位异常，请重新设置初始位姿"
        patrol && "patrol_ready" in loc -> "等待巡游定位稳定"
        else -> "等待定位稳定 ${loc.num("stable_elapsed_sec").decimal(1)} / ${loc.num("stable_sec",1.0).decimal(1)} 秒"
    }
    return listOfNotNull(status,localizationSource?.let {"位姿来源 · $it"},
        if(loc.flag("outdoor")) "雷达${if(loc.flag("scan_fresh")) "正常" else "未就绪"} · 位姿${if(loc.flag("pose_fresh")) "正常" else "未就绪"}" else null,
        reason.takeIf {it.isNotBlank()}).joinToString("\n")
}

internal fun Double.decimal(places:Int) = String.format(Locale.ROOT,"%.${places}f",this)
