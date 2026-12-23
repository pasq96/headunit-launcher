package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.mutableLongStateOf
import com.pasq96.headunit.media.NowPlaying
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

// ---- native media widget ----

/** Swipeable sources: music (any active media session) and radio; follows the radio while it is the active source. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaSwitch(vm: LauncherHub, accent: Color, modifier: Modifier) {
    // the first slide is whatever is audible: radio while it plays, otherwise the media session (Bluetooth, music, streaming)
    val radioAudible by vm.radio.state.collectSlice { it.live && !it.muted }
    val pager = rememberPagerState(initialPage = if (radioAudible) 1 else 0) { 2 }
    LaunchedEffect(radioAudible) { pager.animateScrollToPage(if (radioAudible) 1 else 0) }
    Column(modifier, Arrangement.spacedBy(Sp.s)) {
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), pageSpacing = Sp.s) { page ->
            if (page == 0) MediaCard(vm, accent, Modifier.fillMaxSize()) else RadioPanel(vm, accent, Modifier.fillMaxSize())
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.s, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            repeat(2) { i ->
                val on = pager.currentPage == i
                val w by animateDpAsState(if (on) Sp.xl else Sp.s, tween(Mo.base), label = "dot")
                Box(Modifier.size(w, Sp.s).clip(CircleShape).background(if (on) accent else Surface2))
            }
        }
    }
}

@Composable
private fun MediaCard(vm: LauncherHub, accent: Color, modifier: Modifier) {
    val ctx = LocalContext.current
    val np by vm.media.state.collectAsStateWithLifecycle()
    val bt by vm.media.btState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // the card takes its mood from the cover: a still wash, no animation on the home screen
    val tint = remember(np.art, accent) { coverColors(np.art, accent).first() }
    Column(
        modifier.card().drawBehind { drawRect(Brush.verticalGradient(listOf(tint.copy(alpha = 0.34f), Color.Transparent), endY = size.height * 0.85f)) }
            .clickable {
                // opens full screen and starts playing, like the radio tile
                if (np.pkg != null && np.pkg == bt.pkg) { vm.openNative(NativeApp.BT); vm.media.btPlay() }
                else {
                    vm.openNative(NativeApp.MUSIC)
                    scope.launch { if (!vm.music.state.value.playing) { vm.music.resumeLast(); vm.music.toggle() } }
                }
            }.padding(Sp.m),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        if (!np.hasAccess) {
            Txt(str(R.string.media_need_access), T.body, TextLo, align = TextAlign.Center, maxLines = 3)
            Button(str(R.string.media_enable), accent, { openNotificationAccess(ctx) }, Modifier.padding(top = Sp.m))
            return@Column
        }
        // the cover takes all the height the text and buttons leave free
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            Box(Modifier.aspectRatio(1f).card(Rad.m, Surface2), Alignment.Center) {
                val art = np.art
                if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Glyph(G.MUSIC, TextLo, Ico.l + Sp.xl)
            }
        }
        Txt(np.title ?: str(R.string.media_no_track), T.title, modifier = Modifier.padding(top = Sp.s), align = TextAlign.Center)
        Txt(np.artist ?: "", T.body, TextLo, align = TextAlign.Center)
        TrackProgress(np, accent, Modifier.padding(horizontal = Sp.l, vertical = Sp.xs))
        Row(Modifier.padding(top = Sp.xs), Arrangement.spacedBy(Sp.s), Alignment.CenterVertically) {
            GlyphButton(G.PREV, TextHi, { vm.media.previous() }, Sp.touch, Ico.l)
            Box(Modifier.size(Sp.touch + Sp.l).clip(CircleShape).background(accent).clickable { vm.media.playPause() }, Alignment.Center) {
                Glyph(if (np.playing) G.PAUSE else G.PLAY, onAccent(accent), Ico.l, str(if (np.playing) R.string.a11y_pause else R.string.a11y_play))
            }
            GlyphButton(G.NEXT, TextHi, { vm.media.next() }, Sp.touch, Ico.l)
        }
    }
}

/** Thin elapsed bar, advanced once a second while playing; the clock is read while drawing, so a tick never recomposes. */
@Composable
private fun TrackProgress(np: NowPlaying, accent: Color, modifier: Modifier) {
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    WhileStarted(np.playing, np.stamp) { tick = SystemClock.elapsedRealtime(); while (np.playing && np.dur > 0) { delay(1_000); tick = SystemClock.elapsedRealtime() } }
    val track = Surface2
    Canvas(modifier.fillMaxWidth().height(Sp.xs)) {
        if (np.dur <= 0) return@Canvas
        val y = size.height / 2
        drawLine(track, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
        val f = (np.position(tick).toFloat() / np.dur).coerceIn(0f, 1f)
        if (f > 0f) drawLine(accent, Offset(0f, y), Offset(size.width * f, y), size.height, StrokeCap.Round)
    }
}
