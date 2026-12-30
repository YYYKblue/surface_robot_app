package cn.surface.operator.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.surface.operator.core.*

@Composable internal fun NewWaterMap(draft:WaterMappingDraft,enabled:Boolean,edit:(WaterMappingDraft)->Unit) =
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("新建地图环境",style=MaterialTheme.typography.titleSmall,color=Ink)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            WaterMode.entries.forEach {mode ->
                FilterChip(draft.mode==mode,{edit(draft.copy(mode=mode))},enabled=enabled,label={Text(mode.label)})
            }
        }
        if(draft.mode==WaterMode.INDOOR) {
            Text("室内依靠雷达匹配池壁，无需卫星信号。已有地图沿用保存时的环境。",color=Muted,style=MaterialTheme.typography.bodySmall)
            return@Column
        }
        Text("室外栅格（米）",style=MaterialTheme.typography.titleSmall,color=Ink)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            outdoorResolutions.forEach {value ->
                val selected=draft.resolution==value
                Surface(selected=selected,onClick={edit(draft.copy(resolution=value))},enabled=enabled,
                    modifier=Modifier.weight(1f),shape=RoundedCornerShape(8.dp),
                    color=if(selected) Teal else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor=if(selected) MaterialTheme.colorScheme.onPrimary else if(enabled) Ink else Muted) {
                    Box(Modifier.heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                        Text(value.decimal(2),style=MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        OutlinedTextField(draft.radiusText,{edit(draft.copy(radiusText=it))},label={Text("无回波推定半径（米）")},
            isError=!draft.valid,enabled=enabled,singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
            supportingText={Text("${draft.minimumRadius.decimal(2)}–30.00 m，至少一个栅格")},
            modifier=Modifier.fillMaxWidth())
        Text("靠岸开始，静置 3–5 秒后沿岸缓行。确认配准、固定解、连续航向和水域图写入后再驶入湖心。",color=Ink,style=MaterialTheme.typography.bodySmall)
        Text("无回波区域仅推定为空闲，仍可能存在障碍。",color=Danger,style=MaterialTheme.typography.bodySmall)
    }
