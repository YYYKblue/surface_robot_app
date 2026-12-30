package cn.surface.operator

import android.os.Looper
import cn.surface.operator.core.*
import cn.surface.operator.mock.DemoGateway
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class DemoCleaningSpeedTest {
    private class Fixture:AutoCloseable {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        var telemetry=EMPTY
        var hello=EMPTY
        val replies=mutableListOf<JsonObject>()
        val gateway=DemoGateway(scope,{raw ->
            val p=wireJson.parseToJsonElement(raw) as JsonObject
            when(p.str("type")) {
                "hello" -> hello=p
                "telemetry" -> telemetry=p
                "reply" -> replies.add(p)
            }
        },{_,_->})
        init {gateway.connect();enableCleaning()}
        fun enableCleaning() {
            val session=telemetry.obj("runtime").str("session_id")
            gateway.demoMapping("locate",session)
            gateway.send(packet("op" to "initial_pose","x" to 1,"y" to 1,"yaw" to 0,"request_id" to "pose"))
            advance(1100)
            for(kind in listOf("rectangle","l")) {
                gateway.demoMapping("enable_task",session,kind)
                assertTrue(replies.last().flag("success"))
            }
        }
        fun task(kind:String)=telemetry.obj("tasks").obj(kind)
        fun advance(ms:Long)=shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        fun speed(kind:String,value:Int,id:String="speed-$kind-$value")=
            gateway.send(packet("op" to "task","task_type" to kind,"action" to "set_cleaning_speed","value" to value,"request_id" to id))
        fun action(kind:String,action:String)=gateway.send(packet("op" to "task","task_type" to kind,
            "action" to action,"request_id" to action,"run_id" to task(kind).str("run_id")))
        override fun close() {gateway.close();scope.cancel()}
    }

    @Test fun numericMappingIsDelayedIndependentAndLegacyBooleanRemains25Percent() {
        Fixture().use {f ->
            assertTrue(f.hello.arr("capabilities").any {it==JsonPrimitive("cleaning_speed_v1")})
            for(kind in listOf("rectangle","l")) {
                assertEquals(0L,f.task(kind).long("cleaning_speed"))
                for(speed in listOf(1,2,3,37,50,99,100,0)) {
                    val before=f.task(kind).long("cleaning_speed")
                    f.speed(kind,speed)
                    assertEquals(before,f.task(kind).long("cleaning_speed"))
                    assertTrue(f.telemetry.flag("operation_pending"))
                    assertFalse(f.task(kind).flag("can_set_cleaning_speed"))
                    f.advance(200)
                    assertEquals(before,f.task(kind).long("cleaning_speed"))
                    f.advance(60)
                    assertTrue(f.replies.last().flag("success"))
                    assertEquals(speed.toLong(),f.task(kind).long("cleaning_speed"))
                    assertEquals(((speed+1)/2).toLong(),f.task(kind).long("forward_boost_percent"))
                    assertEquals(speed>0,f.task(kind).flag("forward_boost_enabled"))
                    assertFalse(f.task(kind).flag("output_enabled"))
                    assertTrue(f.task(kind).flag("can_set_cleaning_speed"))
                }
            }
            f.speed("rectangle",37);f.advance(260)
            assertEquals(0L,f.task("l").long("cleaning_speed"))
            f.gateway.send(packet("op" to "task","task_type" to "l","action" to "set_forward_boost",
                "enabled" to true,"request_id" to "legacy-on"))
            f.advance(260)
            assertEquals(50L,f.task("l").long("cleaning_speed"))
            assertEquals(25L,f.task("l").long("forward_boost_percent"))
            assertEquals(37L,f.task("rectangle").long("cleaning_speed"))
            f.gateway.send(packet("op" to "task","task_type" to "l","action" to "set_forward_boost",
                "enabled" to false,"request_id" to "legacy-off"))
            f.advance(260)
            assertEquals(0L,f.task("l").long("cleaning_speed"))
        }
    }

    @Test fun invalidValuesAndRequestIdsNeverChangeSettings() {
        Fixture().use {f ->
            val base=packet("op" to "task","task_type" to "rectangle","action" to "set_cleaning_speed",
                "value" to 37,"request_id" to "valid")
            val invalidValues=listOf(JsonNull,JsonPrimitive(-1),JsonPrimitive(101),JsonPrimitive(true),
                JsonPrimitive(false),JsonPrimitive("37"),JsonPrimitive(37.0),JsonPrimitive(37.5),JsonArray(emptyList()),EMPTY)
            val invalidRequests=invalidValues.map {JsonObject(base+packet("value" to it))}+
                listOf(JsonNull,JsonPrimitive(""),JsonPrimitive(1),JsonPrimitive(true),JsonPrimitive("x".repeat(81))).map {
                    JsonObject(base+packet("request_id" to it))
                }+listOf(JsonObject(base-"request_id"),JsonObject(base-"value"))
            invalidRequests.forEach {request ->
                f.gateway.send(request)
                assertFalse(f.replies.last().flag("success"))
                assertFalse(f.telemetry.flag("operation_pending"))
            }
            f.advance(400)
            assertEquals(0L,f.task("rectangle").long("cleaning_speed"))
            assertEquals(0L,f.task("rectangle").long("forward_boost_percent"))
        }
    }

    @Test fun runningAndPausedTasksLockBothSettingsAndCancelRetainsUntilMapReload() {
        for(kind in listOf("rectangle","l")) Fixture().use {f ->
            f.speed(kind,37);f.advance(260)
            f.action(kind,"start");f.advance(4500)
            assertEquals("FOLLOW",f.task(kind).str("phase"))
            assertTrue(f.task(kind).flag("forward_boost_active"))
            for(target in listOf("rectangle","l")) {
                assertFalse(f.task(target).flag("can_set_cleaning_speed"))
                f.speed(target,100)
                assertFalse(f.replies.last().flag("success"))
            }
            f.action(kind,"pause")
            val run=f.task(kind).str("run_id")
            assertEquals("PAUSED",f.task(kind).str("phase"))
            assertFalse(f.task(kind).flag("forward_boost_active"))
            f.speed(kind,0);assertFalse(f.replies.last().flag("success"))
            assertEquals(37L,f.task(kind).long("cleaning_speed"))
            f.action(kind,"resume")
            assertEquals(run,f.task(kind).str("run_id"))
            assertEquals(19L,f.task(kind).long("forward_boost_percent"))
            f.action(kind,"cancel")
            assertTrue(f.task(kind).flag("can_set_cleaning_speed"))
            assertEquals(37L,f.task(kind).long("cleaning_speed"))
            f.gateway.send(packet("op" to "mapping","action" to "load","name" to "演示开放墙链","request_id" to "reload"))
            f.enableCleaning()
            for(target in listOf("rectangle","l")) {
                assertEquals(0L,f.task(target).long("cleaning_speed"))
                assertFalse(f.task(target).flag("forward_boost_enabled"))
            }
        }
    }

    @Test fun delayedSettingCannotApplyToNewMap() {
        Fixture().use {f ->
            f.speed("rectangle",100)
            f.gateway.send(packet("op" to "mapping","action" to "load","name" to "演示开放墙链","request_id" to "new-map"))
            f.advance(260)
            assertFalse(f.replies.last().flag("success"))
            f.enableCleaning()
            assertEquals(0L,f.task("rectangle").long("cleaning_speed"))
            assertFalse(f.telemetry.flag("operation_pending"))
        }
    }
}
