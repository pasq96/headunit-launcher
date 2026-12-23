package com.pasq96.headunit.ui

import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
    Row(Modifier.fillMaxWidth().padding(vertical = Sp.xs).height(Sp.touch), Arrangement.SpaceBetween, Alignment.CenterVertically) {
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
