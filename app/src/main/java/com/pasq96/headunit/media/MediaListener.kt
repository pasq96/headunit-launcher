package com.pasq96.headunit.media

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Cover art lifted from media notifications, by package: phones over AVRCP and many players only put the cover there. */
object NotifCovers {
    private val _map = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val map: StateFlow<Map<String, Bitmap>> = _map.asStateFlow()

    fun put(pkg: String, bmp: Bitmap?) {
        // a re-posted notification carries a new Bitmap with the same pixels: not a change
        _map.update { m -> if (bmp == null) m - pkg else if (m[pkg]?.let { it === bmp || it.sameAs(bmp) } == true) m else m + (pkg to bmp) }
    }

    fun clear() { _map.value = emptyMap() }
}

/**
 * Being an enabled listener is what authorises MediaSessionManager.getActiveSessions(); it also sees the media notifications,
 * whose large icon is the cover the session metadata often lacks.
 */
class MediaListener : NotificationListenerService() {
    override fun onListenerConnected() { activeNotifications?.forEach { take(it) } }
    override fun onListenerDisconnected() { NotifCovers.clear() }
    override fun onNotificationPosted(sbn: StatusBarNotification) { take(sbn) }
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (isMedia(sbn.notification)) NotifCovers.put(sbn.packageName, null)
    }

    private fun isMedia(n: Notification) =
        n.category == Notification.CATEGORY_TRANSPORT || n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)

    private fun take(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (!isMedia(n)) return
        val bmp = runCatching {
            (n.getLargeIcon()?.loadDrawable(this) as? BitmapDrawable)?.bitmap
        }.getOrNull()
        NotifCovers.put(sbn.packageName, bmp)
    }
}
