package cn.surface.operator

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import cn.surface.operator.core.*
import kotlinx.serialization.json.*
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w1280dp-h800dp-land-xhdpi")
class H7SyncTest {
    @Before @After fun clearConnectionPreferences() {
        RuntimeEnvironment.getApplication().getSharedPreferences("connection",0).edit().clear().commit()
    }

    private val points=wireJson.parseToJsonElement("[[0,0],[1,1],[2,0]]")
    private val grid=packet("frame_id" to "map","revision" to 1,"width" to 2,"height" to 2,"resolution" to 1,
        "origin" to packet("x" to 0,"y" to 0,"yaw" to 0),"data" to wireJson.parseToJsonElement("[0,0,0,0]"))
    private fun tracks(runtime:String,run:String="current",map:String="saved")=packet("type" to "tracks",
        "session_id" to "gateway","runtime_session_id" to runtime,"map_name" to map,"h7_track_kind" to "bow",
        "h7_track_run" to run,"survey" to JsonArray(listOf(points)),
        "h7_plans" to packet("bow" to packet("frame_id" to "map","map_name" to map,"points" to points)))

    @Test fun liveWebSocketCarriesH7CommandsAndGatesStartOnMatchingMapAndLocalization() {
        val capabilities=listOf("h7_navigation","h7_rs485","h7_task_plans_v1",CONTINUOUS_DRIVE_CAPABILITY,"mapping","map_catalog")
        val socket=AtomicReference<WebSocket>()
        val commands=CopyOnWriteArrayList<JsonObject>()
        val output=packet("min" to 0,"max" to 100,"step" to 1,"firmware_protocol_version" to 0x42,"available" to true)
        val context=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val vm=ViewModelProvider(context.get())[OperatorViewModel::class.java]
        MockWebServer().use {server ->
            server.enqueue(MockResponse().withWebSocketUpgrade(object:WebSocketListener() {
                override fun onMessage(webSocket:WebSocket,text:String) {
                    val p=wireJson.parseToJsonElement(text).jsonObject
                    if(p.str("op")=="hello") {
                        webSocket.send(packet("type" to "hello","session_id" to "gateway","client_id" to "client",
                            "capabilities" to JsonArray(capabilities.map(::JsonPrimitive))).toString())
                        webSocket.send(packet("type" to "map","runtime_session_id" to "map-entry","map" to grid).toString())
                        socket.set(webSocket)
                    } else commands.add(p)
                }
            }))
            server.start()
            var serial="current-serial"
            var version=0x42
            var active=false
            var localized=false
            var seq=0L
            fun telemetry()=packet("type" to "telemetry","stream" to packet("session" to "gateway","sequence" to ++seq),
                "state" to packet("connected" to true,"connection_id" to serial,"source" to "NANO","epoch" to 1,
                    "armed" to true,"state" to "READY","result" to "OK","ctrl_age_sec" to 0,"ack_age_sec" to 0),
                "drive_output" to JsonObject(output+packet("firmware_protocol_version" to version)),
                "control_fresh" to true,"runtime" to packet("session_id" to "map-entry","mode" to "localization",
                    "map_available" to true,"current_map" to "saved"),
                "h7_bow" to packet("under_ready" to true,"paired" to active,"run_id" to "current"),
                "h7_localized" to localized,"h7_active" to if(active) "bow" else "","task_busy" to active)
            fun pump() {socket.get()?.send(telemetry().toString());idle()}
            fun until(label:String,condition:()->Boolean) {
                repeat(160) {pump();if(condition()) return}
                fail("$label; connection=${vm.state.value.connection}; last commands=${commands.takeLast(5)}")
            }
            fun acknowledge(command:JsonObject) {
                socket.get().send(packet("type" to "reply","op" to "task","request_id" to command.str("request_id"),
                    "success" to true).toString())
            }
            try {
                vm.selectRobot(RobotProfile.A)
                val robotAAddress=vm.savedUrl
                vm.selectRobot(RobotProfile.B)
                assertEquals("ws://192.168.1.189:8765",vm.savedUrl)
                vm.connect(server.url("/").toString().replace("http:","ws:"))
                until("H7 map ready") {vm.state.value.map!=null && vm.state.value.h7TaskCommand("preview")!=null}
                vm.task("start")
                assertTrue(vm.state.value.pending.isEmpty())
                vm.task("preview")
                until("preview on wire") {commands.any {it.str("action")=="preview"}}
                val preview=commands.single {it.str("action")=="preview"}
                assertEquals(H7_BOW,preview.str("task_type"))
                assertEquals("saved",preview.str("map_name"))
                acknowledge(preview)
                socket.get().send(tracks("different-map").toString())
                localized=true
                until("preview acknowledged") {vm.state.value.pending.isEmpty() && vm.state.value.telemetry.flag("h7_localized")}
                assertNull(vm.state.value.h7TaskCommand("start"))
                socket.get().send(tracks("map-entry",run="old").toString())
                until("same-map plan decoded") {vm.state.value.h7TaskCommand("start_paired")!=null}
                assertTrue(vm.state.value.h7ActualTrack.isEmpty())
                socket.get().send(tracks("map-entry").toString())
                until("same-run track decoded") {vm.state.value.h7ActualTrack.sumOf {it.size}==3}
                vm.task("start_paired")
                until("paired start on wire") {commands.any {it.str("action")=="start_paired"}}
                assertTrue(vm.underwater.value.pairedTask)
                active=true
                acknowledge(commands.single {it.str("action")=="start_paired"})
                until("active paired task") {vm.state.value.h7PairedActive && vm.state.value.pending.isEmpty()}
                vm.task("cancel")
                until("cancel on wire") {commands.any {it.str("action")=="cancel"}}
                active=false
                acknowledge(commands.single {it.str("action")=="cancel"})
                until("cancel unlocks independent control") {vm.state.value.pending.isEmpty() && !vm.underwater.value.pairedTask}
                vm.page(Page.MANUAL)
                version=3
                until("wrong firmware blocks manual") {!vm.state.value.manualAllowed}
                version=0x42
                until("manual allowed with H7 handshake") {vm.state.value.manualAllowed}
                vm.direction("FORWARD")
                until("H7 motion on wire") {commands.any {it.str("direction")=="FORWARD"}}
                val input=commands.filter {it.str("op")=="manual_input"}
                assertTrue(input.all {it.str("connection_id")==serial})
                assertEquals("STOP",input.first().str("direction"))
                serial="new-serial"
                until("a new serial session revokes output") {
                    val current=vm.state.value
                    !current.driving && (current.h7ManualConnectionId==serial || !current.connected)
                }
                assertFalse(commands.any {it.str("direction")=="FORWARD" && it.str("connection_id")==serial})
                vm.selectRobot(RobotProfile.A)
                assertFalse(vm.state.value.connected)
                assertNull(vm.state.value.map)
                assertEquals(robotAAddress,vm.savedUrl)
            } finally {
                vm.disconnect()
                context.pause().stop().destroy()
            }
        }
    }

    @Test fun h7BoardIdentityChangeClearsHeldDirectionEvenWhenNewBoardIsReady() {
        val output=packet("min" to 0,"max" to 100,"step" to 1,"firmware_protocol_version" to 0x42,"available" to true)
        fun telemetry(serial:String)=packet("control_fresh" to true,"drive_output" to output,
            "state" to packet("connected" to true,"connection_id" to serial,"source" to "NANO","epoch" to 1,
                "armed" to true,"state" to "READY","result" to "OK","ctrl_age_sec" to 0,"ack_age_sec" to 0))
        val state=OperatorState(connected=true,robot=RobotProfile.B,clientId="client",page=Page.MANUAL,receivedAt=100,now=100,
            capabilities=setOf("h7_rs485",CONTINUOUS_DRIVE_CAPABILITY),telemetry=telemetry("first"),
            driving=true,manual=ManualIntent("FORWARD"))
        assertTrue(state.canDrive)
        val updated=StateReducer.telemetry(state,telemetry("second"),110)
        assertTrue(updated.manualAllowed)
        assertFalse(updated.driving)
        assertEquals("STOP",updated.manual.direction)
    }

    @Test fun robotBDemoExercisesMapLoadPairedCruiseAndCameraPageWithoutNetwork() {
        val context=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val vm=ViewModelProvider(context.get())[OperatorViewModel::class.java]
        fun until(condition:()->Boolean) {
            repeat(150) {idle();if(condition()) return}
            fail(vm.state.value.toString())
        }
        try {
            vm.selectRobot(RobotProfile.B)
            vm.connect("",true)
            until {vm.state.value.fresh && vm.underwater.value.canDrive}
            vm.page(Page.MAPS)
            until {vm.state.value.canMapping("load")}
            vm.mapping("load")
            until {vm.state.value.map!=null && vm.state.value.h7TaskCommand("preview")!=null}
            vm.page(Page.TASK)
            vm.task("preview")
            until {vm.state.value.h7TaskCommand("start_paired")!=null}
            vm.task("start_paired")
            until {vm.state.value.h7PairedActive && vm.state.value.h7ActualTrack.isNotEmpty()}
            assertFalse(vm.underwater.value.canDrive)
            vm.task("cancel")
            until {!vm.state.value.h7PairedActive && vm.underwater.value.canDrive}
            vm.page(Page.CAMERAS)
            idle()
            assertTrue(vm.state.value.demo)
        } finally {context.pause().stop().destroy()}
    }

    @Test fun cameraAddressesUseIndependentUsbAndG11Endpoints() {
        assertEquals("rtsp://192.168.1.188:8554/usb",usbCameraUrl(RobotProfile.A.surfaceUrl))
        assertEquals("rtsp://192.168.1.189:8554/usb",usbCameraUrl("ws://192.168.1.189:8765"))
        assertEquals("rtsp://[::1]:8554/usb",usbCameraUrl("ws://[::1]:8765/control"))
        assertEquals(DEFAULT_G11_URL,g11CameraUrl("192.168.1.84"))
        assertEquals("rtsp://[::1]:8554/stream=0",g11CameraUrl("::1"))
        assertEquals("rtsp://192.168.1.84:8554/camera?stream=1",g11CameraUrl("rtsp://192.168.1.84:8554/camera?stream=1"))
        for(invalid in listOf("","http://camera/","rtsp://u:p@camera/","rtsp://camera:0/","rtsp://camera/#x","rtsp://camera/a b"))
            assertTrue(invalid,runCatching {g11CameraUrl(invalid)}.isFailure)
    }

    private fun idle() {
        Thread.sleep(14)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    }
}
