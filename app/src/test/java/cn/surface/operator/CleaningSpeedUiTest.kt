package cn.surface.operator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import cn.surface.operator.core.*
import cn.surface.operator.ui.CleaningSpeedPanel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w1024dp-h720dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleaningSpeedUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    private fun state(value:Int=0,phase:String="IDLE",kind:String="l"):OperatorState =
        boostState(kind=kind,enabled=value>0,phase=phase,fields=packet("cleaning_speed" to value,
            "forward_boost_percent" to (value+1)/2,"can_set_cleaning_speed" to true))
            .let {it.copy(capabilities=it.capabilities+"cleaning_speed_v1")}

    @Test fun numericControlShowsReadbackSeparatelyAndLocksOnPendingStalePausedAndUnsupported() {
        var s by mutableStateOf(state(37))
        var requested:Int?=null
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {
            Column(Modifier.width(316.dp).padding(18.dp)) {
                CleaningSpeedPanel(s,{s=s.copy(cleaningSpeedDraft=it)},
                    {s.cleaningSpeedDraft?.let {requested=it}}, {requested=it}, {s=s.copy(cleaningSpeedDraft=null)})
            }
        }}}
        val increase=compose.onNodeWithContentDescription("清洗速度加一")
        val decrease=compose.onNodeWithContentDescription("清洗速度减一")
        val slider=compose.onNodeWithTag("cleaning-speed-slider")
        compose.onNodeWithText("已确认：37 / 100 · 对应辅助挡位：19 挡").assertIsDisplayed()
        increase.assertIsEnabled().performClick()
        compose.runOnIdle {assertEquals(38,requested)}
        compose.onNodeWithTag("cleaning-speed-value").assertTextEquals("37 / 100")
        compose.runOnIdle {
            s=s.copy(pending=mapOf("speed" to Pending("speed",packet("op" to "task",
                "action" to "set_cleaning_speed","task_type" to "l","value" to 38),100)))
        }
        slider.assertIsNotEnabled()
        increase.assertIsNotEnabled();decrease.assertIsNotEnabled()
        compose.onNodeWithTag("cleaning-speed-value").assertTextEquals("38 / 100")
        compose.onNodeWithText("已确认：37 / 100 · 对应辅助挡位：19 挡").assertIsDisplayed()
        compose.onNodeWithText("请求设置：38 / 100，等待机器人确认。").assertIsDisplayed()
        compose.runOnIdle {s=state(38)}
        slider.assertIsEnabled()
        compose.onNodeWithText("已确认：38 / 100 · 对应辅助挡位：19 挡").assertIsDisplayed()
        compose.runOnIdle {s=state(100,phase="PAUSED")}
        slider.assertIsNotEnabled()
        compose.onNodeWithText("已确认：100 / 100 · 对应辅助挡位：50 挡").assertIsDisplayed()
        compose.runOnIdle {s=state(37).copy(now=900)}
        slider.assertIsNotEnabled()
        compose.onNodeWithText("已确认设置：未知").assertIsDisplayed()
        compose.runOnIdle {s=state(37).let {it.copy(capabilities=it.capabilities-"cleaning_speed_v1")}}
        slider.assertIsNotEnabled()
        compose.onNodeWithText("已确认设置：未知").assertIsDisplayed()
        compose.onNodeWithContentDescription("主电机提速开关").assertDoesNotExist()
    }

    @Test fun integerEndpointsAndAccessibilityChangesCommitWithoutOptimisticReadback() {
        var s by mutableStateOf(state())
        val requested=mutableListOf<Int>()
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {Column {
            CleaningSpeedPanel(s,{s=s.copy(cleaningSpeedDraft=it)},
                {s.cleaningSpeedDraft?.let {requested.add(it);s=s.copy(cleaningSpeedDraft=null)}},
                {requested.add(it)}, {s=s.copy(cleaningSpeedDraft=null)})
        }}}}
        val slider=compose.onNodeWithTag("cleaning-speed-slider")
        val increase=compose.onNodeWithContentDescription("清洗速度加一")
        val decrease=compose.onNodeWithContentDescription("清洗速度减一")
        decrease.assertIsNotEnabled();increase.assertIsEnabled()
        for(value in listOf(1,37,99,100)) {
            val before=compose.runOnIdle {s.cleaningSpeed!!}
            slider.performSemanticsAction(SemanticsActions.SetProgress) {it(value.toFloat())}
            compose.runOnIdle {assertEquals(value,requested.last());assertNull(s.cleaningSpeedDraft)}
            compose.onNodeWithText("已确认：$before / 100 · 对应辅助挡位：${(before+1)/2} 挡").assertIsDisplayed()
            compose.runOnIdle {s=state(value)}
            compose.onNodeWithText("已确认：$value / 100 · 对应辅助挡位：${(value+1)/2} 挡").assertIsDisplayed()
        }
        increase.assertIsNotEnabled();decrease.assertIsEnabled()
        decrease.performClick()
        compose.runOnIdle {assertEquals(99,requested.last())}
    }

    @Test fun dragPreviewsUntilReleaseAndCancelledDraftCannotSubmitLate() {
        var s by mutableStateOf(state())
        val requested=mutableListOf<Int>()
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {Column(Modifier.width(316.dp)) {
            CleaningSpeedPanel(s,{s=s.copy(cleaningSpeedDraft=it)},
                {s.cleaningSpeedDraft?.let {requested.add(it);s=s.copy(cleaningSpeedDraft=null)}},
                {requested.add(it)}, {s=s.copy(cleaningSpeedDraft=null)})
        }}}}
        val slider=compose.onNodeWithTag("cleaning-speed-slider")
        compose.runOnIdle {assertTrue(s.canStart)}
        slider.performTouchInput {down(center);moveTo(Offset(width*.75f,centerY))}
        compose.runOnIdle {assertTrue(requested.isEmpty());assertNotNull(s.cleaningSpeedDraft);assertFalse(s.canStart)}
        compose.onNodeWithText("取消速度编辑").assertIsDisplayed()
        slider.performTouchInput {up()}
        compose.runOnIdle {assertEquals(1,requested.size);assertTrue(requested[0] in 60..90);assertNull(s.cleaningSpeedDraft)}
        slider.performTouchInput {down(center);moveTo(Offset(width*.6f,centerY))}
        compose.runOnIdle {assertNotNull(s.cleaningSpeedDraft)}
        slider.performTouchInput {cancel()}
        compose.runOnIdle {assertEquals(1,requested.size);assertNull(s.cleaningSpeedDraft);assertTrue(s.canStart)}
        slider.performTouchInput {down(center);moveTo(Offset(width*.6f,centerY))}
        val cancelPoint=compose.onNodeWithText("取消速度编辑").fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput {down(1,cancelPoint);up(1)}
        slider.performTouchInput {moveTo(Offset(width*.8f,centerY));up()}
        compose.runOnIdle {assertEquals(1,requested.size);assertNull(s.cleaningSpeedDraft)}
    }

    @Test fun demoTaskPageUsesNumericControlAndRendersWide() {
        val vm=ViewModelProvider(compose.activity)[OperatorViewModel::class.java]
        try {
            enableDemoCleaning(vm)
            compose.runOnIdle {assertTrue(vm.state.value.canSetCleaningSpeed);vm.setCleaningSpeed(75)}
            repeat(15) {Thread.sleep(25);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))}
            compose.onNodeWithText("已确认：75 / 100 · 对应辅助挡位：38 挡").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("cleaning-speed-slider").performScrollTo().assertIsEnabled()
            compose.onNodeWithContentDescription("主电机提速开关").assertDoesNotExist()
            capture("tablet-cleaning-speed-1024",2048,1440)
        } finally {compose.runOnIdle {vm.disconnect();vm.disconnectUnderwater()}}
    }

    @Test
    @Config(sdk=[34],qualifiers="w800dp-h1200dp-port-xhdpi")
    fun demoTaskPageUsesNumericControlInCompactWindow() {
        val vm=ViewModelProvider(compose.activity)[OperatorViewModel::class.java]
        try {
            enableDemoCleaning(vm)
            compose.runOnIdle {assertTrue(vm.state.value.canSetCleaningSpeed);vm.setCleaningSpeed(75)}
            repeat(15) {Thread.sleep(25);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))}
            compose.onNodeWithText("已确认：75 / 100 · 对应辅助挡位：38 挡").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("cleaning-speed-slider").performScrollTo().assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithContentDescription("主电机提速开关").assertDoesNotExist()
            capture("tablet-cleaning-speed-compact",1600,2400)
        } finally {compose.runOnIdle {vm.disconnect();vm.disconnectUnderwater()}}
    }

    private fun enableDemoCleaning(vm:OperatorViewModel) {
        fun until(condition:()->Boolean) {
            repeat(80) {
                Thread.sleep(20);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                if(condition()) return
            }
            fail(vm.state.value.message)
        }
        compose.runOnIdle {vm.connect("",true)}
        until {vm.state.value.canMapping("locate")}
        compose.onNodeWithText("开始定位").performScrollTo().assertIsEnabled().performClick()
        until {vm.state.value.canPose}
        compose.runOnIdle {vm.setDemoInitialPose()}
        until {vm.state.value.canMapping("enable_task")}
        compose.onNodeWithText("启用所选功能").performScrollTo().assertIsEnabled().performClick()
        until {vm.state.value.canSetCleaningSpeed}
    }

    @Test fun oldDragCannotMoveToAnotherTaskOrResumeAfterPermissionReturns() {
        var s by mutableStateOf(state())
        val requested=mutableListOf<Pair<String,Int>>()
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {Column(Modifier.width(316.dp)) {
            CleaningSpeedPanel(s,{s=s.copy(cleaningSpeedDraft=it)},
                {s.cleaningSpeedDraft?.let {requested.add(s.taskKind to it);s=s.copy(cleaningSpeedDraft=null)}},
                {requested.add(s.taskKind to it)}, {s=s.copy(cleaningSpeedDraft=null)})
        }}}}
        val slider=compose.onNodeWithTag("cleaning-speed-slider")
        slider.performTouchInput {down(center);moveTo(Offset(width*.75f,centerY))}
        compose.runOnIdle {assertNotNull(s.cleaningSpeedDraft);s=state(60,kind="rectangle")}
        slider.performTouchInput {moveTo(Offset(width*.8f,centerY));up()}
        compose.runOnIdle {assertTrue(requested.isEmpty());assertNull(s.cleaningSpeedDraft);assertEquals(60,s.cleaningSpeed)}

        slider.performTouchInput {down(center);moveTo(Offset(width*.75f,centerY))}
        compose.runOnIdle {assertNotNull(s.cleaningSpeedDraft);s=s.copy(foreground=false,cleaningSpeedDraft=null)}
        slider.assertIsNotEnabled()
        compose.runOnIdle {s=s.copy(foreground=true)}
        slider.assertIsEnabled()
        slider.performTouchInput {moveTo(Offset(width*.8f,centerY));up()}
        compose.runOnIdle {assertTrue(requested.isEmpty());assertNull(s.cleaningSpeedDraft)}

        slider.performTouchInput {down(center);moveTo(Offset(width*.85f,centerY));up()}
        compose.runOnIdle {assertEquals(1,requested.size);assertEquals("rectangle",requested[0].first)}
    }

    private fun capture(name:String,width:Int,height:Int) {
        compose.runOnIdle {
            val view=compose.activity.window.decorView
            repeat(4) {
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(height,android.view.View.MeasureSpec.EXACTLY))
                view.layout(0,0,width,height)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
            }
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val file=File("build/reports/screenshots/$name.png");file.parentFile?.mkdirs()
            file.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
    }
}
