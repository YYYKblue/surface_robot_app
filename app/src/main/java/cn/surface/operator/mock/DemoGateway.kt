package cn.surface.operator.mock

import cn.surface.operator.connection.GatewayConnection
import cn.surface.operator.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.util.Base64
import java.util.zip.Deflater
import java.io.ByteArrayOutputStream
import kotlin.math.*

/** Entirely in-process fixture. This class has no network or hardware dependencies. */
class DemoGateway(private val scope:CoroutineScope,private val receive:(String)->Unit,
                  private val status:(Boolean,String)->Unit):GatewayConnection {
    private var job:Job?=null
    private var live=false
    private var mode="map"
    private var mapName="演示矩形池"
    private var session=1
    private var revision=1L
    private var tick=0
    private var surveyStart=0
    private var water=EMPTY
    private val outdoor get()=water.waterMode==WaterMode.OUTDOOR
    private val waterFrames get()=(tick-surveyStart-10).coerceAtLeast(0)
    private var poseAt=0L
    private var readyAt=Int.MAX_VALUE
    private var x=2.0; private var y=2.0; private var yaw=0.0
    private var manual=ManualIntent()
    private val driveOutput=packet("min" to 0,"max" to 100,"step" to 1,"firmware_protocol_version" to 3,"available" to true)
    private var owner=""
    private var lastOperation=EMPTY
    private var boostPending=false
    private var saved=EMPTY
    private val streamSession="demo-stream-${java.util.UUID.randomUUID()}"
    private var streamSequence=0L
    private var lastDiagnosticSent=0L
    private val diagnosticSession="demo-${java.util.UUID.randomUUID()}"
    private var diagnosticId=0L
    private val diagnosticEvents=java.util.ArrayDeque<JsonObject>()
    private fun record(source:String,reason:String,details:JsonObject=EMPTY) {
        diagnosticEvents.addLast(packet("id" to ++diagnosticId,"time_unix" to System.currentTimeMillis()/1000.0,
            "source" to source,"reason" to reason,"details" to JsonObject(details+packet("simulated" to true))))
        while(diagnosticEvents.size>50) diagnosticEvents.removeFirst()
    }
    private val catalog=mutableListOf(packet("name" to mapName,"valid" to true,"saved_at" to "模拟数据"),
        packet("name" to "演示开放墙链","valid" to true,"saved_at" to "模拟数据"),
        packet("name" to "演示短墙池","valid" to true,"saved_at" to "模拟数据"),
        packet("name" to "演示湖心巡游","valid" to true,"saved_at" to "模拟数据","water_mode" to "outdoor",
            "no_echo_radius_m" to 3.0,"water_resolution_m" to .20,"water_capacity_exceeded" to false),
        packet("name" to "导出失败示例","valid" to false,"recoverable" to true,"snapshot_id" to "0123456789abcdef0123456789abcdef","reason" to "模拟栅格导出失败，可重试"))
    private data class Run(var phase:String="IDLE",var id:String="",var begin:Int=0,var edge:Int=0,
        var cleaningSpeed:Int=0,var cutoff:Boolean=false,val points:MutableList<Point> = mutableListOf(),
        var pausedPhase:String="",var pausedAt:Int=0,var resumeSequence:Int=0,val breaks:MutableList<Int> = mutableListOf()) {
        val boost get()=cleaningSpeed>0
        val boostPercent get()=(cleaningSpeed+1)/2
    }
    // Synthetic UI playback, not a model of vessel dynamics or turn clearance.
    private val demoEdges=mapOf("l" to DemoGeometry.edges("l"),"rectangle" to DemoGeometry.edges("rectangle"))
    private val runs=mapOf("rectangle" to Run(),"l" to Run(), AREA_PATROL to Run())
    private val enabledTasks=mutableSetOf<String>()
    private val featureErrors get()=if(mapName=="演示短墙池") packet("l" to "模拟：开放墙段过短") else EMPTY
    private val availableTasks get()=if(outdoor) setOf(AREA_PATROL) else runs.keys-featureErrors.keys
    private val localizationReady get()=mode=="localization" && tick>=readyAt
    private val occupied get()=runs.values.any {it.phase !in terminal || it.phase=="PAUSED"}
    private val mapSession get()="demo-$session"
    private val patrol=DemoPatrol()
    private val survey=mutableListOf<Point>()
    private val savedSurveys=mutableMapOf<String,JsonArray>()
    private fun surveySegments()=JsonArray(if(survey.isEmpty()) emptyList() else listOf(points(survey)))
    private val terminal=setOf("IDLE","PAUSED","STOPPED","CANCELLED","COMPLETE")
    private fun emit(p:JsonObject)=receive(p.toString())
    @Synchronized override fun connect() {
        live=true; status(true,"模拟连接")
        emit(packet("type" to "hello","protocol" to "f1-operator-v1","client_id" to "demo",
            "session_id" to streamSession,"drive_output" to driveOutput,
            "capabilities" to JsonArray(listOf("task_selection","initial_pose","start_conditions","task_stop","task_resume","task_tracks","mapping","map_catalog","map_delete","map_unload",ON_DEMAND_TASKS,WATER_MAP_CAPABILITY,"diagnostic_history","forward_boost","cleaning_speed_v1","area_patrol_v1",CONTINUOUS_DRIVE_CAPABILITY).map(::JsonPrimitive))))
        record("gateway","input_timeout",packet("input_age_ms" to 310,"input_timeout_ms" to 250,"had_lease" to true,"example" to "模拟历史示例，非当前故障"))
        record("bridge","ACK progress timeout",packet("ctrl_age_sec" to .02,"ack_age_sec" to .35,"last_stop_reason" to "ACK progress timeout","example" to "模拟历史示例，非当前故障"))
        record("bridge","模拟桥已就绪",packet("state" to "READY","source" to "NANO","motion_authorized" to false))
        patrol.plan(openMap=mapName.contains("开放"))
        emitMap()
        job=scope.launch { while(isActive) {
            // The manual sender is independent of Main. Publish one coherent
            // mock tick and never race its input with the simulated robot state.
            synchronized(this@DemoGateway) {
                if(!live) return@launch
                tick++; advance(); emit(telemetry())
                if(tick%5==1) emitTracks()
                emitDiagnostics()
                if(mode=="mapping" && tick%20==0) {revision++;emitMap()}
            }
            delay(100)
        } }
    }
    private fun emitMap()=emit(packet("type" to "map","runtime_session_id" to "demo-$session","map" to if(mode=="idle") JsonNull else grid()))
    private fun emitDiagnostics() {
        val events=diagnosticEvents.filter {it.long("id")>lastDiagnosticSent}
        if(events.isNotEmpty()) {
            emit(packet("type" to "diagnostics","diagnostics" to packet("session" to diagnosticSession,"events" to JsonArray(events))))
            lastDiagnosticSent=diagnosticId
        }
    }
    private fun emitTracks()=emit(packet("type" to "tracks","session_id" to streamSession,"runtime_session_id" to "demo-$session","survey" to surveySegments(),"tasks" to buildJsonObject {
        if(mode=="localization") runs.filterKeys {it in enabledTasks}.forEach { (kind,r) -> put(kind,packet("frame_id" to "map","map_id" to "demo/$mapName","run_id" to r.id,
            "segments" to JsonArray((listOf(0)+r.breaks+r.points.size).distinct().zipWithNext().map {(a,b)->points(r.points.subList(a,b))}),
            "point_count" to r.points.size,"truncated" to false,"patrol_plan" to
                if(kind==AREA_PATROL) packet("map_id" to "demo/$mapName","frame_id" to "map","plan_id" to patrol.id,"points" to points(patrol.path)) else null)) }
    }))
    private fun JsonObject.waterFields()=JsonObject(filterKeys {
        it in setOf("water_mode","no_echo_radius_m","water_resolution_m","water_capacity_exceeded")
    })
    private fun savedWater(name:String)=catalog.firstOrNull {it.str("name")==name && it.flag("valid")}?.waterFields() ?: EMPTY

    private fun grid(name:String=mapName,settings:JsonObject=water):JsonObject {
        val lake=settings.waterMode==WaterMode.OUTDOOR
        val pitch=if(lake) settings.num("water_resolution_m",.20) else .05
        val width=if(lake) (32/pitch).roundToInt() else 160
        val height=if(lake) (20/pitch).roundToInt() else 100
        val pixels=ByteArray(width*height) {i->
            val cx=i%width;val cy=i/width
            val edge=minOf(cx,cy,width-1-cx,height-1-cy)
            when {
                !lake -> if(edge<4 || name.contains("开放") && cx>100 && cy>75) 2 else 1
                edge*pitch<.5 -> 0
                edge*pitch<1.0 -> 2
                edge*pitch<4.0 -> 1
                else -> 3
            }.toByte()
        }
        return JsonObject(settings+packet("frame_id" to "map","revision" to revision,"width" to width,"height" to height,
            "resolution" to pitch,"origin" to packet("x" to 0,"y" to 0,"yaw" to 0),
            "encoding" to "indexed8_zlib","data_zlib_base64" to compress(pixels)))
    }
    private fun compress(pixels:ByteArray):String {
        val encoder=Deflater(1)
        return try {
            encoder.setInput(pixels);encoder.finish()
            val result=ByteArrayOutputStream();val buffer=ByteArray(4096)
            while(!encoder.finished()) {val n=encoder.deflate(buffer);result.write(buffer,0,n)}
            Base64.getEncoder().encodeToString(result.toByteArray())
        } finally {encoder.end()}
    }
    @Synchronized override fun send(value:JsonObject):Boolean {
        if(!live) return false
        val op=value.str("op"); val action=value.str("action")
        if(op=="manual_input") {
            manual=ManualIntent(value.str("direction"),value.long("speed_percent").toInt(),value.str("mode"),
                value.flag("brush_enabled"),value.long("brush_percent").toInt(),value.flag("thrust_enabled"),value.long("thrust_percent").toInt())
            if(manual.speed==0) manual=manual.copy(direction="STOP")
            owner="demo"; return true
        }
        if(op=="manual_stop") {
            if(manual.active) record("gateway",value.str("reason"),packet("input_age_ms" to 20,"input_timeout_ms" to 250,"had_lease" to true))
            manual=manual.cleared(); return true
        }
        var extra=EMPTY; var success=true; var message="模拟操作完成"
        if(op=="task") {
            owner="demo"; manual=manual.cleared()
            val kind=value.str("task_type")
            val run=runs[kind]
            if(run==null || kind !in enabledTasks || mode!="localization") {
                success=false; message="模拟：请先启用所选功能"
            } else if(action in setOf("set_forward_boost","set_cleaning_speed")) {
                val speed=if(action=="set_cleaning_speed")
                    (value["value"] as? JsonPrimitive)?.takeUnless {it.isString}?.intOrNull?.takeIf {it in 0..100}
                else (value["enabled"] as? JsonPrimitive)?.takeUnless {it.isString}?.booleanOrNull?.let {if(it) 50 else 0}
                val requestId=(value["request_id"] as? JsonPrimitive)?.takeIf {it.isString}?.content
                val allowed=kind!=AREA_PATROL && !boostPending && !occupied
                if(speed==null || requestId.isNullOrEmpty() || requestId.length>80 || !allowed) {
                    emit(packet("type" to "reply","op" to "task","action" to action,"request_id" to value.str("request_id"),
                        "success" to false,"message" to if(speed==null || requestId.isNullOrEmpty() || requestId.length>80)
                            "模拟：清洗速度需为 0–100 整数，并携带有效请求编号" else "模拟：运行中、暂停或操作待确认时不能设置清洗速度"))
                } else {
                    boostPending=true
                    val settingSession=session
                    scope.launch {
                        delay(250)
                        synchronized(this@DemoGateway) { if(live) {
                            val current=settingSession==session && mode=="localization"
                            if(current) run.cleaningSpeed=speed
                            boostPending=false
                            emit(packet("type" to "reply","op" to "task","action" to action,"request_id" to value.str("request_id"),
                                "success" to current,"message" to if(current) "模拟：清洗速度设置已确认" else "模拟：地图已变化，设置未应用"))
                            emit(telemetry())
                        } }
                    }
                }
                emit(telemetry());return true
            } else when(action) {
                "set_lane_spacing" -> {
                    val distance=value.spacing("spacing_m")
                    if(kind!=AREA_PATROL || boostPending || distance==null || distance<water.num("water_resolution_m") || value.str("request_id").isBlank() || occupied) {
                        success=false; message="模拟：地图未就绪、间距无效或任务占用"
                    } else if(distance!=patrol.spacing) patrol.plan(distance,mapName.contains("开放"),outdoor)
                }
                "start" -> {
                    if(!localizationReady || boostPending || occupied) { success=false; message="定位未就绪、任务运行中或操作待确认" }
                    else { if(kind==AREA_PATROL) patrol.start(Point(x,y))
                        run.phase="ACQUIRING"; run.id="demo-${tick}"; run.begin=tick; run.edge=0; run.cutoff=false; run.points.clear()
                        run.pausedPhase="";run.resumeSequence=0;run.breaks.clear() }
                }
                "pause" -> if(run.phase !in terminal && run.phase !in setOf("PLANNING","ACQUIRING")) {
                    run.pausedPhase=run.phase;run.pausedAt=tick;run.phase="PAUSED";run.breaks.add(run.points.size)
                } else {success=false;message="模拟：当前任务不能人工暂停"}
                "resume" -> if(run.phase=="PAUSED" && run.pausedPhase.isNotEmpty() && value.str("run_id")==run.id && tick>=readyAt) {
                    run.begin+=tick-run.pausedAt;run.phase=run.pausedPhase;run.pausedPhase="";run.resumeSequence++
                } else {success=false;message="模拟：没有可继续的原任务"}
                "stop","cancel" -> {run.phase="CANCELLED";run.pausedPhase=""}
            }
        } else if(op=="initial_pose") {
            if(mode!="localization" || occupied) {
                success=false; message="模拟：请先启动定位并结束当前任务"
            } else {
                owner="demo"; x=value.num("x"); y=value.num("y"); yaw=value.num("yaw")
                poseAt=System.currentTimeMillis()*1_000_000; readyAt=tick+10
            }
        } else if(op=="mapping") {
            when(action) {
                "list" -> extra=packet("maps" to JsonArray(catalog),"maps_directory" to "/demo/maps")
                "preview" -> {
                    val name=value.str("name")
                    extra=packet("preview" to JsonObject(grid(name,savedWater(name))+packet("survey" to savedSurveys[name])),"name" to name)
                }
                "locate" -> if(mode=="map" && value.str("session_id")==mapSession) {
                    mode="localization"; owner="demo"
                    message="模拟：定位服务已就绪，请设置初始位姿"
                } else {success=false; message="模拟：请先载入当前定位地图"}
                "enable_task" -> {
                    val kind=value.str("task_type")
                    success=localizationReady && value.str("session_id")==mapSession && kind in availableTasks &&
                        !occupied && !boostPending && enabledTasks.add(kind)
                    message=if(success) "模拟：所选功能已启用，请检查启动条件" else
                        featureErrors.str(kind).ifBlank {"模拟：功能不可用或已启用"}
                    if(success) owner="demo"
                }
                "load","start","discard","unload" -> {
                    owner="demo"; session++; revision++; readyAt=Int.MAX_VALUE; poseAt=0
                    mode=when(action) { "load"->"map"; "start"->"mapping"; else->"idle" }
                    mapName=if(action=="load") value.str("name") else ""
                    water=when(action) {
                        "load" -> savedWater(mapName)
                        "start" -> value.waterFields()
                        else -> EMPTY
                    }
                    surveyStart=tick
                    if(outdoor) {x=2.0;y=2.0;yaw=0.0}
                    enabledTasks.clear(); survey.clear()
                    patrol.plan(if(outdoor) 4.0 else DEMO_PATROL_SPACING,mapName.contains("开放"),outdoor)
                    runs.values.forEach { it.phase="IDLE"; it.id=""; it.edge=0; it.cleaningSpeed=0; it.cutoff=false; it.points.clear()
                        it.pausedPhase="";it.resumeSequence=0;it.breaks.clear() }
                    emit(telemetry())
                    emitMap()
                }
                "delete" -> {
                    val target=value.mapSelection
                    if(!value.flag("confirm") || (mode in setOf("map","localization") && target.name==mapName) || occupied) {
                        success=false;message="模拟：请先取消任务并卸载当前地图，删除需要确认"
                    } else {
                        if(target.snapshotId.isEmpty()) savedSurveys.remove(target.name)
                        val removed=catalog.removeAll {it.mapSelection==target}
                        extra=packet("deleted" to packet("name" to target.name,"snapshot_id" to target.snapshotId,"already_absent" to !removed))
                        if(saved.str("name")==target.name) saved=EMPTY
                        message="模拟：地图已删除"
                    }
                }
                "save","save_end","retry_export" -> {
                    owner="demo"
                    val base=value.str("name").ifBlank { "模拟地图_$tick" }
                    val name=if(action=="retry_export") base else if(catalog.any { it.str("name")==base }) "${base}_$tick" else base
                    val metadata=if(action=="retry_export") catalog.firstOrNull {it.str("name")==name}?.waterFields() ?: EMPTY else water
                    catalog.removeAll { it.str("name")==name }
                    catalog.add(0,JsonObject(metadata+packet("name" to name,"valid" to true,"saved_at" to "刚刚 · 模拟")))
                    if(action!="retry_export") savedSurveys[name]=surveySegments()
                    val suffixes=buildList {
                        addAll(listOf("pbstream","pgm","yaml"))
                        if(metadata.waterMode==WaterMode.OUTDOOR) addAll(listOf("water.yaml","water.pgm","water.meta.json"))
                        if(!savedSurveys[name].isNullOrEmpty()) add("track.json")
                    }
                    saved=packet("name" to name,"paths" to JsonArray(suffixes.map { JsonPrimitive("/demo/maps/$name.$it") }))
                    extra=packet("saved" to saved)
                    if(action=="save_end") { mode="idle"; water=EMPTY; survey.clear(); session++; emitMap() }
                }
            }
            lastOperation=packet("request_id" to value.str("request_id"),"success" to success,"message" to message)
        }
        emit(JsonObject(packet("type" to "reply","op" to op,"action" to action,"request_id" to value.str("request_id"),"success" to success,"message" to message)+extra))
        emit(telemetry())
        emitTracks();emitDiagnostics()
        return true
    }
    private fun advance() {
        runs.forEach { (kind,r) ->
            if(r.phase !in terminal) {
                val elapsed=tick-r.begin
                if(kind==AREA_PATROL) {
                    r.phase=when {elapsed<10 -> "ACQUIRING"; elapsed<100 -> "PATROLLING"; else -> "COMPLETE"}
                    if(elapsed>=10) {
                        val (position,heading)=patrol.advance(((elapsed-10)/90.0).coerceIn(0.0,1.0))
                        x=position.x; y=position.y; yaw=heading
                        if(tick%2==0) r.points.add(Point(x,y))
                    }
                    return@forEach
                }
                r.phase=when { elapsed<10->"ACQUIRING"; elapsed<25->"ALIGN_START"; elapsed<40->"MOVE_START_SIDE"; elapsed<180->"FOLLOW"; else->"COMPLETE" }
                if(elapsed>=40) {
                    val oldEdge=r.edge
                    val t=((elapsed-40)/140.0).coerceIn(0.0,1.0)
                    if(kind=="l") {
                        val progress=(elapsed-40).coerceAtMost(140)
                        r.edge=(progress/30).coerceAtMost(4)
                        val step=progress-r.edge*30
                        val edge=demoEdges.getValue(kind)[r.edge]
                        val a=edge.start;val b=edge.stop
                        val fraction=(step/20.0).coerceIn(0.0,1.0)
                        x=a.x+(b.x-a.x)*fraction;y=a.y+(b.y-a.y)*fraction;yaw=atan2(b.y-a.y,b.x-a.x)
                        if(elapsed<180 && step>=20 && r.edge<4) {
                            val nextYaw=demoEdges.getValue(kind)[r.edge+1].yaw
                            val delta=atan2(sin(nextYaw-yaw),cos(nextYaw-yaw))
                            val left=delta>0
                            r.phase=when {
                                step<22->"EDGE_STOP"
                                step<24->if(left) "LEFT_EXIT_WALL" else "MOVE_INWARD"
                                step<26->if(left) "LEFT_SHIFT_TO_ENTRY" else "MOVE_INWARD"
                                step<28->if(left) "TURN_LEFT_TO_NEXT_EDGE" else "TURN_TO_NEXT_EDGE"
                                else->"APPROACH_NEXT_EDGE"
                            }
                            if(step>=26) yaw+=delta*((step-26)/4.0)
                        }
                    }
                    else {
                        val u=t*4;r.edge=u.toInt().coerceAtMost(3)
                        val edge=demoEdges.getValue(kind)[r.edge];val fraction=u-r.edge
                        x=edge.start.x+(edge.stop.x-edge.start.x)*fraction
                        y=edge.start.y+(edge.stop.y-edge.start.y)*fraction;yaw=edge.yaw
                    }
                    if(oldEdge!=r.edge) r.cutoff=false
                    if(demoEdges.getValue(kind)[r.edge].remaining(Point(x,y))<=.8) r.cutoff=true
                    if(tick%2==0) r.points.add(Point(x,y))
                }
            }
        }
        val d=.025*manual.speed/25
        when(manual.direction) { "FORWARD"->x+=d*cos(yaw); "REVERSE"->x-=d*cos(yaw); "LEFT"->y+=d; "RIGHT"->y-=d }
        if(outdoor) {x=x.coerceIn(1.5,30.5);y=y.coerceIn(1.5,18.5)}
        else {x=x.coerceIn(.3,7.7);y=y.coerceIn(.3,4.7)}
        if(mode=="mapping" && tick%5==0 && survey.lastOrNull()!=Point(x,y)) survey.add(Point(x,y))
    }
    private fun points(ps:List<Point>)=JsonArray(ps.map { JsonArray(listOf(JsonPrimitive(it.x),JsonPrimitive(it.y))) })
    private fun telemetry():JsonObject {
        val active=runs.filterValues { it.phase !in terminal || it.phase=="PAUSED" }.keys
        val ready=localizationReady
        val cleaningReady=ready && !outdoor
        val scanFresh=!outdoor || mode=="map" || mode=="mapping" && waterFrames==0
        val observation=when {
            mode!="mapping" -> EMPTY
            outdoor -> packet("source" to if(scanFresh) "lidar" else "gnss_imu",
                "registered" to (waterFrames>0),"position_fresh" to (waterFrames>0),"heading_valid" to (waterFrames>0),
                "gyro_calibrated" to (tick-surveyStart>=5),"water_observations" to waterFrames,
                "water_updating" to (waterFrames>0),"water_capacity_exceeded" to false)
            else -> packet("source" to "lidar")
        }
        val mapId="demo/$mapName"
        val tasks=buildJsonObject {
            runs.filterKeys {it in enabledTasks}.forEach { (kind,r) ->
                val boostEditable=r.phase in setOf("IDLE","CANCELLED","STOPPED","COMPLETE")
                val boostActive=r.boost && r.phase=="FOLLOW" && !r.cutoff
                val boostError=when {
                    mode!="localization"->"请先加载地图"
                    active.isNotEmpty() || !boostEditable->"只能在任务开始前设置清洗速度；暂停时保持原设置"
                    else->""
                }
                val common=packet("task_type" to kind,"fresh" to (mode=="localization"),"map_id" to mapId,"run_id" to r.id,
                    "phase" to r.phase,"can_start" to (ready && !boostPending && active.isEmpty() && runs.values.none {it.phase=="PAUSED"}),"output_enabled" to false,
                    "pause_kind" to if(r.phase=="PAUSED" && r.pausedPhase.isNotEmpty()) "user" else "",
                    "paused_phase" to r.pausedPhase,"resume_sequence" to r.resumeSequence,
                    "can_resume" to (ready && !boostPending && r.phase=="PAUSED" && r.pausedPhase.isNotEmpty()),
                    "resume_blockers" to JsonArray(if(ready && r.phase=="PAUSED" && r.pausedPhase.isNotEmpty()) emptyList()
                        else listOf(packet("code" to "resume","message" to "模拟：尚无可继续的人工暂停任务或定位未就绪"))),
                    "start_blockers" to JsonArray(if(ready) emptyList() else listOf(packet("code" to "localization","message" to "请设置初始位姿并等待定位稳定"))),
                    "completed_at_ns" to if(r.phase=="COMPLETE") System.currentTimeMillis()*1_000_000 else 0)
                if(kind==AREA_PATROL) {
                    put(kind,JsonObject(common+patrol.status()+packet("can_set_lane_spacing" to (boostError.isEmpty() && !boostPending))))
                    return@forEach
                }
                val edges=demoEdges.getValue(kind)
                put(kind,JsonObject(common+packet(
                    "cleaning_speed" to r.cleaningSpeed,"forward_boost_percent" to r.boostPercent,
                    "forward_boost_enabled" to r.boost,"forward_boost_active" to boostActive,"forward_boost_editable" to boostEditable,
                    "can_set_forward_boost" to (boostError.isEmpty() && !boostPending),"forward_boost_setting_error" to boostError,
                    "can_set_cleaning_speed" to (boostError.isEmpty() && !boostPending),"cleaning_speed_setting_error" to boostError,
                    "forward_boost_cutoff_m" to .8,"forward_boost_cutoff_reached" to r.cutoff,
                    "forward_boost_reason" to when { !r.boost->"disabled";boostActive->"active";r.phase in terminal->"inactive_task";r.cutoff->"endpoint_cutoff";else->"waiting_follow" },
                    "start_edge_id" to "edge_0","current_edge_id" to "edge_${r.edge}","wall_fresh" to ready,"wall_valid" to ready,"center_wall_distance_m" to DemoGeometry.WALL_TARGET,
                    "wall_target_m" to DemoGeometry.WALL_TARGET,"wall_band_min_m" to DemoGeometry.WALL_MIN,"wall_band_max_m" to DemoGeometry.WALL_MAX,
                    "front_stop_m" to DemoGeometry.FRONT_STOP,"map_front_clearance_m" to edges[r.edge].remaining(Point(x,y)),
                    "route_chain_index" to if(kind=="l") 0 else null,"route_chain_count" to if(kind=="l") 2 else null,
                    "edge_count" to edges.size,"reason" to "模拟状态回放，不代表真实换边运动或空间可行性",
                    "completion_scope" to if(kind=="l") "remaining_open_route" else "rectangle_route","coverage_complete" to false,
                    "remaining_contact_intervals" to JsonArray(listOf(packet("edge_id" to "edge_0","start" to 0,"end" to .2))))))

            }
        }
        return packet("type" to "telemetry","active_client" to owner.ifEmpty { null },"task_busy" to (active.isNotEmpty() || runs.values.any {it.phase=="PAUSED"}),"operation_pending" to boostPending,
            "stream" to packet("session" to streamSession,"sequence" to ++streamSequence,"server_queue_ms" to 0,"control_age_ms" to 0),
            "drive_output" to driveOutput,"rtk" to if(outdoor) packet("fix" to "fixed","corrections" to "streaming")
                else packet("fix" to "single","corrections" to "disabled"),
            "water_quality" to packet("ph" to packet("status" to "ok","value" to 7.9,"temperature_c" to 26.5),
                "ec" to packet("status" to "ok","value" to 1000,"temperature_c" to 26.5,"salinity_ppm" to 500,"tds_ppm" to 550),
                "chlorine" to packet("status" to "ok","value" to .65),"turbidity" to packet("status" to "ok","value" to 3.25,"temperature_c" to 21.9)),
            "active_tasks" to JsonArray(active.map(::JsonPrimitive)),"can_set_initial_pose" to (mode=="localization" && active.isEmpty()),"tasks" to tasks,
            "state" to packet("connected" to true,"state" to "READY","source" to "NANO","armed" to true,"motion_authorized" to false,"allow_fifth_thruster" to true,"ack_age_sec" to .02,"ctrl_age_sec" to .02,"reason" to "模拟，不驱动硬件",
                "connection_id" to "demo-serial","epoch" to 1,"result" to "OK","firmware_protocol_version" to 3,"firmware_protocol_compatible" to true,
                "direction" to manual.direction,"speed_percent" to manual.speed,"mode" to manual.mode,
                "last_stop_reason" to "","command_remaining_sec" to .15,"max_tx_gap_sec" to .052,"reconnects" to 0,"rejected_commands" to 0,"owner" to "demo"),"control_fresh" to true,
            "pose" to if(mode=="mapping" || mode=="localization" && poseAt>0) packet("x" to x,"y" to y,"yaw" to yaw) else JsonNull,
            "localization" to if(mode=="localization") packet("fresh" to true,"map_id" to mapId,
                "ready" to cleaningReady,"patrol_ready" to ready,"outdoor" to outdoor,
                "state" to if(cleaningReady) "LOCALIZATION_READY" else "LOCALIZATION_CHECK",
                "patrol_state" to if(ready) "LOCALIZATION_READY" else "LOCALIZATION_CHECK",
                "pose_source" to if(!ready) "unavailable" else if(outdoor) "gnss_imu" else "lidar",
                "initial_pose_received" to (poseAt>0),"initial_pose_stamp_ns" to poseAt,
                "stable_elapsed_sec" to if(ready) 1 else 0,"stable_sec" to 1,"scan_fresh" to scanFresh,"pose_fresh" to (poseAt>0)) else EMPTY,
            "runtime" to JsonObject(water+packet("mode" to mode,"phase" to if(mode=="map") "MAP_LOADED" else mode.uppercase(),"session_id" to mapSession,"current_map" to if(mode in setOf("map","localization")) mapName else "","busy" to false,
                "task_kinds" to JsonArray(enabledTasks.map(::JsonPrimitive)),"feature_errors" to if(ready) featureErrors else EMPTY,
                "survey" to observation,"scan_fresh" to scanFresh,"map_available" to (mode!="idle"),"pose_fresh" to (mode=="mapping" || poseAt>0),
                "last_operation" to lastOperation,"last_saved" to saved,"maps_directory" to "/demo/maps","message" to "模拟数据，仅验证界面流程") +
                (if(mode=="mapping" && water.waterMode==WaterMode.INDOOR) packet("has_measured_free" to (tick>surveyStart)) else EMPTY) +
                if(ready) packet("available_tasks" to JsonArray(availableTasks.map(::JsonPrimitive))) else EMPTY))
    }
    @Synchronized override fun close() { live=false; job?.cancel() }
}
