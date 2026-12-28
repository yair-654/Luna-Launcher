package io.github.yair654.launcher

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Counts notifications per app. Their content is never read. */
object Dots {
    private var counts: Map<String, Int> = emptyMap()
    var listener: (() -> Unit)? = null

    fun set(new: Map<String, Int>) {
        if (new != counts) {
            counts = new
            listener?.invoke()
        }
    }

    private fun raw(pkg: String, serial: Long) = counts["$pkg|$serial"] ?: 0

    fun app(a: AppInfo) =
        if (Prefs.dots.value == "off" || Prefs.hiddenNoDots.value && Apps.isHidden(a.key)) 0
        else raw(a.cn.packageName, a.serial)

    fun item(i: Item): Int =
        when {
            Prefs.dots.value == "off" -> 0
            i.kind == Kind.APP -> Apps.of(i)?.let { app(it) } ?: 0
            !i.isFolder -> 0
            // Cover folders only show dots for their cover app. Anything else would give away that
            // it's a folder.
            i.cover && !i.marked -> Store.inside(i).firstOrNull()?.let { item(it) } ?: 0
            i.locked || !Prefs.dotFolders.value -> 0
            else ->
                Store.inside(i)
                    .distinctBy { it.target.substringBefore('/') to it.user }
                    .sumOf { item(it) }
        }
}

class DotsService : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val again = Runnable { count() }

    override fun onListenerConnected() = later()

    override fun onListenerDisconnected() {
        main.post { Dots.set(emptyMap()) }
    }

    override fun onNotificationPosted(n: StatusBarNotification) = later()

    override fun onNotificationRemoved(n: StatusBarNotification) = later()

    // Notifications come in bursts, so wait a little before counting.
    private fun later() {
        main.removeCallbacks(again)
        main.postDelayed(again, 120)
    }

    private fun count() {
        val now =
            try {
                activeNotifications
            } catch (e: Exception) {
                Log.error("counting notifications", e)

                null
            } ?: return
        val r = Ranking()
        val out = HashMap<String, Int>()
        for (n in now) {
            val no = n.notification
            if (n.isOngoing || no.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            if (currentRanking.getRanking(n.key, r) && !r.canShowBadge()) continue
            val serial =
                getSystemService(android.os.UserManager::class.java).getSerialNumberForUser(n.user)
            val k = "${n.packageName}|$serial"
            out[k] = (out[k] ?: 0) + no.number.coerceAtLeast(1)
        }
        Dots.set(out)
    }
}
