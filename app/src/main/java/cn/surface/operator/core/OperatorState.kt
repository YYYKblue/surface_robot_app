package cn.surface.operator.core

import kotlinx.serialization.json.*

enum class Page(val title: String, val symbol: String) {
    TASK("自动任务","◈"), MANUAL("手动驾驶","✥"), MAPPING("建图","▧"), MAPS("地图库","▦"),
    WATER("水质","≈"), CAMERAS("摄像头","▣"), DIAGNOSTICS("诊断","≋"), SETTINGS("连接设置","⚙")
}
data class Pending(val id: String, val command: JsonObject, val sentAt: Long,
                   val oldRun: String="", val oldPoseStamp: Long=0, val oldResumeSequence:Long=-1,
                   val settingMap:String="", val settingRuntimeSession:String="", val settingGatewaySession:String="",
                   val settingReplyReceived:Boolean=false) {
    val action get()=command.str("action")
    val readOnly get()=command.str("op")=="mapping" && action in setOf("list","preview")
}
data class OperatorState(
    val connected: Boolean=false, val connection: String="未连接", val demo: Boolean=false,
    val networkLatency:LatencySnapshot=LatencySnapshot(),
    val clientId: String="", val capabilities: Set<String> = emptySet(),
    val telemetry: JsonObject=EMPTY, val receivedAt: Long=-1, val now: Long=0,
    val map: GridMap?=null, val mapSession: String="", val preview: GridMap?=null, val previewName: String="",
    val page: Page=Page.TASK, val taskKind: String="rectangle",
    val cleaningSpeedDraft:Int?=null, val laneSpacingDraft:String?=null,
    val waterDraft:WaterMappingDraft=WaterMappingDraft(),
    val restoreTaskSelection: Boolean=true,
    val manual: ManualIntent=ManualIntent(), val driving: Boolean=false,
    val foreground: Boolean=true, val picking: Boolean=false, val candidate: Pose?=null,
    val pending: Map<String,Pending> = emptyMap(), val catalog: List<JsonObject> = emptyList(),
    val selectedMap: String="", val message: String="请连接机器人，或进入模拟模式", val logs: List<DiagnosticEntry> = emptyList(),
    val selectedSnapshotId:String="", val deleteTarget:MapSelection?=null,
    val exportingLogs:Boolean=false,
    val robot:RobotProfile=RobotProfile.A,
    val stream:StreamState=StreamState()
) {
    val fresh get()=connected && receivedAt>=0 && now-receivedAt in 0..799
    val runtime get()=telemetry.obj("runtime")
    val task get()=telemetry.obj("tasks").obj(taskKind)
    val openRoute get()=task.str("completion_scope") in setOf("remaining_open_route","remaining_l_route")
    // Older controllers omit chain metadata. Never turn missing/invalid values into chain 1.
    val routeChainLabel: String? get() {
        if(taskKind!="l") return null
        val index=task.long("route_chain_index",-1)
        val count=task.long("route_chain_count",0)
        return if(count>0 && index>=0 && index<count) "当前墙链：${index+1} / $count" else null
    }
    val localization get()=telemetry.obj("localization")
    val operator get()=fresh && clientId.isNotEmpty() && telemetry.str("active_client").let { it.isEmpty() || it==clientId }
    val busy get()=telemetry.flag("task_busy") || telemetry.flag("operation_pending") || runtime.flag("busy") ||
        runtime.obj("operation").isNotEmpty() || taskResumeSupported && telemetry.obj("tasks").values.any {(it as? JsonObject)?.str("phase")=="PAUSED"}
    val taskSupported get()=capabilities.containsAll(setOf("task_selection","initial_pose","start_conditions"))
    val mappingSupported get()=capabilities.containsAll(setOf("mapping","map_catalog"))
    val onDemandTasks get()=robot==RobotProfile.A && ON_DEMAND_TASKS in capabilities
    val hasTaskCatalog get()=runtime["available_tasks"] is JsonArray
    val availableTasks get()=runtime.taskKinds("available_tasks")
    val enabledTasks get()=runtime.taskKinds("task_kinds")
    val taskFeatureEnabled get()=!onDemandTasks || (taskRuntimeReady && taskKind in enabledTasks)
    fun localizedFor(kind:String):Boolean {
        if(localization["fresh"]!=JsonPrimitive(true)) return false
        // Only older gateways omit patrol_ready. An explicit false or invalid value must win.
        val key=if(kind==AREA_PATROL && "patrol_ready" in localization) "patrol_ready" else "ready"
        return localization[key]==JsonPrimitive(true)
    }
    val localizationReady get()=localizedFor(taskKind)
    val anyLocalizationReady get()=localizedFor("rectangle") || supportsTaskKind(AREA_PATROL) && localizedFor(AREA_PATROL)
    private val checkTaskLocalization get()=onDemandTasks || robot==RobotProfile.A && "patrol_ready" in localization
    private val currentTaskRaster get()=runtime.flag("map_available") && runtime.str("current_map").isNotBlank() &&
        runtime.str("session_id").let {it.isNotEmpty() && it==mapSession} && map?.frame=="map" && map.revision>0
    private val taskRuntimeReady get()=currentTaskRaster && runtime.str("phase")=="LOCALIZATION" && runtime.str("mode")=="localization"
    private fun JsonObject.taskKinds(key:String)=arr(key).mapNotNull {(it as? JsonPrimitive)?.takeIf {v->v.isString}?.content}
    val manualAllowed get()=operator && foreground && page==Page.MANUAL && !picking && preview==null && !busy && pending.isEmpty() &&
        !exportingLogs && driveOutputBlockReason==null && acceptsManualSpeed(manual.speed)
    val canDrive get()=manualAllowed && driving
    val canSelectTask get()=operator && !busy && pending.isEmpty() && !picking
    fun canChooseTask(kind:String)=canSelectTask && supportsTaskKind(kind) &&
        (!onDemandTasks || foreground && taskRuntimeReady && localizedFor(kind) && kind in availableTasks)
    val canPose get()=operator && foreground && taskSupported && !busy && pending.isEmpty() && mapMatchesRuntime && map?.frame=="map" && map.revision>0 && telemetry.flag("can_set_initial_pose") && (!onDemandTasks || taskRuntimeReady)
    val canStart get()=operator && foreground && taskSupported && !busy && pending.isEmpty() && cleaningSpeedDraft==null && patrolReadyToStart && !picking && mapMatchesRuntime && taskFeatureEnabled && (!checkTaskLocalization || localizationReady && matchingTaskMap) && task.flag("fresh") && task.flag("can_start")
    fun canTaskAction(action: String): Boolean {
        if(action !in setOf("start","pause","resume","stop","cancel")) return false
        if(action=="start") return canStart
        if(action=="resume") return canResumeTask
        if(!operator || !foreground || !taskSupported) return false
        if(action=="stop" && "task_stop" !in capabilities) return false
        if(pending.values.any { it.command.str("op")=="task" && it.action in setOf("pause","stop","cancel") && now-it.sentAt<5000 }) return false
        val active=telemetry.arr("active_tasks").any { (it as? JsonPrimitive)?.content==taskKind }
        val starting=pending.values.any { it.command.str("op")=="task" && it.action in setOf("start","resume") && it.command.str("task_type")==taskKind }
        val known=task.flag("fresh") && task.str("phase")=="PAUSED"
        if(action=="pause" && taskKind==AREA_PATROL && task.str("phase")!="PATROLLING") return false
        if(action=="pause" && taskResumeSupported)
            return pending.isEmpty() && active && task.flag("fresh") && task.str("phase") !in setOf("IDLE","CANCELLED","STOPPED","COMPLETE","PAUSED","ACQUIRING")
        if(action=="cancel" && taskResumeSupported) return active || starting || known
        return active || starting || known || (action=="cancel" && task.flag("fresh") && task.str("run_id").isNotEmpty() && task.str("phase") !in setOf("IDLE","CANCELLED"))
    }
    val selectedEntry get()=catalog.singleOrNull { it.mapSelection==mapSelection } ?: EMPTY
    fun canMapping(action: String): Boolean {
        if(!fresh || !foreground || !mappingSupported || pending.isNotEmpty()) return false
        val read=action in setOf("list","preview")
        if(read && runtime.obj("operation").isNotEmpty()) return false
        if(!read && (!operator || busy)) return false
        val mode=runtime.str("mode")
        if(h7Navigation) return when(action) {
            "list" -> true
            "preview" -> selectedEntry.flag("valid")
            "start" -> mode=="idle" && runtime.flag("scan_fresh")
            "save_end" -> mode=="mapping"
            "load" -> mode=="idle" && selectedEntry.flag("valid")
            "unload" -> "map_unload" in capabilities && mode in setOf("localization","error")
            "delete" -> mode=="idle" && mapDeleteBlockReason==null
            else -> false
        }
        return when(action) {
            "start" -> mode!="mapping" && runtime.flag("scan_fresh") && (!waterMapSupported || waterDraft.valid)
            "save","save_end" -> mode=="mapping" && snapshotBlockReason==null
            "discard" -> mode=="mapping"
            "load" -> mode!="mapping" && selectedEntry.flag("valid")
            "locate" -> onDemandTasks && currentTaskRaster && mode=="map" && runtime.str("phase")=="MAP_LOADED" && preview==null
            "enable_task" -> onDemandTasks && taskSupported && canChooseTask(taskKind) && taskKind !in enabledTasks && preview==null
            "preview" -> selectedEntry.flag("valid")
            "retry_export" -> selectedEntry.flag("recoverable")
            "delete" -> mapDeleteBlockReason==null
            "unload" -> "map_unload" in capabilities && (mode in setOf("localization","error") || onDemandTasks && mode=="map")
            "list" -> true
            else -> false
        }
    }
    val mapMatchesRuntime get()=mapSession.isEmpty() || runtime.str("session_id").isEmpty() || mapSession==runtime.str("session_id")
    val matchingTaskMap get()=mapMatchesRuntime && localization.str("map_id").let { it.isNotEmpty() && it==task.str("map_id") }
    val wallDistance get()=task.num("center_wall_distance_m",Double.NaN).takeIf {
        fresh && task.flag("fresh") && matchingTaskMap && task.flag("wall_fresh") && task.flag("wall_valid") && it.isFinite() && it>0
    }
}

/** Called only on the UI dispatcher; all decisions also run when an action is submitted. */
object StateReducer {
    fun disconnected(s: OperatorState, reason: String)=s.copy(connected=false,connection=reason,
        networkLatency=LatencySnapshot(),
        clientId="",capabilities=emptySet(),receivedAt=-1,driving=false,manual=s.manual.cleared(),picking=false,candidate=null,
        deleteTarget=null,preview=null,previewName="",cleaningSpeedDraft=null,laneSpacingDraft=null)
    fun hello(s:OperatorState,p:JsonObject):OperatorState {
        val next=StreamReducer.hello(s,p)
        return if(next===s) s else next.copy(restoreTaskSelection=true,deleteTarget=null,preview=null,previewName="",cleaningSpeedDraft=null,laneSpacingDraft=null,
            waterDraft=WaterMappingDraft(),taskKind=next.taskKind.takeIf(next::supportsTaskKind) ?: "rectangle",
            manual=next.manual.copy(speed=next.normalizedManualSpeed()))
    }
    fun tracks(s:OperatorState,p:JsonObject):OperatorState=StreamReducer.tracks(s,p)
    fun map(s:OperatorState,p:JsonObject,grid:GridMap?,receivedAt:Long):OperatorState=StreamReducer.map(s,p,grid,receivedAt)
    fun telemetry(original: OperatorState, raw: JsonObject, now: Long, receivedAt:Long=now): OperatorState {
        val accepted=StreamReducer.telemetry(original,raw,now,receivedAt) ?: return original
        val s=accepted.first; val p=accepted.second
        val oldSession=s.runtime.str("session_id"); val nextSession=p.obj("runtime").str("session_id")
        val changed=oldSession!=nextSession && (oldSession.isNotEmpty() || nextSession.isNotEmpty())
        val oldMap=s.localization.str("map_id"); val newMap=p.obj("localization").str("map_id")
        val mapChanged=oldMap.isNotEmpty() && oldMap!=newMap
        val remaining=s.pending.filterValues { request ->
            val t=p.obj("tasks").obj(request.command.str("task_type"))
            val last=p.obj("runtime").obj("last_operation")
            val confirmed=when(request.command.str("op")) {
                "mapping" -> last.str("request_id")==request.id
                "initial_pose" -> p.obj("localization").flag("fresh") && p.obj("localization").long("initial_pose_stamp_ns")>request.oldPoseStamp
                "task" -> t.flag("fresh") && when(request.action) {
                    "start" -> t.str("run_id").isNotEmpty() && t.str("run_id")!=request.oldRun
                    "resume" -> request.oldResumeSequence>=0 && t.str("run_id")==request.oldRun &&
                        (t.resumeSequence ?: -1)>request.oldResumeSequence
                    "stop" -> t.str("phase")=="STOPPED" || s.taskResumeSupported && t.str("phase")=="CANCELLED"
                    "pause" -> t.str("phase")=="PAUSED"
                    "cancel" -> t.str("phase")=="CANCELLED"
                    else -> false
                }
                else -> false
            }
            !confirmed
        }
        var next=s.copy(telemetry=p,now=now,pending=remaining)
        if(changed) next=next.copy(deleteTarget=null,preview=null,previewName="")
        if(p.obj("runtime").str("mode")=="idle" && !p.obj("runtime").flag("map_available"))
            next=next.copy(stream=next.stream.copy(tracks=emptyMap(),h7Layers=emptyMap()))
        // A ready Nano can already belong to a new F103 control epoch. Never
        // carry the previous hold across RC takeover or serial reconnection.
        if(s.manualControlIdentity!=null && s.manualControlIdentity!=next.manualControlIdentity)
            next=next.copy(driving=false,manual=next.manual.cleared())
        // The gateway sends map:null + the new session before its first map. Do not
        // discard that new map when the following telemetry first reports the session.
        if(((changed || mapChanged) && (nextSession.isEmpty() || s.mapSession!=nextSession) ||
            p.obj("runtime").let { it.isNotEmpty() && !it.flag("map_available") }) && s.stream.mapReceivedAt<=receivedAt)
            next=next.copy(map=null,picking=false,candidate=null)
        if(changed || oldSession.isEmpty() && nextSession.isNotEmpty()) next=next.copy(stream=next.stream.copy(
            surveys=next.stream.surveys-oldSession,
            h7Layers=next.stream.h7Layers-oldSession,
            retiredRuntimeSessions=retire(next.stream.retiredRuntimeSessions,oldSession,16),runtimeChangedAt=receivedAt))
        // A new observer defaults to rectangle, but the robot may already be
        // running an open-wall task. Focus the sole known active controller so
        // its stop controls remain reachable while task selection is locked.
        // Never change the target of an outstanding local request or guess
        // among unknown/multiple active controllers.
        if(next.fresh && s.pending.isEmpty() && !s.picking) {
            val active=p.arr("active_tasks")
            val activeKind=active.singleOrNull()?.let {it as? JsonPrimitive}?.contentOrNull
                ?.takeIf {next.supportsTaskKind(it)}
            val pausedKind=if(next.restoreTaskSelection && active.isEmpty())
                taskNames.keys.filter(next::supportsTaskKind).filter {kind ->
                    val task=p.obj("tasks").obj(kind)
                    task.flag("fresh") && task.str("phase")=="PAUSED" && task.str("run_id").isNotEmpty()
                }.singleOrNull() else null
            val availableKind=if(next.onDemandTasks && !next.busy && next.anyLocalizationReady && next.taskKind !in next.availableTasks)
                taskNames.keys.firstOrNull(next::canChooseTask) else null
            next=next.copy(taskKind=activeKind ?: pausedKind ?: availableKind ?: next.taskKind,restoreTaskSelection=false)
        }
        // Revoking fifth-thruster permission must erase the saved intent.
        // Otherwise the same held intent would restart it when permission
        // returns, even though the gateway temporarily rejected its frames.
        if(next.manual.thrust && !next.telemetry.obj("state").flag("allow_fifth_thruster"))
            next=next.copy(manual=next.manual.copy(thrust=false))
        if(!next.canDrive) next=next.copy(driving=false,manual=next.manual.cleared())
        if(!next.canPose) next=next.copy(picking=false,candidate=null)
        next=next.resolveTaskSettingPending()
        if(changed || mapChanged || next.taskKind!=s.taskKind || !next.canSetCleaningSpeed)
            next=next.copy(cleaningSpeedDraft=null)
        if(changed || mapChanged || next.taskKind!=s.taskKind || !next.canEditLaneSpacing || next.laneSpacing!=s.laneSpacing)
            next=next.copy(laneSpacingDraft=null)
        return next
    }
    fun tick(s: OperatorState, now: Long): OperatorState {
        var n=s.copy(now=now)
        if(!n.canDrive) n=n.copy(driving=false,manual=n.manual.cleared())
        if(!n.fresh) n=n.copy(picking=false,candidate=null)
        if(!n.canSetCleaningSpeed) n=n.copy(cleaningSpeedDraft=null)
        if(!n.canEditLaneSpacing && n.laneSpacingDraft!=null) n=n.copy(laneSpacingDraft=null)
        return n
    }
}

val phaseLabels=mapOf("PLANNING" to "正在规划航线","PATROLLING" to "水域巡游中","IDLE" to "待启动","ACQUIRING" to "获取控制权","ALIGN_START" to "调整船头方向",
    "APPROACH_START" to "确认起始范围","MOVE_START_ALONG" to "前后调整","MOVE_START_SIDE" to "侧移靠近",
    "ACQUIRE_WALL" to "确认墙面","DOCK_WALL" to "靠墙对齐","FOLLOW" to "沿墙清洗",
    "CORRECT_HEADING" to "航向纠偏","WAIT_WALL" to "等待墙面观测","EDGE_STOP" to "当前边结束",
    "MOVE_INWARD" to "后退侧移","TURN_TO_NEXT_EDGE" to "转向下一面墙","APPROACH_NEXT_EDGE" to "靠近下一面墙",
    "LEFT_EXIT_WALL" to "左转换边：前行走出当前墙端",
    "LEFT_SHIFT_TO_ENTRY" to "左转换边：左移至下一墙入口",
    "TURN_LEFT_TO_NEXT_EDGE" to "左转换边：左转对齐下一墙",
    "APPROACH_EDGE" to "接近清洗边","APPROACH_WALL" to "靠墙","COMPLETE" to "本次路线执行完成",
    "PAUSED" to "已暂停","STOPPED" to "任务已停止","CANCELLED" to "任务已取消")
