package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import kotlinx.coroutines.delay

// ---- Bluetooth music: remote control of the phone's media session ----

@Composable
internal fun BtMusicScreen(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    val np by vm.media.btState.collectAsStateWithLifecycle()
    val linked by vm.media.btLinked.collectAsStateWithLifecycle()
    val auto by vm.media.btAutoplay.collectAsStateWithLifecycle()
    var showQueue by remember { mutableStateOf(false) }
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // the clock only ticks while playing: a paused screen does not recompose
    WhileStarted(np.playing) { tick = SystemClock.elapsedRealtime(); while (np.playing) { delay(1000); tick = SystemClock.elapsedRealtime() } }
    NativeFrame(vm, str(R.string.app_btmusic), actions = {
        if (np.queue.isNotEmpty()) Chip(str(if (showQueue) R.string.bt_queue_back else R.string.bt_queue), showQueue, accent, 40.dp) { showQueue = !showQueue }
        Chip(str(R.string.bt_autoplay), auto, accent, 40.dp) { vm.media.setBtAutoplay(!auto) }
    }) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            when {
                !np.hasAccess -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Txt(str(R.string.bt_no_access), 18, TextLo, maxLines = 3, align = TextAlign.Center)
                    Chip(str(R.string.perm_listener), false, accent) { openNotificationAccess(ctx) }
                }
                np.pkg == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Txt(str(if (linked) R.string.bt_linked_idle else R.string.bt_not_linked), 20, TextLo, maxLines = 3, align = TextAlign.Center)
                    if (!linked) Chip(str(R.string.bt_settings), false, accent, icon = G.BT) { ctx.openOutside(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                }
                showQueue && np.queue.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(np.queue, key = { it.id }) { e ->
                        val on = e.id == np.queueId
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) accent else Surface2).clickable { vm.media.btSkipToQueue(e.id) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Txt(e.title, 18, if (on) onAccent(accent) else TextHi, bold = on)
                            if (e.sub.isNotBlank()) Txt(e.sub, 13, if (on) onAccent(accent) else TextLo)
                        }
                    }
                }
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PlayerCard(
                        np.art, np.title ?: "", listOfNotNull(np.artist, np.album).filter { it.isNotBlank() }.joinToString("\n"),
                        { np.position(tick) }, np.dur, accent, false, Modifier.fillMaxWidth(0.9f), { vm.media.btSeekTo(it) }, canSeek = np.canSeek, playing = np.playing,
                    ) {
                        GlyphButton(G.PREV, TextHi, { vm.media.btPrevious() }, glyph = 42.dp)
                        PlayButton(np.playing, accent) { vm.media.btPlayPause() }
                        GlyphButton(G.NEXT, TextHi, { vm.media.btNext() }, glyph = 42.dp)
                    }
                }
            }
        }
    }
}
