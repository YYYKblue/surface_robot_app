package cn.surface.operator

import cn.surface.operator.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

private fun waterRuntime(fields:JsonObject,capable:Boolean=true):OperatorState {
    val base=patrolState()
    return base.copy(capabilities=base.capabilities+if(capable) setOf(WATER_MAP_CAPABILITY) else emptySet(),
        telemetry=JsonObject(base.telemetry+packet("runtime" to JsonObject(packet("mode" to "mapping",
            "map_available" to true,"pose_fresh" to true,"scan_fresh" to true)+fields))))
}

internal fun waterTask(ready:Boolean,patrol:JsonElement?,phase:String="IDLE",enabled:Boolean=true,
                       extras:JsonObject=EMPTY):OperatorState {
    val base=patrolState(phase,4.0,"lake-run")
    val loc=JsonObject(base.localization+packet("ready" to ready,"outdoor" to true,
        "pose_source" to "gnss_imu","initial_pose_received" to true,"pose_fresh" to true,
        "reason" to "清洗定位状态","patrol_reason" to "巡游定位状态")+
        (if(patrol!=null) packet("patrol_ready" to patrol) else EMPTY)+extras)
    val options=JsonArray(taskNames.keys.map(::JsonPrimitive))
    val runtime=JsonObject(base.runtime+packet("phase" to "LOCALIZATION","current_map" to "湖区",
        "water_mode" to "outdoor","water_resolution_m" to .25,"no_echo_radius_m" to 4.5,
        "available_tasks" to options,"task_kinds" to if(enabled) options else JsonArray(emptyList())))
    val cleaning=JsonObject(base.task+packet("task_type" to "rectangle","phase" to "IDLE","run_id" to "","can_resume" to false))
    return base.copy(capabilities=base.capabilities+setOf(ON_DEMAND_TASKS,WATER_MAP_CAPABILITY),
        map=GridMap(2,2,.25,Point(0.0,0.0),0.0,1,"map",byteArrayOf(0,10,-1,100),outdoor=true),
        telemetry=JsonObject(base.telemetry+packet("runtime" to runtime,"localization" to loc,
            "tasks" to packet(AREA_PATROL to base.task,"rectangle" to cleaning))))
}

class WaterMappingTest {
    @Test fun newMapOnlySendsFieldsApplicableToTheChosenEnvironment() {
        val draft=WaterMappingDraft()
        assertEquals(packet("water_mode" to "indoor"),draft.startFields())
        val outdoor=draft.copy(mode=WaterMode.OUTDOOR)
        assertEquals(packet("water_mode" to "outdoor","no_echo_radius_m" to 3.0,"water_resolution_m" to .20),outdoor.startFields())
        assertEquals(listOf(.05,.10,.20,.25,.50),outdoorResolutions)
        val state=waterRuntime(packet("mode" to "idle"))
        assertTrue(state.canConfigureWaterMap && state.canMapping("start"))
        for(resolution in outdoorResolutions) {
            val config=outdoor.copy(resolution=resolution)
            val minimum=maxOf(.1,resolution)
            for(value in listOf(minimum,3.0,30.0)) {
                val valid=config.copy(radiusText=value.toString())
                assertTrue(state.copy(waterDraft=valid).canMapping("start"))
                assertEquals(value,valid.startFields().num("no_echo_radius_m"),0.0)
            }
            for(value in listOf("",(minimum-.01).toString(),"30.01","NaN","Infinity","bad","-1","2.0f","3e0","0x1p2")) {
                val bad=config.copy(radiusText=value)
                assertFalse(state.copy(waterDraft=bad).canMapping("start"))
                assertThrows(IllegalArgumentException::class.java) {bad.startFields()}
            }
        }
        assertFalse(outdoor.copy(resolution=.15).valid)
        assertFalse(state.copy(robot=RobotProfile.B).waterMapSupported)
        assertFalse(state.copy(capabilities=state.capabilities+"h7_navigation").waterMapSupported)
        assertFalse(state.copy(now=900).canConfigureWaterMap)
        assertFalse(waterRuntime(packet("mode" to "idle","scan_fresh" to false)).canMapping("start"))
        assertFalse(waterRuntime(EMPTY).canConfigureWaterMap)
        assertTrue(waterRuntime(packet("mode" to "idle"),false).copy(waterDraft=outdoor.copy(radiusText="")).canMapping("start"))
    }

    @Test fun steeringNoticePrioritizesMissingObservationsAndNeverReportsStaleProgress() {
        val fields=packet("water_updating" to true,"water_observations" to 38,"registered" to true,
            "position_fresh" to true,"heading_valid" to true,"gyro_calibrated" to true)
        fun lake(changes:JsonObject=EMPTY)=waterRuntime(packet("water_mode" to "outdoor",
            "survey" to JsonObject(fields+changes))).copy(page=Page.MANUAL)
        val good=lake()
        assertFalse(good.mappingNotice!!.warning)
        assertTrue("已写入 38 帧" in good.mappingNotice!!.text)
        for((key,hint) in mapOf("registered" to "岸边移动配准","position_fresh" to "等待固定解",
            "heading_valid" to "等待连续航向","gyro_calibrated" to "静止","water_updating" to "等待有效观测")) {
            val notice=lake(packet(key to false)).mappingNotice!!
            assertTrue(notice.warning && hint in notice.text)
        }
        val full=lake(packet("water_capacity_exceeded" to true,"registered" to false)).mappingNotice!!
        assertTrue(full.warning && "容量超限" in full.text)
        val stale=good.copy(now=900).mappingNotice!!
        assertTrue(stale.warning && "过期" in stale.text && "38" !in stale.text)
        assertTrue(waterRuntime(packet("water_mode" to "indoor")).mappingNotice!!.warning)
        assertFalse(waterRuntime(packet("water_mode" to "indoor","has_measured_free" to true)).mappingNotice!!.warning)
        assertNull(waterRuntime(EMPTY,false).mappingNotice)
        assertNull(good.copy(robot=RobotProfile.B).mappingNotice)
        assertNull(waterTask(false,JsonPrimitive(true)).mappingNotice)
    }

    @Test fun indoorRequiresConfirmedFreeCellsButLegacyStillAcceptsTheOriginalState() {
        for(value in listOf(null,false,0,"true",true)) {
            val attrs=if(value==null) EMPTY else packet("has_measured_free" to value)
            val state=waterRuntime(JsonObject(packet("water_mode" to "indoor","survey" to packet("source" to "lidar"))+attrs))
            assertNull(state.surveyText)
            assertEquals(value==true,state.canMapping("save"))
            assertEquals(value==true,state.canMapping("save_end"))
        }
        assertTrue(waterRuntime(EMPTY,false).canMapping("save"))
        assertTrue(waterRuntime(packet("water_mode" to "legacy")).canMapping("save_end"))
    }

    @Test fun outdoorRequiresWrittenObservationsAndAllowsSavingPartialMapsAfterCapacityWarning() {
        fun lake(frames:Any?,source:String="gnss_imu",registered:Boolean=true,fields:JsonObject=EMPTY)=
            waterRuntime(JsonObject(packet("water_mode" to "outdoor","scan_fresh" to false,"survey" to
                packet("water_observations" to frames,"source" to source,"registered" to registered,
                    "position_fresh" to registered,"heading_valid" to true,"gyro_calibrated" to true,
                    "water_updating" to true,"water_capacity_exceeded" to true))+fields))
        for(bad in listOf(null,0,-1,.5,true,"1")) {
            assertFalse(lake(bad).canMapping("save"))
            assertFalse(lake(bad,fields=packet("scan_fresh" to true)).canMapping("save_end"))
        }
        val ready=lake(45)
        assertTrue(ready.canMapping("save") && ready.canMapping("save_end"))
        assertTrue("无回波" in ready.waterUpdateText!! && "45 帧" in ready.waterUpdateText!!)
        assertTrue("连续航向有效" in ready.surveyText!! && "陀螺已校准" in ready.surveyText!!)
        val unregistered=lake(0,registered=false).surveyText!!
        assertTrue("等待岸边移动配准" in unregistered && "等待固定解" !in unregistered)
        assertFalse(lake(45,"lidar").canMapping("save"))
        assertFalse(lake(45,fields=packet("pose_fresh" to false)).canMapping("save_end"))
        assertFalse(lake(45,fields=packet("map_available" to false)).canMapping("save_end"))
        assertFalse(ready.copy(now=900).canMapping("save"))
        assertNull(ready.copy(now=900).waterUpdateText)
    }

    @Test fun patrolCanBeSelectedFromCleaningAndStartedOrResumedWithoutCleaningLocalization() {
        val eligible=waterTask(false,JsonPrimitive(true),enabled=false)
        val cleaning=eligible.copy(taskKind="rectangle")
        assertTrue(cleaning.canChooseTask(AREA_PATROL))
        assertFalse(cleaning.canChooseTask("rectangle") || cleaning.canMapping("enable_task"))
        assertTrue("当前可选择" in cleaning.startConditionText)
        assertTrue(eligible.canMapping("enable_task"))
        assertFalse(eligible.canStart)
        val ready=waterTask(false,JsonPrimitive(true))
        assertTrue(ready.canStart && ready.canEditLaneSpacing)
        assertFalse(ready.copy(taskKind="rectangle").canStart)
        assertTrue("可巡游" in ready.localizationText && "巡游定位状态" in ready.localizationText)
        assertFalse("清洗定位状态" in ready.localizationText)
        assertFalse(ready.copy(laneSpacingDraft="0.2").canStart)
        assertNull(ready.copy(laneSpacingDraft="0.2").requestedLaneSpacing)
        assertEquals(.25,ready.copy(laneSpacingDraft=".25").requestedLaneSpacing!!,0.0)
        val paused=waterTask(false,JsonPrimitive(true),phase="PAUSED")
        assertTrue(paused.canResumeTask && "可以继续原巡游" in paused.resumeConditionText)
        val conflict=JsonObject(paused.telemetry.obj("tasks")+packet("rectangle" to packet("phase" to "PAUSED")))
        assertFalse(paused.copy(telemetry=JsonObject(paused.telemetry+packet("tasks" to conflict))).canResumeTask)
        assertFalse(paused.copy(taskKind="rectangle").canResumeTask)
        assertFalse(paused.copy(now=900).canResumeTask)
        assertFalse(paused.copy(mapSession="prior").canResumeTask)
    }

    @Test fun falseInvalidAndStalePatrolFlagsCannotBorrowCleaningReadiness() {
        assertTrue(waterTask(true,null).canStart)
        for(flag in listOf(JsonPrimitive(false),JsonNull,JsonPrimitive(1),JsonPrimitive("true"))) {
            val blocked=waterTask(true,flag)
            assertFalse(blocked.canStart || blocked.canChooseTask(AREA_PATROL))
            assertTrue(blocked.copy(taskKind="rectangle").canStart)
            assertFalse(waterTask(true,flag,phase="PAUSED").canResumeTask)
        }
        val stale=waterTask(true,JsonPrimitive(true),extras=packet("fresh" to false))
        assertFalse(stale.canStart || stale.canChooseTask(AREA_PATROL))
        val reset=waterTask(false,JsonPrimitive(false),extras=packet("patrol_state" to "PAUSED"))
        assertTrue("重新设置" in reset.localizationText)
    }
}
