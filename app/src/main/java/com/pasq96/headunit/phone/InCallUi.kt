package com.pasq96.headunit.phone

import androidx.compose.foundation.layout.BoxWithConstraints
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.ui.Bg
import com.pasq96.headunit.ui.G
import com.pasq96.headunit.ui.Glyph
import com.pasq96.headunit.ui.Surface
import com.pasq96.headunit.ui.Surface2
import com.pasq96.headunit.ui.TextHi
import com.pasq96.headunit.ui.TextLo
import com.pasq96.headunit.ui.Txt
import com.pasq96.headunit.ui.onAccent
import com.pasq96.headunit.ui.str
import kotlinx.coroutines.delay

private val Green = Color(0xFF2E9E4F)
private val Red = Color(0xFFD93025)
/** Height the caller block needs at full size. */
private val CallerH = 440.dp

/** Native call screen: the live call large, a second call as a side card, and the controls below. */
@Composable
fun InCallContent(accent: Color) {
    val ui by CallHub.ui.collectAsStateWithLifecycle()
    val primary = ui.calls.firstOrNull { it.ringing } ?: ui.calls.firstOrNull { it.active || it.dialing } ?: ui.calls.firstOrNull() ?: return
    val others = ui.calls.filter { it.id != primary.id }
    var pad by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Bg).background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.16f), Bg))).padding(28.dp), Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(24.dp)) {
            if (pad && primary.active) DtmfPad(primary.id, accent, Modifier.weight(1f).fillMaxHeight())
            else BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val k = (maxHeight / CallerH).coerceIn(0.6f, 1f)
                Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                    CallAvatar(primary, accent, k)
                    Txt(primary.name.ifEmpty { primary.number.ifEmpty { str(R.string.call_unknown) } }, (48 * k).toInt(), TextHi, bold = true, modifier = Modifier.padding(top = 16.dp * k), align = TextAlign.Center)
                    if (primary.name.isNotEmpty() && primary.number.isNotEmpty()) Txt(primary.number, (26 * k).toInt(), TextLo, align = TextAlign.Center)
                    Txt(statusText(primary, others.any { it.active || it.holding }), (24 * k).toInt(), accent, bold = true, modifier = Modifier.padding(top = 6.dp * k), align = TextAlign.Center)
                    Elapsed(primary, TextHi, k)
                }
            }
            if (others.isNotEmpty()) Column(Modifier.width(340.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
                others.forEach { SideCall(it, accent) }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            if (primary.ringing) {
                CallButton(str(R.string.call_answer), Modifier.weight(1f), Green, Color.White, phone = true) { CallHub.answer(primary.id) }
                CallButton(str(R.string.call_reject), Modifier.weight(1f), Red, Color.White, phone = true, hangup = true) { CallHub.reject(primary.id) }
            } else {
                CallButton(str(R.string.call_mute), Modifier.weight(1f), if (ui.muted) accent else Surface2, if (ui.muted) onAccent(accent) else TextHi) { CallHub.setMuted(!ui.muted) }
                if (primary.active) CallButton(if (pad) str(R.string.call_hide_pad) else str(R.string.call_keypad), Modifier.weight(1f), if (pad) accent else Surface2, if (pad) onAccent(accent) else TextHi) { pad = !pad }
                if (ui.canSwitchAudio) CallButton(str(if (ui.carAudio) R.string.call_audio_car else R.string.call_audio_phone), Modifier.weight(1f), Surface2, TextHi) { CallHub.toggleAudio() }
                if (primary.canHold && (primary.active || primary.holding)) CallButton(str(R.string.call_hold_toggle), Modifier.weight(1f), if (primary.holding) accent else Surface2, if (primary.holding) onAccent(accent) else TextHi) { CallHub.toggleHold(primary.id) }
                if (primary.canMerge) CallButton(str(R.string.call_merge), Modifier.weight(1f), Surface2, TextHi) { CallHub.merge(primary.id) }
                CallButton(str(R.string.call_end), Modifier.weight(1f), Red, Color.White, phone = true, hangup = true) { CallHub.end(primary.id) }
            }
        }
    }
}

@Composable
private fun statusText(c: CallInfo, waiting: Boolean): String = str(
    when {
        c.ringing -> if (waiting) R.string.call_waiting else R.string.call_incoming
        c.dialing -> R.string.call_dialing
        c.holding -> R.string.call_hold
        c.conference -> R.string.call_conference
        else -> R.string.call_active
    },
)

/** Elapsed time of a connected call, ticking once a second. */
@Composable
private fun Elapsed(c: CallInfo, color: Color, k: Float) {
    if (c.connectMs <= 0L || !(c.active || c.holding)) return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(c.connectMs) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val s = ((now - c.connectMs) / 1_000).coerceAtLeast(0)
    Txt(if (s >= 3_600) "%d:%02d:%02d".format(s / 3_600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60), (44 * k).toInt(), color, bold = true, modifier = Modifier.padding(top = 4.dp), align = TextAlign.Center)
}

/** Card for a call that is not the main one: answer / decline when ringing, resume / end when held. */
@Composable
private fun SideCall(c: CallInfo, accent: Color) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Surface).padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Txt(c.name.ifEmpty { c.number.ifEmpty { str(R.string.call_unknown) } }, 24, TextHi, bold = true)
        Txt(statusText(c, waiting = true), 16, accent, bold = true)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            if (c.ringing) {
                CallButton(str(R.string.call_answer), Modifier.weight(1f), Green, Color.White, heightDp = 56) { CallHub.answer(c.id) }
                CallButton(str(R.string.call_reject), Modifier.weight(1f), Red, Color.White, heightDp = 56) { CallHub.reject(c.id) }
            } else {
                if (c.holding) CallButton(str(R.string.call_swap), Modifier.weight(1f), accent, onAccent(accent), heightDp = 56) { CallHub.resume(c.id) }
                CallButton(str(R.string.call_end), Modifier.weight(1f), Red, Color.White, heightDp = 56) { CallHub.end(c.id) }
            }
        }
    }
}

/** In-call DTMF keys; each press plays the tone for a moment. */
@Composable
private fun DtmfPad(id: Int, accent: Color, modifier: Modifier) {
    var typed by remember { mutableStateOf("") }
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Txt(typed.takeLast(16).ifEmpty { " " }, 34, accent, bold = true, modifier = Modifier.fillMaxWidth(), align = TextAlign.Center)
        listOf("123", "456", "789", "*0#").forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(8.dp)) {
                row.forEach { k ->
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Surface2).clickable { typed += k; CallHub.dtmf(id, k) },
                        Alignment.Center,
                    ) { Txt(k.toString(), 30, TextHi, bold = true) }
                }
            }
        }
    }
}

@Composable
private fun CallButton(label: String, modifier: Modifier, bg: Color, fg: Color, phone: Boolean = false, hangup: Boolean = false, heightDp: Int = 80, onClick: () -> Unit) {
    Row(modifier.height(heightDp.dp).clip(RoundedCornerShape(18.dp)).background(bg).clickable(onClick = onClick), Arrangement.Center, Alignment.CenterVertically) {
        if (phone) {
            Box(Modifier.rotate(if (hangup) 135f else 0f)) { Glyph(G.PHONE, fg, 34.dp) }
            Box(Modifier.width(10.dp))
        }
        Txt(label, 20, fg, bold = true)
    }
}

/** Contact photo (by number) or the initial; a pulsing ring while the call is ringing. */
@Composable
private fun CallAvatar(c: CallInfo, accent: Color, k: Float) {
    val photo = rememberContactPhoto(c.number)
    Box(Modifier.size(210.dp * k), Alignment.Center) {
        if (c.ringing) {
            val pulse by rememberInfiniteTransition(label = "ring").animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Restart), label = "k")
            Box(Modifier.size(170.dp * k).graphicsLayer { scaleX = 1f + pulse * 0.3f; scaleY = 1f + pulse * 0.3f; alpha = (1f - pulse) * 0.6f }.border(4.dp, accent, CircleShape))
        }
        Box(Modifier.size(170.dp * k).clip(CircleShape).background(Surface2).border(3.dp, accent, CircleShape), Alignment.Center) {
            val img = photo
            if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else {
                val initial = c.name.take(1).uppercase()
                if (initial.isEmpty()) Glyph(G.PERSON, TextLo, 88.dp * k) else Txt(initial, (80 * k).toInt(), accent, bold = true)
            }
        }
    }
}

@Composable
private fun rememberContactPhoto(number: String): ImageBitmap? {
    val ctx = LocalContext.current
    val photo by produceState<ImageBitmap?>(null, number) {
        value = if (number.isBlank()) null else withContext(Dispatchers.IO) { loadPhoto(ctx, number) }
    }
    return photo
}

private fun loadPhoto(ctx: Context, number: String): ImageBitmap? = runCatching {
    val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
    ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.PHOTO_URI), null, null, null)?.use { cur ->
        val photoUri = if (cur.moveToFirst()) cur.getString(0) else null
        photoUri?.let { ctx.contentResolver.openInputStream(Uri.parse(it))?.use { st -> BitmapFactory.decodeStream(st)?.asImageBitmap() } }
    }
}.getOrNull()
