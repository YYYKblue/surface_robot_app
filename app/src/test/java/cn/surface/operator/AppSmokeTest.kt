package cn.surface.operator

import android.graphics.Bitmap
import android.graphics.Canvas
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
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w1280dp-h800dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppSmokeTest {
    @Test fun launchesDisconnectedAndDemoLifecycleStopsManual() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val activity=controller.get()
        val vm=ViewModelProvider(activity)[OperatorViewModel::class.java]
        fun until(check:()->Boolean) {
            repeat(160) {
                if(check()) return
                Thread.sleep(12);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            }
            fail("demo workflow: "+vm.state.value.message)
        }
        try {
            assertFalse(vm.state.value.connected)
            vm.connect("",true)
            repeat(20) {Thread.sleep(50);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))}
            assertTrue(vm.state.value.connected)
            assertTrue(vm.state.value.demo)
            assertNotNull(vm.state.value.map)
            vm.page(Page.MANUAL);vm.direction("FORWARD")
            assertTrue(vm.state.value.manual.active)
            controller.pause()
            assertFalse(vm.state.value.manual.active)
            assertFalse(vm.state.value.driving)
            controller.resume()
            assertFalse(vm.state.value.driving)
            vm.page(Page.TASK)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            val view=activity.window.decorView
            fun capture(name:String,width:Int=2560,height:Int=1600) {
                val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                // Settle both bitmap production and onSizeChanged recomposition after
                // telemetry adds the geometry legend or a responsive layout changes.
                repeat(4) {
                    view.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),android.view.View.MeasureSpec.makeMeasureSpec(height,android.view.View.MeasureSpec.EXACTLY))
                    view.layout(0,0,width,height)
                    Thread.sleep(30);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
                }
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),android.view.View.MeasureSpec.makeMeasureSpec(height,android.view.View.MeasureSpec.EXACTLY))
                view.layout(0,0,width,height);view.draw(Canvas(bitmap))
                val output=File("build/reports/screenshots/$name.png");output.parentFile?.mkdirs()
                output.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            }
            capture("tablet-landscape")
            vm.mapping("locate");until {vm.state.value.canPose}
            vm.setDemoInitialPose(2.0,2.0)
            until {vm.state.value.canChooseTask("l")}
            vm.taskKind("l")
            vm.mapping("enable_task");until {vm.state.value.canSetForwardBoost}
            capture("tablet-open-route")
            capture("tablet-open-route-compact",1600,2560)
            vm.setForwardBoost(true)
            repeat(12) {Thread.sleep(25);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))}
            assertEquals(true,vm.state.value.forwardBoostEnabled)
            assertTrue(vm.state.value.pending.isEmpty())
            capture("tablet-forward-boost")
            capture("tablet-forward-boost-compact",1600,2560)
            vm.taskKind("rectangle")
            vm.page(Page.MANUAL)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            capture("tablet-manual")
            capture("tablet-manual-compact",1600,2560)
            vm.page(Page.TASK)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            capture("tablet-portrait",1600,2560)
            vm.page(Page.DIAGNOSTICS)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            assertTrue(vm.state.value.logs.any {it.reason=="input_timeout"})
            assertTrue(vm.state.value.logs.any {it.reason=="ACK progress timeout"})
            capture("tablet-diagnostics")
            capture("tablet-diagnostics-compact",1600,2560)
            vm.page(Page.WATER)
            capture("tablet-water-quality")
            capture("tablet-water-quality-compact",960,2260)
            assertEquals(0.65,vm.state.value.waterSnapshot().single {it.probe==WaterProbe.CHLORINE}.value!!,0.0)
            vm.page(Page.TASK)
            vm.taskKind(AREA_PATROL)
            vm.mapping("enable_task")
            until {vm.state.value.canEditLaneSpacing}
            vm.editLaneSpacing("0.35");vm.applyLaneSpacing()
            until {vm.state.value.laneSpacing==.35 && vm.state.value.canStart && vm.state.value.task.obj("patrol_plan").isNotEmpty()}
            val preview=vm.state.value.task.obj("patrol_plan")
            capture("tablet-area-patrol")
            vm.task("start");until {vm.state.value.canTaskAction("pause")}
            vm.task("pause");until {vm.state.value.canResumeTask}
            val run=vm.state.value.task.str("run_id")
            vm.task("resume");until {vm.state.value.task.str("phase")=="COMPLETE"}
            val result=vm.state.value.task
            assertEquals(run,result.str("run_id"))
            assertEquals(preview,result.obj("patrol_plan"))
            assertEquals(result.long("lane_count"),result.long("lanes_done"))
            assertTrue(result.long("lane_count")<result.long("preview_lane_count"))
            assertTrue(result.num("area_coverage")>0.0 && result.num("area_coverage")<1.0)
            vm.page(Page.MAPPING)
            until {vm.state.value.canConfigureWaterMap}
            vm.editWaterMapping(WaterMappingDraft(mode=WaterMode.OUTDOOR))
            capture("tablet-water-setup")
            vm.mapping("start")
            until {vm.state.value.canMapping("save_end") && vm.state.value.map?.outdoor==true}
            capture("tablet-water-survey")
            capture("tablet-water-survey-compact",1600,2560)
            vm.page(Page.MANUAL)
            until {vm.state.value.page==Page.MANUAL && vm.state.value.mappingNotice?.warning==false}
            capture("tablet-water-manual")
            vm.page(Page.MAPPING)
            until {vm.state.value.canMapping("save_end")}
            vm.mapping("save_end","湖区演示")
            until {vm.state.value.selectedMap=="湖区演示" && vm.state.value.canMapping("load")}
            vm.page(Page.MAPS)
            until {vm.state.value.canMapping("load")}
            capture("tablet-water-catalog")
            vm.mapping("load")
            until {vm.state.value.canMapping("locate")}
            vm.page(Page.TASK)
            vm.mapping("locate")
            until {vm.state.value.canPose}
            vm.setDemoInitialPose(16.0,10.0)
            until {vm.state.value.patrolOnlyReady && vm.state.value.canMapping("enable_task")}
            vm.mapping("enable_task")
            until {vm.state.value.canStart && vm.state.value.task.obj("patrol_plan").isNotEmpty()}
            capture("tablet-water-patrol")
            capture("tablet-water-patrol-compact",1600,2560)
        } finally {vm.disconnect();controller.pause().stop().destroy()}
    }
}
