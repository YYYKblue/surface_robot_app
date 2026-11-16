package cn.surface.operator.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.surface.operator.core.*
import kotlin.math.roundToInt

@Composable internal fun CleaningSpeedPanel(
    s:OperatorState,
    onPreview:(Int)->Unit,
    onFinish:()->Unit,
    onChange:(Int)->Unit,
    onCancel:()->Unit
) {
    val currentCancel by rememberUpdatedState(onCancel)
    var cancelEpoch by remember {mutableIntStateOf(0)}
    val editSession=remember(s.taskKind,s.runtime.str("session_id"),s.localization.str("map_id"),
        s.stream.gatewaySession,s.canSetCleaningSpeed,cancelEpoch) {Any()}
    val activeSession by rememberUpdatedState(editSession)
    val interactions=remember(editSession) {
        val delegate=MutableInteractionSource()
        object:MutableInteractionSource {
            override val interactions=delegate.interactions
            override suspend fun emit(interaction:Interaction) {
                // Foundation emits Cancel before calling onDragStopped, which
                // Material Slider also treats as onValueChangeFinished. Clear
                // the draft synchronously; an asynchronous collector is too late.
                if(interaction is DragInteraction.Cancel && editSession===activeSession) currentCancel()
                delegate.emit(interaction)
            }
            override fun tryEmit(interaction:Interaction):Boolean {
                if(interaction is DragInteraction.Cancel && editSession===activeSession) currentCancel()
                return delegate.tryEmit(interaction)
            }
        }
    }
    val pending=s.cleaningSpeedPending
    val requested=pending?.command?.long("value")?.toInt()
    val value=s.cleaningSpeedDraft ?: requested ?: s.cleaningSpeed ?: 0
    val known=s.cleaningSpeed!=null || requested!=null || s.cleaningSpeedDraft!=null
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text("清洗速度 · 四电机沿墙辅助",style=MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick={onChange((value-1).coerceAtLeast(0))},
                enabled=s.canSetCleaningSpeed && value>0,
                modifier=Modifier.sizeIn(minWidth=56.dp,minHeight=48.dp).semantics {contentDescription="清洗速度减一"},
                contentPadding=PaddingValues(horizontal=8.dp)) {Text("−1")}
            Text(if(known) "$value / 100" else "状态未知",Modifier.weight(1f).testTag("cleaning-speed-value"),
                style=MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick={onChange((value+1).coerceAtMost(100))},
                enabled=s.canSetCleaningSpeed && value<100,
                modifier=Modifier.sizeIn(minWidth=56.dp,minHeight=48.dp).semantics {contentDescription="清洗速度加一"},
                contentPadding=PaddingValues(horizontal=8.dp)) {Text("+1")}
        }
        key(editSession) {
            Slider(value=value.toFloat(),onValueChange={
                if(editSession===activeSession) onPreview(it.roundToInt().coerceIn(0,100))
            },onValueChangeFinished={if(editSession===activeSession) onFinish()},
                enabled=s.canSetCleaningSpeed,valueRange=0f..100f,steps=99,interactionSource=interactions,
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("cleaning-speed-slider")
                    .semantics {contentDescription="清洗速度，零到一百，松手提交"})
        }
        Text(if(s.cleaningSpeed!=null) "已确认：${s.cleaningSpeed} / 100 · 对应辅助挡位：${s.cleaningSpeedOutput} 挡"
            else "已确认设置：未知",style=MaterialTheme.typography.bodySmall,color=Muted)
        if(pending!=null) Text("请求设置：$requested / 100，等待机器人确认。",
            style=MaterialTheme.typography.bodySmall,color=Muted)
        else if(s.cleaningSpeedDraft!=null) {
            Text("准备设置：$value / 100；松开滑条后提交。",style=MaterialTheme.typography.bodySmall,color=Muted)
            TextButton(onClick={onCancel();cancelEpoch++}) {Text("取消速度编辑")}
        }
        if(s.cleaningSpeedDraft==null || pending!=null)
            Text(s.cleaningSpeedStatus,style=MaterialTheme.typography.bodySmall,color=Muted)
        val error=s.task.str("cleaning_speed_setting_error")
        if(s.cleaningSpeedSupported && s.fresh && s.task.flag("fresh") && !s.canSetCleaningSpeed && error.isNotBlank())
            Text(error,style=MaterialTheme.typography.bodySmall,color=Muted)
        Text("任务开始前设置；运行和暂停时锁定。0 关闭辅助，1–100 由机器人映射为 1–50 挡；不是实测航速。纠偏优先，距墙端 80 cm 内（含边界）本墙段不再辅助；矩形补洗按实际结束位置提前撤销。",
            style=MaterialTheme.typography.bodySmall,color=Muted)
    }
}
