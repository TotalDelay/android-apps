package com.david.radio.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.david.radio.MainActivity
import com.david.radio.data.RadioBrowser
import com.david.radio.data.Station
import com.david.radio.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

/**
 * The globe, as on the PC's radio (ui/radio.js, globeSkin): turn it with a finger, pinch to zoom,
 * tap a dot to play that station, tap a country to list its stations. Country shapes are Natural
 * Earth's (assets/radio-countries.json, the PC's file); stations come from Radio Browser, the world
 * list cached for a day in the app's files.
 */
private class Country(val code: String, val name: String, val polys: List<List<FloatArray>>, val rings: List<FloatArray>)

private object Geo {
    var countries: List<Country>? = null
    fun load(ctx: Context): List<Country> = countries ?: run {
        val feats = JSONObject(ctx.assets.open("radio-countries.json").bufferedReader().readText()).getJSONArray("features")
        val out = ArrayList<Country>()
        for (i in 0 until feats.length()) {
            val f = feats.getJSONObject(i); val g = f.getJSONObject("geometry"); val pr = f.getJSONObject("properties")
            val c = g.getJSONArray("coordinates")
            val polysJ = if (g.getString("type") == "Polygon") listOf(c) else (0 until c.length()).map { c.getJSONArray(it) }
            // each ring as lon,lat pairs; the outer ring also as x,y,z on the unit sphere
            val polys = polysJ.map { p -> (0 until p.length()).map { r -> val ring = p.getJSONArray(r); FloatArray(ring.length() * 2) { k -> ring.getJSONArray(k / 2).getDouble(k % 2).toFloat() } } }
            out += Country(pr.optString("code").uppercase(), pr.optString("name"), polys, polys.map { xyzOf(it[0]) })
        }
        out.also { countries = it }
    }
    fun xyzOf(lonLat: FloatArray): FloatArray {
        val n = lonLat.size / 2; val o = FloatArray(n * 3)
        for (i in 0 until n) { val lo = Math.toRadians(lonLat[i * 2].toDouble()); val la = Math.toRadians(lonLat[i * 2 + 1].toDouble()); val cl = cos(la)
            o[i * 3] = (cl * cos(lo)).toFloat(); o[i * 3 + 1] = (cl * sin(lo)).toFloat(); o[i * 3 + 2] = sin(la).toFloat() }
        return o
    }
    private fun inRing(lo: Float, la: Float, r: FloatArray): Boolean {
        var ins = false; val n = r.size / 2; var j = n - 1
        for (i in 0 until n) { val xi = r[i * 2]; val yi = r[i * 2 + 1]; val xj = r[j * 2]; val yj = r[j * 2 + 1]
            if ((yi > la) != (yj > la) && lo < (xj - xi) * (la - yi) / (yj - yi) + xi) ins = !ins; j = i }
        return ins
    }
    fun inPoly(lo: Float, la: Float, p: List<FloatArray>) = inRing(lo, la, p[0]) && p.drop(1).none { inRing(lo, la, it) }
    fun countryAt(cs: List<Country>, la: Float, lo: Float) = cs.firstOrNull { c -> c.polys.any { inPoly(lo, la, it) } }
    /** A station without a published place sits at a steady spot inside its country (by its id). */
    private val spots = HashMap<String, Pair<Float, Float>?>()
    fun spotIn(cs: List<Country>, s: Station): Pair<Float, Float>? = spots.getOrPut(s.uuid) {
        val c = cs.firstOrNull { it.code == s.countryCode } ?: return@getOrPut null
        val big = c.polys.maxBy { it[0].size }; val r = big[0]
        var x0 = 999f; var x1 = -999f; var y0 = 999f; var y1 = -999f
        for (i in 0 until r.size / 2) { x0 = min(x0, r[i * 2]); x1 = max(x1, r[i * 2]); y0 = min(y0, r[i * 2 + 1]); y1 = max(y1, r[i * 2 + 1]) }
        for (k in 0 until 40) { val x = x0 + hash(s.uuid + k) * (x1 - x0); val y = y0 + hash("$k${s.uuid}y") * (y1 - y0); if (inPoly(x, y, big)) return@getOrPut y to x }
        (y0 + y1) / 2 to (x0 + x1) / 2
    }
    private fun hash(t: String): Float { var h = 2166136261L.toInt(); for (ch in t) { h = h xor ch.code; h *= 16777619 }; return ((h ushr 1) % 100000) / 100000f }
    val grid: List<FloatArray> by lazy {
        val out = ArrayList<FloatArray>()
        for (la in -60..60 step 30) out += xyzOf(FloatArray(242) { k -> if (k % 2 == 0) -180f + (k / 2) * 3 else la.toFloat() })
        for (lo in -150..180 step 30) out += xyzOf(FloatArray(122) { k -> if (k % 2 == 0) lo.toFloat() else -90f + (k / 2) * 3 })
        out
    }
}

private object World {
    var stations: List<Station>? = null
    suspend fun load(ctx: Context): List<Station> = stations ?: withContext(Dispatchers.IO) {
        val f = File(ctx.filesDir, "world.json")
        val cached = if (f.exists()) runCatching { Station.list(JSONArray(f.readText())) }.getOrNull() else null
        if (cached != null && cached.isNotEmpty() && System.currentTimeMillis() - f.lastModified() < 86_400_000) return@withContext cached.also { stations = it }
        try { RadioBrowser.world().also { if (it.isNotEmpty()) { f.writeText(Station.toArray(it).toString()); stations = it } } }
        catch (e: Exception) { if (!cached.isNullOrEmpty()) cached.also { stations = it } else throw e }
    }
}

private class Dot(val s: Station, val pin: Boolean, val x: Float, val y: Float, val z: Float) { var sx = 0f; var sy = 0f; var vis = false; var d = 0f }

@Composable
fun GlobeTab(a: MainActivity, store: Store, now: com.david.radio.Now) {
    val ctx = LocalContext.current
    val pins by store.pins.collectAsStateWithLifecycle()
    var cs by remember { mutableStateOf(Geo.countries ?: emptyList()) }
    var world by remember { mutableStateOf(World.stations ?: emptyList()) }
    var err by remember { mutableStateOf("") }
    var lat by rememberSaveable { mutableFloatStateOf(25f) }
    var lon by rememberSaveable { mutableFloatStateOf(15f) }
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    var activeCode by rememberSaveable { mutableStateOf("") }
    var activeName by rememberSaveable { mutableStateOf("") }
    var side by remember { mutableStateOf<List<Station>?>(null) }
    var sideBusy by remember { mutableStateOf(false) }
    var lastTouch by remember { mutableLongStateOf(0L) }
    var target by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var tick by remember { mutableLongStateOf(0L) }
    val tapRadius = with(LocalDensity.current) { 24.dp.toPx() }

    LaunchedEffect(Unit) {
        if (cs.isEmpty()) cs = withContext(Dispatchers.Default) { Geo.load(ctx) }
        if (world.isEmpty()) try { world = World.load(ctx); store.remember(world) } catch (e: Exception) { err = e.message ?: "Stations could not be loaded" }
    }
    LaunchedEffect(activeCode) {
        if (activeCode.isBlank()) { side = null; return@LaunchedEffect }
        sideBusy = true; side = emptyList()
        side = try { RadioBrowser.countryExact(activeCode).also(store::remember) } catch (e: Exception) { err = e.message ?: "Could not load"; emptyList() }
        sideBusy = false
    }
    val dots = remember(cs, world, side, pins, now.station?.uuid) {
        val seen = HashSet<String>(); val out = ArrayList<Dot>()
        val pinIds = pins.map { it.uuid }.toSet()
        for (s in pins + listOfNotNull(now.station) + (side ?: emptyList()) + world) {
            if (!seen.add(s.uuid)) continue
            val ll = if (s.latitude != null && s.longitude != null) s.latitude.toFloat() to s.longitude.toFloat() else if (cs.isNotEmpty()) Geo.spotIn(cs, s) else null
            ll ?: continue
            val la = Math.toRadians(ll.first.toDouble()); val lo = Math.toRadians(ll.second.toDouble()); val cl = cos(la)
            out += Dot(s, s.uuid in pinIds, (cl * cos(lo)).toFloat(), (cl * sin(lo)).toFloat(), sin(la).toFloat())
        }
        out
    }
    // The playing station glides to the middle when it changes.
    var lastCur by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(now.station?.uuid, dots) {
        val s = now.station ?: return@LaunchedEffect
        if (s.uuid == lastCur) return@LaunchedEffect
        val d = dots.firstOrNull { it.s.uuid == s.uuid } ?: return@LaunchedEffect
        val la = Math.toDegrees(asin(d.z.toDouble())).toFloat(); val lo = Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble())).toFloat()
        if (lastCur == null) { lat = la.coerceIn(-70f, 70f); lon = lo } else target = la.coerceIn(-70f, 70f) to lo
        lastCur = s.uuid; lastTouch = System.currentTimeMillis()
    }
    // Frames only while something moves: a glide, the slow idle spin (no country open), the playing pulse.
    LaunchedEffect(Unit) {
        var last = 0L
        while (isActive) {
            val t = withFrameMillisCompat()
            val dt = if (last == 0L) 16f else min(60f, (t - last).toFloat()); last = t
            val tg = target
            if (tg != null) {
                val dl = ((tg.second - lon + 540f) % 360f) - 180f; val da = tg.first - lat; val k = min(1f, dt / 220f)
                lon += dl * k; lat += da * k
                if (abs(dl) < .05f && abs(da) < .05f) target = null
                tick++
            } else if (activeCode.isBlank() && System.currentTimeMillis() - lastTouch > 12_000) {
                lon = (lon - dt * 0.004f / scale + 540f) % 360f - 180f; tick++; delay(40)
            } else if (a.now.value.playing) { tick++; delay(40) } else delay(120)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Canvas(Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val r = min(size.width, size.height) * 0.44f * scale
                        lon = ((lon - pan.x / r * 57.3f) + 540f) % 360f - 180f
                        lat = (lat + pan.y / r * 57.3f).coerceIn(-80f, 80f)
                        scale = (scale * zoom).coerceIn(.7f, 24f)
                        target = null; lastTouch = System.currentTimeMillis(); tick++
                    }
                }
                .pointerInput(cs, dots) {
                    detectTapGestures { p ->
                        lastTouch = System.currentTimeMillis()
                        var best: Dot? = null; var bd = tapRadius * tapRadius
                        for (d in dots) { if (!d.vis) continue; val q = (d.sx - p.x).pow(2) + (d.sy - p.y).pow(2); if (q < bd) { bd = q; best = d } }
                        if (best != null) { val list = side?.takeIf { l -> l.any { it.uuid == best.s.uuid } } ?: listOf(best.s); a.play(best.s, list); return@detectTapGestures }
                        val r = min(size.width, size.height) * 0.44f * scale
                        val nx = (p.x - size.width / 2f) / r; val ny = -(p.y - size.height / 2f) / r; val rho = nx * nx + ny * ny
                        if (rho > 1f) return@detectTapGestures
                        val z = sqrt(1f - rho); val p0 = Math.toRadians(lat.toDouble())
                        val la = Math.toDegrees(asin(ny * cos(p0) + z * sin(p0))).toFloat()
                        val lo = ((Math.toDegrees(Math.toRadians(lon.toDouble()) + atan2(nx.toDouble(), z * cos(p0) - ny * sin(p0))) + 540.0) % 360.0 - 180.0).toFloat()
                        val k = Geo.countryAt(cs, la, lo) ?: return@detectTapGestures
                        if (k.code.length != 2) return@detectTapGestures
                        activeCode = k.code; activeName = k.name; target = la.coerceIn(-70f, 70f) to lo
                    }
                }) {
                tick // redraw on every tick
                val W = size.width; val H = size.height; val r = min(W, H) * 0.44f * scale; val cx = W / 2; val cy = H / 2
                val la = Math.toRadians(lat.toDouble()); val lo = Math.toRadians(lon.toDouble())
                val sla = sin(la).toFloat(); val cla = cos(la).toFloat(); val slo = sin(lo).toFloat(); val clo = cos(lo).toFloat()
                val O = FloatArray(3)
                fun proj(x: Float, y: Float, z: Float) { val hz = x * clo + y * slo; O[0] = y * clo - x * slo; O[1] = cla * z - sla * hz; O[2] = sla * z + cla * hz }
                drawCircle(Brush.radialGradient(listOf(Color(0xFF2A2E38), Panel, Ink), center = Offset(cx - r * .3f, cy - r * .32f), radius = r * 1.3f), r, Offset(cx, cy))
                val clip = Path().apply { addOval(Rect(cx - r, cy - r, cx + r, cy + r)) }
                clipPath(clip) {
                    // grid, one path
                    val g = Path()
                    for (line in Geo.grid) { var on = false; var i = 0
                        while (i < line.size) { proj(line[i], line[i + 1], line[i + 2]); if (O[2] < 0) on = false else { val X = cx + O[0] * r; val Y = cy - O[1] * r; if (on) g.lineTo(X, Y) else g.moveTo(X, Y); on = true }; i += 3 } }
                    drawPath(g, Paper.copy(alpha = .1f), style = Stroke(1f))
                    // countries: every land in one path, the chosen one on top
                    var buf = FloatArray(8192)
                    fun ring(path: Path, ring: FloatArray) {
                        val n = ring.size / 3; if (buf.size < ring.size) buf = FloatArray(ring.size * 2)
                        val P = buf; var hid = -1; var any = false
                        for (i in 0 until n) { proj(ring[i * 3], ring[i * 3 + 1], ring[i * 3 + 2]); P[i * 3] = O[0]; P[i * 3 + 1] = O[1]; P[i * 3 + 2] = O[2]; if (O[2] < 0) { if (hid < 0) hid = i } else any = true }
                        if (!any) return
                        if (hid < 0) { for (i in 0 until n) { val X = cx + P[i * 3] * r; val Y = cy - P[i * 3 + 1] * r; if (i > 0) path.lineTo(X, Y) else path.moveTo(X, Y) }; path.close(); return }
                        // where it goes behind the globe, the outline follows the rim
                        var px = P[hid * 3]; var py = P[hid * 3 + 1]; var pz = P[hid * 3 + 2]; var drawing = false; var a0 = 0f
                        val oval = Rect(cx - r, cy - r, cx + r, cy + r)
                        for (k in 1..n) {
                            val i = (hid + k) % n; val x = P[i * 3]; val y = P[i * 3 + 1]; val z = P[i * 3 + 2]
                            if (pz < 0 && z >= 0) {
                                val t = pz / (pz - z); var ex = px + (x - px) * t; var ey = py + (y - py) * t; val l = hypot(ex, ey).takeIf { it > 0 } ?: 1f; ex /= l; ey /= l
                                a0 = atan2(-ey, ex); path.moveTo(cx + ex * r, cy - ey * r); path.lineTo(cx + x * r, cy - y * r); drawing = true
                            } else if (pz >= 0 && z >= 0 && drawing) path.lineTo(cx + x * r, cy - y * r)
                            else if (pz >= 0 && z < 0 && drawing) {
                                val t = pz / (pz - z); var lx = px + (x - px) * t; var ly = py + (y - py) * t; val l = hypot(lx, ly).takeIf { it > 0 } ?: 1f; lx /= l; ly /= l
                                val a1 = atan2(-ly, lx); val cw = ((a0 - a1) % (2 * PI.toFloat()) + 2 * PI.toFloat()) % (2 * PI.toFloat())
                                val sweep = if (cw > PI) cw - 2 * PI.toFloat() else cw
                                path.lineTo(cx + lx * r, cy - ly * r); path.arcTo(oval, Math.toDegrees(a1.toDouble()).toFloat(), Math.toDegrees(sweep.toDouble()).toFloat(), false); path.close(); drawing = false
                            }
                            px = x; py = y; pz = z
                        }
                    }
                    val land = Path(); var act: Country? = null
                    for (k in cs) { if (k.code == activeCode) { act = k; continue }; for (rg in k.rings) ring(land, rg) }
                    drawPath(land, Paper.copy(alpha = .13f)); drawPath(land, Paper.copy(alpha = .26f), style = Stroke(1.2f))
                    act?.let { k -> val p = Path(); for (rg in k.rings) ring(p, rg); drawPath(p, Amber.copy(alpha = .35f)); drawPath(p, Amber.copy(alpha = .95f), style = Stroke(3f)) }
                    // stations in a few batches: pinned, then by depth
                    val grow = sqrt(scale).times(.9f).coerceIn(1f, 1.6f) * density / 2.6f
                    val B = List(4) { Path() }; var curDot: Dot? = null; val cur = now.station?.uuid
                    for (d in dots) {
                        proj(d.x, d.y, d.z); d.vis = O[2] >= 0; if (!d.vis) continue
                        d.sx = cx + O[0] * r; d.sy = cy - O[1] * r; d.d = O[2]
                        if (d.s.uuid == cur) { curDot = d; continue }
                        val i = if (d.pin) 3 else min(2, (O[2] * 3).toInt()); val rad = (if (i == 3) 3f else 1.2f + i * .45f) * grow * 2.2f
                        B[i].addOval(Rect(d.sx - rad, d.sy - rad, d.sx + rad, d.sy + rad))
                    }
                    B.forEachIndexed { i, p -> drawPath(p, if (i == 3) Amber.copy(alpha = .9f) else Paper.copy(alpha = .3f + i * .22f)) }
                    curDot?.let { d ->
                        val pulse = if (now.playing) ((System.currentTimeMillis() % 1400) / 1400f) else 0f
                        drawCircle(Amber, 4.4f * density, Offset(d.sx, d.sy))
                        drawCircle(Amber.copy(alpha = .75f - pulse * .6f), (9f + pulse * 14f) * density, Offset(d.sx, d.sy), style = Stroke(1.4f * density))
                    }
                }
                drawCircle(Paper.copy(alpha = .35f), r, Offset(cx, cy), style = Stroke(1.5f))
            }
            Text(when { err.isNotBlank() && world.isEmpty() -> err; world.isEmpty() -> "Loading stations…"; else -> "${dots.size} stations" },
                color = Dim, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.align(Alignment.TopStart).padding(14.dp))
            if (side == null) Text("Turn · pinch · tap a dot or a country", color = Dim, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
        }
        val list = side
        if (list != null) {
            Column(Modifier.fillMaxWidth().weight(1f).border(1.dp, Line)) {
                Row(Modifier.fillMaxWidth().background(Panel).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${activeName.uppercase()}${if (sideBusy) "" else " · ${list.size} STATIONS"}", fontSize = 12.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.SemiBold,
                        color = Amber, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                    Box(Modifier.size(44.dp).clickable { activeCode = ""; activeName = "" }, contentAlignment = Alignment.Center) { Icon(Icons.Default.Close, "Close the list", tint = Fog) }
                }
                if (sideBusy) Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Amber, strokeWidth = 2.dp) }
                else StationList(list, now, store, empty = "No stations here.") { s -> a.play(s, list) }
            }
        }
    }
}

private suspend fun withFrameMillisCompat(): Long = androidx.compose.runtime.withFrameMillis { it }
