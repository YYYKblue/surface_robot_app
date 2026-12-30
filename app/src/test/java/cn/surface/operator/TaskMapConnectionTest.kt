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
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w1280dp-h800dp-land-xhdpi")
class TaskMapConnectionTest {
    private class Session(initial:OperatorState):AutoCloseable {
        val server=MockWebServer()
        val socket=AtomicReference<WebSocket>()
        val commands=CopyOnWriteArrayList<JsonObject>()
        var telemetry=initial.telemetry
        var catalog=initial.catalog
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val vm=ViewModelProvider(controller.get())[OperatorViewModel::class.java]
        init {
            fun response()=MockResponse().withWebSocketUpgrade(object:WebSocketListener() {
                override fun onMessage(webSocket:WebSocket,text:String) {
                    val p=wireJson.parseToJsonElement(text).jsonObject
                    if(p.str("op")=="hello") {
                        socket.set(webSocket)
                        webSocket.send(packet("type" to "hello","protocol" to "f1-operator-v1","client_id" to "me",
                            "capabilities" to JsonArray(initial.capabilities.map(::JsonPrimitive))).toString())
                    } else {
                        commands.add(p)
                        if(p.str("op")=="mapping" && p.str("action")=="list") webSocket.send(packet("type" to "reply","op" to "mapping",
                            "request_id" to p.str("request_id"),"success" to true,"maps" to JsonArray(catalog)).toString())
                    }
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
            repeat(150) {pump();if(condition()) return}
            val state=vm.state.value
            fail("Timed out: $description; ${state.connection}; ${state.message}; profile=${state.robot}; runtime=${state.runtime}")
        }
        fun reply(p:JsonObject,success:Boolean,pending:Boolean=false,extra:JsonObject=EMPTY) {
            socket.get().send(JsonObject(packet("type" to "reply","op" to p.str("op"),"action" to p.str("action"),
                "request_id" to p.str("request_id"),"success" to success,"pending" to pending,"message" to "test reply")+extra).toString())
        }
        fun actions(action:String)=commands.filter {it.str("action")==action}
        fun reconnect() {
            val old=socket.get();old.close(1000,"reconnect test")
            until("new hello and telemetry") {socket.get()!==old && vm.state.value.fresh}
        }
        fun capture(name:String) {
            val path=File("build/reports/contracts/$name.json");path.parentFile?.mkdirs()
            path.writeText(JsonArray(commands).toString())
        }
        override fun close() {vm.disconnect();controller.pause().stop().destroy();server.shutdown()}
    }

    @Test fun mappingCommandsMatchWaterCapabilityAndActiveSurveyRatherThanDraft() {
        val initial=patrolState()
        fun sample(runtime:JsonObject)=JsonObject(initial.telemetry+packet("runtime" to JsonObject(
            packet("mode" to "idle","scan_fresh" to true,"map_available" to true,"pose_fresh" to true)+runtime)))
        val idle=sample(EMPTY)
        val outdoor=WaterMappingDraft(WaterMode.OUTDOOR,"4.50",.25)
        Session(initial.copy(capabilities=initial.capabilities+WATER_MAP_CAPABILITY,telemetry=idle)).use {s ->
            val vm=s.vm
            s.until("ready for indoor mapping") {vm.state.value.canConfigureWaterMap}
            vm.page(Page.MAPPING)
            vm.mapping("start")
            s.until("indoor start") {s.actions("start").size==1}
            val indoor=s.actions("start").single()
            assertEquals(setOf("action","op","request_id","water_mode"),indoor.keys)
            assertEquals("indoor",indoor.str("water_mode"))
            s.reply(indoor,false)
            s.until("rejected without retry") {vm.state.value.canConfigureWaterMap}
            vm.editWaterMapping(outdoor.copy(radiusText="0.1"))
            vm.mapping("start")
            assertFalse(vm.state.value.canMapping("start"))
            vm.editWaterMapping(outdoor)
            vm.mapping("start");vm.mapping("start")
            s.until("outdoor start") {s.actions("start").size==2}
            val start=s.actions("start").last()
            assertEquals(outdoor.startFields(),JsonObject(start-setOf("action","op","request_id")))
            val active=JsonObject(outdoor.startFields()+packet("mode" to "mapping","session_id" to "outdoor",
                "scan_fresh" to false,"survey" to packet("source" to "gnss_imu","water_observations" to 0)))
            s.telemetry=sample(active)
            s.reply(start,true)
            s.until("active without water") {vm.state.value.fresh && vm.state.value.pending.isEmpty() &&
                vm.state.value.runtime.waterMode==WaterMode.OUTDOOR}
            vm.editWaterMapping(WaterMappingDraft())
            assertEquals(outdoor,vm.state.value.waterDraft)
            vm.mapping("save_end","湖心")
            assertFalse(vm.state.value.canMapping("save_end"))
            s.telemetry=sample(JsonObject(active+packet("survey" to packet("source" to "gnss_imu","water_observations" to 12))))
            s.until("lake save") {vm.state.value.canMapping("save_end")}
            vm.mapping("save_end","湖心")
            s.until("one save") {s.actions("save_end").size==1}
            assertEquals(setOf("op","action","request_id","name"),s.actions("save_end").single().keys)
            s.capture("water-map-wire")
        }
        Session(initial.copy(telemetry=idle)).use {s ->
            s.until("legacy ready") {s.vm.state.value.canMapping("start")}
            s.vm.editWaterMapping(outdoor)
            s.vm.mapping("start")
            s.until("legacy request") {s.actions("start").size==1}
            assertEquals(setOf("op","action","request_id"),s.actions("start").single().keys)
            s.capture("legacy-map-wire")
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun capturedOutdoorPreviewAndLoadedRasterAgreeAcrossBothWebSocketDecoders() {
        val input=requireNotNull(javaClass.getResourceAsStream("/water-runtime-outdoor.jsonl.gz"))
        val packets=GZIPInputStream(input).bufferedReader().useLines { lines ->
            lines.map {wireJson.parseToJsonElement(it).jsonObject}.filter {
                it.str("type") in setOf("hello","reply","map") || it.obj("runtime").str("phase")=="MAP_LOADED"
            }.toList()
        }
        val hello=packets.first {it.str("type")=="hello"}
        val entry=packets.single {"maps" in it}.arr("maps").single().jsonObject
        val preview=packets.single {"preview" in it}
        val loaded=packets.first {it.obj("runtime").str("phase")=="MAP_LOADED"}
        val raster=packets.first {it.str("type")=="map" &&
            it.str("runtime_session_id")==loaded.obj("runtime").str("session_id") && it.obj("map").isNotEmpty()}
        val initial=patrolState().copy(capabilities=hello.arr("capabilities").map {it.jsonPrimitive.content}.toSet(),
            catalog=listOf(entry),telemetry=packet("runtime" to packet("mode" to "idle","phase" to "IDLE")))
        Session(initial).use {s ->
            val vm=s.vm
            vm.page(Page.MAPS)
            s.until("outdoor catalog") {vm.state.value.canMapping("preview")}
            vm.mapping("preview")
            s.until("preview request") {s.actions("preview").isNotEmpty()}
            val request=s.actions("preview").single()
            assertEquals(entry.str("name"),request.str("name"))
            assertTrue(s.socket.get().send(JsonObject(preview+packet("request_id" to request["request_id"])).toString()))
            s.until("decoded snapshot") {vm.state.value.preview!=null && vm.state.value.pending.isEmpty()}
            val saved=requireNotNull(vm.state.value.preview)
            assertTrue(saved.outdoor && saved.savedSurvey.isNotEmpty())
            assertNull(vm.state.value.map)
            vm.closePreview()
            vm.mapping("load")
            s.until("load request") {s.actions("load").isNotEmpty()}
            s.reply(s.actions("load").single(),true)
            // Match this loopback client's identity and allow repeated telemetry while the worker decodes.
            s.telemetry=JsonObject(loaded-"stream"+packet("active_client" to "me"))
            assertTrue(s.socket.get().send(raster.toString()))
            s.until("current session map") {vm.state.value.canMapping("locate")}
            val live=requireNotNull(vm.state.value.map)
            assertNull(vm.state.value.preview)
            assertTrue(live.outdoor && live.savedSurvey.isEmpty())
            assertEquals(saved.origin,live.origin)
            assertEquals(saved.yaw,live.yaw,0.0)
            assertEquals(saved.resolution,live.resolution,0.0)
            assertEquals(saved.width,live.width)
            assertEquals(saved.height,live.height)
            assertArrayEquals(saved.cells,live.cells)
            val snapshotImage=saved.prepareTiles().single().bitmap
            val liveImage=live.prepareTiles().single().bitmap
            assertTrue(snapshotImage.sameAs(liveImage))
            for((value,cell) in mapOf(-1 to WaterCell.UNKNOWN,0 to WaterCell.MEASURED,10 to WaterCell.INFERRED,100 to WaterCell.OCCUPIED)) {
                val at=live.cells.indexOf(value.toByte())
                assertTrue(at>=0)
                assertEquals(cell.color,liveImage.getPixel(at%live.width,live.height-1-at/live.width))
            }
        }
    }

    @Test fun stagedMapUsesCurrentSessionAndEnablesOnlyAvailableFeatureBeforeStart() {
        val initial=patrolState()
        val caps=initial.capabilities+setOf(ON_DEMAND_TASKS,"map_unload")
        fun telemetry(mode:String,phase:String,ready:Boolean=false,catalog:JsonObject=EMPTY)=
            JsonObject(initial.telemetry+packet("can_set_initial_pose" to true,
                "localization" to packet("map_id" to "lake","fresh" to (mode=="localization"),"ready" to ready),
                "runtime" to JsonObject(packet("session_id" to "saved-session","mode" to mode,"phase" to phase,
                    "current_map" to "短墙池","map_available" to true)+catalog)))
        Session(initial.copy(capabilities=caps,telemetry=telemetry("map","MAP_LOADED"))).use {s ->
            val vm=s.vm
            s.until("saved map announced") {vm.state.value.fresh && vm.state.value.onDemandTasks}
            val map=packet("width" to 1,"height" to 1,"resolution" to .05,"frame_id" to "map","revision" to 1,
                "origin" to packet("x" to 0,"y" to 0,"yaw" to 0),"data" to JsonArray(listOf(JsonPrimitive(0))))
            fun raster(session:String) = s.socket.get().send(packet("type" to "map","runtime_session_id" to session,"map" to map).toString())
            raster("old-session")
            s.until("previous raster received") {vm.state.value.mapSession=="old-session"}
            assertFalse(vm.state.value.canMapping("locate") || vm.state.value.canPose)
            raster("saved-session")
            s.until("saved raster received") {vm.state.value.canMapping("locate")}
            assertTrue(vm.state.value.canMapping("unload"))
            vm.mapping("locate");vm.mapping("locate")
            s.until("one locate request") {s.actions("locate").size==1}
            val locate=s.actions("locate").single()
            assertEquals("saved-session",locate.str("session_id"));assertFalse("task_type" in locate)
            s.telemetry=telemetry("localization","LOCALIZATION",catalog=packet("last_operation" to
                packet("request_id" to locate.str("request_id"),"success" to true)))
            s.until("localization initialized") {vm.state.value.canPose}
            assertFalse(vm.state.value.canMapping("enable_task"))
            s.telemetry=telemetry("localization","LOCALIZATION",ready=true)
            s.until("catalog pending") {vm.state.value.localizationReady}
            assertFalse(vm.state.value.canMapping("enable_task"))
            assertTrue(vm.state.value.startConditionText.contains("正在检查"))
            val available=packet("available_tasks" to JsonArray(listOf(JsonPrimitive(AREA_PATROL))),
                "feature_errors" to packet("l" to "开放墙段过短","rectangle" to "未识别矩形"))
            s.telemetry=telemetry("localization","LOCALIZATION",ready=true,catalog=available)
            s.until("patrol available") {vm.state.value.canMapping("enable_task")}
            assertEquals(AREA_PATROL,vm.state.value.taskKind)
            assertFalse(vm.state.value.canChooseTask("l") || vm.state.value.canStart || vm.state.value.canEditLaneSpacing)
            vm.task("start");vm.mapping("enable_task");vm.mapping("enable_task")
            s.until("one enable request") {s.actions("enable_task").size==1}
            assertTrue(s.actions("start").isEmpty())
            val enable=s.actions("enable_task").single()
            assertEquals("saved-session",enable.str("session_id"));assertEquals(AREA_PATROL,enable.str("task_type"))
            val enabled=JsonObject(available+packet("task_kinds" to JsonArray(listOf(JsonPrimitive(AREA_PATROL))),
                "last_operation" to packet("request_id" to enable.str("request_id"),"success" to true)))
            s.telemetry=telemetry("localization","LOCALIZATION",ready=true,catalog=enabled)
            s.until("controller enabled") {vm.state.value.canStart && vm.state.value.canEditLaneSpacing}
            assertFalse(vm.state.value.canMapping("enable_task"))
            vm.task("start")
            s.until("separate start request") {s.actions("start").size==1}
            s.capture("on-demand-wire")
        }
    }

    @Test fun resumeUsesOriginalRunAndWaitsThroughRejectionTimeoutReconnectAndAcquiring() {
        Session(resumeState()).use {s ->
            val vm=s.vm
            s.until("paused open task selected") {vm.state.value.taskKind=="l" && vm.state.value.canResumeTask}
            vm.task("resume");vm.task("resume")
            s.until("one resume") {s.actions("resume").size==1}
            val first=s.actions("resume").single()
            assertEquals("l",first.str("task_type"));assertEquals("original-run",first.str("run_id"))
            assertTrue(first.str("request_id").isNotBlank());assertEquals("PAUSED",vm.state.value.task.str("phase"))
            s.reply(first,false)
            s.until("rejection unlocks explicit retry") {vm.state.value.canResumeTask}
            vm.task("resume")
            s.until("second explicit resume") {s.actions("resume").size==2}
            val second=s.actions("resume").last()
            assertNotEquals(first.str("request_id"),second.str("request_id"))
            s.reply(second,false,pending=true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
            s.reconnect()
            assertEquals(2,s.actions("resume").size);assertEquals(1,vm.state.value.pending.size)
            s.telemetry=resumeState(fields=packet("phase" to "ACQUIRING")).telemetry
            s.until("acquiring is not confirmation") {vm.state.value.task.str("phase")=="ACQUIRING"}
            assertEquals(1,vm.state.value.pending.size);assertTrue(vm.state.value.canTaskAction("cancel"))
            s.telemetry=resumeState(fields=packet("phase" to "FOLLOW","resume_sequence" to 3)).telemetry
            s.until("same run progressed without replay") {vm.state.value.pending.isEmpty()}
            assertEquals(2,s.actions("resume").size);assertEquals("original-run",vm.state.value.task.str("run_id"))
            vm.task("cancel")
            s.until("cancel") {s.actions("cancel").size==1}
            assertEquals("l",s.actions("cancel").single().str("task_type"))
            s.capture("resume-wire")
        }
    }

    @Test fun snapshotDeletionRequiresConfirmationAndNeverDeletesSameNamePublishedMapOrReplays() {
        val id="0123456789abcdef0123456789abcdef"
        val published=packet("name" to "saved","valid" to true)
        val snapshot=packet("name" to "saved","recoverable" to true,"snapshot_id" to id)
        Session(mapManagementState().copy(catalog=listOf(published,snapshot))).use {s ->
            val vm=s.vm
            s.until("connected") {vm.state.value.fresh}
            vm.page(Page.MAPS)
            s.until("same-name entries") {vm.state.value.catalog.size==2 && vm.state.value.pending.isEmpty()}
            vm.selectMap("saved",id);vm.mapping("delete",confirmed=true)
            repeat(3) {s.pump()};assertTrue(s.actions("delete").isEmpty())
            vm.requestMapDeletion();assertEquals(MapSelection("saved",id),vm.state.value.deleteTarget)
            vm.dismissMapDeletion();vm.confirmMapDeletion()
            repeat(3) {s.pump()};assertTrue(s.actions("delete").isEmpty())
            vm.requestMapDeletion();vm.selectMap("saved");vm.confirmMapDeletion()
            repeat(3) {s.pump()};assertTrue(s.actions("delete").isEmpty())
            vm.selectMap("saved",id);vm.requestMapDeletion();vm.confirmMapDeletion();vm.confirmMapDeletion()
            s.until("one exact snapshot delete") {s.actions("delete").size==1}
            val first=s.actions("delete").single()
            assertEquals(id,first.str("snapshot_id"));assertEquals(JsonPrimitive(true),first["confirm"])
            assertEquals(2,vm.state.value.catalog.size) // No optimistic disappearance.
            s.reply(first,false)
            s.until("rejected deletion refreshed") {vm.state.value.pending.isEmpty() && vm.state.value.canMapping("delete")}
            assertEquals(2,vm.state.value.catalog.size)
            vm.requestMapDeletion();vm.confirmMapDeletion()
            s.until("second explicit delete") {s.actions("delete").size==2}
            val second=s.actions("delete").last()
            s.reply(second,false,pending=true)
            s.reconnect()
            assertEquals(2,s.actions("delete").size);assertEquals(1,vm.state.value.pending.size)
            s.catalog=listOf(published)
            s.telemetry=JsonObject(s.telemetry+packet("runtime" to JsonObject(s.telemetry.obj("runtime")+packet("last_operation" to
                packet("request_id" to second.str("request_id"),"success" to true)))))
            s.until("last operation resolves deletion and refreshes") {vm.state.value.pending.isEmpty() && vm.state.value.catalog.size==1}
            assertTrue(vm.state.value.catalog.single().flag("valid"));assertEquals("",vm.state.value.selectedSnapshotId)
            assertNull(vm.state.value.preview);assertEquals(2,s.actions("delete").size)
            vm.mapping("unload")
            s.until("unload") {s.actions("unload").size==1}
            val unload=s.actions("unload").single()
            assertFalse("name" in unload)
            s.reply(unload,true)
            s.telemetry=packet("runtime" to packet("mode" to "idle","session_id" to "unloaded","map_available" to false))
            s.until("idle") {vm.state.value.fresh && vm.state.value.runtime.str("mode")=="idle" && vm.state.value.pending.isEmpty()}
            assertTrue(vm.state.value.catalog.single().flag("valid")) // Unload preserves files.
            s.capture("map-management-wire")
        }
    }
}
