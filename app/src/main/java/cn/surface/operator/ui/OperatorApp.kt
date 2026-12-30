package cn.surface.operator.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.surface.operator.BuildConfig
import cn.surface.operator.OperatorViewModel
import cn.surface.operator.core.*
import kotlinx.serialization.json.*
import kotlin.math.roundToInt

val Teal=Color(0xFF087F8C)
val Ink=Color(0xFF193744)
val Muted=Color(0xFF637887)
val Danger=Color(0xFFBA3A35)
private val Background=Color(0xFFF1F5F7)

@Composable fun OperatorApp(vm:OperatorViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val under by vm.underwater.collectAsStateWithLifecycle()
    MaterialTheme(colorScheme=lightColorScheme(primary=Teal,secondary=Ink,background=Background,surface=Color.White,error=Danger)) {
        Surface(Modifier.fillMaxSize(),color=Background) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                Header(s,under,vm)
                BoxWithConstraints(Modifier.weight(1f)) {
                    val screenWidth=maxWidth
                    val wide=screenWidth>=1000.dp
                    val controlWidth=if(screenWidth>=1200.dp) 350.dp else 316.dp
                    val dualControls=s.page in setOf(Page.TASK,Page.MANUAL)
                    if(wide) Row(Modifier.fillMaxSize().padding(12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Navigation(s,vm,true)
                        if(s.page in setOf(Page.TASK,Page.MANUAL,Page.MAPPING)) {
                            MapPanel(s,vm::candidate,Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)))
                            Panel(Modifier.width(controlWidth).fillMaxHeight()) { PageContent(s,vm) }
                            if(dualControls) Panel(Modifier.width(if(screenWidth>=1200.dp) 280.dp else 264.dp).fillMaxHeight()) {
                                UnderwaterPanel(under,vm::underDirection,vm::underSpeed,vm::stopUnderwater,{vm.page(Page.SETTINGS)},vm::underModel)
                            }
                        } else if(s.page==Page.DIAGNOSTICS) DiagnosticsPanel(s,vm,Modifier.weight(1f).fillMaxHeight())
                        else if(s.page==Page.WATER) WaterDashboard(s,Modifier.weight(1f).fillMaxHeight())
                        else Panel(Modifier.weight(1f).fillMaxHeight()) { PageContent(s,vm) }
                    } else Column(Modifier.fillMaxSize()) {
                        Navigation(s,vm,false)
                        if(s.page in setOf(Page.TASK,Page.MANUAL,Page.MAPPING)) {
                            MapPanel(s,vm::candidate,Modifier.fillMaxWidth().weight(1f).heightIn(min=180.dp))
                            if(dualControls && screenWidth>=650.dp) Row(Modifier.fillMaxWidth().weight(1.7f).padding(6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Panel(Modifier.weight(1f).fillMaxHeight()) {PageContent(s,vm)}
                                Panel(Modifier.weight(1f).fillMaxHeight()) {
                                    UnderwaterPanel(under,vm::underDirection,vm::underSpeed,vm::stopUnderwater,{vm.page(Page.SETTINGS)},vm::underModel)
                                }
                            } else if(dualControls) Column(Modifier.fillMaxWidth().weight(2f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Panel(Modifier.fillMaxWidth().weight(1f)) {PageContent(s,vm)}
                                Panel(Modifier.fillMaxWidth().weight(1f)) {
                                    UnderwaterPanel(under,vm::underDirection,vm::underSpeed,vm::stopUnderwater,{vm.page(Page.SETTINGS)},vm::underModel)
                                }
                            } else Panel(Modifier.fillMaxWidth().weight(1.1f)) { PageContent(s,vm) }
                        } else if(s.page==Page.DIAGNOSTICS) DiagnosticsPanel(s,vm,Modifier.fillMaxSize())
                        else if(s.page==Page.WATER) WaterDashboard(s,Modifier.fillMaxSize())
                        else Panel(Modifier.fillMaxSize()) { PageContent(s,vm) }
                    }
                }
                if(s.page!=Page.WATER) Footer(s)
            }
        }
        s.preview?.let { grid ->
            Dialog(onDismissRequest=vm::closePreview,properties=DialogProperties(usePlatformDefaultWidth=false)) {
                Surface(Modifier.fillMaxSize(.9f),shape=RoundedCornerShape(20.dp)) {
                    Column {
                        Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(s.previewName,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                            TextButton(onClick=vm::closePreview){Text("关闭预览")}
                        }
                        MapPanel(s,{},Modifier.weight(1f),grid)
                    }
                }
            }
        }
    }
}
@Composable private fun Header(s:OperatorState,under:UnderwaterState,vm:OperatorViewModel) {
    Row(Modifier.fillMaxWidth().background(Ink).padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Text(s.robot.label,color=Color.White,fontWeight=FontWeight.Bold,fontSize=19.sp)
            Text("水面：${if(s.demo) "模拟" else s.connection} · 水下：${if(under.demo) "模拟" else under.connection}",color=Color(0xFFE0EBEF),fontSize=12.sp)
            NetworkLatencyLabel(if(s.demo) LatencySnapshot.MOCK else s.networkLatency,"水面")
        }
        if(s.connected) Text(if(!s.fresh) "数据过期" else if(!s.operator) "其他端控制" else if(s.driving) "手动驾驶" else "观察 / 待操作",color=Color.White,fontSize=13.sp)
        if(s.h7Navigation && s.h7TaskCommand("cancel")!=null) {
            Button(onClick={vm.task("cancel")},colors=ButtonDefaults.buttonColors(containerColor=Danger)) {Text("取消巡游")}
        } else if(!s.h7Navigation && !s.taskResumeSupported && (s.busy || s.canTaskAction("stop")))
            Button(onClick={vm.task("stop")},enabled=s.canTaskAction("stop"),colors=ButtonDefaults.buttonColors(containerColor=Danger),shape=RoundedCornerShape(12.dp)) {Text("停止任务")}
        Button(onClick=vm::explicitStop,colors=ButtonDefaults.buttonColors(containerColor=Danger),shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(14.dp,12.dp)) {Text("两台手动停止")}
    }
}
@Composable private fun Navigation(s:OperatorState,vm:OperatorViewModel,vertical:Boolean) {
    @Composable fun item(p:Page) {
        val selected=p==s.page
        Surface(color=if(selected) Teal else Color.Transparent,shape=RoundedCornerShape(12.dp),modifier=Modifier.width(76.dp).clickable {vm.page(p)}) {
            Column(Modifier.padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Text(p.symbol,fontSize=22.sp,color=if(selected) Color.White else Muted)
                Text(if(p==Page.WATER) "水质 / Water" else p.title,fontSize=if(p==Page.WATER) 11.sp else 12.sp,
                    color=if(selected) Color.White else Ink)
            }
        }
    }
    val pages=Page.entries.filter {it!=Page.WATER || s.robot==RobotProfile.A}
    if(vertical) Column(Modifier.width(76.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){pages.forEach {item(it)}}
    else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(4.dp),horizontalArrangement=Arrangement.SpaceEvenly){pages.forEach {item(it)}}
}
@Composable private fun Panel(modifier:Modifier,content:@Composable ColumnScope.()->Unit) {
    Surface(modifier,shape=RoundedCornerShape(18.dp)) { Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content) }
}
@Composable private fun PageContent(s:OperatorState,vm:OperatorViewModel) {
    when(s.page) {
        Page.TASK->TaskPage(s,vm)
        Page.MANUAL->ManualPage(s,vm)
        Page.MAPPING->MappingPage(s,vm)
        Page.MAPS->MapsPage(s,vm)
        Page.WATER->Unit // Responsive dashboard occupies the full content pane.
        Page.CAMERAS->key(s.robot) {CameraPage(vm.cameraHostUrl,s.demo || !s.foreground)}
        Page.DIAGNOSTICS->Unit // Dedicated bounded LazyColumn outside the scrolling Panel.
        Page.SETTINGS->Settings(s,vm)
    }
}
@Composable private fun Title(text:String,subtitle:String) {
    Text(text,style=MaterialTheme.typography.headlineSmall,color=Ink,fontWeight=FontWeight.Bold)
    Text(subtitle,style=MaterialTheme.typography.bodySmall,color=Muted)
}
@Composable private fun Info(text:String,warning:Boolean=false) {
    Surface(color=if(warning) Color(0xFFFFF2DD) else Color(0xFFEDF5F6),shape=RoundedCornerShape(10.dp),modifier=Modifier.fillMaxWidth()) {
        Text(text,Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium,color=if(warning) Color(0xFF805414) else Ink)
    }
}
@Composable private fun Action(label:String,enabled:Boolean=true,danger:Boolean=false,onClick:()->Unit) {
    Button(onClick,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(12.dp),
        colors=ButtonDefaults.buttonColors(containerColor=if(danger) Danger else Teal)) {Text(label)}
}
@Composable internal fun TaskPage(s:OperatorState,vm:OperatorViewModel) {
    if(s.robot==RobotProfile.B || s.h7Navigation) {
        val under by vm.underwater.collectAsStateWithLifecycle()
        H7TaskPage(s,under.direction=="STOP",vm::task)
        return
    }
    Title("自动任务","先定位，再检查启动条件")
    if(s.onDemandTasks) {
        Text("地图：${s.runtime.str("current_map").ifBlank {"未载入"}}",color=Muted)
        s.runtime.waterDetails?.let {Text(it,style=MaterialTheme.typography.bodySmall,color=Muted)}
        if(s.runtime.str("mode")=="map") Action("开始定位",s.canMapping("locate")){vm.mapping("locate")}
        LocalizationControls(s,vm)
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        taskNames.filterKeys {it!=AREA_PATROL}.forEach { (kind,label)->
            FilterChip(s.taskKind==kind,{vm.taskKind(kind)},label={Text(label)},enabled=s.canChooseTask(kind))
        }
    }
    if(s.supportsTaskKind(AREA_PATROL)) FilterChip(s.taskKind==AREA_PATROL,{vm.taskKind(AREA_PATROL)},
        label={Text(taskNames.getValue(AREA_PATROL))},enabled=s.canChooseTask(AREA_PATROL))
    if(s.onDemandTasks) {
        if(s.fresh && s.anyLocalizationReady && s.hasTaskCatalog) {
            val errors=s.runtime.obj("feature_errors")
            taskNames.forEach { (kind,label) ->
                val reason=errors.str(kind)
                if(s.supportsTaskKind(kind) && reason.isNotBlank() && kind !in s.availableTasks)
                    Text("$label：$reason",color=Muted)
            }
        }
        if(!s.taskFeatureEnabled) Action("启用所选功能",s.canMapping("enable_task")){vm.mapping("enable_task")}
    }
    val task=s.task
    val patrol=s.taskKind==AREA_PATROL
    if(s.taskFeatureEnabled) {
        if(patrol) PatrolSettings(s,vm) else CleaningSpeedPanel(s,vm::previewCleaningSpeed,
            {vm.state.value.cleaningSpeedDraft?.let(vm::setCleaningSpeed)},vm::setCleaningSpeed,vm::cancelCleaningSpeedEdit)
    }
    if(s.taskKind=="l" && s.taskFeatureEnabled) {
        Info("仅执行起始位置之后的墙段，到墙链末端停止；清洗全链请从首边入口附近开始。")
        s.routeChainLabel?.let { label ->
            Text((if(s.fresh && task.flag("fresh")) "" else "上次记录 · ")+label,color=Muted)
            Text("独立墙链之间不自动转场；切换墙链需在机器人端配置并重启。",style=MaterialTheme.typography.bodySmall,color=Muted)
        }
    }
    if(!s.onDemandTasks) LocalizationControls(s,vm)
    HorizontalDivider()
    Text(s.taskPhaseLabel,style=MaterialTheme.typography.titleLarge,color=Teal)
    Text(if(s.demo) "模拟，不驱动硬件" else if(s.fresh && task.flag("fresh")) {if(task.flag("output_enabled")) "实际输出模式" else "预览模式，不驱动硬件"} else "输出模式未确认",color=Muted)
    Info(if(s.taskPaused) s.resumeConditionText else s.startConditionText,if(s.taskPaused) !s.canResumeTask else !s.canStart)
    if(!s.taskPaused && s.fresh && s.localizationReady && task.flag("fresh") && !task.flag("can_start"))
        Text("定位就绪与任务启动检查分别判断；请按所选任务的原始原因排查。",style=MaterialTheme.typography.bodySmall,color=Muted)
    Action(if(patrol) "开始巡游" else "开始新任务",s.canStart){vm.task("start")}
    if(!s.taskResumeSupported) Action("停止任务",s.canTaskAction("stop"),true){vm.task("stop")}
    val pauseAction=if(s.taskPaused) "resume" else "pause"
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton({vm.task(pauseAction)},enabled=s.canTaskAction(pauseAction),modifier=Modifier.weight(1f)){Text(if(s.taskPaused) "继续任务" else "暂停任务")}
        Button({vm.task("cancel")},enabled=s.canTaskAction("cancel"),colors=ButtonDefaults.buttonColors(containerColor=Danger),modifier=Modifier.weight(1f)){Text("取消任务")}
    }
    if(s.taskPaused && s.taskResumeSupported && task.str("paused_phase").isNotBlank())
        Text("暂停前阶段：${phaseLabels[task.str("paused_phase")] ?: task.str("paused_phase")}",style=MaterialTheme.typography.bodySmall,color=Muted)
    Text(if(s.taskResumeSupported) "人工暂停关闭任务输出并保留进度，仍占用水面任务；条件满足后可继续。故障停机需取消并排障。取消结束原任务；顶部红色按钮停止两台手动输出。暂停不代表船体已物理停稳。"
        else "当前网关不支持断点继续，暂停后需取消再开始。停止请求成功不代表船体惯性漂移已结束。",style=MaterialTheme.typography.bodySmall,color=Muted)
    if(patrol && task.str("run_id").isNotBlank()) Text("任务 ${task.str("run_id")}",color=Muted)
    if(!patrol && task.str("run_id").isNotBlank()) Text("任务 ${task.str("run_id")}\n起始墙 ${task.str("start_edge_id","—")} · 当前墙 ${task.str("current_edge_id","—")}",color=Muted)
    if(task.str("reason").isNotBlank()) Text(task.str("reason"),color=Muted)
    if(task.flag("returning_to_start")) Info("正在补齐起始边前段")
    if(s.openRoute) Text("本次仅执行剩余开放墙链，到终点停止；不返回、不补洗。",style=MaterialTheme.typography.bodySmall)
    if(task.str("phase")=="COMPLETE") {
        val result=if(s.openRoute) "本次剩余开放墙链执行完成" else "本次路线执行完成"
        if(patrol) {
            val completion=if(task.str("water_source").isNotBlank()) "本次巡游航段已完成" else "巡游航段已完成"
            Info(if(s.fresh && task.flag("fresh")) completion else "历史结果 · $completion")
        }
        else Info((if(s.fresh && task.flag("fresh")) result else "历史结果：$result")+"\n"+if(task.flag("coverage_complete")) "本次要求区间覆盖记录完整" else "覆盖记录仍有缺口",!task.flag("coverage_complete"))
        if(task.long("completed_at_ns")>0) Text("完成时间："+java.time.Instant.ofEpochSecond(task.long("completed_at_ns")/1_000_000_000).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString(),style=MaterialTheme.typography.bodySmall)
        if(!patrol) Text("剩余接触区间：${task["remaining_contact_intervals"] ?: "未提供"}",style=MaterialTheme.typography.bodySmall)
    }
    if(!patrol) Text("靠近阶段不做路径搜索或环境碰撞检查。",style=MaterialTheme.typography.bodySmall,color=Muted)
}
@Composable private fun LocalizationControls(s:OperatorState,vm:OperatorViewModel) {
    Info(s.localizationText)
    if(s.runtime.waterMode==WaterMode.OUTDOOR && s.canPose && !s.localization.flag("initial_pose_received"))
        Text("在已建水域内指定船体中心，并对准真实船头方向。",style=MaterialTheme.typography.bodySmall,color=Muted)
    OutlinedButton(onClick={vm.pick(!s.picking)},enabled=s.canPose,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {Text(if(s.picking) "取消位姿编辑" else "设置初始位置与船头方向")}
    if(s.picking) {
        s.candidate?.let { Text("x ${"%.2f".format(it.x)} m  ·  y ${"%.2f".format(it.y)} m\n船头 ${"%.1f".format(Math.toDegrees(it.yaw))}°",color=Muted) }
        Action("发布初始位姿",s.canPose && s.candidate!=null,onClick=vm::publishPose)
    }
}
@Composable private fun H7TaskPage(s:OperatorState,underIdle:Boolean,task:(String)->Unit) {
    val bow=s.h7Bow
    val phase=when(bow.str("phase")) {
        "idle" -> "规划就绪"
        "acquiring" -> "正在申请水面控制权"
        "align" -> "对齐航向"
        "track" -> "循线作业"
        "finishing" -> "等待水下走完末段"
        "done" -> "完成"
        "cancelled" -> "已取消"
        else -> bow.str("phase","待预览")
    }
    Title("弓字形覆盖",s.h7MapName.ifBlank {"请在地图库选择并加载地图"})
    Info(if(s.fresh) phase else "等待机器人 B 的实时遥测")
    if(s.fresh) {
        if(!s.telemetry.flag("h7_localized")) Text("等待当前地图的实时定位",color=Muted)
        if(bow.long("segment_count")>0) Text("航段 ${bow.long("segment")} / ${bow.long("segment_count")}")
        if(bow.flag("paired")) Text("水下累计前进 ${bow.long("under_earned_ms") / 1000} 秒"+
            if(bow.flag("waiting_under")) " · 水面已停，等待水下" else "")
        val messages=listOf(bow.str("reason"))+listOf("preparation","h7_error","h7_service_result","h7_stop_result")
            .map {s.telemetry.obj(it).str("message")}
        messages.filter {it.isNotBlank()}.distinct().forEach {Info(it)}
    }
    Action("预览规划路径",s.h7TaskCommand("preview")!=null){task("preview")}
    Action("开始弓字形覆盖",s.h7TaskCommand("start")!=null){task("start")}
    if("under_ready" in bow) {
        Text("双机巡游前，请将两机放在同一水平位置并保持同向。",color=Muted)
        if(!bow.flag("under_ready")) Text("等待水下停车确认、有效 IMU 与跟随桥",color=Muted)
        Action("开始双机巡游（水下跟随）",underIdle && s.h7TaskCommand("start_paired")!=null){task("start_paired")}
    }
    Action("取消任务",s.h7TaskCommand("cancel")!=null,true){task("cancel")}
}

@Composable private fun PatrolSettings(s:OperatorState,vm:OperatorViewModel) {
    val spacing=s.laneSpacing
    val invalid=s.laneSpacingDraft!=null && s.requestedLaneSpacing==null
    val range="${s.minimumLaneSpacing.decimal(2)}–10.00"
    OutlinedTextField(s.laneSpacingDraft ?: spacing?.spacingLabel().orEmpty(),vm::editLaneSpacing,
        label={Text("航线间距（米）")},placeholder={Text(range)},enabled=s.canEditLaneSpacing,isError=invalid,
        singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
        modifier=Modifier.fillMaxWidth().onFocusChanged {if(it.isFocused) vm.stopUnderwater("spacing_input")})
    if(invalid) Text("间距须在 $range m 内，至少一个地图栅格。",color=Danger,style=MaterialTheme.typography.bodySmall)
    Action("更新航线",s.canEditLaneSpacing && s.requestedLaneSpacing!=null, onClick=vm::applyLaneSpacing)
    val request=s.pending.values.firstOrNull {it.action=="set_lane_spacing"}
    Text(when {
        request!=null -> "等待机器人确认间距 ${request.command.spacing("spacing_m")?.spacingLabel()} m"
        spacing==null -> "等待当前地图的巡游控制器回报"
        else -> "机器人已确认间距 ${spacing.spacingLabel()} m"
    },color=Muted)
    if(s.fresh && s.task.flag("fresh")) {
        val t=s.task
        val done=t.long("lanes_done",-1).takeIf {it>=0}?.toString() ?: "—"
        val total=t.long("lane_count",-1).takeIf {it>=0}?.toString() ?: "—"
        val area=t.finiteNumber("reachable_m2")?.decimal(2) ?: "—"
        val skipped=t.finiteNumber("skipped_m2")?.decimal(2) ?: "—"
        val coverage=t.finiteNumber("area_coverage")?.takeIf {it in 0.0..1.0}?.let {(100*it).decimal(1)+"%"} ?: "—"
        if(t.str("water_source").isNotBlank()) {
            val previewLanes=t.long("preview_lane_count").takeIf {it>0}
            val progress=if(t.long("lanes_done")>0 || t.str("phase") in setOf("PATROLLING","PAUSED","COMPLETE"))
                "\n本次已完成航带 $done / $total" else ""
            val preview=previewLanes?.let {"完整预览：$it 条航带"} ?: "等待完整航线预览"
            val disconnected=t.finiteNumber("disconnected_m2")?.takeIf {it>0}?.let {"\n不连通水域 ${it.decimal(2)} m²"}.orEmpty()
            Info("$preview$progress\n规划水域 $area m² · 裁切排除 $skipped m²$disconnected\n实走覆盖占规划水域 $coverage")
            if(s.runtime.waterMode==WaterMode.OUTDOOR || t.str("water_source")=="water_map")
                Text("请核对长边航向、换行和接入点。推定空闲区可能有障碍，巡游不提供实时避障。",color=Muted)
            if(t.flag("can_start") && t.obj("patrol_plan").arr("points").size<2)
                Text("等待航线预览，请在开始前核对蓝色虚线。",color=Danger)
            else if(previewLanes!=null && t.flag("can_start"))
                Text("从船位最近的规划点开始，沿剩余航程较长的一端巡游。",color=Muted)
        } else {
            Info("已完成航带 $done / $total\n选中水域 $area m² · 跳过 $skipped m²\n实走带宽覆盖 $coverage")
        }
    }
}

@Composable private fun HoldButton(label:String,direction:String,s:OperatorState,vm:OperatorViewModel,modifier:Modifier=Modifier) {
    val enabled=s.manualAllowed
    val active=enabled && s.manual.direction==direction
    val currentDirection by rememberUpdatedState<(String)->Unit>(vm::direction)
    val currentCancel by rememberUpdatedState<()->Unit>({vm.stopManual("touch_cancelled")})
    Surface(modifier.sizeIn(minWidth=72.dp,minHeight=72.dp).semantics {contentDescription="按住$label，松开停止主驱动"}
        .pointerInput(enabled,s.manualControlIdentity) {
            if(enabled) awaitEachGesture {
                // Waiting for a touch is not a gesture. Recomposition or a new
                // control identity must not make idle buttons stop auxiliaries.
                val down=awaitFirstDown(requireUnconsumed=false)
                var released=false
                try {
                    down.consume();currentDirection(direction)
                    while(true) {
                        val event=awaitPointerEvent()
                        val pointer=event.changes.find {it.id==down.id}
                        if(pointer==null || event.changes.count {it.pressed}>1 || pointer.isConsumed) break
                        if(!pointer.pressed) {released=true;pointer.consume();break}
                        if(pointer.position.x !in 0f..size.width.toFloat() || pointer.position.y !in 0f..size.height.toFloat()) break
                        pointer.consume()
                    }
                } finally {if(released) currentDirection("STOP") else currentCancel()}
            }
        },shape=RoundedCornerShape(16.dp),color=if(active) Teal else if(enabled) Color(0xFFE8F2F4) else Color(0xFFEDEFF1)) {
        Box(contentAlignment=Alignment.Center){Text(label,fontSize=23.sp,color=if(active) Color.White else if(enabled) Ink else Color.Gray)}
    }
}
@Composable private fun ManualPage(s:OperatorState,vm:OperatorViewModel) {
    Title("水面手动驾驶","按住运行 · 松开方向键仅停止主驱动")
    if(!s.manualAllowed) Info(when {
        !s.fresh -> "等待新鲜遥测"
        !s.operator -> "其他操作端占用控制权"
        s.driveOutputBlockReason!=null -> s.driveOutputBlockReason!!
        else -> "任务运行、操作待确认或界面中断时禁止驾驶"
    },true)
    else Text("可直接按方向键或开启辅助输出",style=MaterialTheme.typography.bodySmall,color=Teal)
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        HoldButton("↑","FORWARD",s,vm)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            HoldButton("←","LEFT",s,vm)
            FilledTonalButton({vm.direction("STOP")},enabled=s.manualAllowed,modifier=Modifier.size(72.dp),shape=RoundedCornerShape(16.dp)){Text("停")}
            HoldButton("→","RIGHT",s,vm)
        }
        HoldButton("↓","REVERSE",s,vm)
    }
    Action("水面手动停止",danger=true,onClick=vm::stopSurfaceExplicit)
    Text(if(s.continuousDrive) "主驱动 PWM · 0–100%" else "主驱动档位 · 旧网关",fontWeight=FontWeight.SemiBold)
    if(s.continuousDrive) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            OutlinedButton({vm.speed(s.manual.speed-1)},enabled=s.manualAllowed && s.manual.speed>0) {Text("−1")}
            Text("${s.manual.speed}%",fontSize=22.sp,fontWeight=FontWeight.Bold,color=Teal)
            OutlinedButton({vm.speed(s.manual.speed+1)},enabled=s.manualAllowed && s.manual.speed<100) {Text("+1")}
        }
        Slider(s.manual.speed.toFloat(),{vm.speed(it.roundToInt())},valueRange=0f..100f,steps=99,
            enabled=s.manualAllowed,modifier=Modifier.semantics {contentDescription="主驱动输出百分比"})
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf(25,50,75).forEach {v->FilterChip(s.manual.speed==v,{vm.speed(v)},label={Text(if(s.continuousDrive) "$v%" else "$v 档")},enabled=s.manualAllowed)}}
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf("FRONT" to "前轮","BOTH" to "全部","BACK" to "后轮").forEach {(v,label)->FilterChip(s.manual.mode==v,{vm.driveMode(v)},label={Text(label)},enabled=s.manualAllowed)}}
    Text(s.driveFeedback,style=MaterialTheme.typography.bodySmall,color=Muted)
    Text(if(s.continuousDrive) "百分比表示 PWM 输出，并非实测航速。0% 仅停主驱动；提高后需重新按方向。" else "旧网关仅支持 25 / 50 / 75 档，并非实测航速。",style=MaterialTheme.typography.bodySmall,color=Muted)
    Auxiliary("滚刷",s.manual.brush,s.manual.brushPercent,s.manualAllowed,vm::brush,vm::brushPercent)
    Auxiliary("第五电推",s.manual.thrust,s.manual.thrustPercent,s.manualAllowed && s.telemetry.obj("state").flag("allow_fifth_thruster"),vm::thrust,vm::thrustPercent)
    Text("滚刷和第五电推独立运行；“水面手动停止”仅停止水面输出，顶部“两台手动停止”同时请求两台手动输出归零。",style=MaterialTheme.typography.bodySmall,color=Muted)
}
@Composable private fun Auxiliary(label:String,on:Boolean,value:Int,enabled:Boolean,toggle:(Boolean)->Unit,change:(Int)->Unit) {
    HorizontalDivider()
    Row(verticalAlignment=Alignment.CenterVertically) {Text(label,Modifier.weight(1f),fontWeight=FontWeight.SemiBold);Text("$value%");Switch(on,toggle,enabled=enabled)}
    Slider(value.toFloat(),{change(it.toInt())},valueRange=-100f..100f,steps=39,enabled=enabled)
}
@Composable internal fun MappingPage(s:OperatorState,vm:OperatorViewModel) {
    var name by remember {mutableStateOf("")}
    var confirm by remember {mutableStateOf(false)}
    Title("建图","使用手动驾驶探索，地图保存在机器人端")
    val mapping=s.runtime.str("mode")=="mapping"
    val phase=when(val value=s.runtime.str("phase","待机")) {
        "IDLE" -> "待机"
        "MAPPING" -> "建图中"
        "MAP_LOADED" -> "已载入地图"
        "LOCALIZATION" -> "定位中"
        "STARTING" -> "启动中"
        "SAVING" -> "保存中"
        "STOPPING" -> "退出中"
        "ERROR" -> "异常"
        else -> value
    }
    val status=when {
        !s.fresh -> "连接中断或状态过期，等待最新建图状态"
        !s.mappingSupported -> "需要受管网关 operator_system.launch.py"
        else -> listOfNotNull("模式：$phase",s.runtime.waterDetails,
            s.runtime.str("message").takeIf {it.isNotBlank()}).joinToString("\n")
    }
    Info(status,!s.fresh || !s.mappingSupported)
    if(s.fresh && s.mappingSupported) Text(s.waterUpdateText ?:
        if(s.runtime.flag("scan_fresh")) "雷达扫描正常" else "当前无有效雷达扫描",color=Muted)
    if(s.fresh && mapping && s.runtime.obj("survey").flag("water_capacity_exceeded"))
        Info("已超出地图容量，部分区域未记录。请先尝试保存，再分区建图或调大栅格。",true)
    s.surveyText?.let {Info(it)}
    if(mapping && !s.h7Navigation && s.fresh) s.snapshotBlockReason?.let {Info(it,true)}
    if(!mapping && s.waterMapSupported) NewWaterMap(s.waterDraft,s.canConfigureWaterMap,vm::editWaterMapping)
    if(!mapping || !s.waterMapSupported) Action("开始建图",s.canMapping("start")){vm.mapping("start")}
    OutlinedButton({vm.page(Page.MANUAL)},modifier=Modifier.fillMaxWidth()){Text("前往手动驾驶探索")}
    if(!s.h7Navigation) {
        OutlinedTextField(name,{if(it.length<=80) name=it},label={Text("地图名称")},placeholder={Text("留空自动命名")},modifier=Modifier.fillMaxWidth().onFocusChanged {if(it.isFocused) vm.stopManual("text_input")},singleLine=true)
        Action("保存快照并继续",s.canMapping("save")){vm.mapping("save",name)}
    }
    Action("保存并结束建图",s.canMapping("save_end")){vm.mapping("save_end",name)}
    if(!s.h7Navigation) OutlinedButton({vm.stopManual("confirm_discard");confirm=true},enabled=s.canMapping("discard"),modifier=Modifier.fillMaxWidth()){Text("放弃未保存的建图",color=Danger)}
    val saved=s.runtime.obj("last_saved")
    if(saved.isNotEmpty()) {
        val paths=saved.arr("paths").mapNotNull {(it as? JsonPrimitive)?.contentOrNull}
        var expanded by remember(saved) {mutableStateOf(false)}
        val summary=paths.filter {it.endsWith(".pbstream") || it.endsWith(".water.pgm")}
            .ifEmpty {paths.take(2)}.map {it.substringAfterLast('/')}
        val details=if(paths.isEmpty()) "" else " · ${paths.size} 个文件\n"+(if(expanded) paths else summary).joinToString("\n")
        Info("最近保存：${saved.str("name")}$details")
        if(paths.isNotEmpty()) TextButton({expanded=!expanded}) {Text(if(expanded) "收起路径" else "查看全部文件路径")}
    }
    Text("建图底图默认最多每 2 秒更新一次，船体位姿独立刷新。",style=MaterialTheme.typography.bodySmall,color=Muted)
    if(s.h7Navigation) Text("FAST-LIO 按时间戳命名，保存到 Nano 的 map/ 目录。",color=Muted)
    else Text("保存位置：${s.runtime.str("maps_directory","Nano 工作空间 maps/")}\n保存失败会保留建图；可到地图库重试导出。",style=MaterialTheme.typography.bodySmall,color=Muted)
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("放弃本次建图？")},text={Text("未保存的内容将丢失，此前保存的地图会保留。")},confirmButton={TextButton({confirm=false;vm.mapping("discard",confirmed=true)}){Text("放弃",color=Danger)}},dismissButton={TextButton({confirm=false}){Text("返回")}})
}
@Composable internal fun MapsPage(s:OperatorState,vm:OperatorViewModel) {
    Title("地图库",if(s.h7Navigation) "加载地图后等待 FAST-LIO 定位" else "预览与加载分开，加载后需重新设置初始位姿")
    Text("当前地图：${s.runtime.str("current_map","未加载").ifBlank {"未加载"}}",color=Teal)
    s.runtime.waterDetails?.let {Text(it,color=Muted)}
    Action("刷新列表",s.canMapping("list")){vm.mapping("list")}
    if(s.catalog.isEmpty()) Info("尚无地图列表，请连接受管网关后刷新。")
    s.catalog.forEach {entry->
        val name=entry.str("name")
        val selected=entry.mapSelection==s.mapSelection
        Surface(Modifier.fillMaxWidth().clickable(enabled=s.pending.isEmpty()){vm.selectMap(name,entry.str("snapshot_id"))},shape=RoundedCornerShape(12.dp),color=if(selected) Color(0xFFDDF1F0) else Background) {
            Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected,{vm.selectMap(name,entry.str("snapshot_id"))},enabled=s.pending.isEmpty())
                Column {Text(name,fontWeight=FontWeight.SemiBold);Text(if(entry.flag("valid")) "文件完整 · ${entry.str("saved_at")}" else if(entry.flag("recoverable")) "待导出 · ${entry.str("reason")}" else "不可用 · ${entry.str("reason")}",style=MaterialTheme.typography.bodySmall,color=Muted)
                    entry.waterDetails?.let {Text(it,style=MaterialTheme.typography.bodySmall,color=Ink)}
                    if(entry.flag("water_capacity_exceeded")) Text("建图曾超出容量，部分区域可能缺失，请预览核对",color=Danger)
                    if(entry.str("snapshot_id").isNotBlank()) Text("快照 ${entry.str("snapshot_id")}",style=MaterialTheme.typography.bodySmall,color=Muted)}
            }
        }
    }
    Action("预览所选地图",s.canMapping("preview")){vm.mapping("preview")}
    Action("加载所选地图",s.canMapping("load")){vm.mapping("load")}
    if(!s.h7Navigation) OutlinedButton({vm.mapping("retry_export")},enabled=s.canMapping("retry_export"),modifier=Modifier.fillMaxWidth()){Text("重试快照导出")}
    Action("卸载当前地图／返回待机",s.canMapping("unload")){vm.mapping("unload")}
    Action("删除所选地图",s.canMapping("delete"),true,onClick=vm::requestMapDeletion)
    s.mapDeleteBlockReason?.let {Text(it,style=MaterialTheme.typography.bodySmall,color=Muted)}
    if("map_unload" !in s.capabilities) Text("卸载功能需要新版受管网关。",style=MaterialTheme.typography.bodySmall,color=Muted)
    Info("卸载会结束当前地图定位并清空地图、位姿与轨迹，保留地图文件。删除会移除机器人上的所选地图文件或指定快照。清洗运行、暂停或操作待确认时不能卸载或删除。")
    s.deleteTarget?.let {target ->
        AlertDialog(onDismissRequest=vm::dismissMapDeletion,title={Text("删除所选地图？")},
            text={Text(if(target.snapshotId.isEmpty()) "确认删除“${target.name}”及其机器人端地图文件？此操作无法在 App 中撤销。"
                else "确认删除“${target.name}”的待导出快照？\n快照 ${target.snapshotId}\n仅删除此快照，不删除同名已发布地图。")},
            confirmButton={TextButton(vm::confirmMapDeletion,enabled=s.canConfirmMapDeletion){Text("确认删除",color=Danger)}},
            dismissButton={TextButton(vm::dismissMapDeletion){Text("返回")}})
    }
}
@Composable private fun Settings(s:OperatorState,vm:OperatorViewModel) {
    var url by remember(s.robot) {mutableStateOf(vm.savedUrl)}
    var underUrl by remember(s.robot) {mutableStateOf(vm.savedUnderUrl)}
    val under by vm.underwater.collectAsStateWithLifecycle()
    Title("连接设置","平板与 Nano 接入同一局域网，两台连接分别管理")
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        RobotProfile.entries.forEach {robot ->
            FilterChip(s.robot==robot,{vm.selectRobot(robot)},label={Text(robot.label)})
        }
    }
    Text("水面机器人",fontWeight=FontWeight.SemiBold,color=Ink)
    OutlinedTextField(url,{url=it},label={Text("网关 WebSocket 地址")},modifier=Modifier.fillMaxWidth(),singleLine=true)
    Action("连接机器人"){vm.connect(url)}
    OutlinedButton(vm::disconnect,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text("断开连接 / 释放操作端")}
    HorizontalDivider()
    Text("水下机器人 · H7",fontWeight=FontWeight.SemiBold,color=Ink)
    Text(under.connection,style=MaterialTheme.typography.bodySmall,color=Muted)
    OutlinedTextField(underUrl,{underUrl=it},label={Text("水下 WebSocket 地址")},modifier=Modifier.fillMaxWidth(),singleLine=true)
    OutlinedButton({underUrl=runCatching {underwaterUrl(url)}.getOrDefault(underUrl)},modifier=Modifier.fillMaxWidth()) {Text("使用水面主机 · 端口 8766")}
    Action("连接水下机器人"){vm.connectUnderwater(underUrl)}
    OutlinedButton(vm::disconnectUnderwater,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text("断开水下连接")}
    HorizontalDivider()
    OutlinedButton({vm.connect(url,true)},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text("进入模拟模式 · 不连接硬件")}
    Info("两台可单独连接；水面清洗任务、地图和控制权不限制水下操作。自动任务与手动驾驶页可操作水下，手动页可同时操作两台。\n离页、失焦或中断后需重新操作。断线不会主动取消水面自动任务，退出不会结束机器人端建图。")
    Info("网络 RTT 为平板与 Nano 的往返延迟，两条连接独立测量。绿：<100 ms；黄：100–<250 ms；红：≥250 ms、未回复、读数过期或未连接。\n每 500 ms 探测一次；含网络、套接字排队与两端调度，不是单程延迟、遥测年龄或串口延迟。颜色仅作提示，控制是否可用仍以机器人状态为准。")
    Text("当前版本 ${BuildConfig.VERSION_NAME} · f1-operator-v1\n主要适配 11.5 英寸横屏，同时支持竖屏与分屏。\n当前版本面向可信局域网现有 ws:// 网关。",color=Muted)
}
@Composable private fun Footer(s:OperatorState) {
    Column(Modifier.fillMaxWidth().background(Color(0xFFE6EEF1)).padding(horizontal=16.dp,vertical=6.dp)) {
        val distance=s.wallDistance
        val notice=s.mappingNotice
        if(notice!=null) Text(notice.text,style=MaterialTheme.typography.labelMedium,
            color=if(notice.warning) Danger else Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
        else if(s.h7Navigation) Text("水面实际轨迹 ${s.h7ActualTrack.sumOf {it.size}} 点",style=MaterialTheme.typography.labelMedium,color=Ink)
        else if(s.taskKind==AREA_PATROL) Text("巡游实际轨迹 ${s.task.obj("actual_track").long("point_count")} 点",style=MaterialTheme.typography.labelMedium,color=Ink)
        else Text("船体中心距左墙：${distance?.let {"%.3f m".format(it)} ?: "无有效观测"}  ·  "+
            if(s.task.obj("actual_track").flag("truncated")) "历史轨迹已截断" else "历史轨迹 ${s.task.obj("actual_track").long("point_count")} 点",
            style=MaterialTheme.typography.labelMedium,color=Ink)
        Text(s.message,maxLines=2,style=MaterialTheme.typography.bodySmall,color=Muted)
    }
}
