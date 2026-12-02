package cn.surface.operator

import cn.surface.operator.core.*
import cn.surface.operator.mock.DemoPatrol
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI

internal fun patrolState(phase:String="IDLE",spacing:Double=.4,run:String=""):OperatorState {
    val active=phase !in setOf("IDLE","COMPLETE","CANCELLED","STOPPED")
    val task=packet("task_type" to AREA_PATROL,"phase" to phase,"fresh" to true,"map_id" to "lake",
        "run_id" to run,"plan_id" to "plan", "lane_spacing_m" to spacing, "can_set_lane_spacing" to !active,
        "can_start" to !active,"can_resume" to (phase=="PAUSED"),"pause_kind" to "user","resume_sequence" to 0)
    return OperatorState(connected=true,clientId="me",receivedAt=100,now=100,taskKind=AREA_PATROL,
        capabilities=setOf("area_patrol_v1","task_selection","initial_pose","start_conditions","task_resume","mapping","map_catalog"),
        stream=StreamState(gatewaySession="gateway-a"),mapSession="runtime-a",
        telemetry=packet("active_client" to "me","task_busy" to active,
            "active_tasks" to JsonArray(if(active) listOf(JsonPrimitive(AREA_PATROL)) else emptyList()),
            "localization" to packet("map_id" to "lake","fresh" to true,"ready" to true),
            "runtime" to packet("session_id" to "runtime-a","mode" to "localization","map_available" to true),
            "tasks" to packet(AREA_PATROL to task)))
}

class RtkSyncTest {
    @Test fun demoKeepsTheFullPlanWhileRunningTheLongerPartFromTheNearestWaypoint() {
        val patrol=DemoPatrol()
        patrol.plan()
        val id=patrol.id
        val path=patrol.path
        val previewLanes=patrol.status().long("preview_lane_count")
        assertEquals(.8,patrol.status().num("lane_spacing_m"),0.0)

        patrol.start(path[4])
        assertTrue(patrol.status().str("reason").contains("规划点 5 正向"))
        val forwardEnd=patrol.advance(1.0).first
        assertEquals(path.last().x,forwardEnd.x,1e-9)
        assertEquals(path.last().y,forwardEnd.y,1e-9)
        val completed=patrol.status()
        assertEquals(id,patrol.id)
        assertEquals(path,patrol.path)
        assertEquals(previewLanes,completed.long("preview_lane_count"))
        assertTrue(completed.long("lanes_done") in 1 until previewLanes)
        assertEquals(completed.long("lane_count"),completed.long("lanes_done"))
        assertTrue(completed.num("area_coverage")<1.0)

        patrol.start(path.last())
        assertTrue(patrol.status().str("reason").contains("反向"))
        val reverseEnd=patrol.advance(1.0).first
        assertEquals(path.first().x,reverseEnd.x,1e-9)
        assertEquals(path.first().y,reverseEnd.y,1e-9)
    }

    @Test fun patrolCapabilityDraftAndControllerPhaseGateTheRealActions() {
        val s=patrolState()
        assertTrue(s.canStart && s.canEditLaneSpacing)
        for(value in listOf("",".09","10.01","NaN","Infinity","0,4","bad")) {
            assertNull(s.copy(laneSpacingDraft=value).requestedLaneSpacing)
            assertFalse(s.copy(laneSpacingDraft=value).canStart)
        }
        for(value in listOf("0.10","0.35","10.00")) {
            assertNotNull(s.copy(laneSpacingDraft=value).requestedLaneSpacing)
            assertFalse(s.copy(laneSpacingDraft=value).canStart)
        }
        assertTrue(s.copy(laneSpacingDraft="0.40").canStart)
        assertFalse(s.copy(capabilities=s.capabilities-"area_patrol_v1").canStart)
        for(phase in listOf("PLANNING","ACQUIRING","PATROLLING","PAUSED")) {
            val active=patrolState(phase,run="r")
            assertFalse(active.canStart || active.canEditLaneSpacing)
            assertEquals(phase=="PATROLLING",active.canTaskAction("pause"))
            assertEquals(phase=="PAUSED",active.canTaskAction("resume"))
            val restored=StateReducer.telemetry(s.copy(taskKind="l"),active.telemetry,101)
            assertEquals(AREA_PATROL,restored.taskKind)
        }
    }

    @Test fun spacingAcknowledgementCannotCrossRunsOrRuntimeSessionsOnTheSameMap() {
        val request=Pending("id",packet("op" to "task","action" to "set_lane_spacing","task_type" to AREA_PATROL,
            "spacing_m" to .4),90,oldRun="first",settingMap="lake",settingRuntimeSession="runtime-a",
            settingGatewaySession="gateway-a",settingReplyReceived=true)
        val s=patrolState(run="first").copy(pending=mapOf("id" to request))
        assertTrue(s.resolveTaskSettingPending().pending.isEmpty())
        for(changed in listOf(s.copy(telemetry=patrolState(run="second").telemetry),
            s.copy(telemetry=JsonObject(s.telemetry+packet("runtime" to packet("session_id" to "runtime-b")))),
            s.copy(stream=StreamState(gatewaySession="gateway-b")),s.copy(now=900))) {
            assertTrue("id" in changed.resolveTaskSettingPending().pending)
        }
    }

    @Test fun routeCanPrecedeStatusAndMustMatchMapPlanFrameAndRuntime() {
        val s=patrolState()
        val plan=packet("plan_id" to "plan","map_id" to "lake","frame_id" to "map",
            "points" to wireJson.parseToJsonElement("[[0,0],[1,1],[2,0]]"))
        fun tracks(p:JsonObject,session:String="runtime-a")=packet("runtime_session_id" to session,
            "tasks" to packet(AREA_PATROL to packet("patrol_plan" to p,"run_id" to "older-run")))
        val early=StateReducer.tracks(s.copy(telemetry=EMPTY),tracks(plan))
        val next=StateReducer.telemetry(early,s.telemetry,120)
        assertEquals(plan,next.task.obj("patrol_plan"));assertFalse("actual_track" in next.task)
        for(invalid in listOf(tracks(JsonObject(plan+packet("plan_id" to "old"))),
            tracks(JsonObject(plan+packet("map_id" to "other"))),tracks(JsonObject(plan+packet("frame_id" to "odom"))),
            tracks(plan,"future"))) {
            assertFalse("patrol_plan" in StateReducer.tracks(next,invalid).task)
        }
        val changed=StateReducer.telemetry(next,patrolState().telemetry.let {
            JsonObject(it+packet("tasks" to packet(AREA_PATROL to JsonObject(s.task+packet("plan_id" to "new")))))
        },130)
        assertFalse("patrol_plan" in changed.task)
    }

    @Test fun liveAndSavedSurveyFitOutsideRotatedGridAndNeverJoinGapsOrRetiredSessions() {
        val segments=wireJson.parseToJsonElement("[[[1,2],[35,1]],[[40,1]]]").jsonArray
        val survey=packet("survey" to segments,"runtime_session_id" to "runtime-a")
        val grid=GridMap.parse(packet("width" to 1,"height" to 1,"resolution" to 1,"frame_id" to "map",
            "data" to JsonArray(listOf(JsonPrimitive(0))),"origin" to packet("x" to 1,"y" to 2,"yaw" to PI/2),"survey" to segments))
        val next=StateReducer.tracks(patrolState(),survey)
        assertEquals(grid.savedSurvey,next.stream.surveys["runtime-a"])
        assertEquals(listOf(2,1),grid.savedSurvey.map {it.size})
        val tr=MapTransform(grid,500.0,300.0,bounds=grid.displayBounds(grid.savedSurvey))
        val end=tr.worldToScreen(Point(40.0,1.0))
        assertTrue(end.x in 0.0..500.0 && end.y in 0.0..300.0)
        assertEquals(40.0,tr.screenToWorld(end)!!.x,1e-8)
        assertNull(tr.screenToWorld(end,true))
        val changed=StateReducer.telemetry(next,JsonObject(next.telemetry+packet("runtime" to
            packet("session_id" to "new","mode" to "idle","map_available" to false))),110)
        assertTrue(changed.stream.surveys.isEmpty())
        assertSame(changed,StateReducer.tracks(changed,survey))
    }

    @Test fun gnssImuOnlySubstitutesForScanDuringAnOtherwiseValidSave() {
        fun state(source:String,scan:Boolean=false,pose:Boolean=true,map:Boolean=true)=patrolState().let {
            it.copy(telemetry=JsonObject(it.telemetry+packet("runtime" to packet("mode" to "mapping",
                "scan_fresh" to scan,"map_available" to map,"pose_fresh" to pose,
                "survey" to packet("source" to source,"registered" to true,"position_fresh" to false,"heading_valid" to false)))))
        }
        val lake=state("gnss_imu")
        assertTrue(lake.canMapping("save") && lake.canMapping("save_end"))
        assertFalse(lake.canMapping("start"));assertTrue(lake.surveyText!!.contains("等待有效 GGA"))
        for(s in listOf(state("lidar"),state("new_shore"),state("unavailable"),state("gnss_imu",pose=false),
            state("gnss_imu",map=false),lake.copy(now=900))) assertFalse(s.canMapping("save"))
        assertTrue(state("lidar",scan=true).canMapping("save"))
    }

    @Test fun independentWaterAndRtkReadoutsRespectSourceStatusAndTelemetryExpiry() {
        val s=patrolState().copy(telemetry=packet("rtk" to packet("fix" to "single","corrections" to "auth_error"),
            "water_quality" to packet("ph" to packet("status" to "ok","value" to 0),
                "ec" to packet("status" to "range_required","value" to 999,"temperature_c" to -1.2,"tds_ppm" to 0),
                "chlorine" to packet("status" to "ok","value" to "0.65"),
                "turbidity" to packet("status" to "stale","value" to 3.25))))
        val readings=s.waterSnapshot().associateBy {it.probe}
        assertEquals(WaterReading(WaterProbe.PH,WaterStatus.VALID,value=0.0),readings[WaterProbe.PH])
        assertEquals(WaterReading(WaterProbe.EC,WaterStatus.CELL_CONSTANT,temperature=-1.2,tds=0.0),readings[WaterProbe.EC])
        assertEquals(WaterReading(WaterProbe.CHLORINE,WaterStatus.WAITING),readings[WaterProbe.CHLORINE])
        assertEquals(WaterReading(WaterProbe.TURBIDITY,WaterStatus.STALE),readings[WaterProbe.TURBIDITY])
        val loc=JsonObject(s.telemetry+packet("localization" to packet("fresh" to true,"pose_source" to "new_shore")))
        assertEquals("按推算船位接入新岸线",s.copy(telemetry=loc).localizationSource)
        assertNull(s.copy(telemetry=loc,now=900).localizationSource)
        assertTrue("单点" in s.rtkText && "鉴权失败" in s.rtkText)
        val expired=s.copy(now=900)
        assertTrue("无实时遥测" in expired.rtkText)
        assertEquals(WaterProbe.entries.map {WaterReading(it,WaterStatus.NO_TELEMETRY)},expired.waterSnapshot())
    }
}
