package cn.surface.operator.core

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import kotlinx.serialization.json.*
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.*

val EMPTY = JsonObject(emptyMap())
val wireJson = Json { ignoreUnknownKeys = true }
fun JsonObject.obj(key: String) = this[key] as? JsonObject ?: EMPTY
fun JsonObject.arr(key: String) = this[key] as? JsonArray ?: JsonArray(emptyList())
fun JsonObject.str(key: String, default: String = "") = (this[key] as? JsonPrimitive)?.contentOrNull ?: default
fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
fun JsonObject.num(key: String, default: Double = 0.0) = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() } ?: default
fun JsonObject.long(key: String, default: Long = 0) = (this[key] as? JsonPrimitive)?.longOrNull ?: default
fun packet(vararg values: Pair<String, Any?>): JsonObject = buildJsonObject {
    for ((k,v) in values) put(k, when(v) {
        null -> JsonNull
        is JsonElement -> v
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    })
}
data class Point(val x: Double, val y: Double)
fun JsonElement.point(): Point? {
    val p = this as? JsonArray ?: return null
    if (p.size != 2) return null
    val x = (p[0] as? JsonPrimitive)?.doubleOrNull ?: return null
    val y = (p[1] as? JsonPrimitive)?.doubleOrNull ?: return null
    return if (x.isFinite() && y.isFinite()) Point(x,y) else null
}
fun JsonArray.polylines(): List<List<Point>> {
    val result = mutableListOf<List<Point>>()
    var line = mutableListOf<Point>()
    for (v in this) {
        val p = v.point()
        if (p != null) line.add(p) else { if (line.isNotEmpty()) result.add(line); line = mutableListOf() }
    }
    if (line.isNotEmpty()) result.add(line)
    return result
}
fun JsonArray.segments() = flatMap { (it as? JsonArray)?.polylines().orEmpty() }

data class Pose(val x: Double, val y: Double, val yaw: Double, val revision: Long)
data class MapTile(val left:Int, val top:Int, val bitmap:Bitmap)

enum class WaterCell(val color:Int, val label:String) {
    UNKNOWN(0xFF182737.toInt(),"未知"),
    MEASURED(0xFF293D4F.toInt(),"实测空闲"),
    INFERRED(0xFF175B67.toInt(),"推定空闲"),
    OCCUPIED(0xFF788EA0.toInt(),"占用")
}

class GridMap(val width: Int, val height: Int, val resolution: Double, val origin: Point,
              val yaw: Double, val revision: Long, val frame: String, val cells: ByteArray,
              val savedSurvey: List<List<Point>> = emptyList(), val outdoor:Boolean=false) {
    @Volatile private var tiles:List<MapTile>? = null

    private fun color(cell:Int):Int = if(outdoor) when {
        cell<0 -> WaterCell.UNKNOWN.color
        cell>50 -> WaterCell.OCCUPIED.color
        cell==10 -> WaterCell.INFERRED.color
        else -> WaterCell.MEASURED.color
    } else when {
        cell<0 -> 0xFFEEF2F3.toInt()
        cell>50 -> 0xFF536875.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    /** Decode off the UI thread. Tiles preserve full grid coordinates without oversized GPU textures. */
    @Synchronized fun prepareTiles():List<MapTile> {
        tiles?.let {return it}
        val config=if(cells.size>MAX_CELLS) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val row=IntArray(minOf(width,TILE_SIZE))
        return buildList {
            for(top in 0 until height step TILE_SIZE) for(left in 0 until width step TILE_SIZE) {
                val w=minOf(width-left,TILE_SIZE)
                val h=minOf(height-top,TILE_SIZE)
                val bitmap=createBitmap(w,h,config)
                for(y in 0 until h) {
                    val start=(height-1-top-y)*width+left
                    for(x in 0 until w) row[x]=color(cells[start+x].toInt())
                    bitmap.setPixels(row,0,w,0,y,w,1)
                }
                add(MapTile(left,top,bitmap))
            }
        }.also {tiles=it}
    }

    companion object {
        const val MAX_CELLS = 4_000_000
        const val MAX_WATER_CELLS = 16_777_216
        private const val TILE_SIZE = 2048
        fun parse(raw: JsonObject): GridMap {
            val w = raw.long("width"); val h = raw.long("height")
            val outdoor=raw.waterMode==WaterMode.OUTDOOR
            if(outdoor && raw.str("encoding")=="indexed8_zlib") {
                require(w in 1..16384 && h in 1..16384 && w*h<=MAX_WATER_CELLS) { "水域图超出 16,777,216 格或单轴 16,384 格限制" }
            } else require(w in 1..8192 && h in 1..8192 && w*h <= MAX_CELLS) { "地图尺寸超出支持范围（最多 400 万栅格）" }
            val r = raw.num("resolution")
            require(r > 0 && r <= 100) { "地图分辨率无效" }
            val o = raw.obj("origin")
            for (k in listOf("x", "y", "yaw")) require(o.num(k, Double.NaN).isFinite()) { "地图原点无效" }
            val size=(w*h).toInt()
            val cells=when(raw.str("encoding")) {
                "indexed8_zlib" -> decodeIndexed(raw.str("data_zlib_base64"),size,outdoor)
                "" -> {
                    val data=raw.arr("data")
                    require(data.size==size) { "地图数据长度不匹配" }
                    ByteArray(size) { i ->
                        val v=(data[i] as? JsonPrimitive)?.intOrNull
                        require(v!=null && v in -1..100) { "地图包含无效栅格" }; v.toByte()
                    }
                }
                else -> throw IllegalArgumentException("不支持的地图编码：${raw.str("encoding")}")
            }
            return GridMap(w.toInt(),h.toInt(),r,Point(o.num("x"),o.num("y")),o.num("yaw"),raw.long("revision"),raw.str("frame_id"),cells, raw.arr("survey").segments(),outdoor)
        }

        private fun decodeIndexed(encoded:String,size:Int,outdoor:Boolean):ByteArray {
            // Even an uncompressed zlib stream needs only a small framing overhead.
            require(encoded.length<=((size.toLong()+65536)*4/3+4)) { "地图压缩数据过大" }
            val compressed=try {Base64.getDecoder().decode(encoded)}
                catch(e:IllegalArgumentException) {throw IllegalArgumentException("地图 Base64 无效",e)}
            val decoder=Inflater()
            try {
                decoder.setInput(compressed)
                val pixels=ByteArray(size)
                var count=0
                while(!decoder.finished() && count<pixels.size) {
                    val n=decoder.inflate(pixels,count,pixels.size-count)
                    require(n>0 || decoder.finished()) { "地图压缩数据不完整或需要字典" }
                    count+=n
                }
                // Check the end marker even if the final cell filled the buffer exactly.
                val extra=if(decoder.finished()) 0 else decoder.inflate(ByteArray(1))
                require(count==size && extra==0 && decoder.finished() && decoder.remaining==0) { "地图压缩数据与尺寸不一致" }
                for(i in pixels.indices) pixels[i]=when(pixels[i].toInt()) {
                    0 -> (-1).toByte()
                    1 -> 0
                    2 -> 100
                    3 -> {require(outdoor) { "非室外地图包含推定空闲索引" }; 10}
                    else -> throw IllegalArgumentException("地图包含无效颜色索引")
                }
                return pixels
            } catch(e:DataFormatException) {
                throw IllegalArgumentException("地图 zlib 数据无效",e)
            } finally {decoder.end()}
        }
    }
}
data class MapBounds(val left:Double,val bottom:Double,val right:Double,val top:Double)
fun GridMap.displayBounds(lines:List<List<Point>> = emptyList()):MapBounds {
    var left=0.0; var bottom=0.0; var right=width*resolution; var top=height*resolution
    val c=cos(yaw); val s=sin(yaw)
    for(line in lines) for(point in line) {
        val dx=point.x-origin.x; val dy=point.y-origin.y
        val x=c*dx+s*dy; val y=-s*dx+c*dy
        left=min(left,x); right=max(right,x); bottom=min(bottom,y); top=max(top,y)
    }
    return MapBounds(left,bottom,right,top)
}
/** The viewport includes the survey. Pose selection is bounded by the actual grid. */
class MapTransform(val map: GridMap, width: Double, height: Double,
                   zoom: Double = 1.0, pan: Point = Point(0.0,0.0), bounds: MapBounds = map.displayBounds()) {
    val scale = min((width-48).coerceAtLeast(1.0)/(bounds.right-bounds.left),
                    (height-48).coerceAtLeast(1.0)/(bounds.top-bounds.bottom))*zoom
    val left = width/2-(bounds.left+bounds.right)*scale/2+pan.x
    val bottom = height/2+(bounds.bottom+bounds.top)*scale/2+pan.y
    fun worldToScreen(p: Point): Point {
        val dx=p.x-map.origin.x; val dy=p.y-map.origin.y
        return Point(left+(cos(map.yaw)*dx+sin(map.yaw)*dy)*scale,
                     bottom-(-sin(map.yaw)*dx+cos(map.yaw)*dy)*scale)
    }
    fun screenToWorld(p: Point, bounded: Boolean = false): Point? {
        val x=(p.x-left)/scale; val y=(bottom-p.y)/scale
        if(bounded && (x < 0 || y < 0 || x >= map.width*map.resolution || y >= map.height*map.resolution)) return null
        return Point(map.origin.x+cos(map.yaw)*x-sin(map.yaw)*y,map.origin.y+sin(map.yaw)*x+cos(map.yaw)*y)
    }
}
data class ManualIntent(val direction: String="STOP", val speed: Int=25, val mode: String="BOTH",
                        val brush: Boolean=false, val brushPercent: Int=25,
                        val thrust: Boolean=false, val thrustPercent: Int=25) {
    val active get() = (direction != "STOP" && speed>0) || (brush && brushPercent!=0) || (thrust && thrustPercent!=0)
    fun cleared() = copy(direction="STOP",brush=false,thrust=false)
    fun encode(seq: Long, connectionId:String?=null): JsonObject {
        require(direction in setOf("STOP","FORWARD","REVERSE","LEFT","RIGHT"))
        require(speed in 0..100 && mode in setOf("FRONT","BOTH","BACK"))
        require(brushPercent in -100..100 && thrustPercent in -100..100 && seq >= 0)
        val body=packet("op" to "manual_input", "seq" to seq, "direction" to if(speed==0) "STOP" else direction,
            "speed_percent" to speed,"mode" to mode,"brush_enabled" to brush,
            "brush_percent" to if(brush) brushPercent else 0,"thrust_enabled" to thrust,
            "thrust_percent" to if(thrust) thrustPercent else 0)
        return if(connectionId==null) body else JsonObject(body+("connection_id" to JsonPrimitive(connectionId)))
    }
}
