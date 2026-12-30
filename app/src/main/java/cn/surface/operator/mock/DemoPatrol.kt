package cn.surface.operator.mock

import cn.surface.operator.core.*
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

internal const val DEMO_PATROL_SPACING = 0.8

/** Synthetic lanes for the rectangular demo water. The live app receives every waypoint from Nano. */
internal class DemoPatrol {
    var spacing=DEMO_PATROL_SPACING
        private set
    var id=""
        private set
    var path:List<Point> = emptyList()
        private set
    private var area=0.0
    private var laneWidth=0.0
    private var runPath=emptyList<Point>()
    private var laneEnds=emptyList<Int>()
    private var lanesDone=0
    private var startReason=""
    private var waterSource="free_grid"

    fun plan(distance:Double=DEMO_PATROL_SPACING, openMap:Boolean=false, outdoor:Boolean=false) {
        spacing=distance
        waterSource=if(outdoor) "water_map" else "free_grid"
        val depth=if(outdoor) 17.0 else 4.4
        val rows=floor(depth/spacing).toInt().coerceAtLeast(1)
        val firstY=(if(outdoor) 10.0 else 2.5)-(rows-1)*spacing/2
        val left=if(outdoor) 1.5 else .3
        val right=if(outdoor) 30.5 else if(openMap) 4.9 else 7.7
        laneWidth=right-left
        area=laneWidth*depth
        path=buildList {
            for(row in 0 until rows) {
                val y=firstY+row*spacing
                val increasing=row%2==0
                add(Point(if(increasing) left else right,y))
                add(Point(if(increasing) right else left,y))
            }
        }
        id=UUID.randomUUID().toString()
        runPath=emptyList()
        laneEnds=emptyList()
        lanesDone=0
        startReason=""
    }

    fun start(position:Point) {
        val waypoint=path.indices.minBy {index->hypot(path[index].x-position.x,path[index].y-position.y)}
        val lengths=path.zipWithNext {a,b->hypot(b.x-a.x,b.y-a.y)}
        val reverse=lengths.take(waypoint).sum()>lengths.drop(waypoint).sum()+1e-9
        val indices=if(reverse) waypoint downTo 0 else waypoint..path.lastIndex
        val approach=if(position==path[waypoint]) emptyList() else listOf(position)
        runPath=approach+indices.map {path[it]}
        laneEnds=indices.zipWithNext().mapIndexedNotNull {index,(a,b)->
            (approach.size+index+1).takeIf {minOf(a,b)%2==0}
        }
        lanesDone=0
        val direction=if(reverse) "反向" else "正向"
        startReason="从规划点 ${waypoint+1} ${direction}巡游，共 ${runPath.lastIndex} 段"
    }

    fun advance(progress:Double):Pair<Point,Double> {
        val leg=progress*runPath.lastIndex
        val index=leg.toInt().coerceAtMost(runPath.lastIndex-1)
        val a=runPath[index]
        val b=runPath[index+1]
        val fraction=leg-index
        lanesDone=laneEnds.count {it<=leg}
        return Point(a.x+(b.x-a.x)*fraction,a.y+(b.y-a.y)*fraction) to atan2(b.y-a.y,b.x-a.x)
    }

    fun status() = packet("lane_spacing_m" to spacing,"plan_id" to id,"water_source" to waterSource,
        "preview_lane_count" to path.size/2,"lane_count" to if(runPath.isEmpty()) path.size/2 else laneEnds.size,
        "lanes_done" to lanesDone,"reachable_m2" to area,"skipped_m2" to 0.0,
        "area_coverage" to (lanesDone*laneWidth*spacing/area).coerceAtMost(1.0),
        "completion_scope" to AREA_PATROL,"reason" to startReason)
}
