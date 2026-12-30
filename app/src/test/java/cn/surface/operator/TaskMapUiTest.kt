package cn.surface.operator

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import cn.surface.operator.core.*
import cn.surface.operator.ui.MapsPage
import cn.surface.operator.ui.MappingPage
import cn.surface.operator.ui.MapPanel
import cn.surface.operator.ui.NewWaterMap
import cn.surface.operator.ui.TaskPage
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w1024dp-h720dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskMapUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    private fun capture(name:String,dialog:Boolean=false) {
        compose.runOnIdle {
            val view=if(dialog) org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
                else compose.activity.window.decorView
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val file=File("build/reports/screenshots/$name.png");file.parentFile?.mkdirs()
            file.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
    }
    @Test fun userPauseFaultPauseAndLegacyHaveDistinctActionsInNarrowPanel() {
        val vm=ViewModelProvider(compose.activity)[OperatorViewModel::class.java]
        var s by mutableStateOf(resumeState("rectangle"))
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {
            Column(Modifier.width(350.dp).verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {TaskPage(s,vm)}
        }}}
        compose.onNodeWithText("继续任务").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("取消任务").assertIsEnabled()
        compose.onNodeWithText("停止任务").assertDoesNotExist()
        compose.onNodeWithText("开始新任务").assertIsNotEnabled()
        compose.onNodeWithText("人工暂停 · 保留原任务").assertExists()
        capture("tablet-task-resume")
        compose.runOnIdle {s=resumeState("rectangle",packet("pause_kind" to "fault","can_resume" to false))}
        compose.onNodeWithText("继续任务").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("取消任务").assertIsEnabled()
        compose.onNodeWithText("故障停机 · 请先取消任务").assertExists()
        capture("tablet-task-fault")
        compose.runOnIdle {s=s.copy(capabilities=s.capabilities-"task_resume")}
        compose.onNodeWithText("继续任务").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("停止任务").assertExists()
    }
    @Test fun patrolShowsSpacingProgressAndCompletionWithoutWallControls() {
        val vm=ViewModelProvider(compose.activity)[OperatorViewModel::class.java]
        var s by mutableStateOf(patrolState())
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {
            Column(Modifier.width(316.dp).verticalScroll(rememberScrollState()).padding(18.dp)) {TaskPage(s,vm)}
        }}}
        compose.onNodeWithText("更新航线").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("开始巡游").assertIsEnabled()
        compose.onNodeWithText("清洗速度",substring=true).assertDoesNotExist()
        compose.runOnIdle {s=s.copy(laneSpacingDraft="0.35")}
        compose.onNodeWithText("开始巡游").assertIsNotEnabled()
        compose.runOnIdle {s=patrolState("PATROLLING",run="r")}
        compose.onNodeWithText("更新航线").assertIsNotEnabled()
        compose.onNodeWithText("已完成航带",substring=true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle {s=patrolState("COMPLETE",run="r")}
        compose.onNodeWithText("巡游航段已完成").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("覆盖记录仍有缺口",substring=true).assertDoesNotExist()

        val current=patrolState("COMPLETE",spacing=.8,run="fixed")
        val status=JsonObject(current.task+packet("water_source" to "free_grid","preview_lane_count" to 8,
            "lane_count" to 5,"lanes_done" to 5,"area_coverage" to .625))
        compose.runOnIdle {s=current.copy(telemetry=JsonObject(current.telemetry+packet("tasks" to packet(AREA_PATROL to status))))}
        compose.onNodeWithText("完整预览：8 条航带",substring=true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("本次已完成航带 5 / 5",substring=true).assertIsDisplayed()
        compose.onNodeWithText("实走覆盖占规划水域 62.5%",substring=true).assertIsDisplayed()
        compose.onNodeWithText("本次巡游航段已完成").performScrollTo().assertIsDisplayed()
    }

    @Test fun mapManagementShowsUnloadAndExactSnapshotConfirmation() {
        val vm=ViewModelProvider(compose.activity)[OperatorViewModel::class.java]
        val id="a".repeat(32)
        var s by mutableStateOf(mapManagementState().copy(catalog=listOf(packet("name" to "saved","recoverable" to true,"snapshot_id" to id)),selectedSnapshotId=id))
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {
            Column(Modifier.width(700.dp).verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {MapsPage(s,vm)}
        }}}
        compose.onNodeWithText("卸载当前地图／返回待机").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("删除所选地图").performScrollTo().assertIsEnabled()
        capture("tablet-map-management")
        compose.runOnIdle {s=s.copy(deleteTarget=s.mapSelection)}
        compose.onNodeWithText("确认删除").assertIsEnabled()
        compose.onNodeWithText("仅删除此快照，不删除同名已发布地图。",substring=true).assertIsDisplayed()
        capture("tablet-map-delete-confirmation",dialog=true)
        compose.runOnIdle {s=s.copy(now=900)}
        compose.onNodeWithText("确认删除").assertIsNotEnabled()
    }
    @Test fun outdoorPanelShowsRulesAndLiveSurveyAndCatalogWarningsOnNarrowControls() {
        val vm=ViewModelProvider(compose.activity)[OperatorViewModel::class.java]
        var draft by mutableStateOf(WaterMappingDraft())
        val meta=packet("water_mode" to "outdoor","no_echo_radius_m" to 4.5,"water_resolution_m" to .25)
        val active=JsonObject(meta+packet("mode" to "mapping","phase" to "MAPPING","map_available" to true,
            "pose_fresh" to true,"scan_fresh" to false,"survey" to packet("registered" to true,
                "source" to "gnss_imu","gyro_calibrated" to true,"position_fresh" to true,"heading_valid" to true,
                "water_observations" to 43,"water_capacity_exceeded" to true,"water_updating" to true)))
        val base=waterTask(false,kotlinx.serialization.json.JsonPrimitive(true))
        val s=base.copy(telemetry=JsonObject(base.telemetry+packet("runtime" to active)),
            catalog=listOf(JsonObject(meta+packet("name" to "测试湖","valid" to true,"water_capacity_exceeded" to true))))
        var show by mutableStateOf(0)
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {
            Row(Modifier.fillMaxSize()) {
                MapPanel(s,{},Modifier.weight(1f).fillMaxHeight(),if(show==2) s.map else null)
                Column(Modifier.width(316.dp).verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    when(show) {
                        0 -> NewWaterMap(draft,true) {draft=it}
                        1 -> MappingPage(s,vm)
                        else -> MapsPage(s,vm)
                    }
                }
            }
        }}}
        compose.onNodeWithText("室内封闭水域").assertIsSelected()
        compose.onNodeWithText("室外开阔水域").performClick()
        compose.onNodeWithText("0.20").assertIsSelected()
        compose.onNodeWithText("0.25").performClick()
        compose.onNodeWithText("0.25–30.00",substring=true).assertExists()
        compose.onNodeWithText("3.00").performTextReplacement("4.5")
        compose.runOnIdle {org.junit.Assert.assertEquals(4.5,draft.radius!!,0.0);show=1}
        compose.onNodeWithText("无回波",substring=true).assertIsDisplayed()
        compose.onNodeWithText("陀螺已校准",substring=true).assertIsDisplayed()
        compose.onNodeWithText("已超出地图容量",substring=true).assertIsDisplayed()
        compose.onNodeWithText("室内封闭水域").assertDoesNotExist()
        compose.onNodeWithText("保存并结束建图").performScrollTo().assertIsEnabled()
        compose.runOnIdle {show=2}
        compose.onNodeWithText("建图曾超出容量",substring=true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("推定空闲").assertIsDisplayed()
        compose.onNodeWithText("实测空闲").assertIsDisplayed()
        compose.onNodeWithContentDescription("独立地图预览").assertIsDisplayed()
    }
    @Test fun patrolOnlyIsActionableWhileBothCleaningFeaturesStayDisabled() {
        val vm=ViewModelProvider(compose.activity)[OperatorViewModel::class.java]
        var s by mutableStateOf(waterTask(false,kotlinx.serialization.json.JsonPrimitive(true),enabled=false))
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {
            Column(Modifier.width(316.dp).verticalScroll(rememberScrollState()).padding(18.dp)) {TaskPage(s,vm)}
        }}}
        compose.onNodeWithText("可巡游",substring=true).assertExists()
        compose.onNodeWithText("矩形清洗").assertIsNotEnabled()
        compose.onNodeWithText("开放多边清洗").assertIsNotEnabled()
        compose.onNodeWithText("水域弓字形巡游").assertIsEnabled()
        compose.onNodeWithText("启用所选功能").performScrollTo().assertIsEnabled()
        compose.runOnIdle {s=waterTask(false,kotlinx.serialization.json.JsonPrimitive(true))}
        compose.onNodeWithText("开始巡游").performScrollTo().assertIsEnabled()
        compose.runOnIdle {s=s.copy(laneSpacingDraft=".20")}
        compose.onNodeWithText("间距须在 0.25",substring=true).assertExists()
        compose.onNodeWithText("更新航线").assertIsNotEnabled()
        compose.onNodeWithText("开始巡游").assertIsNotEnabled()
    }
}
