package cn.surface.operator.core

enum class WaterProbe(val key:String,val chinese:String,val english:String,val digits:Int,val unit:String) {
    PH("ph","酸碱度","pH",2,""),
    EC("ec","电导率","Conductivity",1,"μS/cm"),
    CHLORINE("chlorine","余氯","Residual chlorine",2,"mg/L"),
    TURBIDITY("turbidity","浊度","Turbidity",2,"NTU")
}

enum class WaterStatus(val chinese:String,val english:String) {
    VALID("读数有效","Valid"),
    WAITING("等待数据","Awaiting data"),
    NO_TELEMETRY("无实时遥测","No live telemetry"),
    OFFLINE("探头无应答","Probe offline"),
    STALE("采样过期","Sample expired"),
    UNCONFIGURED("待配置","Setup required"),
    CONFIG_ERROR("配置错误","Configuration error"),
    PROTOCOL_ERROR("通讯异常","Communication error"),
    CELL_CONSTANT("待确认电极常数","Cell constant required"),
    RANGE("待确认量程","Range required")
}

data class WaterReading(
    val probe:WaterProbe,
    val status:WaterStatus,
    val value:Double?=null,
    val temperature:Double?=null,
    val salinity:Double?=null,
    val tds:Double?=null,
    val gatewayDetail:String=""
)

fun OperatorState.waterSnapshot():List<WaterReading> {
    val readings=telemetry.obj("water_quality")
    return WaterProbe.entries.map {probe ->
        if(!fresh) return@map WaterReading(probe,WaterStatus.NO_TELEMETRY)
        val entry=readings.obj(probe.key)
        val code=entry.str("status")
        val value=entry.finiteNumber("value").takeIf {code=="ok"}
        val status=when(code) {
            "ok" -> if(value!=null) WaterStatus.VALID else WaterStatus.WAITING
            "range_required" -> if(probe==WaterProbe.EC) WaterStatus.CELL_CONSTANT else WaterStatus.RANGE
            "offline" -> WaterStatus.OFFLINE
            "unconfigured" -> WaterStatus.UNCONFIGURED
            "config_error" -> WaterStatus.CONFIG_ERROR
            "protocol_error" -> WaterStatus.PROTOCOL_ERROR
            "stale" -> WaterStatus.STALE
            else -> WaterStatus.WAITING
        }
        val hasAuxiliary=code in setOf("ok","range_required")
        WaterReading(probe,status,value,
            temperature=entry.finiteNumber("temperature_c").takeIf {hasAuxiliary},
            salinity=entry.finiteNumber("salinity_ppm").takeIf {hasAuxiliary},
            tds=entry.finiteNumber("tds_ppm").takeIf {hasAuxiliary},
            gatewayDetail=entry.str("detail"))
    }
}
