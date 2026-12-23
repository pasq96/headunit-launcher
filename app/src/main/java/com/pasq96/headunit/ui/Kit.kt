package com.pasq96.headunit.ui

import androidx.compose.runtime.State
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.border
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

@Composable
fun Section(title: String, accent: Color, icon: G? = null, content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(bottom = Sp.l).card(Rad.m, Bg).padding(Sp.l)) {
        Labeled(title.uppercase(), icon, accent, T.section.size, T.section.bold, Ico.s)
        Spacer(Modifier.height(Sp.xs))
        content()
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

/** A polling effect that runs only while its window is started: nothing ticks behind another app or with the display off. */
@Composable
fun WhileStarted(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, *keys) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED, block) }
}

/** Panels and scrims consume the taps that would otherwise fall through to what is behind them. */
fun Modifier.swallowTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }

/** Recomposes the caller only when the selected part of [this] changes. */
@Composable
internal fun <S, V> StateFlow<S>.collectSlice(select: (S) -> V): State<V> =
    remember(this) { map(select).distinctUntilChanged() }.collectAsStateWithLifecycle(select(value))
