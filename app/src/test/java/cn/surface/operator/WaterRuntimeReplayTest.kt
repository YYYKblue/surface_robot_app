package cn.surface.operator

import cn.surface.operator.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.zip.GZIPInputStream

/** Original inbound WebSocket messages from 4d4a778 test_water_runtime_ros.py.
 * Synthetic sensors, hardware disabled. Only the temporary directory prefix was normalized. */
class WaterRuntimeReplayTest {
    @Test fun indoorPoolWithNoSatelliteInput() = replay(WaterMode.INDOOR)
    @Test fun outdoorLakeWithNoReturnsAndIndependentPatrolReadiness() = replay(WaterMode.OUTDOOR)

    private fun replay(mode:WaterMode) {
        val outdoor=mode==WaterMode.OUTDOOR
        val path="/water-runtime-${mode.wire}.jsonl.gz"
        val events=mutableSetOf<String>()
        val replies=mutableListOf<String>()
        var stored:GridMap?=null
        var run=""
        var s=OperatorState()
        val input=requireNotNull(javaClass.getResourceAsStream(path))
        GZIPInputStream(input).bufferedReader().useLines {lines->
            lines.forEachIndexed {i,line->
                val p=wireJson.parseToJsonElement(line).jsonObject
                val now=1000L+i*20L
                when(p.str("type")) {
                    "hello" -> {
                        s=StateReducer.hello(s,p)
                        assertTrue(s.waterMapSupported && s.onDemandTasks)
                    }
                    "reply" -> {
                        assertTrue(p.flag("success"))
                        replies+=p.str("request_id")
                        if("maps" in p) {
                            val entry=p.arr("maps").single().jsonObject
                            assertEquals(mode,entry.waterMode)
                            assertTrue(entry.flag("valid"))
                            if(outdoor) assertTrue("0.20 m" in entry.waterDetails!! && "3.50 m" in entry.waterDetails!!)
                        }
                        if("preview" in p) {
                            stored=GridMap.parse(p.obj("preview"))
                            assertEquals(outdoor,stored.outdoor)
                            assertEquals(outdoor,stored.cells.contains(10))
                        }
                    }
                    "map" -> {
                        val raster=(p["map"] as? JsonObject)?.let {GridMap.parse(it)}
                        if(raster!=null) assertEquals(outdoor,raster.outdoor)
                        s=StateReducer.map(s,p,raster,now)
                    }
                    "tracks" -> s=StateReducer.tracks(s,p)
                    "telemetry" -> {
                        s=StateReducer.telemetry(s,p,now)
                        assertTrue("stale frame $i",s.fresh)
                        val r=s.runtime
                        when(r.str("phase")) {
                            "MAPPING" -> {
                                assertEquals(mode,r.waterMode)
                                val observed=if(outdoor) (r.obj("survey").waterObservations ?: 0)>0 else r.flag("has_measured_free")
                                if(!observed && r.flag("map_available")) {
                                    assertFalse(s.canMapping("save") || s.canMapping("save_end"))
                                    events+="waiting"
                                }
                                if(observed && (!outdoor || !r.flag("scan_fresh") && r.obj("survey").str("source")=="gnss_imu")) {
                                    if(r.flag("pose_fresh") && r.flag("map_available") && !s.busy) {
                                        assertTrue("save at $i: ${s.snapshotBlockReason}",s.canMapping("save_end"))
                                        events+="save"
                                    }
                                }
                            }
                            "MAP_LOADED" -> {
                                assertTrue(s.canMapping("locate"))
                                val saved=requireNotNull(stored)
                                val loaded=requireNotNull(s.map)
                                assertEquals(saved.origin,loaded.origin)
                                assertArrayEquals(saved.cells,loaded.cells)
                                events+="loaded"
                            }
                            "LOCALIZATION" -> {
                                if(s.canPose) events+="pose"
                                if(s.canChooseTask(AREA_PATROL) && AREA_PATROL !in s.enabledTasks) {
                                    if(outdoor) {
                                        assertTrue(s.patrolOnlyReady)
                                        assertFalse(s.canChooseTask("rectangle") || s.canChooseTask("l"))
                                    } else assertTrue(s.localizedFor("rectangle"))
                                    s=s.copy(taskKind=AREA_PATROL)
                                    assertTrue(s.canMapping("enable_task"))
                                    events+="enable"
                                }
                                val task=s.task
                                if(s.canStart && task.str("phase")=="IDLE") {
                                    assertFalse(task.flag("output_enabled"))
                                    assertEquals(if(outdoor) 4.0 else .8,s.laneSpacing!!,0.0)
                                    if(outdoor) {
                                        val singleCell=s.copy(laneSpacingDraft="0.20")
                                        assertEquals(.2f.toDouble(),singleCell.requestedLaneSpacing!!,0.0)
                                        assertEquals("0.2",singleCell.requestedLaneSpacing!!.spacingLabel())
                                        assertNull(s.copy(laneSpacingDraft="0.199999999").requestedLaneSpacing)
                                    }
                                    events+="start"
                                }
                                if(s.canTaskAction("pause")) {
                                    if(run.isEmpty()) run=task.str("run_id")
                                    assertEquals(run,task.str("run_id"))
                                    events+=if(task.resumeSequence==1L) "resumed" else "pause"
                                }
                                if(s.canResumeTask) {
                                    assertEquals(run,task.str("run_id"))
                                    assertTrue(s.canTaskAction("cancel"))
                                    events+="resume"
                                }
                                if(task.str("phase")=="CANCELLED" && s.canMapping("unload")) events+="cancelled"
                            }
                        }
                    }
                }
                if(s.task.obj("patrol_plan").arr("points").size>=2) events+="plan"
            }
        }
        assertEquals(listOf("map","save","list","preview","load","locate","seed","enable","start","pause",
            "resume","cancel","unload"),replies)
        assertEquals(setOf("waiting","save","loaded","pose","enable","plan","start","pause","resume","resumed","cancelled"),events)
        assertEquals("idle",s.runtime.str("mode"))
        assertNull(s.runtime.waterMode)
        assertNull(s.map)
        assertFalse(s.canStart || s.canResumeTask)
    }
}
