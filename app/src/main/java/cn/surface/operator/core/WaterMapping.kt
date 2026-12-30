package cn.surface.operator.core

import kotlinx.serialization.json.*

const val WATER_MAP_CAPABILITY = "water_map_v1"
val outdoorResolutions = listOf(.05, .10, .20, .25, .50)
private val radiusPattern=Regex("""(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)""")

enum class WaterMode(val wire:String, val label:String) {
    INDOOR("indoor", "室内封闭水域"),
    OUTDOOR("outdoor", "室外开阔水域")
}

/** Only used for a new survey. Loaded maps and active surveys always use Nano's fields. */
data class WaterMappingDraft(
    val mode:WaterMode = WaterMode.INDOOR,
    val radiusText:String = "3.00",
    val resolution:Double = .20
) {
    val minimumRadius get() = maxOf(.10, resolution)
    val radius get() = radiusText.trim().takeIf(radiusPattern::matches)?.toDoubleOrNull()?.takeIf { it in minimumRadius..30.0 }
    val valid get() = mode==WaterMode.INDOOR || resolution in outdoorResolutions && radius!=null
    fun startFields():JsonObject {
        require(valid)
        return buildJsonObject {
            put("water_mode", mode.wire)
            if(mode==WaterMode.OUTDOOR) {
                put("no_echo_radius_m", requireNotNull(radius))
                put("water_resolution_m", resolution)
            }
        }
    }
}

val OperatorState.waterMapSupported get() = robot==RobotProfile.A && !h7Navigation && mappingSupported && WATER_MAP_CAPABILITY in capabilities
val OperatorState.canConfigureWaterMap get() = waterMapSupported && foreground && operator && !busy &&
    pending.isEmpty() && runtime.str("mode")!="mapping"

val JsonObject.waterMode get() = WaterMode.entries.firstOrNull { it.wire==str("water_mode") }
val JsonObject.waterDetails:String? get() {
    val mode=waterMode ?: return if(str("water_mode")=="legacy") "旧版地图" else null
    if(mode==WaterMode.INDOOR) return mode.label
    val radius=finiteNumber("no_echo_radius_m")?.takeIf {it in .1..30.0}
    val resolution=finiteNumber("water_resolution_m")?.takeIf {it in .01..0.5}
    return listOfNotNull(mode.label, resolution?.let {"栅格 ${it.decimal(2)} m"},
        radius?.let {"推定半径 ${it.decimal(2)} m"}).joinToString(" · ")
}

val JsonObject.waterObservations:Long? get() = (this["water_observations"] as? JsonPrimitive)
    ?.takeUnless {it.isString}?.longOrNull?.takeIf {it>=0}

/** A lake pose can outlive the last scan. Only accumulated water observations allow saving. */
val OperatorState.snapshotBlockReason:String? get() {
    val survey=runtime.obj("survey")
    return when {
        !fresh -> "等待最新建图状态"
        runtime.waterMode==WaterMode.INDOOR && runtime["has_measured_free"]!=JsonPrimitive(true) ->
            "尚无确认的空闲栅格，请继续缓慢探索"
        runtime.waterMode==WaterMode.OUTDOOR && (survey.waterObservations ?: 0L)==0L ->
            "等待有效水域观测，请检查岸边配准、固定解、IMU 和雷达"
        !runtime.flag("map_available") || !runtime.flag("pose_fresh") -> "等待地图和有效位姿"
        !runtime.flag("scan_fresh") && survey.str("source")!="gnss_imu" -> "等待有效测距或湖面推算位姿"
        else -> null
    }
}
