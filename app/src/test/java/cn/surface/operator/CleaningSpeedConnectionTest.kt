package cn.surface.operator

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import cn.surface.operator.core.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w1280dp-h800dp-land-xhdpi")
class CleaningSpeedConnectionTest {
    private class Session(val initial:OperatorState=cleaningState()):AutoCloseable {
        val server=MockWebServer()
        val socket=AtomicReference<WebSocket>()
        val commands=CopyOnWriteArrayList<JsonObject>()
        var telemetry=initial.telemetry
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val vm=ViewModelProvider(controller.get())[OperatorViewModel::class.java]
        init {
            fun response()=MockResponse().withWebSocketUpgrade(object:WebSocketListener() {
                override fun onMessage(webSocket:WebSocket,text:String) {
                    val p=wireJson.parseToJsonElement(text).jsonObject
                    if(p.str("op")=="hello") {
                        socket.set(webSocket)
                        webSocket.send(packet("type" to "hello","protocol" to "f1-operator-v1","client_id" to "me","session_id" to "gateway-a",
                            "capabilities" to JsonArray(initial.capabilities.map(::JsonPrimitive))).toString())
                    } else commands.add(p)
                }
            })
            repeat(3) {server.enqueue(response())};server.start()
            vm.connect(server.url("/").toString().replace("http:","ws:"))
        }
        fun pump() {
            socket.get()?.send(JsonObject(telemetry+packet("type" to "telemetry")).toString())
            Thread.sleep(15);shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        }
        fun until(description:String,condition:()->Boolean) {
            repeat(150) {pump();if(condition()) return};fail("Timed out: $description")
        }
        fun reply(request:JsonObject,success:Boolean,pending:Boolean=false) {
            socket.get().send(packet("type" to "reply","op" to "task","action" to request.str("action"),"task_type" to request.str("task_type"),
                "request_id" to request.str("request_id"),"success" to success,"pending" to pending,"message" to "speed test reply").toString())
        }
        fun speeds()=commands.filter {it.str("action")=="set_cleaning_speed"}
        fun reconnect() {
            val old=socket.get();old.close(1000,"test reconnect")
            until("fresh reconnect") {socket.get()!==old && vm.state.value.fresh}
        }
        override fun close() {vm.disconnect();controller.pause().stop().destroy();server.shutdown()}
    }

    @Test fun bothConfirmationOrdersRequireExactRawIntegerReadbackAndFinalReply() {
        Session().use {s ->
            val vm=s.vm
            s.until("ready") {vm.state.value.canSetCleaningSpeed}
            for(v in listOf(1,25,75)) vm.previewCleaningSpeed(v)
            assertEquals(75,vm.state.value.cleaningSpeedDraft);assertEquals(0,vm.state.value.cleaningSpeed)
            vm.task("start");assertTrue(s.commands.isEmpty())
            vm.setCleaningSpeed(75);vm.setCleaningSpeed(99);vm.task("start")
            s.until("one speed request") {s.speeds().size==1}
            assertNull(vm.state.value.cleaningSpeedDraft)
            val first=s.speeds().single()
            assertEquals(JsonPrimitive(75),first["value"]);assertEquals("rectangle",first.str("task_type"))
            assertFalse(first.containsKey("enabled"));assertTrue(first.str("request_id").isNotBlank())
            s.reply(first,true)
            s.until("reply recorded") {vm.state.value.cleaningSpeedPending?.settingReplyReceived==true}
            assertFalse(vm.state.value.canStart);assertEquals(0,vm.state.value.cleaningSpeed)
            s.telemetry=cleaningState(value=74).telemetry
            s.until("mismatched readback") {vm.state.value.cleaningSpeed==74}
            assertEquals(1,vm.state.value.pending.size)
            s.telemetry=cleaningState(value=75).telemetry
            s.until("reply then readback confirmed") {vm.state.value.pending.isEmpty() && vm.state.value.cleaningSpeed==75}
            vm.setCleaningSpeed(75);repeat(3) {s.pump()};assertEquals(1,s.speeds().size)

            vm.setCleaningSpeed(1)
            s.until("second request") {s.speeds().size==2}
            val second=s.speeds().last()
            assertEquals(JsonPrimitive(1),second["value"]);assertNotEquals(first.str("request_id"),second.str("request_id"))
            s.telemetry=cleaningState(value=1).telemetry
            s.until("readback before reply") {vm.state.value.cleaningSpeed==1}
            assertEquals(1,vm.state.value.pending.size);assertFalse(vm.state.value.canStart)
            s.reply(second,true)
            s.until("readback then reply confirmed") {vm.state.value.pending.isEmpty() && vm.state.value.canStart}
            val capture=File("build/reports/contracts/cleaning-speed-wire.json")
            capture.parentFile?.mkdirs();capture.writeText(JsonArray(s.speeds()).toString())
        }
    }

    @Test fun patrolSpacingAcrossWebSocketWaitsForMatchingReadbackAndNeverReplays() {
        Session(patrolState()).use {s ->
            val vm=s.vm
            s.until("patrol capability") {vm.state.value.canSelectTask}
            vm.taskKind(AREA_PATROL)
            vm.editLaneSpacing("0.35")
            vm.task("start")
            vm.applyLaneSpacing()
            s.until("spacing on the wire") {s.commands.isNotEmpty()}
            val setting=s.commands.single()
            assertEquals("set_lane_spacing",setting.str("action"))
            assertEquals(JsonPrimitive(.35),setting["spacing_m"])
            assertEquals(AREA_PATROL,setting.str("task_type"))
            s.reply(setting,true)
            s.until("spacing reply") {vm.state.value.pending[setting.str("request_id")]?.settingReplyReceived==true}
            assertFalse(vm.state.value.canStart)
            s.telemetry=patrolState(spacing=.35).telemetry
            s.until("matching readback") {vm.state.value.canStart}
            vm.task("start")
            s.until("start") {s.commands.size==2}
            s.telemetry=patrolState(phase="PATROLLING",spacing=.35,run="patrol-1").telemetry
            s.until("active patrol") {vm.state.value.canTaskAction("pause")}
            vm.task("pause")
            s.until("pause") {s.commands.size==3}
            s.telemetry=patrolState(phase="PAUSED",spacing=.35,run="patrol-1").telemetry
            s.until("paused") {vm.state.value.canResumeTask}
            vm.task("resume")
            s.until("resume") {s.commands.size==4}
            assertEquals("patrol-1",s.commands.last().str("run_id"))
            s.reply(s.commands.last(),true)
            s.telemetry=patrolState(phase="PATROLLING",spacing=.35,run="patrol-1").telemetry
            s.until("can cancel") {vm.state.value.pending.isEmpty() && vm.state.value.canTaskAction("cancel")}
            vm.task("cancel")
            s.until("cancel") {s.commands.size==5}
            s.reconnect()
            assertEquals(listOf("set_lane_spacing","start","pause","resume","cancel"),s.commands.map {it.str("action")})
            val capture=File("build/reports/contracts/patrol-wire.json")
            capture.parentFile?.mkdirs();capture.writeText(JsonArray(s.commands).toString())
        }
    }

    @Test fun rejectionTimeoutReconnectAndChangedMapNeverReplayOrFalselyConfirm() {
        Session().use {s ->
            val vm=s.vm
            s.until("ready") {vm.state.value.canSetCleaningSpeed}
            vm.setCleaningSpeed(-1);vm.setCleaningSpeed(101);repeat(2) {s.pump()};assertTrue(s.speeds().isEmpty())
            vm.setCleaningSpeed(25);s.until("first request") {s.speeds().size==1}
            s.reply(s.speeds().last(),false)
            s.until("rejected") {vm.state.value.canSetCleaningSpeed}
            assertEquals(0,vm.state.value.cleaningSpeed)
            vm.setCleaningSpeed(100);s.until("second request") {s.speeds().size==2}
            val second=s.speeds().last()
            s.reply(second,false,pending=true)
            s.telemetry=cleaningState(value=100).telemetry
            s.until("same value is not an ack") {vm.state.value.cleaningSpeed==100}
            assertEquals(1,vm.state.value.pending.size)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
            s.until("fresh timed out") {vm.state.value.fresh}
            assertTrue(vm.state.value.cleaningSpeedStatus.contains("结果待确认"))
            s.reconnect();assertEquals(2,s.speeds().size);assertEquals(1,vm.state.value.pending.size)
            s.telemetry=JsonObject(s.telemetry+packet("runtime" to packet("session_id" to "runtime-b")))
            s.until("changed runtime") {vm.state.value.runtime.str("session_id")=="runtime-b"}
            s.reply(second,true)
            s.until("ack retained on changed runtime") {vm.state.value.cleaningSpeedPending?.settingReplyReceived==true}
            repeat(3) {s.pump()};assertEquals(1,vm.state.value.pending.size);assertFalse(vm.state.value.canStart)
            vm.clearUncertain();assertTrue(vm.state.value.pending.isEmpty());assertEquals(2,s.speeds().size)
        }
    }

    @Test fun draftsAreCanceledByLifecycleTaskSelectionAndExpiredAuthorityWithoutSubmission() {
        Session().use {s ->
            val vm=s.vm
            val both=packet("tasks" to packet("rectangle" to cleaningState().task,"l" to cleaningState("l",25).task))
            s.telemetry=JsonObject(s.telemetry+both)
            s.until("ready") {vm.state.value.canSetCleaningSpeed}
            fun draft() {vm.previewCleaningSpeed(75);assertEquals(75,vm.state.value.cleaningSpeedDraft)}
            draft();vm.focusLost();assertNull(vm.state.value.cleaningSpeedDraft)
            draft();vm.page(Page.MANUAL);assertNull(vm.state.value.cleaningSpeedDraft);vm.page(Page.TASK)
            draft();vm.foreground(false);assertNull(vm.state.value.cleaningSpeedDraft);vm.foreground(true)
            draft();vm.taskKind("l");assertNull(vm.state.value.cleaningSpeedDraft);assertEquals(25,vm.state.value.cleaningSpeed)
            draft();vm.cancelCleaningSpeedEdit();assertNull(vm.state.value.cleaningSpeedDraft)
            draft();s.telemetry=JsonObject(s.telemetry+packet("active_client" to "other"))
            s.until("authority revoked") {vm.state.value.cleaningSpeedDraft==null && !vm.state.value.operator}
            s.telemetry=JsonObject(s.telemetry+packet("active_client" to "me"));s.until("authority restored") {vm.state.value.canSetCleaningSpeed}
            assertNull(vm.state.value.cleaningSpeedDraft)
            draft();shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));assertNull(vm.state.value.cleaningSpeedDraft)
            vm.setCleaningSpeed(75);assertTrue(s.speeds().isEmpty())
            s.until("fresh again") {vm.state.value.canSetCleaningSpeed};draft();s.reconnect()
            assertNull(vm.state.value.cleaningSpeedDraft);assertTrue(s.speeds().isEmpty())
        }
    }
}
