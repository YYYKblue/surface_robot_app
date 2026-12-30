package cn.surface.operator

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import cn.surface.operator.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

internal fun OperatorViewModel.setDemoInitialPose(x:Double=1.0,y:Double=1.0) {
    pick(true)
    candidate(Pose(x,y,0.0,state.value.map!!.revision))
    publishPose()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w1280dp-h800dp-land-xhdpi")
class DemoWorkflowTest {
    private fun until(description:String,predicate:()->Boolean) {
        repeat(100) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if(predicate()) return
        }
        fail("Timed out: $description")
    }
    @Test fun localizationBothTasksMappingCatalogAndRecovery() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val vm=ViewModelProvider(controller.get())[OperatorViewModel::class.java]
        try {
            vm.connect("",true)
            until("fresh map") {vm.state.value.canMapping("locate")}
            assertFalse(vm.state.value.canPose || vm.state.value.canStart || vm.state.value.canMapping("enable_task"))
            vm.mapping("locate")
            until("initial pose permitted") {vm.state.value.canPose}
            vm.setDemoInitialPose()
            until("localization ready") {vm.state.value.canMapping("enable_task")}
            assertFalse(vm.state.value.canStart || vm.state.value.canSetForwardBoost)
            vm.mapping("enable_task")
            until("rectangle enabled") {vm.state.value.canStart}
            assertEquals(false,vm.state.value.forwardBoostEnabled)
            vm.setForwardBoost(true)
            assertFalse(vm.state.value.canStart)
            assertEquals(false,vm.state.value.forwardBoostEnabled)
            until("rectangle boost confirmed") {vm.state.value.canSetForwardBoost && vm.state.value.forwardBoostEnabled==true}
            vm.task("start")
            until("rectangle running") {vm.state.value.canTaskAction("pause")}
            assertFalse(vm.state.value.canStart)
            assertFalse(vm.state.value.canSetForwardBoost)
            vm.task("pause")
            until("paused") {vm.state.value.fresh && vm.state.value.task.str("phase")=="PAUSED"}
            assertFalse(vm.state.value.canStart)
            assertFalse(vm.state.value.canSetForwardBoost)
            val pausedRun=vm.state.value.task.str("run_id")
            assertTrue(vm.state.value.canResumeTask)
            vm.task("resume")
            until("resumed original task") {vm.state.value.fresh && vm.state.value.pending.isEmpty() && vm.state.value.task.long("resume_sequence")==1L}
            assertEquals(pausedRun,vm.state.value.task.str("run_id"))
            assertEquals(true,vm.state.value.forwardBoostEnabled)
            vm.task("cancel")
            until("cancelled") {vm.state.value.canChooseTask("l")}
            vm.taskKind("l")
            vm.mapping("enable_task")
            until("open cleaning enabled") {vm.state.value.canSetForwardBoost}
            assertEquals(false,vm.state.value.forwardBoostEnabled)
            vm.setForwardBoost(true)
            until("open boost confirmed") {vm.state.value.canSetForwardBoost && vm.state.value.forwardBoostEnabled==true}
            vm.task("start")
            until("L running") {vm.state.value.busy && vm.state.value.pending.isEmpty()}
            vm.task("stop")
            until("L stop alias cancelled") {vm.state.value.fresh && vm.state.value.task.str("phase")=="CANCELLED"}
            vm.page(Page.MAPPING);vm.mapping("start")
            until("mapping") {vm.state.value.canMapping("save")}
            vm.mapping("save","流程测试")
            until("saved and catalog refreshed") {vm.state.value.catalog.any {it.str("name")=="流程测试"} && vm.state.value.canMapping("save_end")}
            vm.mapping("save_end","流程测试结束")
            until("ended") {vm.state.value.fresh && vm.state.value.runtime.str("mode")=="idle" && vm.state.value.pending.isEmpty()}
            assertNull(vm.state.value.map)
            vm.page(Page.MAPS)
            until("catalog") {vm.state.value.pending.isEmpty() && vm.state.value.catalog.size>=5}
            vm.selectMap("演示开放墙链");vm.mapping("preview")
            until("preview") {vm.state.value.preview!=null}
            assertEquals(100,vm.state.value.preview!!.cells[80*160+130].toInt())
            vm.closePreview();vm.mapping("load")
            until("loaded map") {vm.state.value.canMapping("locate") && vm.state.value.runtime.str("current_map")=="演示开放墙链"}
            assertFalse(vm.state.value.canStart || vm.state.value.canPose)
            assertTrue(vm.state.value.enabledTasks.isEmpty())
            assertNull(vm.state.value.forwardBoostEnabled)
            vm.selectMap("导出失败示例","0123456789abcdef0123456789abcdef");vm.mapping("retry_export")
            until("recovered") {vm.state.value.selectedEntry.flag("valid") && vm.state.value.pending.isEmpty()}
            vm.selectMap("演示开放墙链")
            assertFalse(vm.state.value.canMapping("delete"))
            vm.mapping("unload")
            until("unloaded") {vm.state.value.fresh && vm.state.value.runtime.str("mode")=="idle" && vm.state.value.pending.isEmpty()}
            assertNull(vm.state.value.map);assertTrue(vm.state.value.stream.tracks.isEmpty())
            vm.requestMapDeletion()
            assertNotNull(vm.state.value.deleteTarget)
            vm.dismissMapDeletion()
            assertTrue(vm.state.value.catalog.any {it.str("name")=="演示开放墙链"})
            vm.requestMapDeletion();vm.confirmMapDeletion()
            until("deleted and list refreshed") {vm.state.value.fresh && vm.state.value.pending.isEmpty() && vm.state.value.catalog.none {it.str("name")=="演示开放墙链"}}
            assertTrue(vm.state.value.demo)
            val exported=java.io.File(controller.get().cacheDir,"diagnostic-export-test.txt")
            assertTrue(vm.beginLogExport())
            assertFalse(vm.beginLogExport())
            vm.clearLogs() // Export uses the click-time snapshot even if the visible list changes.
            vm.page(Page.TASK)
            vm.finishLogExport(android.net.Uri.fromFile(exported))
            until("file exported") {!vm.state.value.exportingLogs}
            val text=exported.readText(Charsets.UTF_8)
            assertTrue(text.startsWith("\uFEFFSurfaceOperator"))
            assertTrue(text.contains("input_timeout"));assertTrue(text.contains("ACK progress timeout"))
            assertTrue(vm.beginLogExport());vm.finishLogExport(null)
            assertFalse(vm.state.value.exportingLogs)
        } finally {vm.disconnect();controller.pause().stop().destroy()}
    }
    @Test fun outdoorSurveySurvivesPreviewLoadAndPatrolOnlyLocalization() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val vm=ViewModelProvider(controller.get())[OperatorViewModel::class.java]
        try {
            vm.connect("",true)
            until("new gateway") {vm.state.value.canConfigureWaterMap}
            vm.page(Page.MAPPING)
            vm.editWaterMapping(WaterMappingDraft(WaterMode.OUTDOOR,"4.5",.25))
            vm.mapping("start")
            until("written lake survey") {vm.state.value.canMapping("save_end") && vm.state.value.map?.outdoor==true}
            assertFalse(vm.state.value.canConfigureWaterMap || vm.state.value.runtime.flag("scan_fresh"))
            assertTrue("无回波" in vm.state.value.waterUpdateText!!)
            assertTrue("陀螺已校准" in vm.state.value.surveyText!!)
            assertTrue(vm.state.value.map!!.cells.contains(10))
            vm.mapping("save_end","室外快照")
            until("new outdoor entry") {vm.state.value.selectedMap=="室外快照" &&
                vm.state.value.selectedEntry.waterMode==WaterMode.OUTDOOR && vm.state.value.pending.isEmpty()}
            assertTrue("water_mode" !in vm.state.value.runtime)
            assertTrue(vm.state.value.runtime.obj("last_saved").arr("paths").any {it.toString().contains("室外快照.water.meta.json")})
            assertEquals(4.5,vm.state.value.selectedEntry.num("no_echo_radius_m"),0.0)
            assertEquals(.25,vm.state.value.selectedEntry.num("water_resolution_m"),0.0)
            vm.editWaterMapping(WaterMappingDraft())
            vm.page(Page.MAPS)
            until("list") {vm.state.value.canMapping("preview")}
            vm.mapping("preview")
            until("water preview") {vm.state.value.preview?.outdoor==true}
            val preview=vm.state.value.preview!!
            assertTrue(preview.cells.contains(10) && preview.savedSurvey.isNotEmpty())
            assertNull(vm.state.value.map)
            vm.closePreview()
            vm.mapping("load")
            until("water layer loaded") {vm.state.value.canMapping("locate")}
            assertEquals(WaterMode.OUTDOOR,vm.state.value.runtime.waterMode)
            assertArrayEquals(preview.cells,vm.state.value.map!!.cells)
            vm.page(Page.TASK)
            vm.mapping("locate")
            until("initial pose") {vm.state.value.canPose}
            vm.setDemoInitialPose(16.0,10.0)
            until("patrol only") {vm.state.value.patrolOnlyReady && vm.state.value.canMapping("enable_task")}
            assertEquals(AREA_PATROL,vm.state.value.taskKind)
            assertFalse(vm.state.value.canChooseTask("l") || vm.state.value.canChooseTask("rectangle"))
            vm.mapping("enable_task")
            until("outdoor plan") {vm.state.value.canStart && vm.state.value.task.obj("patrol_plan").isNotEmpty()}
            assertEquals(4.0,vm.state.value.laneSpacing!!,0.0)
            assertEquals("water_map",vm.state.value.task.str("water_source"))
            assertTrue(vm.state.value.task.long("preview_lane_count")>=3)
            vm.editLaneSpacing("0.20");vm.applyLaneSpacing()
            assertTrue(vm.state.value.pending.isEmpty() && !vm.state.value.canStart)
            vm.editLaneSpacing("3.5");vm.applyLaneSpacing()
            until("new spacing") {vm.state.value.canStart && vm.state.value.laneSpacing==3.5}
            vm.task("start")
            until("patrolling") {vm.state.value.canTaskAction("pause")}
            vm.task("pause")
            until("can resume in lake") {vm.state.value.canResumeTask}
            vm.task("resume")
            until("resumed") {vm.state.value.task.resumeSequence==1L && vm.state.value.canTaskAction("pause")}
            vm.task("cancel")
            until("cancelled") {vm.state.value.canMapping("unload")}
            vm.mapping("unload")
            until("idle") {vm.state.value.runtime.str("mode")=="idle" && vm.state.value.map==null}
            assertNull(vm.state.value.runtime.waterMode)
        } finally {vm.disconnect();controller.pause().stop().destroy()}
    }
}
