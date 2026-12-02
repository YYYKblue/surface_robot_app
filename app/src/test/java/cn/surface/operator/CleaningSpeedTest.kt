package cn.surface.operator

import cn.surface.operator.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal fun cleaningState(kind:String="rectangle",value:Int=0,phase:String="IDLE",fields:JsonObject=EMPTY):OperatorState {
    val old=boostState(kind,enabled=value>0,phase=phase,fields=JsonObject(packet(
        "cleaning_speed" to value,"forward_boost_percent" to (value+1)/2,"can_set_cleaning_speed" to true)+fields))
    return old.copy(capabilities=old.capabilities+CLEANING_SPEED_CAPABILITY,
        telemetry=JsonObject(old.telemetry+packet("runtime" to packet("session_id" to "runtime-a"))),
        stream=StreamState(gatewaySession="gateway-a"))
}

class CleaningSpeedTest {
    @Test fun validatesAllIntegerValuesAndRejectsMalformedOrContradictoryReadback() {
        for(kind in listOf("rectangle","l")) for(value in 0..100) {
            val state=cleaningState(kind,value)
            assertEquals(value,state.cleaningSpeed)
            assertEquals((value+1)/2,state.cleaningSpeedOutput)
            assertTrue(state.canSetCleaningSpeed)
        }
        val invalid=listOf(JsonNull,JsonPrimitive("25"),JsonPrimitive(25.0),JsonPrimitive(true),JsonPrimitive(-1),JsonPrimitive(101))
        for(value in invalid) {
            val state=cleaningState(fields=packet("cleaning_speed" to value))
            assertNull("speed $value",state.cleaningSpeed);assertFalse(state.canSetCleaningSpeed)
        }
        for(fields in listOf(packet("forward_boost_percent" to 12),packet("forward_boost_percent" to "13"),
            packet("forward_boost_percent" to 13.0),packet("forward_boost_percent" to JsonNull),
            packet("forward_boost_enabled" to false),packet("forward_boost_enabled" to "true"),
            packet("forward_boost_enabled" to 1),packet("task_type" to "l"),packet("fresh" to "true"))) {
            assertNull(cleaningState(value=25,fields=fields).cleaningSpeed)
        }
        val old=boostState()
        assertNull(old.cleaningSpeed);assertFalse(old.canSetCleaningSpeed);assertTrue(old.canSetForwardBoost)
    }

    @Test fun gateRequiresIdlePermissionsAndDraftBlocksStartWithoutBlockingEditor() {
        val state=cleaningState()
        val draft=state.copy(cleaningSpeedDraft=75)
        assertTrue(draft.canSetCleaningSpeed);assertFalse(draft.canStart)
        for(phase in listOf("IDLE","CANCELLED","STOPPED","COMPLETE")) assertTrue(cleaningState(phase=phase).canSetCleaningSpeed)
        for(phase in listOf("PAUSED","FOLLOW","ACQUIRING","CORRECT_HEADING","UNKNOWN")) assertFalse(cleaningState(phase=phase).canSetCleaningSpeed)
        val blocked=listOf(draft.copy(capabilities=draft.capabilities-CLEANING_SPEED_CAPABILITY),draft.copy(now=900),
            draft.copy(foreground=false),draft.copy(page=Page.MANUAL),draft.copy(clientId="other"),draft.copy(picking=true),
            draft.copy(exportingLogs=true),draft.copy(telemetry=JsonObject(draft.telemetry+packet("operation_pending" to true))),
            draft.copy(telemetry=JsonObject(draft.telemetry+packet("localization" to packet("map_id" to "different")))))
        for(s in blocked) {assertFalse(s.canSetCleaningSpeed);assertNull(StateReducer.tick(s,s.now).cleaningSpeedDraft)}
        for(field in listOf("forward_boost_editable","can_set_cleaning_speed"))
            for(value in listOf(JsonPrimitive(false),JsonPrimitive("true"),JsonNull))
                assertFalse(cleaningState(fields=packet(field to value)).canSetCleaningSpeed)
        assertNull(StateReducer.disconnected(draft,"lost").cleaningSpeedDraft)
        val mapChanged=JsonObject(draft.telemetry+packet("tasks" to packet("rectangle" to JsonObject(draft.task+packet("map_id" to "map-b"))),
            "localization" to packet("map_id" to "map-b")))
        assertNull(StateReducer.telemetry(draft,mapChanged,200).cleaningSpeedDraft)
        assertEquals(75,StateReducer.telemetry(draft,draft.telemetry,200).cleaningSpeedDraft)
    }

    @Test fun confirmationRequiresReplyPostRequestFreshReadbackAndSameMapSessions() {
        val state=cleaningState(value=75)
        val request=Pending("speed",packet("op" to "task","action" to "set_cleaning_speed","task_type" to "rectangle","value" to 75),
            sentAt=100,settingMap="map-a",settingRuntimeSession="runtime-a",settingGatewaySession="gateway-a")
        fun waiting(reply:Boolean)=state.copy(pending=mapOf(request.id to request.copy(settingReplyReceived=reply)))
        assertEquals(1,StateReducer.telemetry(waiting(false),state.telemetry,200).pending.size)
        assertEquals(1,waiting(true).resolveTaskSettingPending().pending.size) // Pre-request/equal-time status is not a readback.
        assertTrue(StateReducer.telemetry(waiting(true),state.telemetry,200).pending.isEmpty())
        val current=waiting(true).copy(receivedAt=200,now=200)
        assertTrue(current.resolveTaskSettingPending().pending.isEmpty()) // Readback may precede final reply.
        val wrongStates=listOf(current.copy(now=1000),current.copy(mapSession="runtime-b"),current.copy(stream=current.stream.copy(gatewaySession="gateway-b")),
            current.copy(telemetry=JsonObject(current.telemetry+packet("runtime" to packet("session_id" to "runtime-b")))),
            current.copy(telemetry=JsonObject(current.telemetry+packet("localization" to packet("map_id" to "map-b")))),
            current.copy(telemetry=JsonObject(current.telemetry+packet("tasks" to packet("rectangle" to JsonObject(current.task+packet("forward_boost_percent" to 37)))))))
        for(s in wrongStates) assertEquals(1,s.resolveTaskSettingPending().pending.size)
        assertEquals(1,StateReducer.disconnected(current,"lost").pending.size)
        assertTrue(current.copy(now=6000).cleaningSpeedStatus.contains("结果待确认"))
    }

    @Test fun statusDistinguishesDraftPreviewActiveAndPausedCommands() {
        assertTrue(cleaningState().cleaningSpeedStatus.contains("已关闭"))
        assertTrue(cleaningState(value=75).copy(cleaningSpeedDraft=100).cleaningSpeedStatus.contains("准备设置 100"))
        val active=cleaningState(value=75,phase="FOLLOW",fields=packet("forward_boost_active" to true,"output_enabled" to false))
        assertTrue(active.cleaningSpeedStatus.startsWith("预览"));assertTrue(active.cleaningSpeedStatus.contains("38 挡"))
        assertTrue(active.copy(demo=true).cleaningSpeedStatus.startsWith("模拟"))
        assertTrue(cleaningState(value=75,phase="PAUSED").copy(capabilities=active.capabilities+"task_resume").cleaningSpeedStatus.contains("暂停"))
    }
}
