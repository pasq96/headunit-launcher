package com.pasq96.headunit.ui

import android.content.Intent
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.pasq96.headunit.R
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.phone.CallEntry
import com.pasq96.headunit.phone.CallHub
import com.pasq96.headunit.phone.DialerRole
import com.pasq96.headunit.phone.InCallActivity
import com.pasq96.headunit.phone.Contact
import com.pasq96.headunit.phone.PhoneData
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PhoneTab(val label: Int, val icon: G) { KEYPAD(R.string.phone_keypad, G.GRID), CONTACTS(R.string.phone_contacts, G.PERSON), RECENTS(R.string.phone_recents, G.CLOCK), FAVORITES(R.string.phone_favorites, G.HEART) }

/** Bluetooth phone: keypad, call log and contacts (PBAP sync) in one full-screen app; calls ride on HFP through Telecom. */
@Composable
internal fun PhoneScreen(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(PhoneTab.KEYPAD) }
    var number by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val bt = remember(tab) { PhoneData.hfpConnected() }
    var contacts by remember { mutableStateOf<List<Contact>>(emptyList()) }
    var recents by remember { mutableStateOf<List<CallEntry>>(emptyList()) }
    val ok = remember(vm.phoneTick) { PhoneData.granted(ctx) }
    var failed by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    var syncFailed by remember { mutableStateOf(false) }
    var noLast by remember { mutableStateOf(false) }
    var onlyMissed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val live by CallHub.ui.collectAsStateWithLifecycle()
    val pendingNumber by PhoneData.pendingNumber.collectAsStateWithLifecycle()
    val pendingRecents by PhoneData.pendingRecents.collectAsStateWithLifecycle()
    val canRole = remember(tab) { DialerRole.available(ctx) && !DialerRole.held(ctx) }
    LaunchedEffect(ok, tab) {
        if (!ok) return@LaunchedEffect
        withContext(Dispatchers.IO) { contacts = PhoneData.contacts(ctx); recents = PhoneData.recents(ctx) }
        // unread rows stay highlighted for this visit, then the log is marked as read
        if (tab == PhoneTab.RECENTS && recents.any { it.unread }) {
            delay(1_500)
            withContext(Dispatchers.IO) { PhoneData.markRead(ctx) }
        }
    }
    // a DIAL / VIEW-calls intent routed here by DialActivity
    LaunchedEffect(pendingNumber, pendingRecents) {
        pendingNumber?.let { number = it; tab = PhoneTab.KEYPAD; PhoneData.offerNumber(null) }
        if (pendingRecents) { tab = PhoneTab.RECENTS; PhoneData.offerRecents(false) }
    }
    val call = { n: String -> if (n.isNotBlank()) { failed = !PhoneData.dial(ctx, n.trim()) }; Unit }
    // empty keypad: the call key recalls the last dialled number into the field, the next press dials it
    val redial = { scope.launch { val n = withContext(Dispatchers.IO) { PhoneData.lastOutgoing(ctx) }; if (n == null) { noLast = true } else { number = n } }; Unit }
    val toggleStar = { c: Contact -> scope.launch { withContext(Dispatchers.IO) { PhoneData.setStarred(ctx, c.id, !c.starred); contacts = PhoneData.contacts(ctx) } }; Unit }

    NativeFrame(vm, str(R.string.app_phone)) {
      Row(Modifier.fillMaxSize().padding(top = 8.dp), Arrangement.spacedBy(20.dp)) {
        Column(Modifier.width(170.dp).fillMaxHeight(), Arrangement.spacedBy(8.dp)) {
            PhoneTab.entries.forEach { t ->
                val fg = if (tab == t) onAccent(accent) else TextHi
                Row(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(14.dp)).background(if (tab == t) accent else Surface2).clickable { tab = t }.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Glyph(t.icon, fg, 26.dp)
                    Txt(str(t.label), 17, fg, bold = tab == t)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(10.dp)) {
        // phone link state: loud when missing, with a shortcut to the Bluetooth settings
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (bt) accent.copy(alpha = 0.16f) else Warn.copy(alpha = 0.22f)).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Glyph(G.BT, if (bt) accent else Warn, 28.dp)
            Box(Modifier.weight(1f)) { Txt(str(if (bt) R.string.phone_bt_on else R.string.phone_bt_off), 18, if (bt) accent else Warn, bold = true) }
            if (canRole) Chip(str(R.string.phone_set_default), false, accent, height = 40.dp) {
                val act = ctx as? android.app.Activity
                val req = DialerRole.requestIntent(ctx)
                val started = act != null && req != null && runCatching { act.startActivityForResult(req, 0x7001) }.isSuccess
                if (!started) ctx.openOutside(DialerRole.settingsIntent())
            }
            if (!bt) Chip(str(R.string.phone_bt_settings), false, accent, height = 40.dp) {
                ctx.openOutside(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        if (live.calls.isNotEmpty()) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(accent).clickable { ctx.openOutside(Intent(ctx, InCallActivity::class.java)) }.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Glyph(G.PHONE, onAccent(accent), 28.dp)
            Txt(str(R.string.phone_in_call_open), 18, onAccent(accent), bold = true)
        }
        if (!ok) {
            Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Txt(str(R.string.phone_need_perm), 17, TextLo, align = TextAlign.Center, maxLines = 3, modifier = Modifier.padding(bottom = 16.dp))
                Chip(str(R.string.phone_grant), true, accent, icon = G.PHONE) { vm.requestPhone() }
            }
            return@Column
        }
        if (failed) Txt(str(R.string.phone_call_fail), 14, Warn)
        if (noLast) Txt(str(R.string.phone_call_last_none), 14, Warn)
        if (syncFailed) Txt(str(R.string.phone_sync_failed), 14, Warn)
        when (tab) {
            PhoneTab.KEYPAD -> Keypad(number, accent, { number = it; noLast = false }, { if (number.isBlank()) redial() else call(number) })
            PhoneTab.RECENTS -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
                    Chip(str(R.string.phone_filter_all), !onlyMissed, accent, height = 40.dp) { onlyMissed = false }
                    Chip(str(R.string.phone_filter_missed), onlyMissed, accent, height = 40.dp) { onlyMissed = true }
                }
                val shownRecents = if (onlyMissed) recents.filter { PhoneData.isMissed(it.type) } else recents
                if (shownRecents.isEmpty()) Empty(str(R.string.phone_no_recents)) else LazyColumn(Modifier.fillMaxSize().padding(top = 10.dp)) {
                    items(shownRecents) { e -> RecentRow(e, accent) { call(e.number) } }
                }
            }
            PhoneTab.CONTACTS, PhoneTab.FAVORITES -> Column(Modifier.fillMaxSize()) {
                val fav = tab == PhoneTab.FAVORITES
                if (!fav) Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp)).background(Surface2).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Txt(str(R.string.phone_search), 17, TextLo)
                        BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = TextHi, fontSize = 17.sp), cursorBrush = SolidColor(accent), modifier = Modifier.fillMaxWidth())
                    }
                    if (query.isNotEmpty()) Box(Modifier.clickable { query = "" }.padding(4.dp)) { Glyph(G.CLOSE, TextLo, 22.dp) }
                }
                val shown = contacts.filter { (!fav || it.starred) && (query.isBlank() || it.name.contains(query, true) || it.number.contains(query)) }
                if (shown.isEmpty()) Empty(str(if (fav) R.string.phone_no_favs else R.string.phone_no_contacts), if (fav) null else str(if (syncing) R.string.phone_syncing else R.string.phone_sync)) {
                    if (!syncing) scope.launch {
                        syncing = true
                        syncFailed = false
                        val done = withContext(Dispatchers.IO) { PhoneData.syncPhonebook(ctx).also { delay(4000); contacts = PhoneData.contacts(ctx) } }
                        syncing = false
                        syncFailed = !done
                    }
                } else LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                    items(shown) { c -> ContactRow(c.name, c.number, c.starred, accent, { toggleStar(c) }) { call(c.number) } }
                }
            }
        }
        }
      }
    }
}

@Composable
private fun Empty(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Txt(text, 16, TextLo, align = TextAlign.Center, maxLines = 3)
        if (action != null) Box(Modifier.padding(top = 14.dp)) { Chip(action, false, Color.Unspecified, onClick = onAction) }
    }
}

@Composable
private fun ContactRow(name: String, sub: String, star: Boolean, accent: Color, onStar: () -> Unit, onCall: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(60.dp).clickable(onClick = onCall).padding(horizontal = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Surface2), Alignment.Center) { Txt(name.take(1).uppercase(), 18, if (star) accent else TextHi, bold = true) }
        Column(Modifier.weight(1f)) { Txt(name, 18, TextHi); Txt(sub, 13, TextLo) }
        Box(Modifier.size(48.dp).clickable(onClick = onStar), Alignment.Center) { Glyph(G.HEART, if (star) accent else TextLo.copy(alpha = 0.5f), 26.dp) }
        Glyph(G.PHONE, accent, 26.dp)
    }
}

@Composable
private fun RecentRow(e: CallEntry, accent: Color, onCall: () -> Unit) {
    // CallLog.Calls types: 1 incoming, 2 outgoing, 3 missed
    val missed = PhoneData.isMissed(e.type)
    val dir = when (e.type) { 1 -> "↙"; 2 -> "↗"; else -> "✕" }
    val whenTxt = remember(e.date) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.date)) }
    Row(Modifier.fillMaxWidth().height(60.dp).clickable(onClick = onCall).padding(horizontal = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Txt(dir, 20, if (missed) Warn else accent, bold = true, modifier = Modifier.size(28.dp), align = TextAlign.Center)
        val title = (e.name?.takeIf { it.isNotBlank() } ?: e.number.ifEmpty { str(R.string.call_unknown) }) + if (e.count > 1) "  (${e.count})" else ""
        Column(Modifier.weight(1f)) { Txt(title, 18, if (missed) Warn else TextHi, bold = e.unread); Txt("${e.number}  ·  $whenTxt", 13, TextLo) }
        Glyph(G.PHONE, accent, 26.dp)
    }
}

@Composable
private fun Keypad(number: String, accent: Color, onChange: (String) -> Unit, onCall: () -> Unit) {
    val keys = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")
    // number on top, the pad takes whatever height is left and the call button sits beside it
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp))
            Box(Modifier.weight(1f), Alignment.Center) {
                Txt(number.ifEmpty { str(R.string.phone_number) }, if (number.length > 14) 30 else 40, if (number.isEmpty()) TextLo else TextHi, bold = number.isNotEmpty(), align = TextAlign.Center)
            }
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).clickable(enabled = number.isNotEmpty()) { onChange(number.dropLast(1)) }, Alignment.Center) {
                if (number.isNotEmpty()) Glyph(G.BACKSPACE, TextHi, 34.dp)
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(8.dp)) {
                keys.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(8.dp)) {
                        row.forEach { (k, sub) ->
                            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Surface2).clickable { onChange(number + k) }, Arrangement.Center, Alignment.CenterHorizontally) {
                                Txt(k, 28, TextHi, bold = true)
                                if (sub.isNotEmpty()) Txt(sub, 11, TextLo)
                            }
                        }
                    }
                }
            }
            Box(Modifier.width(150.dp).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(accent).clickable(onClick = onCall), Alignment.Center) {
                Glyph(G.PHONE, onAccent(accent), 56.dp)
            }
        }
    }
}
