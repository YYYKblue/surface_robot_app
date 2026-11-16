package cn.surface.operator.core

import kotlinx.serialization.json.*

const val CLEANING_SPEED_CAPABILITY="cleaning_speed_v1"

private fun JsonObject.strictInt(key:String):Int? =
    (this[key] as? JsonPrimitive)?.takeUnless {it.isString}?.intOrNull
private fun JsonObject.strictFlag(key:String):Boolean? =
    (this[key] as? JsonPrimitive)?.takeUnless {it.isString}?.booleanOrNull

/** These three controller fields are one contract; malformed or contradictory values stay unknown. */
internal fun JsonObject.validCleaningSpeed():Int? {
    val speed=strictInt("cleaning_speed")?.takeIf {it in 0..100} ?: return null
    if(strictInt("forward_boost_percent")!=(speed+1)/2 || strictFlag("forward_boost_enabled")!=(speed>0)) return null
    return speed
}

val OperatorState.cleaningSpeedSupported get()=CLEANING_SPEED_CAPABILITY in capabilities
val OperatorState.cleaningSpeed:Int? get()=
    if(cleaningSpeedSupported && fresh && task.strictFlag("fresh")==true && matchingTaskMap &&
        task.str("task_type")==taskKind) task.validCleaningSpeed() else null
val OperatorState.cleaningSpeedOutput:Int? get()=cleaningSpeed?.let {(it+1)/2}
val OperatorState.cleaningSpeedPending get()=pending.values.firstOrNull {
    it.command.str("op")=="task" && it.action=="set_cleaning_speed" && it.command.str("task_type")==taskKind
}
val OperatorState.canSetCleaningSpeed get()=operator && foreground && !exportingLogs && page==Page.TASK && taskSupported &&
    cleaningSpeed!=null && !busy && pending.isEmpty() && !picking && preview==null &&
    task.str("phase") in setOf("IDLE","CANCELLED","STOPPED","COMPLETE") &&
    task.strictFlag("forward_boost_editable")==true && task.strictFlag("can_set_cleaning_speed")==true

/** Resolve only a successful final reply AND a matching post-request readback from the same controller/map. */
internal fun OperatorState.resolveCleaningSpeedPending():OperatorState {
    if(!fresh || !cleaningSpeedSupported || !mapMatchesRuntime) return this
    val remaining=pending.filterValues {request ->
        if(request.action!="set_cleaning_speed" || request.command.str("op")!="task" || !request.speedReplyReceived) true
        else {
            val kind=request.command.str("task_type")
            val confirmed=telemetry.obj("tasks").obj(kind)
            val expected=request.command.strictInt("value")
            val matches=expected!=null && expected in 0..100 && receivedAt>request.sentAt && confirmed.strictFlag("fresh")==true &&
                confirmed.str("task_type")==kind && request.speedMap.isNotEmpty() &&
                confirmed.str("map_id")==request.speedMap && localization.str("map_id")==request.speedMap &&
                runtime.str("session_id")==request.speedRuntimeSession && stream.gatewaySession==request.speedGatewaySession &&
                confirmed.validCleaningSpeed()==request.command.strictInt("value")
            !matches
        }
    }
    return if(remaining.size==pending.size) this else copy(pending=remaining)
}

val OperatorState.cleaningSpeedStatus:String get() {
    cleaningSpeedPending?.let {
        return if(now-it.sentAt>=5000) "清洗速度设置结果待确认；不会自动重发，请核对机器人状态。"
            else if(it.speedReplyReceived) "设置已回复，等待机器人回读确认。"
            else "清洗速度设置尚未确认，等待机器人回复和回读。"
    }
    if(!cleaningSpeedSupported) return "清洗速度设置需要新版 Nano 网关和清洗控制器。"
    val speed=cleaningSpeed ?: return "清洗速度状态未确认，不能修改。"
    cleaningSpeedDraft?.let {return "准备设置 $it / 100；结束编辑后提交。"}
    if(speed==0) return "前进辅助已关闭，沿墙前进依靠滚刷。"
    if(taskPaused && taskResumeSupported) return "暂停期间无任务输出；继续后沿用此设置。"
    if(task.strictFlag("forward_boost_active")==true) return when {
        demo->"模拟：${cleaningSpeedOutput} 挡前进辅助指令有效，不驱动硬件。"
        task.strictFlag("output_enabled")==true->"${cleaningSpeedOutput} 挡前进辅助指令有效，不代表实测速度或推力。"
        else->"预览／输出未确认：${cleaningSpeedOutput} 挡前进辅助指令有效，不代表硬件已输出。"
    }
    return when(val reason=task.str("forward_boost_reason")) {
        "inactive_task"->"等待开始下一次任务。"
        "endpoint_cutoff"->"已进入近端区；本墙段不再提速，仍可纠偏。"
        "heading_correction"->"航向纠偏中，前进辅助关闭。"
        "waiting_follow"->"等待稳定沿墙条件。"
        "active"->"前进辅助有效状态尚未确认。"
        ""->"等待前进辅助运行状态。"
        else->"机器人前进辅助状态：$reason"
    }
}
