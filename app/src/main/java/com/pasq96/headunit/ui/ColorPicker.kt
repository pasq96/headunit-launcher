package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.pasq96.headunit.R
import com.pasq96.headunit.data.ACCENTS
import com.pasq96.headunit.data.accentArgb
import com.pasq96.headunit.data.K
import com.pasq96.headunit.data.Prefs
import kotlinx.coroutines.flow.map

private val PickerW = 460.dp

private val SvHeight = 200.dp

// ---- custom accent colour: saturation/value square + hue bar ----

@Composable
internal fun ColorPicker(vm: LauncherHub, p: Prefs) {
    val init = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(p.accentArgb, it) } }
    var h by remember { mutableFloatStateOf(init[0]) }
    var sat by remember { mutableFloatStateOf(init[1]) }
    var v by remember { mutableFloatStateOf(init[2].coerceAtLeast(MIN_V)) }
    var sv by remember { mutableStateOf(IntSize(1, 1)) }
    var hb by remember { mutableIntStateOf(1) }
    val color = Color.hsv(h, sat, v)
    val close = { vm.colorPicker = false }
    val setSv = { o: Offset -> sat = (o.x / sv.width).coerceIn(0f, 1f); v = (1f - o.y / sv.height).coerceIn(MIN_V, 1f) }
    val setHue = { x: Float -> h = (x / hb * 360f).coerceIn(0f, 359.9f) }
    val ring = TextHi
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(PickerW).card(Rad.l)
                .swallowTaps().padding(Sp.xl),
            Arrangement.spacedBy(Sp.m),
        ) {
            Labeled(str(R.string.color_pick_title), G.THEME, TextHi, T.title.size, T.title.bold, Ico.m)
            Canvas(
                Modifier.fillMaxWidth().height(SvHeight).clip(RoundedCornerShape(Rad.s)).onSizeChanged { sv = it }
                    .pointerInput(Unit) { detectTapGestures { setSv(it) } }
                    .pointerInput(Unit) { detectDragGestures { c, _ -> c.consume(); setSv(c.position) } },
            ) {
                drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(h, 1f, 1f))))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val c = Offset(sat * size.width, (1f - v) * size.height)
                drawCircle(Color.Black, 8.dp.toPx(), c, style = Stroke(2.dp.toPx())); drawCircle(Color.White, 6.5.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            }
            Canvas(
                Modifier.fillMaxWidth().height(Ico.l).clip(CircleShape).onSizeChanged { hb = it.width.coerceAtLeast(1) }
                    .pointerInput(Unit) { detectTapGestures { setHue(it.x) } }
                    .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> c.consume(); setHue(c.position.x) } },
            ) {
                drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) }))
                val x = h / 360f * size.width
                drawCircle(ring, 8.dp.toPx(), Offset(x, size.height / 2), style = Stroke(2.dp.toPx()))
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
                Box(Modifier.size(Ico.l).clip(CircleShape).background(color))
                Txt("#%06X".format(color.toArgb() and 0xFFFFFF), T.value)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.m)) {
                Button(str(R.string.cancel), color, close, Modifier.weight(1f), style = BtnStyle.Secondary)
                Button(str(R.string.color_apply), color, { vm.set(K.accentCustom, color.toArgb()); vm.set(K.accent, ACCENTS.size); close() }, Modifier.weight(1f))
            }
        }
    }
}

// minimum brightness keeps text on accent fills and the accent itself readable on the dark theme
private const val MIN_V = 0.35f
