package com.pasq96.headunit.ui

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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.pasq96.headunit.audio.AudioLevel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
    DisposableEffect(playing) {
        if (playing) AudioLevel.start(ctx)
        onDispose { AudioLevel.stop() }
    }
    val live = AudioLevel.live.collectAsState()
    val heard = AudioLevel.level.collectAsState()
    if (fade < 0.01f) { Box(modifier); return }
    // integer multiples of one period: the loop is seamless
    // the frame clock stops with the window, so nothing runs while the screen is off or the player is hidden
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { withFrameMillis { t = (it % LOOP_MS) / LOOP_MS.toFloat() }; delay(FRAME_GAP_MS) } }
    Box(
        modifier.drawBehind {
            val u = t * 2f * PI.toFloat()
            // real loudness when the mix can be read, a gentle synthetic breathing otherwise
            val level = if (live.value) heard.value else 0.55f + 0.25f * sin(u * 9f) + 0.20f * sin(u * 14f + 1.3f)
            val r = max(size.width, size.height) * (0.50f + 0.18f * level)
            val a = (0.08f + 0.30f * level) * fade
            val centers = listOf(
                Offset(size.width * (0.28f + 0.14f * cos(u * 2f)), size.height * (0.30f + 0.12f * sin(u * 3f))),
                Offset(size.width * (0.74f + 0.12f * sin(u * 3f + 1f)), size.height * (0.38f + 0.14f * cos(u * 2f + 2f))),
                Offset(size.width * (0.50f + 0.18f * cos(u * 4f + 4f)), size.height * (0.80f + 0.08f * sin(u * 5f))),
            )
            centers.forEachIndexed { i, c ->
                val col = colors[i % colors.size].copy(alpha = a)
                drawCircle(Brush.radialGradient(listOf(col, Color.Transparent), c, r * (0.85f + 0.1f * i)), r, c)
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
