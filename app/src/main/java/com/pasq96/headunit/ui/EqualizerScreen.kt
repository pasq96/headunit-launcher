package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.audio.EqInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.core.content.ContextCompat
import com.pasq96.headunit.R
import com.pasq96.headunit.audio.AudioFx

/** Everything read from the firmware when the screen opens (binder calls: done off the main thread). */
private class EqInit(
    val info: EqInfo?, val style: Int, val vals: IntArray, val loud: Boolean, val sub: Boolean, val subOk: Boolean,
    val loudRange: IntRange?, val loudLevel: Int,
)

@Composable
internal fun EqualizerScreen(vm: LauncherHub, accent: Color) {
    val fx = vm.audio
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val init by produceState<EqInit?>(null) {
        value = withContext(Dispatchers.IO) {
            val info = fx.info()
            val st = fx.currentStyle()
            EqInit(info, st, fx.values(st) ?: IntArray(0), fx.loudness(), fx.sub(), fx.subSupported(), fx.loudnessRange(), fx.loudnessLevel())
        }
    }
    val fxErr by fx.error.collectAsStateWithLifecycle()
    NativeFrame(vm, str(R.string.app_eq)) {
        val i = init
        if (i?.info != null) fxErr?.let { Txt(it, 13, Warn, maxLines = 2) }
        if (i == null) Box(Modifier.fillMaxSize(), Alignment.Center) { Txt("…", 24, TextLo) }
        else if (i.info == null) EmptyState(G.EQ, str(R.string.eq_unavailable), action = fxErr?.let { e -> { Txt(e, T.caption, TextLo, maxLines = 2) } })
        else EqBody(fx, i, accent, ctx, scope)
    }
}

@Composable
private fun EqBody(fx: AudioFx, i: EqInit, accent: Color, ctx: Context, scope: CoroutineScope) {
    val info = i.info ?: return
    var tab by remember { mutableIntStateOf(0) }
    var style by remember { mutableIntStateOf(i.style) }
    val vals = remember { mutableStateListOf<Int>().also { l -> l.addAll(i.vals.toList()) } }
    var loud by remember { mutableStateOf(i.loud) }
    var loudLevel by remember { mutableIntStateOf(i.loudLevel) }
    var sub by remember { mutableStateOf(i.sub) }
    var edited by remember { mutableStateOf(0L) }
    var genre by remember { mutableStateOf<EqPreset?>(null) }
    var genreOpen by remember { mutableStateOf(false) }

    fun load(s: Int, v: IntArray?) { style = s; if (v != null) { vals.clear(); vals.addAll(v.toList()) } }

    // follow changes made elsewhere (steering wheel, stock app); ignore echoes of our own edits
    DisposableEffect(Unit) {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (System.currentTimeMillis() - edited < 800) return
                scope.launch {
                    val r = withContext(Dispatchers.IO) { val s = fx.currentStyle(); Triple(s, fx.values(s), fx.loudness() to fx.sub()) }
                    load(r.first, r.second); loud = r.third.first; sub = r.third.second
                }
            }
        }
        ContextCompat.registerReceiver(ctx, rx, IntentFilter(AudioFx.ACTION_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        onDispose { runCatching { ctx.unregisterReceiver(rx) } }
    }

    val setBand = { b: Int, v: Int ->
        if (b in vals.indices && vals[b] != v) {
            vals[b] = v; style = AudioFx.CUSTOM; genre = null; edited = System.currentTimeMillis()
            fx.setValues(AudioFx.CUSTOM, vals.toIntArray())
        }
    }

    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Chip("EQ", tab == 0, accent, icon = G.EQ) { tab = 0 }
        Chip(str(R.string.eq_balance), tab == 1, accent, icon = G.SPLIT) { tab = 1 }
        Box(Modifier.width(18.dp))
        Chip(str(R.string.eq_loudness), loud, accent) { loud = !loud; fx.setLoudness(loud) }
        if (i.subOk) Chip(str(R.string.eq_sub), sub, accent) { sub = !sub; fx.setSub(sub) }
    }
    if (tab == 0) {
        // genre selector: one button, the list opens over the sliders (a scrolling chip row measures to zero width here)
        Box(Modifier.fillMaxWidth().padding(top = 12.dp).zIndex(1f)) {
            val styleIdx = info.styles.indexOf(style)
            val styleName = info.titleRes.getOrNull(styleIdx)?.takeIf { it != 0 }?.let { str(it) } ?: if (style == AudioFx.CUSTOM) str(R.string.eq_custom) else "EQ $style"
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip(str(R.string.eq_genre) + ": " + (genre?.let { str(it.label) } ?: styleName), genreOpen, accent, icon = if (genreOpen) G.UP else G.DOWN) { genreOpen = !genreOpen }
                Chip(str(R.string.eq_reset), false, accent, icon = G.REFRESH) {
                    genre = EqPreset.FLAT; edited = System.currentTimeMillis()
                    scope.launch { val v = withContext(Dispatchers.IO) { fx.reset() }; if (v != null) load(AudioFx.FLAT, v) }
                }
                i.loudRange?.let { r ->
                    Txt(str(R.string.eq_loudness_level), 14, TextLo)
                    Box(Modifier.width(220.dp)) {
                        SimpleSlider((loudLevel - r.first).toFloat() / (r.last - r.first), accent, {
                            loudLevel = r.first + (it * (r.last - r.first)).roundToInt(); fx.setLoudnessLevel(loudLevel)
                        })
                    }
                }
            }
            if (genreOpen) Column(
                Modifier.padding(top = 54.dp).clip(RoundedCornerShape(18.dp)).background(Surface2).padding(12.dp),
                Arrangement.spacedBy(8.dp),
            ) {
                // firmware styles: selecting one writes its own stored curve, same as the stock title buttons
                val fw = info.styles.indices.filter { info.styles[it] != AudioFx.CUSTOM && info.titleRes[it] != 0 }
                if (fw.isNotEmpty()) {
                    Txt(str(R.string.eq_styles), 13, TextLo)
                    fw.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                            row.forEach { k ->
                                Box(Modifier.weight(1f)) {
                                    Chip(str(info.titleRes[k]), genre == null && style == info.styles[k], accent) {
                                        edited = System.currentTimeMillis(); genre = null; genreOpen = false
                                        scope.launch { val v = withContext(Dispatchers.IO) { fx.select(info.styles[k]) }; load(info.styles[k], v) }
                                    }
                                }
                            }
                            repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                        }
                    }
                    Txt(str(R.string.eq_genre), 13, TextLo)
                }
                EqPreset.entries.chunked(5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        row.forEach { pr ->
                            Box(Modifier.weight(1f)) {
                                Chip(str(pr.label), genre == pr, accent) {
                                    val v = IntArray(info.hzs.size) { b -> pr.gain(parseHz(info.hzs[b])).roundToInt().coerceIn(info.min, info.max) }
                                    edited = System.currentTimeMillis()
                                    fx.setValues(AudioFx.CUSTOM, v); load(AudioFx.CUSTOM, v); genre = pr; genreOpen = false
                                }
                            }
                        }
                    }
                }
            }
        }
        Bands(info.hzs, vals, info.min, info.max, accent, setBand)
    } else {
        BalancePad(fx, accent)
    }
}

@Composable
private fun Bands(hzs: List<String>, vals: List<Int>, min: Int, max: Int, accent: Color, onSet: (Int, Int) -> Unit) {
    val n = hzs.size.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = 10.dp)) {
        val bandW = maxOf(58.dp, maxWidth / n)
        Box(Modifier.fillMaxHeight().horizontalScroll(rememberScrollState())) {
            Box(Modifier.width(bandW * n).fillMaxHeight()) {
                // response curve behind the sliders, same x spacing so knobs sit on it
                EqCurve(vals, n, min, max, accent, Modifier.fillMaxSize().padding(top = 26.dp, bottom = 34.dp))
                Row(Modifier.fillMaxSize()) {
                    for (i in 0 until n) Band(hzs[i], vals.getOrElse(i) { 0 }, min, max, accent, Modifier.width(bandW)) { onSet(i, it) }
                }
            }
        }
    }
}

/** Smooth response curve through the band values; paths, brush and stroke are built once per size, the draw itself allocates nothing. */
@Composable
private fun EqCurve(vals: List<Int>, bands: Int, min: Int, max: Int, accent: Color, modifier: Modifier) {
    val grid = TextLo.copy(alpha = 0.25f)
    Box(
        modifier.drawWithCache {
            val line = Path(); val fill = Path()
            val stroke = Stroke(5f, cap = StrokeCap.Round)
            val brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.30f), Color.Transparent), 0f, size.height)
            val mid = Offset(0f, size.height / 2); val midEnd = Offset(size.width, size.height / 2)
            onDrawBehind {
                drawLine(grid, mid, midEnd, 2f)
                if (vals.size < 2) return@onDrawBehind
                curve(line, vals, bands, min, max, size.width, size.height)
                fill.rewind(); fill.addPath(line)
                fill.lineTo((vals.size - 0.5f) / bands * size.width, size.height); fill.lineTo(0.5f / bands * size.width, size.height); fill.close()
                drawPath(fill, brush)
                drawPath(line, accent, style = stroke)
            }
        },
    )
}

/** Catmull-Rom through the band points, as cubic segments (no intermediate collections). */
private fun curve(out: Path, v: List<Int>, bands: Int, min: Int, max: Int, w: Float, h: Float) {
    val span = (max - min).coerceAtLeast(1).toFloat()
    val last = v.lastIndex
    fun x(i: Int) = (i + 0.5f) / bands * w
    fun y(i: Int) = (max - v[i]) / span * h
    out.rewind()
    out.moveTo(x(0), y(0))
    for (i in 0 until last) {
        val a = maxOf(i - 1, 0); val d = minOf(i + 2, last)
        out.cubicTo(
            x(i) + (x(i + 1) - x(a)) / 6f, y(i) + (y(i + 1) - y(a)) / 6f,
            x(i + 1) - (x(d) - x(i)) / 6f, y(i + 1) - (y(d) - y(i)) / 6f,
            x(i + 1), y(i + 1),
        )
    }
}

@Composable
private fun Band(label: String, v: Int, min: Int, max: Int, accent: Color, modifier: Modifier, onSet: (Int) -> Unit) {
    Column(modifier.fillMaxHeight(), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
        Txt(if (v > 0) "+$v" else "$v", 15, if (v == 0) TextLo else TextHi, bold = true, modifier = Modifier.height(26.dp))
        val rail = TextLo.copy(alpha = 0.22f)
        Canvas(
            Modifier.weight(1f).width(bandWidthTouch)
                .pointerInput(min, max) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        fun at(y: Float) = (max - (y / size.height).coerceIn(0f, 1f) * (max - min)).let { Math.round(it) }.coerceIn(min, max)
                        onSet(at(d.position.y)); d.consume()
                        do {
                            val c = awaitPointerEvent().changes.first()
                            if (c.pressed) { onSet(at(c.position.y)); c.consume() }
                        } while (c.pressed)
                    }
                },
        ) {
            val cx = size.width / 2; val ky = (max - v).toFloat() / (max - min).coerceAtLeast(1) * size.height
            drawLine(rail, Offset(cx, 0f), Offset(cx, size.height), 8f, StrokeCap.Round)
            drawLine(accent, Offset(cx, size.height / 2), Offset(cx, ky), 8f, StrokeCap.Round)
            drawCircle(Color.Black.copy(alpha = 0.35f), 19f, Offset(cx, ky + 2f))
            drawCircle(accent, 17f, Offset(cx, ky))
            drawCircle(Color.White.copy(alpha = 0.9f), 6f, Offset(cx, ky))
        }
        Txt(label, 13, TextLo, modifier = Modifier.height(34.dp).padding(top = 10.dp))
    }
}

private val bandWidthTouch = 44.dp

@Composable
private fun BalancePad(fx: AudioFx, accent: Color) {
    val init by produceState<Triple<Int, Int, Pair<Int, Int>>?>(null) {
        value = withContext(Dispatchers.IO) { val r = fx.balanceRect(); Triple(r.first, r.second, fx.balancePos()) }
    }
    val b = init ?: return
    BalanceField(fx, accent, b.first, b.second, b.third)
}

@Composable
private fun BalanceField(fx: AudioFx, accent: Color, rw: Int, rh: Int, start: Pair<Int, Int>) {
    var pos by remember { mutableStateOf(start) }
    val apply = { x: Int, y: Int -> pos = x to y; fx.setBalance(x, y) }
    Row(Modifier.fillMaxSize().padding(top = 14.dp), Arrangement.spacedBy(20.dp)) {
        Box(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Surface2)
                .pointerInput(rw, rh) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        // same axes as the stock view: vertical = left/right value (first range), horizontal = front/back (second)
                        fun go(o: Offset) = apply(
                            Math.round((o.y / size.height).coerceIn(0f, 1f) * rw),
                            Math.round((o.x / size.width).coerceIn(0f, 1f) * rh),
                        )
                        go(d.position); d.consume()
                        do {
                            val c = awaitPointerEvent().changes.first()
                            if (c.pressed) { go(c.position); c.consume() }
                        } while (c.pressed)
                    }
                },
        ) {
            val g = TextLo.copy(alpha = 0.22f)
            Canvas(Modifier.fillMaxSize()) {
                for (i in 1..3) {
                    drawLine(g, Offset(size.width * i / 4, 0f), Offset(size.width * i / 4, size.height), 2f)
                    drawLine(g, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 2f)
                }
                val p = Offset(pos.second.toFloat() / rh.coerceAtLeast(1) * size.width, pos.first.toFloat() / rw.coerceAtLeast(1) * size.height)
                drawLine(accent.copy(alpha = 0.45f), Offset(p.x, 0f), Offset(p.x, size.height), 3f)
                drawLine(accent.copy(alpha = 0.45f), Offset(0f, p.y), Offset(size.width, p.y), 3f)
                drawCircle(accent.copy(alpha = 0.25f), 46f, p)
                drawCircle(accent, 24f, p)
                drawCircle(Color.White.copy(alpha = 0.9f), 8f, p)
            }
        }
        Column(Modifier.width(180.dp).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) {
            Chip(str(R.string.bal_center), false, accent, height = 52.dp, icon = G.SPLIT) { apply(rw / 2, rh / 2) }
        }
    }
}

/** "63" -> 63 Hz, "1.6k" -> 1600 Hz. */
private fun parseHz(t: String): Float {
    val k = t.trim().lowercase().endsWith("k")
    return (t.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 1000f) * if (k) 1000f else 1f
}

/** Gain in dB for a band centre; smooth shapes over log-frequency so they fit any band layout. */
private enum class EqPreset(val label: Int, val gain: (Float) -> Float) {
    FLAT(R.string.eq_p_flat, { 0f }),
    POP(R.string.eq_p_pop, { f -> 4f * ramp(f, 150f, 50f) + 5f * bump(f, 1500f, 1.3f) + 3f * ramp(f, 4000f, 9000f) - 2f * bump(f, 120f, 0.5f) }),
    ROCK(R.string.eq_p_rock, { f -> 8f * ramp(f, 200f, 60f) - 4f * bump(f, 800f, 1.2f) + 7f * ramp(f, 3000f, 8000f) }),
    DANCE(R.string.eq_p_dance, { f -> 8f * bump(f, 70f, 1.2f) + 2f * ramp(f, 150f, 50f) - 2f * bump(f, 500f, 1.2f) + 4f * ramp(f, 4000f, 10000f) }),
    HOUSE(R.string.eq_p_house, { f -> 8f * bump(f, 60f, 1f) - 3f * bump(f, 300f, 1.3f) + 2f * bump(f, 2500f, 1.2f) + 5f * ramp(f, 6000f, 13000f) }),
    ELECTRONIC(R.string.eq_p_electronic, { f -> 7f * ramp(f, 140f, 45f) - 3f * bump(f, 600f, 1.3f) + 2f * bump(f, 3500f, 1f) + 6f * ramp(f, 5000f, 12000f) }),
    TECHNO(R.string.eq_p_techno, { f -> 9f * bump(f, 55f, 1.1f) + 3f * ramp(f, 120f, 40f) - 4f * bump(f, 350f, 1.2f) + 2f * bump(f, 3000f, 1f) + 5f * ramp(f, 6000f, 14000f) }),
    TRANCE(R.string.eq_p_trance, { f -> 6f * bump(f, 65f, 1.1f) - 2f * bump(f, 400f, 1.2f) + 4f * bump(f, 2500f, 1.3f) + 6f * ramp(f, 6000f, 13000f) }),
    HIPHOP(R.string.eq_p_hiphop, { f -> 9f * ramp(f, 150f, 45f) - 2f * bump(f, 400f, 1.2f) + 2f * bump(f, 2000f, 1.2f) + 2f * ramp(f, 6000f, 12000f) }),
    BASS(R.string.eq_p_bass, { f -> 10f * ramp(f, 250f, 60f) }),
}

/** 1 below [full], 0 above [zero] when full > zero (and mirrored), smooth in log-frequency. */
private fun ramp(f: Float, from: Float, to: Float): Float {
    val a = kotlin.math.log10(from); val b = kotlin.math.log10(to); val x = kotlin.math.log10(f.coerceAtLeast(1f))
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

/** Bell around [centre] with a width in octaves. */
private fun bump(f: Float, centre: Float, octaves: Float): Float {
    val d = (kotlin.math.log10(f.coerceAtLeast(1f)) - kotlin.math.log10(centre)) / (octaves * 0.30103f)
    return kotlin.math.exp(-d * d)
}
