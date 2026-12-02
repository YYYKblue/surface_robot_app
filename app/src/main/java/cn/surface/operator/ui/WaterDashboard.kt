package cn.surface.operator.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.surface.operator.core.OperatorState
import cn.surface.operator.core.WaterProbe
import cn.surface.operator.core.WaterReading
import cn.surface.operator.core.WaterStatus
import cn.surface.operator.core.decimal
import cn.surface.operator.core.waterSnapshot
import kotlin.math.cos
import kotlin.math.sin

private val DashboardBackground=Color(0xFFEDF3F5)
private val PanelBorder=Color(0xFFD8E5EA)
private val GaugeBase=Color(0xFF294C5B)
private val GaugeText=Color(0xFFB4CDD6)
private val GaugeMint=Color(0xFF65E4CC)
private val Valid=Color(0xFF087357)
private val Waiting=Color(0xFF536776)
private val Attention=Color(0xFF8A5417)
private val Fault=Color(0xFF9B3838)
private val cardShape=RoundedCornerShape(20.dp)

@Composable internal fun WaterDashboard(state:OperatorState,modifier:Modifier=Modifier) {
    val readings=remember(state.fresh,state.telemetry["water_quality"]) {state.waterSnapshot()}
    Surface(modifier,color=DashboardBackground,shape=cardShape) {
        BoxWithConstraints {
            val split=maxWidth>=760.dp
            val padding=if(split) 24.dp else 14.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
                verticalArrangement=Arrangement.spacedBy(16.dp)) {
                val heading:@Composable ()->Unit = {
                    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("水质监测",color=Ink,fontWeight=FontWeight.Bold,fontSize=32.sp,lineHeight=38.sp)
                        Text("Water Quality",color=Teal,fontWeight=FontWeight.SemiBold,fontSize=22.sp)
                        Text("机器人 A / Robot A · RS-485",color=Muted,fontSize=13.sp,modifier=Modifier.padding(top=4.dp))
                    }
                }
                if(split) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                        heading()
                        ProbeOverview(state,readings,Modifier.width(278.dp))
                    }
                } else {
                    heading()
                    ProbeOverview(state,readings,Modifier.fillMaxWidth())
                }

                if(split) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                        PhCard(readings.first(),Modifier.weight(.88f).heightIn(min=392.dp),compact=false)
                        Column(Modifier.weight(1.18f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                            readings.drop(1).forEach {ProbeCard(it)}
                        }
                    }
                } else {
                    PhCard(readings.first(),Modifier.fillMaxWidth(),compact=true)
                    readings.drop(1).forEach {ProbeCard(it)}
                }
            }
        }
    }
}

@Composable private fun ProbeOverview(state:OperatorState,readings:List<WaterReading>,modifier:Modifier=Modifier) {
    val (connection,color)=when {
        state.demo && state.fresh -> "模拟数据 / Simulation" to Teal
        state.fresh -> "网关在线 / Gateway online" to Valid
        state.connected -> "遥测过期 / Telemetry stale" to Attention
        else -> "未连接 / Disconnected" to Waiting
    }
    Surface(modifier,shape=RoundedCornerShape(16.dp),color=Color.White,border=BorderStroke(1.dp,PanelBorder)) {
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(18.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text("有效读数 / Valid readings",color=Ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).background(color,CircleShape))
                    Text(connection,color=color,fontSize=12.sp,lineHeight=16.sp)
                }
            }
            Column(verticalArrangement=Arrangement.spacedBy(4.dp),horizontalAlignment=Alignment.End) {
                val valid=readings.count {it.status==WaterStatus.VALID}
                Text("$valid / ${readings.size}",fontSize=23.sp,lineHeight=25.sp,fontWeight=FontWeight.Bold,color=Ink,
                    style=TextStyle(fontFeatureSettings="tnum"),modifier=Modifier.testTag("water-valid-count"))
                Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                    readings.forEach {reading ->
                        val segmentColor=if(reading.status in setOf(WaterStatus.WAITING,WaterStatus.NO_TELEMETRY))
                            PanelBorder else statusColor(reading.status)
                        Box(Modifier.size(12.dp,3.dp).background(segmentColor,RoundedCornerShape(2.dp)))
                    }
                }
            }
        }
    }
}

@Composable private fun PhCard(reading:WaterReading,modifier:Modifier=Modifier,compact:Boolean) {
    val textColor=Color(0xFFE4F3F5)
    Column(modifier.background(Brush.linearGradient(listOf(Color(0xFF103646),Color(0xFF122936))),cardShape)
        .border(1.dp,Color(0xFF214857),cardShape).padding(20.dp).testTag("water-ph"),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        ProbeHeading(reading,dark=true)
        Box(Modifier.fillMaxWidth().height(if(compact) 218.dp else 230.dp),contentAlignment=Alignment.Center) {
            PhGauge(reading.value)
            Box(Modifier.fillMaxWidth(.62f),contentAlignment=Alignment.Center) {
                ProbeValue(reading,if(reading.value==null) GaugeText else GaugeMint,large=true)
            }
        }
        if(reading.value?.let {it !in 0.0..14.0}==true) {
            Text("超出仪表刻度 / Outside dial scale",color=GaugeText,fontSize=12.sp)
        }
        if(reading.temperature!=null || reading.salinity!=null || reading.tds!=null) {
            HorizontalDivider(color=GaugeBase)
            AuxiliaryReadings(reading,textColor,GaugeText,GaugeBase)
        }
        GatewayDetail(reading,GaugeText)
    }
}

@Composable private fun PhGauge(value:Double?) {
    val measurer=rememberTextMeasurer()
    val scale=remember(measurer) {
        listOf("0","7","14").map {measurer.measure(it,TextStyle(color=GaugeText,fontSize=12.sp,fontFeatureSettings="tnum"))}
    }
    Canvas(Modifier.fillMaxSize()) {
        val start=145f
        val sweep=250f
        val center=Offset(size.width/2,size.height*.55f)
        val radius=minOf(size.width/2-30.dp.toPx(),size.height*.39f)
        if(radius<=18.dp.toPx()) return@Canvas
        val trackRadius=radius-9.dp.toPx()
        val topLeft=center-Offset(trackRadius,trackRadius)
        val arcSize=Size(trackRadius*2,trackRadius*2)
        val stroke=Stroke(width=8.dp.toPx(),cap=StrokeCap.Round)
        fun point(angle:Float,distance:Float):Offset {
            val radians=Math.toRadians(angle.toDouble())
            return center+Offset(cos(radians).toFloat()*distance,sin(radians).toFloat()*distance)
        }
        drawArc(GaugeBase,start,sweep,false,topLeft,arcSize,style=stroke)
        val fraction=value?.takeIf {it in 0.0..14.0}?.div(14.0)?.toFloat()
        if(fraction!=null) {
            if(fraction>0f) drawArc(GaugeMint,start,sweep*fraction,false,topLeft,arcSize,style=stroke)
            val tip=point(start+sweep*fraction,trackRadius)
            drawCircle(Color(0xFF123343),7.dp.toPx(),tip)
            drawCircle(GaugeMint,4.dp.toPx(),tip)
        }
        for(index in 0..28) {
            val angle=start+sweep*index/28
            val major=index%14==0
            drawLine(if(major) GaugeText else GaugeBase.copy(alpha=.95f),point(angle,radius),
                point(angle,radius+(if(major) 8.dp else 4.dp).toPx()),if(major) 1.5.dp.toPx() else 1.dp.toPx())
            if(major) {
                val label=scale[index/14]
                val position=point(angle,radius+20.dp.toPx())
                drawText(label,topLeft=position-Offset(label.size.width/2f,label.size.height/2f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ProbeCard(reading:WaterReading) {
    Surface(Modifier.fillMaxWidth().testTag("water-${reading.probe.key}"),shape=cardShape,color=Color.White,
        border=BorderStroke(1.dp,PanelBorder)) {
        Column(Modifier.padding(horizontal=16.dp,vertical=13.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            ProbeHeading(reading)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp),
                itemVerticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.widthIn(min=108.dp,max=400.dp)) {ProbeValue(reading,Ink)}
                AuxiliaryReadings(reading,Ink,Muted,PanelBorder)
            }
            GatewayDetail(reading,Muted)
        }
    }
}

@Composable private fun ProbeHeading(reading:WaterReading,dark:Boolean=false) {
    val foreground=if(dark) Color(0xFFF1FAFB) else Ink
    val caption=if(dark) GaugeText else Muted
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
        ProbeIcon(reading.probe,dark)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(reading.probe.chinese,color=foreground,fontSize=18.sp,fontWeight=FontWeight.Bold,lineHeight=23.sp)
            Text(reading.probe.english,color=caption,fontSize=13.sp,lineHeight=16.sp)
        }
        val status=reading.status
        val color=if(dark) when(statusColor(status)) {
            Valid -> GaugeMint
            Attention -> Color(0xFFFFD493)
            Fault -> Color(0xFFFFB2AD)
            else -> GaugeText
        } else statusColor(status)
        val tint=if(dark) color.copy(alpha=.13f) else color.copy(alpha=.085f)
        Row(Modifier.widthIn(max=138.dp).background(tint,RoundedCornerShape(10.dp)).padding(horizontal=8.dp,vertical=5.dp),
            horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(5.dp).background(color,CircleShape))
            Column {
                Text(status.chinese,color=color,fontSize=11.sp,fontWeight=FontWeight.SemiBold,lineHeight=14.sp)
                Text(status.english,color=color,fontSize=10.sp,lineHeight=13.sp)
            }
        }
    }
}

@Composable private fun ProbeValue(reading:WaterReading,color:Color,large:Boolean=false) {
    val value=reading.value?.decimal(reading.probe.digits)
    val display=buildAnnotatedString {
        append(value ?: "—")
        if(reading.probe.unit.isNotEmpty()) {
            withStyle(SpanStyle(color=Muted,fontSize=14.sp,fontWeight=FontWeight.Medium)) {
                append("  ${reading.probe.unit}")
            }
        }
    }
    BasicText(display,style=TextStyle(color=color,fontWeight=FontWeight.Bold,fontFeatureSettings="tnum",
        letterSpacing=if(large) (-2).sp else (-.6).sp),maxLines=1,overflow=TextOverflow.Ellipsis,
        autoSize=TextAutoSize.StepBased(minFontSize=20.sp,maxFontSize=if(large) 70.sp else 36.sp),
        modifier=Modifier.testTag("water-value-${reading.probe.key}"))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AuxiliaryReadings(reading:WaterReading,foreground:Color,caption:Color,divider:Color) {
    val measurements=listOfNotNull(
        reading.temperature?.let { "水温 / Temperature" to "${it.decimal(1)} °C" },
        reading.salinity?.let { "盐度 / Salinity" to "${it.decimal(0)} ppm" },
        reading.tds?.let { "总溶解固体 / TDS" to "${it.decimal(0)} ppm" }
    )
    if(measurements.isEmpty()) return
    FlowRow(horizontalArrangement=Arrangement.spacedBy(14.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
        measurements.forEach {(label,value) ->
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(2.dp,27.dp).background(divider,RoundedCornerShape(1.dp)))
                Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text(label,color=caption,fontSize=11.sp,lineHeight=14.sp)
                    Text(value,color=foreground,fontWeight=FontWeight.SemiBold,fontSize=15.sp,lineHeight=18.sp,
                        style=TextStyle(fontFeatureSettings="tnum"))
                }
            }
        }
    }
}

@Composable private fun GatewayDetail(reading:WaterReading,color:Color) {
    if(reading.gatewayDetail.isNotBlank()) {
        Text("网关详情 / Gateway detail · ${reading.gatewayDetail}",color=color,fontSize=11.sp,lineHeight=15.sp,
            maxLines=3,overflow=TextOverflow.Ellipsis)
    }
}

@Composable private fun ProbeIcon(probe:WaterProbe,dark:Boolean) {
    val (ink,back)=when(probe) {
        WaterProbe.PH -> GaugeMint to Color(0xFF1D4A55)
        WaterProbe.EC -> Color(0xFF147F8E) to Color(0xFFE4F4F7)
        WaterProbe.CHLORINE -> Color(0xFF326DA2) to Color(0xFFE8F1FC)
        WaterProbe.TURBIDITY -> Color(0xFF4F6C84) to Color(0xFFEAF0F6)
    }
    Box(Modifier.size(if(dark) 44.dp else 40.dp).background(back,RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(22.dp)) {
            val path=Path()
            val stroke=Stroke(1.6.dp.toPx(),cap=StrokeCap.Round)
            val width=size.width
            val height=size.height
            when(probe) {
                WaterProbe.PH -> {
                    drawArc(ink,147f,245f,false,Offset(width*.13f,height*.13f),Size(width*.74f,height*.74f),style=stroke)
                    drawLine(ink,center,Offset(width*.70f,height*.31f),stroke.width,StrokeCap.Round)
                    drawCircle(ink,stroke.width,center)
                }
                WaterProbe.EC -> {
                    path.moveTo(width*.56f,height*.08f)
                    path.lineTo(width*.22f,height*.56f)
                    path.lineTo(width*.47f,height*.56f)
                    path.lineTo(width*.45f,height*.92f)
                    path.lineTo(width*.78f,height*.43f)
                    path.lineTo(width*.54f,height*.43f)
                    path.close()
                    drawPath(path,ink,style=stroke)
                }
                WaterProbe.CHLORINE -> {
                    path.moveTo(width*.5f,height*.08f)
                    path.cubicTo(width*.67f,height*.31f,width*.83f,height*.48f,width*.83f,height*.65f)
                    path.cubicTo(width*.83f,height*1.01f,width*.17f,height*1.01f,width*.17f,height*.65f)
                    path.cubicTo(width*.17f,height*.48f,width*.33f,height*.31f,width*.5f,height*.08f)
                    drawPath(path,ink,style=stroke)
                }
                WaterProbe.TURBIDITY -> {
                    for(y in listOf(.27f,.51f,.75f)) {
                        drawCircle(ink,1.15.dp.toPx(),Offset(width*.18f,height*y))
                        drawLine(ink,Offset(width*.35f,height*y),Offset(width*.83f,height*y),stroke.width,StrokeCap.Round)
                    }
                }
            }
        }
    }
}

private fun statusColor(status:WaterStatus)=when(status) {
    WaterStatus.VALID -> Valid
    WaterStatus.WAITING,WaterStatus.NO_TELEMETRY -> Waiting
    WaterStatus.OFFLINE,WaterStatus.CONFIG_ERROR,WaterStatus.PROTOCOL_ERROR -> Fault
    WaterStatus.STALE,WaterStatus.UNCONFIGURED,WaterStatus.CELL_CONSTANT,WaterStatus.RANGE -> Attention
}
