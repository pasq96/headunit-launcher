package com.pasq96.headunit.phone

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.ContentUris
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone as PhoneKind
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class Contact(val name: String, val number: String, val starred: Boolean, val id: Long, val label: String = "")

/** Phonebook download progress: contacts present so far while [running]; [failed] when no phone/stack accepted it. */
data class SyncState(val running: Boolean = false, val count: Int = 0, val failed: Boolean = false)

/** One call-log row; consecutive calls with the same number and the same missed/answered class are folded into [count]. */
data class CallEntry(val name: String?, val number: String, val type: Int, val date: Long, val count: Int = 1, val unread: Boolean = false)

/** Bluetooth phone data: contacts are synced into ContactsContract by the PBAP client, calls go through Telecom (HFP). */
object PhoneData {
    /** Needed for the screen to work at all. */
    private val REQUIRED = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG)

    /** Requested together; the write ones are optional (star toggle, mark-as-read) and only declared once the manifest has them. */
    val PERMS = REQUIRED + arrayOf(Manifest.permission.WRITE_CONTACTS, Manifest.permission.WRITE_CALL_LOG)

    fun granted(ctx: Context) = REQUIRED.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    /** Number typed by an external DIAL intent, consumed by the keypad. */
    private val _pendingNumber = MutableStateFlow<String?>(null)
    val pendingNumber: StateFlow<String?> = _pendingNumber.asStateFlow()
    fun offerNumber(n: String?) { _pendingNumber.value = n }

    /** Set by a VIEW calls intent: the phone screen opens on the call log. */
    private val _pendingRecents = MutableStateFlow(false)
    val pendingRecents: StateFlow<Boolean> = _pendingRecents.asStateFlow()
    fun offerRecents(on: Boolean) { _pendingRecents.value = on }

    /** Unread missed calls in the log (badge on the Recents tab); refreshed by [refreshMissed]. */
    private val _missed = MutableStateFlow(0)
    val missed: StateFlow<Int> = _missed.asStateFlow()

    fun refreshMissed(ctx: Context) {
        _missed.value = runCatching {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID), "${CallLog.Calls.NEW} = 1 AND ${CallLog.Calls.TYPE} = ?",
                arrayOf(CallLog.Calls.MISSED_TYPE.toString()), null,
            )?.use { it.count } ?: 0
        }.getOrDefault(0)
    }

    private val _sync = MutableStateFlow(SyncState())
    val sync: StateFlow<SyncState> = _sync.asStateFlow()
    @Volatile private var lastPbapEvent = 0L

    private fun contactCount(ctx: Context): Int = runCatching {
        ctx.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID), null, null, null)?.use { it.count } ?: 0
    }.getOrDefault(0)

    /**
     * Downloads the phonebook and follows it: the stack's PBAP state broadcasts and the growing contact count keep the
     * wait alive; it ends once nothing has changed for [SYNC_QUIET_MS] (or at [SYNC_MAX_MS]). Progress is in [sync].
     */
    suspend fun sync(ctx: Context) {
        val app = ctx.applicationContext
        var n = contactCount(app)
        _sync.value = SyncState(true, n)
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { lastPbapEvent = SystemClock.elapsedRealtime() }
        }
        runCatching { ContextCompat.registerReceiver(app, rx, IntentFilter(ACTION_PBAP_STATE), ContextCompat.RECEIVER_EXPORTED) }
        try {
            if (!withContext(Dispatchers.IO) { syncPhonebook(app) }) { _sync.value = SyncState(failed = true); return }
            val start = SystemClock.elapsedRealtime()
            var lastChange = start
            while (SystemClock.elapsedRealtime() - start < SYNC_MAX_MS) {
                delay(700)
                val c = withContext(Dispatchers.IO) { contactCount(app) }
                val now = SystemClock.elapsedRealtime()
                if (c != n) { n = c; lastChange = now }
                _sync.value = SyncState(true, n)
                if (now - start > SYNC_MIN_MS && now - maxOf(lastChange, lastPbapEvent) > SYNC_QUIET_MS) break
            }
            _sync.value = SyncState(false, n)
        } finally {
            runCatching { app.unregisterReceiver(rx) }
            if (_sync.value.running) _sync.value = SyncState(false, n)
        }
    }

    /** HFP client (profile 16) connected to a phone. */
    @Suppress("DEPRECATION")
    fun hfpConnected(): Boolean = runCatching {
        BluetoothAdapter.getDefaultAdapter()?.getProfileConnectionState(16) == BluetoothProfile.STATE_CONNECTED
    }.getOrDefault(false)

    /**
     * Phonebook download, as the stock contacts app does it: PBAP client proxy (profile 17) connected to the HFP device,
     * then startDownload(1). Blocking, call off the main thread; false when no phone is connected or the stack refuses.
     * Both proxies are closed on every exit path, including one that connects after the wait timed out.
     */
    @Suppress("DEPRECATION")
    fun syncPhonebook(ctx: Context): Boolean {
        val ad = BluetoothAdapter.getDefaultAdapter() ?: return false
        val profiles = intArrayOf(16, 17)
        val got = arrayOfNulls<BluetoothProfile>(2)
        val latch = CountDownLatch(2)
        val lock = Any()
        var closed = false
        fun proxy(slot: Int) = ad.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(p: Int, pr: BluetoothProfile) {
                synchronized(lock) { if (closed) ad.closeProfileProxy(p, pr) else got[slot] = pr }
                latch.countDown()
            }
            override fun onServiceDisconnected(p: Int) {}
        }, profiles[slot])
        fun download(): Boolean {
            if (!proxy(0) || !proxy(1)) return false
            if (!latch.await(4, TimeUnit.SECONDS)) return false
            val dev = got[0]?.connectedDevices?.firstOrNull() ?: return false
            val pbap = got[1] ?: return false
            pbap.javaClass.getMethod("connect", BluetoothDevice::class.java).invoke(pbap, dev)
            Thread.sleep(1500)
            return pbap.javaClass.getMethod("startDownload", Int::class.javaPrimitiveType).invoke(pbap, 1) as? Boolean ?: false
        }
        return try {
            runCatching { download() }.getOrDefault(false)
        } finally {
            synchronized(lock) {
                closed = true
                got.forEachIndexed { i, pr -> if (pr != null) ad.closeProfileProxy(profiles[i], pr) }
            }
        }
    }

    fun contacts(ctx: Context): List<Contact> = runCatching {
        val out = ArrayList<Contact>()
        val seen = HashSet<String>()
        ctx.contentResolver.query(
            PhoneKind.CONTENT_URI, arrayOf(PhoneKind.DISPLAY_NAME, PhoneKind.NUMBER, PhoneKind.STARRED, PhoneKind.CONTACT_ID, PhoneKind.TYPE, PhoneKind.LABEL),
            null, null, "${PhoneKind.DISPLAY_NAME} COLLATE NOCASE ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(1)?.trim().orEmpty()
                val id = c.getLong(3)
                // the provider returns one row per stored number: the same number twice under one contact is noise
                if (n.isNotEmpty() && seen.add("$id:${n.filter { it.isDigit() || it == '+' }}")) {
                    val label = PhoneKind.getTypeLabel(ctx.resources, c.getInt(4), c.getString(5)).toString()
                    out.add(Contact(c.getString(0)?.trim().orEmpty().ifEmpty { n }, n, c.getInt(2) == 1, id, label))
                }
            }
        }
        out
    }.getOrDefault(emptyList())

    /** Stars or unstars a contact (needs WRITE_CONTACTS); false when the provider refused. */
    fun setStarred(ctx: Context, contactId: Long, starred: Boolean): Boolean = runCatching {
        val v = ContentValues().apply { put(ContactsContract.Contacts.STARRED, if (starred) 1 else 0) }
        ctx.contentResolver.update(ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId), v, null, null) > 0
    }.getOrDefault(false)

    fun isMissed(type: Int) = type == CallLog.Calls.MISSED_TYPE || type == CallLog.Calls.REJECTED_TYPE

    fun recents(ctx: Context): List<CallEntry> = runCatching {
        val out = ArrayList<CallEntry>()
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.NEW),
            null, null, "${CallLog.Calls.DATE} DESC",
        )?.use { c ->
            var rows = 0
            while (c.moveToNext() && rows++ < MAX_LOG_ROWS) {
                val number = c.getString(1).orEmpty()
                val type = c.getInt(2)
                val unread = c.getInt(4) == 1
                val last = out.lastOrNull()
                if (last != null && last.number == number && isMissed(last.type) == isMissed(type)) {
                    out[out.size - 1] = last.copy(count = last.count + 1, unread = last.unread || unread)
                } else if (out.size < MAX_LOG_GROUPS) {
                    out.add(CallEntry(c.getString(0), number, type, c.getLong(3), 1, unread))
                } else break
            }
        }
        out
    }.getOrDefault(emptyList())

    /** Clears the "new" flag of every call-log row (needs WRITE_CALL_LOG); false when nothing changed. */
    fun markRead(ctx: Context): Boolean = runCatching {
        val v = ContentValues().apply { put(CallLog.Calls.NEW, 0); put(CallLog.Calls.IS_READ, 1) }
        ctx.contentResolver.update(CallLog.Calls.CONTENT_URI, v, "${CallLog.Calls.NEW} = 1", null) > 0
    }.getOrDefault(false).also { _missed.value = 0; CallNotifier.clear(ctx) }

    /** Number of the most recent outgoing call, for redial. */
    fun lastOutgoing(ctx: Context): String? = runCatching {
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER), "${CallLog.Calls.TYPE} = ?", arrayOf(CallLog.Calls.OUTGOING_TYPE.toString()),
            "${CallLog.Calls.DATE} DESC",
        )?.use { c -> if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() } else null }
    }.getOrNull()

    /** Places the call; the in-call screen comes from CallService when the launcher holds the dialer role, else from the stock dialer. */
    fun dial(ctx: Context, number: String): Boolean {
        // *#*#code#*#* is a dialer secret code: forwarded as the SECRET_CODE broadcast, never dialled
        SECRET.find(number.trim())?.let { m ->
            return runCatching { ctx.sendBroadcast(Intent(ACTION_SECRET_CODE, Uri.parse("android_secret_code://" + m.groupValues[1]))); true }.getOrDefault(false)
        }
        return place(ctx, number)
    }

    private fun place(ctx: Context, number: String): Boolean = runCatching {
        ctx.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle())
        true
    }.getOrDefault(false)

    private val SECRET = Regex("^\\*#\\*#(.+)#\\*#\\*$")
    private const val ACTION_SECRET_CODE = "android.provider.Telephony.SECRET_CODE"
    private const val ACTION_PBAP_STATE = "android.bluetooth.pbapclient.profile.action.PBAP_DOWNLOAD_STATE"
    private const val SYNC_MIN_MS = 3_000L
    private const val SYNC_QUIET_MS = 4_000L
    private const val SYNC_MAX_MS = 120_000L
    private const val MAX_LOG_ROWS = 400
    private const val MAX_LOG_GROUPS = 100
}
