package cn.surface.operator.core

import kotlinx.serialization.json.*

const val AREA_PATROL = "area_patrol"
val taskNames = mapOf("rectangle" to "矩形清洗", "l" to "开放多边清洗", AREA_PATROL to "水域弓字形巡游")
fun OperatorState.supportsTaskKind(kind:String) =
    kind in taskNames && (kind != AREA_PATROL || "area_patrol_v1" in capabilities)

internal fun JsonObject.finiteNumber(key:String) = (this[key] as? JsonPrimitive)
    ?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
fun JsonObject.spacing(key:String) = finiteNumber(key)?.takeIf { it in 0.10..10.0 }
val OperatorState.laneSpacing get() =
    if(taskKind==AREA_PATROL && supportsTaskKind(taskKind) && fresh && task["fresh"]==JsonPrimitive(true) &&
        task.str("task_type")==AREA_PATROL && matchingTaskMap) task.spacing("lane_spacing_m") else null
val OperatorState.requestedLaneSpacing:Double? get() = laneSpacingDraft.let { draft ->
    if(draft==null) laneSpacing else draft.trim().toDoubleOrNull()?.takeIf {it in 0.10..10.0}
}
val OperatorState.canEditLaneSpacing get() = laneSpacing!=null && operator && foreground && taskSupported &&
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
