package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import android.os.SystemClock
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import kotlinx.coroutines.launch
import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.data.Lang
import com.pasq96.headunit.data.ThemeMode
import java.util.Locale

@Immutable
class Palette(val bg: Color, val surface: Color, val surface2: Color, val hi: Color, val lo: Color, val outline: Color)

val DarkPalette = Palette(Color(0xFF080B10), Color(0xFF131922), Color(0xFF1F2835), Color(0xFFF1F5F9), Color(0xFFA9B5C3), Color(0x17FFFFFF))
val LightPalette = Palette(Color(0xFFEEF2F7), Color(0xFFFFFFFF), Color(0xFFE1E7EE), Color(0xFF10151B), Color(0xFF4A5560), Color(0x1A0B1a2a))

val LocalPalette = staticCompositionLocalOf { DarkPalette }
private val LocalL10n = staticCompositionLocalOf<Context> { error("HeadUnitTheme missing") }

val Bg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.bg
val Surface: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surface
val Surface2: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surface2
val TextHi: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.hi
val TextLo: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.lo
/** Hairline that separates cards from the background. */
val Outline: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.outline

/** The chosen accent as drawn: on the light theme bright colours are darkened so accent text stays readable on white. */
@Composable
@ReadOnlyComposable
fun accentColor(argb: Int): Color {
    var c = Color(argb)
    if (LocalPalette.current === LightPalette) while (c.luminance() > 0.15f) c = lerp(c, Color.Black, 0.08f)
    return c
}

val OnAccent = Color(0xFF0B0F14)

/** Readable text colour on an accent fill: 0.19 luminance is where dark and white text have equal contrast. */
fun onAccent(c: Color): Color = if (c.luminance() > 0.19f) OnAccent else Color.White

// Status colours: >= 4.5:1 on Bg, Surface and Surface2 in both themes (WCAG 2.x).
val Warn: Color @Composable @ReadOnlyComposable get() = if (LocalPalette.current === LightPalette) Color(0xFFBC2323) else Color(0xFFFF6B6B)

val Ok: Color @Composable @ReadOnlyComposable get() = if (LocalPalette.current === LightPalette) Color(0xFF276B2B) else Color(0xFF66BB6A)
val Info: Color @Composable @ReadOnlyComposable get() = if (LocalPalette.current === LightPalette) Color(0xFF1565C0) else Color(0xFF64B5F6)
val Divider: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.lo.copy(alpha = 0.3f)

// ---- design tokens ----

/** Spacing scale (dp). */
object Sp {
    val xs = 4.dp; val s = 8.dp; val m = 12.dp; val l = 16.dp; val xl = 24.dp; val xxl = 32.dp
    /** Minimum touch target. */
    val touch = 56.dp
    /** Visual chip height (the hit area stays [touch]). */
    val chip = 44.dp
}

/** Corner radii (dp); circles use CircleShape. */
object Rad { val s = 12.dp; val m = 16.dp; val l = 24.dp }

/** Icon sizes (dp). */
object Ico { val s = 20.dp; val m = 28.dp; val l = 40.dp; /** Glyph inside a 56dp button. */ val btn = 32.dp }

/** Motion durations (ms). */
object Mo { const val fast = 120; const val base = 240; const val slow = 650 }

/** Semantic text style: size in sp (14 minimum) + weight. */
@Immutable
class TextSpec(val size: Int, val bold: Boolean = false)

/** Type scale. */
object T {
    val caption = TextSpec(14)
    val body = TextSpec(16)
    val bodyStrong = TextSpec(16, true)
    val section = TextSpec(14, true)
    val value = TextSpec(20, true)
    val title = TextSpec(22, true)
    val headline = TextSpec(26, true)
}

/** Palette + language for one Compose root (activity, dock window, panels window): each root reads the same hub state. */
@Composable
fun HeadUnitTheme(hub: LauncherHub, content: @Composable () -> Unit) {
    val theme by remember { hub.prefs.map { it.theme }.distinctUntilChanged() }.collectAsStateWithLifecycle(hub.prefs.value.theme)
    val lang by remember { hub.prefs.map { it.lang }.distinctUntilChanged() }.collectAsStateWithLifecycle(hub.prefs.value.lang)
    val lit by hub.lit.collectAsStateWithLifecycle()
    // AUTO: LEDs on = night = dark; unknown signal stays dark (safer when driving at night).
    val dark = when (theme) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.AUTO -> lit ?: true }
    val base = LocalContext.current
    val l10n = remember(base, lang) { localized(base, lang) }
    val palette = if (dark) DarkPalette else LightPalette
    val press = remember(palette) { PressIndication(palette.hi) }
    CompositionLocalProvider(LocalPalette provides palette, LocalL10n provides l10n, LocalIndication provides press) { content() }
}

private const val MIN_VEIL_MS = 110L

/** Press feedback of every plain `clickable`: a light veil over the pressed shape, visible at arm's length. */
private class PressIndication(private val tint: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, tint)
    override fun equals(other: Any?) = other is PressIndication && other.tint == tint
    override fun hashCode() = tint.hashCode()
}

private class PressNode(private val source: InteractionSource, private val tint: Color) : Modifier.Node(), DrawModifierNode {
    private var down = 0
    override fun onAttach() {
        down = 0
        coroutineScope.launch {
            var pressedAt = 0L
            source.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> { down++; pressedAt = SystemClock.uptimeMillis(); invalidateDraw() }
                    // in scrolling containers a quick tap reports press and release together: keep the veil up long enough to be seen
                    is PressInteraction.Release -> launch { delay(MIN_VEIL_MS - (SystemClock.uptimeMillis() - pressedAt)); down--; invalidateDraw() }
                    is PressInteraction.Cancel -> { down--; invalidateDraw() }
                }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        drawContent()
        if (down > 0) drawRect(tint.copy(alpha = 0.12f))
    }
}

private fun localized(base: Context, lang: Lang): Context {
    val cfg = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang.tag)) }
    return base.createConfigurationContext(cfg)
}

/** String from XML in the language chosen in the settings (switches live, no restart). */
@Composable
@ReadOnlyComposable
fun str(@StringRes id: Int, vararg args: Any): String = LocalL10n.current.getString(id, *args)
