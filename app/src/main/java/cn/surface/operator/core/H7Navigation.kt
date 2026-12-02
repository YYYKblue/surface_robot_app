package cn.surface.operator.core

import kotlinx.serialization.json.JsonObject

const val H7_BOW = "h7_bow"
val OperatorState.h7Navigation get()="h7_navigation" in capabilities
val OperatorState.h7Surface get()="h7_rs485" in capabilities
val OperatorState.h7Bow get()=telemetry.obj(H7_BOW)
val OperatorState.h7MapName get()=runtime.str("current_map")

data class H7TrackLayer(val mapName:String,val plan:JsonObject,val trackKind:String,val runId:String,
    val segments:List<List<Point>>)

private val OperatorState.h7Layer:H7TrackLayer? get() {
    if(!h7Navigation || h7MapName.isBlank() || map?.frame!="map" ||
        mapSession.isEmpty() || mapSession!=runtime.str("session_id")) return null
    return stream.h7Layers[mapSession]?.takeIf {it.mapName==h7MapName}
}

val OperatorState.h7Plan:JsonObject get() {
    return h7Layer?.plan?.takeIf {it.str("map_name")==h7MapName && it.str("frame_id")=="map"} ?: EMPTY
}

val OperatorState.h7ActualTrack:List<List<Point>> get() {
    val layer=h7Layer ?: return emptyList()
    if(layer.trackKind!="bow" || layer.runId.isBlank() || layer.runId!=h7Bow.str("run_id")) return emptyList()
    return layer.segments
}

val OperatorState.h7PairedActive get()=telemetry.str("h7_active")=="bow" && h7Bow.flag("paired")
val OperatorState.canResetH7Devices get()=h7Navigation && operator && foreground && !exportingLogs &&
    pending.isEmpty() && telemetry.obj("devices").flag("reset_available")

fun OperatorState.h7TaskCommand(action:String):JsonObject? {
    if(!h7Navigation || "h7_task_plans_v1" !in capabilities || !operator || !foreground ||
        exportingLogs || h7MapName.isBlank()) return null
    val accepted=when(action) {
        "cancel" -> pending.values.none {it.action=="cancel" && now-it.sentAt<5000} &&
            (telemetry.str("h7_active")=="bow" || pending.values.any {
                it.command.str("task_type")==H7_BOW && it.action in setOf("start","start_paired")
            })
        "preview","start","start_paired" -> !busy && pending.isEmpty() && runtime.str("mode")=="localization" &&
            (action=="preview" || telemetry.flag("h7_localized") && h7Plan.arr("points").polylines().any {it.size>=2}) &&
            (action!="start_paired" || h7Bow.flag("under_ready"))
        else -> false
    }
    return if(accepted) packet("op" to "task","task_type" to H7_BOW,"action" to action,"map_name" to h7MapName) else null
}
