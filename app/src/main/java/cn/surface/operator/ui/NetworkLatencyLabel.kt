package cn.surface.operator.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.surface.operator.core.*

@Composable internal fun NetworkLatencyLabel(value:LatencySnapshot,name:String,modifier:Modifier=Modifier) {
    val color=when(value.level) {
        LatencyLevel.HEALTHY->Color(0xFF16803C)
        LatencyLevel.ACCEPTABLE,LatencyLevel.WAITING->Color(0xFFA66B00)
        LatencyLevel.MOCK->Color(0xFF687C8C)
        else->Color(0xFFC62828)
    }
    Surface(color=Color(0xFFF7F9FA),shape=RoundedCornerShape(6.dp),
        modifier=modifier.testTag("latency-$name").semantics {stateDescription=value.level.name}) {
        Text("$name${value.text}",Modifier.padding(horizontal=7.dp,vertical=3.dp),color=color,
            style=MaterialTheme.typography.bodySmall,fontWeight=FontWeight.SemiBold)
    }
}
