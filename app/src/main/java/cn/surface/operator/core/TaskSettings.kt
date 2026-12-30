package cn.surface.operator.core

import kotlinx.serialization.json.*

const val AREA_PATROL = "area_patrol"
const val ON_DEMAND_TASKS = "on_demand_tasks"
val taskNames = mapOf("rectangle" to "矩形清洗", "l" to "开放多边清洗", AREA_PATROL to "水域弓字形巡游")
fun OperatorState.supportsTaskKind(kind:String) =
    kind in taskNames && (kind != AREA_PATROL || "area_patrol_v1" in capabilities)

internal fun JsonObject.finiteNumber(key:String) = (this[key] as? JsonPrimitive)
    ?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
fun JsonObject.spacing(key:String) = finiteNumber(key)?.takeIf { it in 0.10..10.0 }
val OperatorState.laneSpacing get() =
    if(taskKind==AREA_PATROL && supportsTaskKind(taskKind) && fresh && task["fresh"]==JsonPrimitive(true) &&
        task.str("task_type")==AREA_PATROL && matchingTaskMap) task.spacing("lane_spacing_m") else null
val OperatorState.minimumLaneSpacing:Double get() = maxOf(.10,
    runtime.finiteNumber("water_resolution_m")?.takeIf {runtime.waterMode==WaterMode.OUTDOOR && it>0}
        ?: map?.takeIf { mapMatchesRuntime }?.resolution ?: .10)
val OperatorState.requestedLaneSpacing:Double? get() {
    val input=laneSpacingDraft ?: return laneSpacing
    val value=input.trim().toDoubleOrNull()?.takeIf {it in .10..10.0} ?: return null
    val minimum=minimumLaneSpacing
    if(value>=minimum) return value
    // OccupancyGrid uses float32. A saved 0.20 m cell may be 0.20000000298023224
    // on the wire, and the controller compares the float64 request to that exact value.
    return minimum.takeIf { value.toFloat().toDouble()==it && it.toFloat().toString().toDouble()==value }
}

internal fun Double.spacingLabel():String {
    val asFloat=toFloat()
    return if(asFloat.toDouble()==this) asFloat.toString() else toString()
}
val OperatorState.canEditLaneSpacing get() = laneSpacing!=null && operator && foreground && taskSupported && taskFeatureEnabled &&
    page==Page.TASK && !busy && pending.isEmpty() && !picking && preview==null && !exportingLogs &&
    task.str("phase") in setOf("IDLE","CANCELLED","STOPPED","COMPLETE") && task["can_set_lane_spacing"]==JsonPrimitive(true)
val OperatorState.patrolReadyToStart get() = taskKind!=AREA_PATROL ||
    (task["can_start"]==JsonPrimitive(true) && laneSpacing!=null && requestedLaneSpacing==laneSpacing)

/** A successful reply and a later-than-submission controller sample may arrive in either order. */
internal fun OperatorState.resolveTaskSettingPending():OperatorState {
    if(!fresh || !mapMatchesRuntime || pending.isEmpty()) return this
    val remaining=pending.filterValues { request ->
        if(!request.settingReplyReceived || request.command.str("op")!="task") return@filterValues true
        val kind=request.command.str("task_type")
        val sample=telemetry.obj("tasks").obj(kind)
        val sameContext=receivedAt>request.sentAt && sample["fresh"]==JsonPrimitive(true) &&
            sample.str("task_type")==kind && request.settingMap.isNotEmpty() &&
            sample.str("map_id")==request.settingMap && localization.str("map_id")==request.settingMap &&
            runtime.str("session_id")==request.settingRuntimeSession && stream.gatewaySession==request.settingGatewaySession
        val matched=when(request.action) {
            "set_lane_spacing" -> kind==AREA_PATROL && supportsTaskKind(kind) && sample.str("run_id")==request.oldRun &&
                request.command.spacing("spacing_m")?.let { it==sample.spacing("lane_spacing_m") }==true
            "set_cleaning_speed" -> cleaningSpeedSupported && kind!=AREA_PATROL &&
                sample.validCleaningSpeed()?.let { request.command["value"]==JsonPrimitive(it) }==true
            else -> false
        }
        !(sameContext && matched)
    }
    return if(remaining.size==pending.size) this else copy(pending=remaining)
}
