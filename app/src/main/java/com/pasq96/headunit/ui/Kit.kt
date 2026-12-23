package com.pasq96.headunit.ui

import androidx.compose.foundation.border
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.graphics.lerp
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin
import com.pasq96.headunit.R

@Composable
fun Txt(
    text: String, size: Int = T.body.size, color: Color = TextHi, bold: Boolean = false,
    modifier: Modifier = Modifier, maxLines: Int = 1, align: TextAlign = TextAlign.Unspecified,
) = BasicText(
    text, modifier,
    // tabular figures keep clocks, times and frequencies from jittering; large sizes are set a touch tighter
    TextStyle(color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = align,
        fontFeatureSettings = "tnum", letterSpacing = if (size >= T.headline.size) (-0.01f).em else TextUnit.Unspecified),
    overflow = TextOverflow.Ellipsis, maxLines = maxLines,
)

/** Semantic overload: `Txt(text, T.body)`. */
@Composable
fun Txt(
    text: String, style: TextSpec, color: Color = TextHi,
    modifier: Modifier = Modifier, maxLines: Int = 1, align: TextAlign = TextAlign.Unspecified,
) = Txt(text, style.size, color, style.bold, modifier, maxLines, align)

// ---- icons drawn on Canvas: no icon library, no font glyph dependency ----

enum class G { GRID, GAUGE, GEAR, SPLIT, SOLO_L, SOLO_R, PLAY, PAUSE, NEXT, PREV, CLOSE, SEEK_UP, SEEK_DOWN, STEP_UP, STEP_DOWN, EQ, FOLDER, SHUFFLE, REPEAT, CHEV_L, CHEV_R,
    INFO, TRASH, STOP, DATA, REFRESH, PIN, NAV, MUSIC, THEME, GLOBE, LED, DOCK, RADIO, CLOCK, POWER, SHIELD, SUN, WARN, CHECK, SIZE, SWAP, WIFI, BT, HOTSPOT, EYE, EYE_OFF, UP, DOWN, DEV, PHONE, BACKSPACE, PERSON, HEART }

@Composable
fun Glyph(g: G, color: Color, size: Dp = Ico.btn, desc: String? = null) =
    Canvas(if (desc == null) Modifier.size(size) else Modifier.size(size).semantics { contentDescription = desc }) { drawGlyph(g, color) }

/** Cog outline in unit space (scaled at draw time): 8 trapezoid teeth around a body, centre hole cut with even-odd fill. */
private val GearPath: Path by lazy {
    Path().apply {
        fillType = PathFillType.EvenOdd
        for (k in 0 until 8) for ((da, r) in listOf(-17.0 to 0.34, -10.0 to 0.46, 10.0 to 0.46, 17.0 to 0.34)) {
            val a = Math.toRadians(k * 45.0 + da)
            val x = 0.5f + cos(a).toFloat() * r.toFloat(); val y = 0.5f + sin(a).toFloat() * r.toFloat()
            if (k == 0 && da == -17.0) moveTo(x, y) else lineTo(x, y)
        }
        close()
        addOval(Rect(Offset(0.5f, 0.5f), 0.14f))
    }
}

/** Material "call" handset, 24-unit grid (parsed once). */
private val PhonePath: Path by lazy {
    androidx.compose.ui.graphics.vector.PathParser().parsePathString(
        "M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z",
    ).toPath()
}

private fun DrawScope.drawGlyph(g: G, c: Color) {
    val w = size.width; val h = size.height; val sw = w * 0.09f
    when (g) {
        G.GRID -> for (i in 0..2) for (j in 0..2) drawCircle(c, w * 0.09f, Offset(w * (0.2f + 0.3f * i), h * (0.2f + 0.3f * j)))
        G.GAUGE -> {
            drawArc(c, 180f, 180f, false, Offset(w * 0.1f, h * 0.2f), Size(w * 0.8f, h * 0.8f), style = Stroke(sw, cap = StrokeCap.Round))
            drawLine(c, Offset(w * 0.5f, h * 0.6f), Offset(w * 0.72f, h * 0.38f), sw, StrokeCap.Round)
        }
        G.GEAR -> scale(w, Offset.Zero) { drawPath(GearPath, c) }
        G.DEV -> {
            drawPath(Path().apply { moveTo(w * 0.34f, h * 0.26f); lineTo(w * 0.1f, h * 0.5f); lineTo(w * 0.34f, h * 0.74f) }, c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(Path().apply { moveTo(w * 0.66f, h * 0.26f); lineTo(w * 0.9f, h * 0.5f); lineTo(w * 0.66f, h * 0.74f) }, c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(c, Offset(w * 0.56f, h * 0.2f), Offset(w * 0.44f, h * 0.8f), sw, StrokeCap.Round)
        }
        G.SPLIT, G.SOLO_L, G.SOLO_R -> {
            val r = CornerRadius(w * 0.06f)
            val l = Offset(w * 0.08f, h * 0.22f); val rt = Offset(w * 0.54f, h * 0.22f); val s = Size(w * 0.38f, h * 0.56f)
            val fillL = g != G.SOLO_R; val fillR = g != G.SOLO_L
            if (fillL) drawRoundRect(c, l, s, r) else drawRoundRect(c, l, s, r, style = Stroke(sw * 0.6f))
            if (fillR) drawRoundRect(c, rt, s, r) else drawRoundRect(c, rt, s, r, style = Stroke(sw * 0.6f))
        }
        G.PLAY -> drawPath(Path().apply { moveTo(w * 0.28f, h * 0.18f); lineTo(w * 0.82f, h * 0.5f); lineTo(w * 0.28f, h * 0.82f); close() }, c)
        G.PAUSE -> { drawRect(c, Offset(w * 0.25f, h * 0.18f), Size(w * 0.17f, h * 0.64f)); drawRect(c, Offset(w * 0.58f, h * 0.18f), Size(w * 0.17f, h * 0.64f)) }
        G.NEXT -> { drawPath(Path().apply { moveTo(w * 0.2f, h * 0.2f); lineTo(w * 0.7f, h * 0.5f); lineTo(w * 0.2f, h * 0.8f); close() }, c); drawRect(c, Offset(w * 0.74f, h * 0.2f), Size(w * 0.09f, h * 0.6f)) }
        G.PREV -> { drawPath(Path().apply { moveTo(w * 0.8f, h * 0.2f); lineTo(w * 0.3f, h * 0.5f); lineTo(w * 0.8f, h * 0.8f); close() }, c); drawRect(c, Offset(w * 0.17f, h * 0.2f), Size(w * 0.09f, h * 0.6f)) }
        G.STEP_UP -> drawPath(Path().apply { moveTo(w * 0.28f, h * 0.2f); lineTo(w * 0.78f, h * 0.5f); lineTo(w * 0.28f, h * 0.8f); close() }, c)
        G.STEP_DOWN -> drawPath(Path().apply { moveTo(w * 0.72f, h * 0.2f); lineTo(w * 0.22f, h * 0.5f); lineTo(w * 0.72f, h * 0.8f); close() }, c)
        G.EQ -> for ((x, y) in listOf(0.22f to 0.62f, 0.5f to 0.34f, 0.78f to 0.54f)) {
            drawLine(c, Offset(w * x, h * 0.14f), Offset(w * x, h * 0.86f), sw, StrokeCap.Round); drawCircle(c, w * 0.11f, Offset(w * x, h * y))
        }
        G.FOLDER -> drawPath(Path().apply {
            moveTo(w * 0.1f, h * 0.24f); lineTo(w * 0.4f, h * 0.24f); lineTo(w * 0.5f, h * 0.36f); lineTo(w * 0.9f, h * 0.36f)
            lineTo(w * 0.9f, h * 0.8f); lineTo(w * 0.1f, h * 0.8f); close()
        }, c, style = Stroke(sw, join = StrokeJoin.Round))
        G.SHUFFLE -> {
            drawPath(Path().apply { moveTo(w * 0.12f, h * 0.3f); lineTo(w * 0.36f, h * 0.3f); lineTo(w * 0.64f, h * 0.7f); lineTo(w * 0.8f, h * 0.7f) }, c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(Path().apply { moveTo(w * 0.12f, h * 0.7f); lineTo(w * 0.36f, h * 0.7f); lineTo(w * 0.64f, h * 0.3f); lineTo(w * 0.8f, h * 0.3f) }, c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(Path().apply { moveTo(w * 0.78f, h * 0.18f); lineTo(w * 0.92f, h * 0.3f); lineTo(w * 0.78f, h * 0.42f); close() }, c)
            drawPath(Path().apply { moveTo(w * 0.78f, h * 0.58f); lineTo(w * 0.92f, h * 0.7f); lineTo(w * 0.78f, h * 0.82f); close() }, c)
        }
        G.REPEAT -> {
            drawArc(c, 20f, 300f, false, Offset(w * 0.18f, h * 0.2f), Size(w * 0.64f, h * 0.6f), style = Stroke(sw, cap = StrokeCap.Round))
            drawPath(Path().apply { moveTo(w * 0.62f, h * 0.06f); lineTo(w * 0.84f, h * 0.2f); lineTo(w * 0.62f, h * 0.34f); close() }, c)
        }
        G.SEEK_UP -> for (x in listOf(0.12f, 0.46f)) drawPath(Path().apply { moveTo(w * x, h * 0.22f); lineTo(w * (x + 0.4f), h * 0.5f); lineTo(w * x, h * 0.78f); close() }, c)
        G.SEEK_DOWN -> for (x in listOf(0.48f, 0.14f)) drawPath(Path().apply { moveTo(w * (x + 0.4f), h * 0.22f); lineTo(w * x, h * 0.5f); lineTo(w * (x + 0.4f), h * 0.78f); close() }, c)
        G.INFO -> { drawCircle(c, w * 0.4f, style = Stroke(sw)); drawCircle(c, w * 0.05f, Offset(w * 0.5f, h * 0.32f)); drawLine(c, Offset(w * 0.5f, h * 0.46f), Offset(w * 0.5f, h * 0.7f), sw, StrokeCap.Round) }
        G.TRASH -> {
            drawLine(c, Offset(w * 0.18f, h * 0.27f), Offset(w * 0.82f, h * 0.27f), sw, StrokeCap.Round)
            drawLine(c, Offset(w * 0.4f, h * 0.17f), Offset(w * 0.6f, h * 0.17f), sw, StrokeCap.Round)
            drawPath(Path().apply { moveTo(w * 0.26f, h * 0.36f); lineTo(w * 0.31f, h * 0.84f); lineTo(w * 0.69f, h * 0.84f); lineTo(w * 0.74f, h * 0.36f) }, c, style = Stroke(sw, cap = StrokeCap.Round))
        }
        G.STOP -> { drawCircle(c, w * 0.4f, style = Stroke(sw)); drawRoundRect(c, Offset(w * 0.35f, h * 0.35f), Size(w * 0.3f, h * 0.3f), CornerRadius(w * 0.04f)) }
        G.DATA -> {
            drawOval(c, Offset(w * 0.22f, h * 0.14f), Size(w * 0.56f, h * 0.22f), style = Stroke(sw))
            drawLine(c, Offset(w * 0.22f, h * 0.25f), Offset(w * 0.22f, h * 0.75f), sw); drawLine(c, Offset(w * 0.78f, h * 0.25f), Offset(w * 0.78f, h * 0.75f), sw)
            drawArc(c, 0f, 180f, false, Offset(w * 0.22f, h * 0.64f), Size(w * 0.56f, h * 0.22f), style = Stroke(sw))
        }
        G.REFRESH -> {
            drawArc(c, -60f, 280f, false, Offset(w * 0.18f, h * 0.18f), Size(w * 0.64f, h * 0.64f), style = Stroke(sw, cap = StrokeCap.Round))
            drawPath(Path().apply { moveTo(w * 0.62f, h * 0.1f); lineTo(w * 0.86f, h * 0.2f); lineTo(w * 0.66f, h * 0.36f); close() }, c)
        }
        G.PIN -> { drawCircle(c, w * 0.17f, Offset(w * 0.5f, h * 0.3f)); drawLine(c, Offset(w * 0.5f, h * 0.45f), Offset(w * 0.5f, h * 0.86f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.3f, h * 0.5f), Offset(w * 0.7f, h * 0.5f), sw, StrokeCap.Round) }
        G.NAV -> drawPath(Path().apply { moveTo(w * 0.5f, h * 0.1f); lineTo(w * 0.8f, h * 0.88f); lineTo(w * 0.5f, h * 0.68f); lineTo(w * 0.2f, h * 0.88f); close() }, c)
        G.MUSIC -> { drawCircle(c, w * 0.15f, Offset(w * 0.34f, h * 0.76f)); drawLine(c, Offset(w * 0.48f, h * 0.76f), Offset(w * 0.48f, h * 0.16f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.48f, h * 0.16f), Offset(w * 0.76f, h * 0.3f), sw * 1.3f, StrokeCap.Round) }
        G.THEME -> { drawCircle(c, w * 0.38f, style = Stroke(sw)); drawArc(c, 90f, 180f, true, Offset(w * 0.12f, h * 0.12f), Size(w * 0.76f, h * 0.76f)) }
        G.GLOBE -> {
            drawCircle(c, w * 0.4f, style = Stroke(sw)); drawOval(c, Offset(w * 0.34f, h * 0.1f), Size(w * 0.32f, h * 0.8f), style = Stroke(sw * 0.8f))
            drawLine(c, Offset(w * 0.1f, h * 0.5f), Offset(w * 0.9f, h * 0.5f), sw * 0.8f)
        }
        G.LED -> { drawRoundRect(c, Offset(w * 0.08f, h * 0.3f), Size(w * 0.84f, h * 0.4f), CornerRadius(w * 0.08f), style = Stroke(sw)); for (i in 0..2) drawCircle(c, w * 0.06f, Offset(w * (0.28f + 0.22f * i), h * 0.5f)) }
        G.DOCK -> { drawRoundRect(c, Offset(w * 0.1f, h * 0.15f), Size(w * 0.8f, h * 0.7f), CornerRadius(w * 0.06f), style = Stroke(sw)); drawRect(c, Offset(w * 0.1f, h * 0.65f), Size(w * 0.8f, h * 0.2f)) }
        G.RADIO -> {
            drawRoundRect(c, Offset(w * 0.1f, h * 0.34f), Size(w * 0.8f, h * 0.5f), CornerRadius(w * 0.08f), style = Stroke(sw))
            drawCircle(c, w * 0.11f, Offset(w * 0.34f, h * 0.59f)); drawLine(c, Offset(w * 0.55f, h * 0.52f), Offset(w * 0.78f, h * 0.52f), sw, StrokeCap.Round)
            drawLine(c, Offset(w * 0.55f, h * 0.66f), Offset(w * 0.78f, h * 0.66f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.3f, h * 0.34f), Offset(w * 0.75f, h * 0.12f), sw, StrokeCap.Round)
        }
        G.CLOCK -> { drawCircle(c, w * 0.4f, style = Stroke(sw)); drawLine(c, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.5f, h * 0.26f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.68f, h * 0.6f), sw, StrokeCap.Round) }
        G.POWER -> { drawArc(c, -60f, 300f, false, Offset(w * 0.18f, h * 0.2f), Size(w * 0.64f, h * 0.64f), style = Stroke(sw, cap = StrokeCap.Round)); drawLine(c, Offset(w * 0.5f, h * 0.1f), Offset(w * 0.5f, h * 0.5f), sw, StrokeCap.Round) }
        G.SHIELD -> drawPath(Path().apply { moveTo(w * 0.5f, h * 0.1f); lineTo(w * 0.82f, h * 0.22f); lineTo(w * 0.78f, h * 0.55f); quadraticTo(w * 0.72f, h * 0.78f, w * 0.5f, h * 0.9f); quadraticTo(w * 0.28f, h * 0.78f, w * 0.22f, h * 0.55f); lineTo(w * 0.18f, h * 0.22f); close() }, c, style = Stroke(sw, cap = StrokeCap.Round))
        G.SUN -> {
            drawCircle(c, w * 0.17f)
            for (k in 0 until 8) { val a = Math.toRadians(k * 45.0); val ca = cos(a).toFloat(); val sa = sin(a).toFloat(); drawLine(c, Offset(w / 2 + ca * w * 0.28f, h / 2 + sa * h * 0.28f), Offset(w / 2 + ca * w * 0.4f, h / 2 + sa * h * 0.4f), sw, StrokeCap.Round) }
        }
        G.WARN -> { drawPath(Path().apply { moveTo(w * 0.5f, h * 0.12f); lineTo(w * 0.9f, h * 0.82f); lineTo(w * 0.1f, h * 0.82f); close() }, c, style = Stroke(sw, cap = StrokeCap.Round)); drawLine(c, Offset(w * 0.5f, h * 0.4f), Offset(w * 0.5f, h * 0.6f), sw, StrokeCap.Round); drawCircle(c, w * 0.045f, Offset(w * 0.5f, h * 0.72f)) }
        G.CHECK -> drawPath(Path().apply { moveTo(w * 0.2f, h * 0.52f); lineTo(w * 0.42f, h * 0.74f); lineTo(w * 0.8f, h * 0.28f) }, c, style = Stroke(sw * 1.2f, cap = StrokeCap.Round))
        G.SIZE -> { drawRoundRect(c, Offset(w * 0.12f, h * 0.12f), Size(w * 0.76f, h * 0.76f), CornerRadius(w * 0.06f), style = Stroke(sw * 0.8f)); drawLine(c, Offset(w * 0.3f, h * 0.7f), Offset(w * 0.7f, h * 0.3f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.5f, h * 0.3f), Offset(w * 0.7f, h * 0.3f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.7f, h * 0.3f), Offset(w * 0.7f, h * 0.5f), sw, StrokeCap.Round) }
        G.SWAP -> {
            drawLine(c, Offset(w * 0.15f, h * 0.35f), Offset(w * 0.85f, h * 0.35f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.65f, h * 0.18f), Offset(w * 0.85f, h * 0.35f), sw, StrokeCap.Round)
            drawLine(c, Offset(w * 0.85f, h * 0.65f), Offset(w * 0.15f, h * 0.65f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.35f, h * 0.82f), Offset(w * 0.15f, h * 0.65f), sw, StrokeCap.Round)
        }
        G.WIFI -> {
            val c0 = Offset(w * 0.5f, h * 0.82f)
            for (r in listOf(0.22f, 0.4f, 0.58f)) drawArc(c, 225f, 90f, false, Offset(c0.x - w * r, c0.y - w * r), Size(w * r * 2, w * r * 2), style = Stroke(sw * 1.2f, cap = StrokeCap.Round))
            drawCircle(c, w * 0.07f, c0)
        }
        G.PHONE -> scale(w / 24f, Offset.Zero) { drawPath(PhonePath, c) }
        G.PERSON -> {
            drawCircle(c, w * 0.2f, Offset(w * 0.5f, h * 0.32f))
            drawPath(Path().apply { moveTo(w * 0.12f, h * 0.88f); cubicTo(w * 0.12f, h * 0.56f, w * 0.88f, h * 0.56f, w * 0.88f, h * 0.88f); close() }, c)
        }
        G.HEART -> drawPath(Path().apply {
            moveTo(w * 0.5f, h * 0.86f)
            cubicTo(w * 0.04f, h * 0.52f, w * 0.1f, h * 0.12f, w * 0.3f, h * 0.14f)
            cubicTo(w * 0.42f, h * 0.15f, w * 0.48f, h * 0.24f, w * 0.5f, h * 0.3f)
            cubicTo(w * 0.52f, h * 0.24f, w * 0.58f, h * 0.15f, w * 0.7f, h * 0.14f)
            cubicTo(w * 0.9f, h * 0.12f, w * 0.96f, h * 0.52f, w * 0.5f, h * 0.86f)
            close()
        }, c)
        G.BACKSPACE -> {
            drawPath(Path().apply { moveTo(w * 0.34f, h * 0.22f); lineTo(w * 0.88f, h * 0.22f); lineTo(w * 0.88f, h * 0.78f); lineTo(w * 0.34f, h * 0.78f); lineTo(w * 0.1f, h * 0.5f); close() }, c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(c, Offset(w * 0.5f, h * 0.38f), Offset(w * 0.72f, h * 0.62f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.72f, h * 0.38f), Offset(w * 0.5f, h * 0.62f), sw, StrokeCap.Round)
        }
        G.BT -> drawPath(
            Path().apply { moveTo(w * 0.28f, h * 0.3f); lineTo(w * 0.72f, h * 0.7f); lineTo(w * 0.5f, h * 0.9f); lineTo(w * 0.5f, h * 0.1f); lineTo(w * 0.72f, h * 0.3f); lineTo(w * 0.28f, h * 0.7f) },
            c, style = Stroke(sw * 1.1f, cap = StrokeCap.Round),
        )
        G.HOTSPOT -> {
            drawCircle(c, w * 0.09f, Offset(w * 0.5f, h * 0.5f))
            for (r in listOf(0.24f, 0.4f)) {
                drawArc(c, -40f, 80f, false, Offset(w * (0.5f - r), h * (0.5f - r)), Size(w * r * 2, h * r * 2), style = Stroke(sw, cap = StrokeCap.Round))
                drawArc(c, 140f, 80f, false, Offset(w * (0.5f - r), h * (0.5f - r)), Size(w * r * 2, h * r * 2), style = Stroke(sw, cap = StrokeCap.Round))
            }
        }
        G.EYE, G.EYE_OFF -> {
            drawOval(c, Offset(w * 0.1f, h * 0.27f), Size(w * 0.8f, h * 0.46f), style = Stroke(sw))
            drawCircle(c, w * 0.11f, Offset(w * 0.5f, h * 0.5f))
            if (g == G.EYE_OFF) drawLine(c, Offset(w * 0.15f, h * 0.85f), Offset(w * 0.85f, h * 0.15f), sw * 1.2f, StrokeCap.Round)
        }
        G.CHEV_L -> drawPath(Path().apply { moveTo(w * 0.62f, h * 0.24f); lineTo(w * 0.36f, h * 0.5f); lineTo(w * 0.62f, h * 0.76f) }, c, style = Stroke(sw * 1.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        G.CHEV_R -> drawPath(Path().apply { moveTo(w * 0.38f, h * 0.24f); lineTo(w * 0.64f, h * 0.5f); lineTo(w * 0.38f, h * 0.76f) }, c, style = Stroke(sw * 1.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        G.UP -> drawPath(Path().apply { moveTo(w * 0.25f, h * 0.62f); lineTo(w * 0.5f, h * 0.36f); lineTo(w * 0.75f, h * 0.62f) }, c, style = Stroke(sw * 1.3f, cap = StrokeCap.Round))
        G.DOWN -> drawPath(Path().apply { moveTo(w * 0.25f, h * 0.38f); lineTo(w * 0.5f, h * 0.64f); lineTo(w * 0.75f, h * 0.38f) }, c, style = Stroke(sw * 1.3f, cap = StrokeCap.Round))
        G.CLOSE -> { drawLine(c, Offset(w * 0.25f, h * 0.25f), Offset(w * 0.75f, h * 0.75f), sw, StrokeCap.Round); drawLine(c, Offset(w * 0.75f, h * 0.25f), Offset(w * 0.25f, h * 0.75f), sw, StrokeCap.Round) }
    }
}

/** The one card surface: rounded, filled, with a hairline edge that keeps it readable over any background. */
@Composable
fun Modifier.card(radius: Dp = Rad.m, fill: Color = Surface): Modifier {
    val shape = RoundedCornerShape(radius)
    return this.clip(shape).background(fill).border(1.dp, Outline, shape)
}

@Composable
fun Labeled(label: String, icon: G?, color: Color, size: Int = T.body.size, bold: Boolean = false, glyph: Dp = Ico.s, modifier: Modifier = Modifier) =
    Row(modifier, Arrangement.spacedBy(Sp.s), Alignment.CenterVertically) {
        if (icon != null) Glyph(icon, color, glyph)
        Txt(label, size, color, bold, Modifier.weight(1f, fill = false))
    }

@Composable
fun SubLabel(text: String) = Txt(text, T.caption, TextLo, modifier = Modifier.padding(top = Sp.m, bottom = Sp.s))

/** Press feedback (scale + alpha, no ripple): reads the animated value in the draw phase only. */
@Composable
private fun rememberPressFx(src: MutableInteractionSource): Modifier {
    val pressed by src.collectIsPressedAsState()
    val p by animateFloatAsState(if (pressed) 1f else 0f, tween(Mo.fast), label = "press")
    return Modifier.graphicsLayer { val k = 1f - 0.03f * p; scaleX = k; scaleY = k; alpha = 1f - 0.15f * p }
}

/** Clickable box with press feedback and an explicit semantics role; the box itself is the hit area. */
@Composable
private fun Pressable(
    modifier: Modifier, onClick: () -> Unit, role: Role = Role.Button, enabled: Boolean = true,
    selected: Boolean? = null, desc: String? = null, content: @Composable BoxScope.() -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val fx = rememberPressFx(src)
    var m = fx.then(modifier)
    if (desc != null) m = m.semantics { contentDescription = desc }
    if (selected != null) m = m.semantics { this.selected = selected }
    Box(m.clickable(interactionSource = src, indication = null, enabled = enabled, role = role, onClick = onClick), Alignment.Center, content = content)
}

/** Default accessibility label per glyph (null: decorative or ambiguous, the caller passes [GlyphButton] `desc`). */
@StringRes
private fun G.descRes(): Int? = when (this) {
    G.CLOSE -> R.string.ui_close
    G.PREV, G.CHEV_L -> R.string.a11y_prev
    G.NEXT, G.CHEV_R -> R.string.a11y_next
    G.PLAY -> R.string.a11y_play
    G.PAUSE -> R.string.a11y_pause
    G.UP -> R.string.a11y_up
    G.DOWN -> R.string.a11y_down
    G.EYE_OFF -> R.string.a11y_show
    G.EYE -> R.string.a11y_hide
    G.SPLIT, G.SOLO_L, G.SOLO_R -> R.string.a11y_panels
    G.HEART -> R.string.a11y_favourite
    G.EQ -> R.string.a11y_equalizer
    G.SHUFFLE -> R.string.a11y_shuffle
    G.REPEAT -> R.string.a11y_repeat
    G.REFRESH -> R.string.a11y_refresh
    G.RADIO -> R.string.a11y_radio
    G.TRASH, G.BACKSPACE -> R.string.a11y_delete
    G.SEEK_UP -> R.string.a11y_seek_up
    G.SEEK_DOWN -> R.string.a11y_seek_down
    G.STEP_UP -> R.string.a11y_step_up
    G.STEP_DOWN -> R.string.a11y_step_down
    G.GEAR -> R.string.a11y_settings
    G.GRID -> R.string.a11y_apps
    G.INFO -> R.string.a11y_info
    else -> null
}

/** Icon-only button; the description defaults from the glyph, pass [desc] to override. */
@Composable
fun GlyphButton(g: G, tint: Color, onClick: () -> Unit, size: Dp = Sp.touch, glyph: Dp = Ico.btn, desc: String? = null) {
    val d = desc ?: g.descRes()?.let { str(it) }
    Pressable(Modifier.size(maxOf(size, Sp.touch)).clip(RoundedCornerShape(Rad.s)), onClick, desc = d) { Glyph(g, tint, glyph) }
}

@Composable
fun Chip(label: String, selected: Boolean, accent: Color, height: Dp = Sp.chip, icon: G? = null, onClick: () -> Unit) =
    Pressable(Modifier.height(maxOf(height, Sp.touch)), onClick, selected = selected) {
        Box(
            Modifier.height(height).card(Rad.l, if (selected) accent else Surface2).padding(horizontal = Sp.l),
            Alignment.Center,
        ) { Labeled(label, icon, if (selected) onAccent(accent) else TextHi, T.body.size, selected, Ico.s) }
    }

/** Colour tile: 48dp ring + 32dp dot inside the 56dp hit area. */
private val SwatchRing = Sp.touch - Sp.s
private val SwatchDot = Sp.xxl

@Composable
fun Swatch(color: Color, selected: Boolean, onClick: () -> Unit) =
    Pressable(Modifier.size(Sp.touch), onClick, selected = selected) {
        Box(Modifier.size(SwatchRing).clip(CircleShape).background(if (selected) TextHi else Surface2), Alignment.Center) {
            Box(Modifier.size(SwatchDot).clip(CircleShape).background(color))
        }
    }

/** Multicolour tile that opens the custom colour picker; shows the chosen colour in its centre when active. */
@Composable
fun RainbowSwatch(selected: Boolean, custom: Color, onClick: () -> Unit) =
    Pressable(Modifier.size(Sp.touch), onClick, selected = selected) {
        Box(Modifier.size(SwatchRing).clip(CircleShape).background(if (selected) TextHi else Surface2), Alignment.Center) {
            Box(
                Modifier.size(SwatchDot).clip(CircleShape)
                    .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red))),
                Alignment.Center,
            ) { if (selected) Box(Modifier.size(Sp.m).clip(CircleShape).background(custom)) }
        }
    }

private val SwitchW = 56.dp
private val SwitchH = 32.dp
private val SwitchPad = 3.dp

@Composable
fun ToggleRow(label: String, checked: Boolean, accent: Color, icon: G? = null, hint: String? = null, onChange: (Boolean) -> Unit) {
    val src = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = Sp.touch).then(rememberPressFx(src))
            .toggleable(value = checked, interactionSource = src, indication = null, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = Sp.xs),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = Sp.l)) {
            Labeled(label, icon, TextHi)
            if (hint != null) Txt(hint, T.caption, TextLo, modifier = Modifier.padding(top = Sp.xs), maxLines = 2)
        }
        Switch(checked, accent)
    }
}

/** Sliding switch drawn on one canvas; the knob position is read in the draw phase only. */
@Composable
private fun Switch(checked: Boolean, accent: Color) {
    val t by animateFloatAsState(if (checked) 1f else 0f, tween(Mo.base), label = "switch")
    val off = TextLo.copy(alpha = 0.45f); val edge = Outline
    Canvas(Modifier.size(SwitchW, SwitchH)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(lerp(off, accent, t), cornerRadius = r)
        drawRoundRect(edge, cornerRadius = r, style = Stroke(1.dp.toPx()))
        val pad = SwitchPad.toPx(); val k = size.height / 2 - pad
        val c = Offset(pad + k + (size.width - 2 * (pad + k)) * t, size.height / 2)
        drawCircle(Color.Black.copy(alpha = 0.22f), k, c.copy(y = c.y + 1.dp.toPx()))
        drawCircle(Color.White, k, c)
    }
}

private val StepValueW = 76.dp

@Composable
fun StepRow(label: String, value: String, accent: Color, onMinus: () -> Unit, onPlus: () -> Unit, icon: G? = null) =
    Row(Modifier.fillMaxWidth().height(Sp.touch), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Labeled(label, icon, TextHi, modifier = Modifier.weight(1f).padding(end = Sp.m))
        StepBtn("−", onMinus)
        Txt(value, T.bodyStrong, accent, Modifier.width(StepValueW), align = TextAlign.Center)
        StepBtn("+", onPlus)
    }

@Composable
private fun StepBtn(s: String, onClick: () -> Unit) =
    Pressable(Modifier.size(Sp.touch).clip(RoundedCornerShape(Rad.s)).background(Surface2), onClick) { Txt(s, T.title) }

private val SliderTrack = 8.dp
private val SliderThumb = 12.dp

@Composable
fun SimpleSlider(value: Float, accent: Color, onChange: (Float) -> Unit, onDone: () -> Unit = {}) {
    var w by remember { mutableIntStateOf(1) }
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    Box(
        Modifier.fillMaxWidth().height(Sp.touch).onSizeChanged { w = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) { detectTapGestures { change((it.x / w).coerceIn(0f, 1f)); done() } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { done() }, onDragCancel = { done() }) { c, _ -> c.consume(); change((c.position.x / w).coerceIn(0f, 1f)) }
            },
    ) {
        val track = Surface2
        Canvas(Modifier.fillMaxWidth().height(Sp.touch)) {
            val y = size.height / 2; val x = size.width * value.coerceIn(0f, 1f)
            val tw = SliderTrack.toPx()
            drawLine(track, Offset(0f, y), Offset(size.width, y), tw, StrokeCap.Round)
            drawLine(accent, Offset(0f, y), Offset(x, y), tw, StrokeCap.Round)
            val k = SliderThumb.toPx()
            drawCircle(Color.Black.copy(alpha = 0.25f), k + 1.dp.toPx(), Offset(x, y + 1.dp.toPx()))
            drawCircle(accent, k, Offset(x, y))
            drawCircle(Color.White, k * 0.4f, Offset(x, y))
        }
    }
}

@Composable
fun Section(title: String, accent: Color, icon: G? = null, content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(bottom = Sp.l).card(Rad.m, Bg).padding(Sp.l)) {
        Labeled(title.uppercase(), icon, accent, T.section.size, T.section.bold, Ico.s)
        Spacer(Modifier.height(Sp.xs))
        content()
    }

// ---- shared states and chrome ----

enum class BtnStyle { Primary, Secondary }

/** 56dp pill button: accent fill (Primary) or raised surface (Secondary). */
@Composable
fun Button(label: String, accent: Color, onClick: () -> Unit, modifier: Modifier = Modifier, icon: G? = null, style: BtnStyle = BtnStyle.Primary, enabled: Boolean = true) {
    val primary = style == BtnStyle.Primary
    val fg = if (primary) onAccent(accent) else TextHi
    Pressable(
        modifier.height(Sp.touch).alpha(if (enabled) 1f else 0.5f).card(Rad.l, if (primary) accent else Surface2),
        onClick, enabled = enabled,
    ) { Labeled(label, icon, fg, T.bodyStrong.size, T.bodyStrong.bold, Ico.s, Modifier.padding(horizontal = Sp.xl)) }
}

/** Centered icon + message with an optional action slot (usually a [Button]). */
@Composable
fun EmptyState(icon: G, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) =
    Column(modifier.fillMaxWidth().padding(Sp.xl), Arrangement.spacedBy(Sp.m), Alignment.CenterHorizontally) {
        Glyph(icon, TextLo, Ico.l)
        Txt(text, T.body, TextLo, maxLines = 4, align = TextAlign.Center)
        if (action != null) action()
    }

/** Spinning refresh glyph + label; keep it composed only while something is loading. */
@Composable
fun Loading(modifier: Modifier = Modifier, text: String = str(R.string.ui_loading)) {
    val angle by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "angle")
    Column(modifier.fillMaxWidth().padding(Sp.xl), Arrangement.spacedBy(Sp.m), Alignment.CenterHorizontally) {
        Box(Modifier.graphicsLayer { rotationZ = angle }) { Glyph(G.REFRESH, TextLo, Ico.l) }
        Txt(text, T.body, TextLo, align = TextAlign.Center)
    }
}

enum class BannerKind { WARN, INFO, OK }

/** Inline notice: tinted fill, status icon (shape, not only colour) and body-size text. */
@Composable
fun Banner(kind: BannerKind, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val tint = when (kind) { BannerKind.WARN -> Warn; BannerKind.INFO -> Info; BannerKind.OK -> Ok }
    val icon = when (kind) { BannerKind.WARN -> G.WARN; BannerKind.INFO -> G.INFO; BannerKind.OK -> G.CHECK }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(Rad.s)).background(tint.copy(alpha = 0.16f)).padding(Sp.m),
        Arrangement.spacedBy(Sp.m), Alignment.CenterVertically,
    ) {
        Glyph(icon, tint, Ico.m)
        Txt(text, T.body, TextHi, maxLines = 3, modifier = Modifier.weight(1f))
        if (action != null) action()
    }
}

/** Screen title row: optional icon, title, then [trailing] content and an optional close button. */
@Composable
fun ScreenHeader(title: String, icon: G? = null, onClose: (() -> Unit)? = null, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) =
    Row(modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Labeled(title, icon, TextHi, T.title.size, T.title.bold, Ico.m, Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(Sp.s), verticalAlignment = Alignment.CenterVertically) {
            trailing()
            if (onClose != null) GlyphButton(G.CLOSE, TextHi, onClose)
        }
    }

/** tap + long-press helper (combinedClickable kept in one place). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.androidxCombined(onClick: () -> Unit, onLong: () -> Unit): Modifier =
    this.then(Modifier.combinedClickable(onClick = onClick, onLongClick = onLong))
