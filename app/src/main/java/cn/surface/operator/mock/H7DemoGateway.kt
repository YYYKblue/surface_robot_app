package cn.surface.operator.mock

import cn.surface.operator.connection.GatewayConnection
import cn.surface.operator.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.util.UUID

/** Simulated H7 gateway using the same envelopes as the Windows B console. */
internal class H7DemoGateway(
    private val scope:CoroutineScope,
    private val receive:(String)->Unit,
    private val status:(Boolean,String)->Unit
):GatewayConnection {
    private val stream=UUID.randomUUID().toString()
    private var session=UUID.randomUUID().toString()
    private val serial="h7-demo-serial"
    private var tick=0L
    private var job:Job?=null
    private val output=packet("min" to 0,"max" to 100,"step" to 1,"firmware_protocol_version" to 0x42,"available" to true)
    private val capabilities=JsonArray(listOf("h7_rs485","h7_navigation","h7_task_plans_v1",CONTINUOUS_DRIVE_CAPABILITY,
        "mapping","map_catalog","map_delete","map_unload").map(::JsonPrimitive))
    private var mode="idle"
    private var mapName=""
    private val catalog=mutableListOf("模拟地图")
    private val grid=packet("frame_id" to "map","revision" to 1,"width" to 80,"height" to 50,"resolution" to 0.05,
        "origin" to packet("x" to 0,"y" to 0,"yaw" to 0),"data" to JsonArray(List(4000) {JsonPrimitive(0)}))
    private val route=listOf(Point(.4,.4),Point(3.5,.4),Point(3.5,1.5),Point(.4,1.5))
    private var pose=route.first()
    private var planned=false
    private var runId=""
    private var phase="idle"
    private var paired=false
    private var started=0L
    private var validProgress=0
    private val track=mutableListOf<Point>()
    private var manual=ManualIntent()
    private val active get()=phase=="track"

    @Synchronized override fun connect() {
        status(true,"模拟 H7 连接")
        emit(packet("type" to "hello","protocol" to "f1-operator-v1","client_id" to "demo","session_id" to stream,
            "drive_output" to output,"capabilities" to capabilities))
        job=scope.launch {
            while(isActive) {
                synchronized(this@H7DemoGateway) {
                    tick++
                    if(active) advance()
                    emitTelemetry()
                    if(tick%3==0L) emitTracks()
                }
                delay(100)
            }
        }
    }

    @Synchronized override fun send(value:JsonObject):Boolean {
        if(job==null) return false
        val op=value.str("op")
        val action=value.str("action")
        val name=value.str("name")
        val accepted=when(op) {
            "manual_input" -> {
                if(!active && value.str("connection_id")==serial) manual=ManualIntent(value.str("direction","STOP"),
                    value.long("speed_percent").toInt(),value.str("mode","BOTH"),
                    value.flag("brush_enabled"),value.long("brush_percent").toInt(),
                    value.flag("thrust_enabled"),value.long("thrust_percent").toInt())
                return true
            }
            "manual_stop" -> {manual=manual.cleared();return true}
            "mapping" -> when(action) {
                "list" -> true
                "preview" -> name in catalog
                "start" -> (mode=="idle").also {if(it) changeMap("mapping")}
                "save_end" -> (mode=="mapping").also {if(it) {catalog.add(0,"模拟地图 ${tick}");changeMap("idle")}}
                "load" -> (mode=="idle" && name in catalog).also {if(it) changeMap("localization",name)}
                "unload" -> (!active && mode=="localization").also {if(it) changeMap("idle")}
                "delete" -> mode=="idle" && value.flag("confirm") && catalog.remove(name)
                else -> false
            }
            "task" -> value.str("task_type")==H7_BOW && value.str("map_name")==mapName && mode=="localization" &&
                when(action) {
                    "preview" -> (!active).also {if(it) planned=true}
                    "start","start_paired" -> (planned && !active).also {
                        if(it) {
                            started=tick
                            paired=action=="start_paired"
                            phase="track"
                            runId=UUID.randomUUID().toString()
                            validProgress=0
                            track.clear()
                            manual=manual.cleared()
                        }
                    }
                    "cancel" -> active.also {if(it) {phase="cancelled";paired=false}}
                    else -> false
                }
            else -> false
        }
        val reply=packet("type" to "reply","op" to op,"action" to action,"request_id" to value.str("request_id"),
            "success" to accepted,"message" to if(accepted) "模拟操作已确认" else "模拟操作条件未满足")
        val extra=when {
            !accepted -> EMPTY
            op=="mapping" && action=="preview" -> packet("name" to name,"preview" to grid)
            op=="mapping" && action in setOf("list","save_end","delete") -> packet(
                "maps" to JsonArray(catalog.map {packet("name" to it,"valid" to true)}))
            else -> EMPTY
        }
        emit(JsonObject(reply+extra))
        emitTelemetry()
        emitTracks()
        return true
    }

    private fun changeMap(nextMode:String,name:String="") {
        mode=nextMode
        mapName=name
        session=UUID.randomUUID().toString()
        pose=route.first()
        planned=false
        runId=""
        phase="idle"
        track.clear()
        emit(packet("type" to "map","runtime_session_id" to session,"map" to if(mode=="idle") JsonNull else grid))
    }

    private fun advance() {
        val segmentTicks=if(paired) 35 else 20
        val elapsed=(tick-started).toInt()
        validProgress=(elapsed/segmentTicks).coerceAtMost(route.lastIndex-1)
        val a=route[validProgress]
        val b=route[validProgress+1]
        val t=((elapsed-validProgress*segmentTicks).toDouble()/segmentTicks).coerceIn(0.0,1.0)
        pose=Point(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t)
        track.add(pose)
        if(elapsed>=route.lastIndex*segmentTicks) {phase="done";paired=false}
    }

    private fun emitTelemetry() {
        val state=packet("connected" to true,"connection_id" to serial,"epoch" to 1,
            "firmware_protocol_version" to 0x42,"state" to if(manual.active) "ACTIVE" else "READY",
            "source" to "NANO","armed" to true,"result" to "OK","allow_fifth_thruster" to true,
            "ctrl_age_sec" to 0.0,"ack_age_sec" to 0.0,"direction" to manual.direction,"speed_percent" to manual.speed)
        val runtime=packet("mode" to mode,"session_id" to session,"current_map" to mapName,"scan_fresh" to true,
            "map_available" to (mode!="idle"),"pose_fresh" to (mode!="idle"),"maps_directory" to "模拟工作空间/map")
        val bow=packet("run_id" to runId,"phase" to phase,"paired" to paired,"under_ready" to true,
            "segment" to if(runId.isBlank()) 0 else validProgress+1,"segment_count" to if(planned) route.lastIndex else 0,
            "under_earned_ms" to if(paired) (tick-started)*100 else 0)
        emit(packet("type" to "telemetry","stream" to packet("session" to stream,"sequence" to ++sequence),
            "runtime" to runtime,"state" to state,"drive_output" to output,"control_fresh" to true,
            "pose" to if(mode=="idle") null else packet("x" to pose.x,"y" to pose.y,"yaw" to 0.0),
            "h7_localized" to (mode=="localization"),"h7_active" to if(active) "bow" else "",
            H7_BOW to bow,"task_busy" to active))
    }

    private var sequence=0L
    private fun emitTracks() {
        val plans=if(!planned) EMPTY else packet("bow" to packet("frame_id" to "map","map_name" to mapName,"points" to points(route)))
        emit(packet("type" to "tracks","session_id" to stream,"runtime_session_id" to session,"map_name" to mapName,
            "h7_plans" to plans,"h7_track_kind" to "bow","h7_track_run" to runId,
            "survey" to JsonArray(if(track.isEmpty()) emptyList() else listOf(points(track)))))
    }

    private fun points(values:List<Point>)=JsonArray(values.map {JsonArray(listOf(JsonPrimitive(it.x),JsonPrimitive(it.y)))})
    private fun emit(p:JsonObject)=receive(p.toString())
    @Synchronized override fun close() {job?.cancel();job=null;manual=manual.cleared()}
}
