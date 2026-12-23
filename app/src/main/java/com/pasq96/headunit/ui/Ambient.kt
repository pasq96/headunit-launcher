package com.pasq96.headunit.ui

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import kotlinx.coroutines.delay
import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.pasq96.headunit.audio.AudioLevel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Soft glow behind the player: three slow-drifting colour blobs taken from the cover, pulsing with the real loudness of the
 * audio mix ([AudioLevel]) and fading out when the music stops; a synthetic breathing replaces it when the mix cannot be read.
 */
@Composable
internal fun AmbientGlow(art: ImageBitmap?, playing: Boolean, accent: Color, modifier: Modifier = Modifier) {
    val fade by animateFloatAsState(if (playing) 1f else 0f, tween(900), label = "ambient-fade")
    val colors = remember(art, accent) { coverColors(art, accent) }
    val ctx = LocalContext.current
    LifecycleStartEffect(playing) {
        if (playing) AudioLevel.start(ctx)
        onStopOrDispose { AudioLevel.stop() }
    }
    val live = AudioLevel.live.collectAsState()
    val heard = AudioLevel.level.collectAsState()
    val visible by remember { derivedStateOf { fade >= 0.01f } }   // the fade itself is read while drawing
    if (!visible) { Box(modifier); return }
    // integer multiples of one period: the loop is seamless
    // the frame clock stops with the window, so nothing runs while the screen is off or the player is hidden
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { withFrameMillis { t = (it % LOOP_MS) / LOOP_MS.toFloat() }; delay(FRAME_GAP_MS) } }
    Box(
        // one gradient per colour, at unit radius: moving and growing the blobs is a transform, not a new shader per frame
        modifier.drawWithCache {
            val brushes = colors.map { Brush.radialGradient(listOf(it, Color.Transparent), Offset.Zero, 1f) }
            onDrawBehind {
                val u = t * 2f * PI.toFloat()
                // real loudness when the mix can be read, a gentle synthetic breathing otherwise
                val level = if (live.value) heard.value else 0.55f + 0.25f * sin(u * 9f) + 0.20f * sin(u * 14f + 1.3f)
                val r = max(size.width, size.height) * (0.50f + 0.18f * level)
                val a = (0.08f + 0.30f * level) * fade
                fun blob(i: Int, x: Float, y: Float) {
                    val k = 0.85f + 0.1f * i
                    translate(size.width * x, size.height * y) {
                        scale(r * k, r * k, Offset.Zero) { drawCircle(brushes[i % brushes.size], 1f / k, Offset.Zero, a) }
                    }
                }
                blob(0, 0.28f + 0.14f * cos(u * 2f), 0.30f + 0.12f * sin(u * 3f))
                blob(1, 0.74f + 0.12f * sin(u * 3f + 1f), 0.38f + 0.14f * cos(u * 2f + 2f))
                blob(2, 0.50f + 0.18f * cos(u * 4f + 4f), 0.80f + 0.08f * sin(u * 5f))
            }
        },
    )
}

private const val LOOP_MS = 28_000L
private const val FRAME_GAP_MS = 25L

/** The two most vivid, distinct hues of the cover (accent when it has none), plus the accent as third colour. */
internal fun coverColors(art: ImageBitmap?, accent: Color): List<Color> {
    val src = art?.let { runCatching { it.asAndroidBitmap() }.getOrNull() } ?: return listOf(accent)
    val s = runCatching { Bitmap.createScaledBitmap(src, 16, 16, true) }.getOrNull() ?: return listOf(accent)
    val weight = FloatArray(12); val sum = Array(12) { FloatArray(3) }
    val hsv = FloatArray(3)
    for (y in 0 until 16) for (x in 0 until 16) {
        val p = s.getPixel(x, y)
        android.graphics.Color.colorToHSV(p, hsv)
        val w = hsv[1] * hsv[2]
        if (w < 0.12f) continue
        val b = (hsv[0] / 30f).toInt().coerceIn(0, 11)
        weight[b] += w
        sum[b][0] += android.graphics.Color.red(p) * w; sum[b][1] += android.graphics.Color.green(p) * w; sum[b][2] += android.graphics.Color.blue(p) * w
    }
    val order = (0 until 12).filter { weight[it] > 0f }.sortedByDescending { weight[it] }
    val picked = ArrayList<Int>()
    for (b in order) if (picked.none { minOf((it - b + 12) % 12, (b - it + 12) % 12) < 2 }) picked.add(b)
    val out = picked.take(2).map { b -> Color(sum[b][0] / weight[b] / 255f, sum[b][1] / weight[b] / 255f, sum[b][2] / weight[b] / 255f) }
    return (out + accent).let { if (out.isEmpty()) listOf(accent) else it }
}
