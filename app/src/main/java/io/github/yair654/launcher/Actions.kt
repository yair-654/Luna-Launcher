package io.github.yair654.launcher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Actions for gestures, icon swipes and buttons. Stored as text: "" for nothing, a word from [own],
 * "app:<package/class|user>", "short:<package>|<user>|<id>", "folder:<id>" or "widget:<id>".
 */
object Actions {
    private val engines =
        mapOf(
            "duckduckgo" to "https://duckduckgo.com/?q=%s",
            "google" to "https://www.google.com/search?q=%s",
            "startpage" to "https://www.startpage.com/do/search?q=%s",
            "brave" to "https://search.brave.com/search?q=%s",
            "bing" to "https://www.bing.com/search?q=%s",
            "ecosia" to "https://www.ecosia.org/search?q=%s",
            "qwant" to "https://www.qwant.com/?q=%s",
            "kagi" to "https://kagi.com/search?q=%s",
        )

    /** Opens the browser. The launcher itself never goes online. */
    fun web(q: String): List<Intent> {
        val own = Prefs.webOwn.value.takeIf { webAddress(it) }
        val at = if (Prefs.webEngine.value == "own") own else engines[Prefs.webEngine.value]
        fun page(u: String) =
            Intent(
                    Intent.ACTION_VIEW,
                    android.net.Uri.parse(u.replace("%s", android.net.Uri.encode(q))),
                )
                .addCategory(Intent.CATEGORY_BROWSABLE)
        // Not every browser handles WEB_SEARCH, so fall back to a search engine URL.
        return if (at != null) listOf(page(at))
        else
            listOf(
                Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, q),
                page(engines.getValue("duckduckgo")),
            )
    }

    fun webAddress(s: String) = Regex("https?://[^\\s/]+\\.[^\\s]*%s\\S*").matches(s)

    val own =
        listOf(
            "drawer" to R.string.app_drawer,
            "search" to R.string.search_apps,
            "notifications" to R.string.notifications,
            "quick" to R.string.quick_settings,
            "lock" to R.string.lock_the_screen,
            "recents" to R.string.recent_apps,
            "power" to R.string.power_menu,
            "overview" to R.string.edit_pages,
            "widgets" to R.string.add_widgets,
            "dock" to R.string.show_or_hide_the,
            "hidden" to R.string.hidden_apps,
            "private" to R.string.private_space,
            "first" to R.string.go_to_the_main,
            "settings" to R.string.launcher_settings,
            "phone_settings" to R.string.phone_settings,
            "assist" to R.string.assistant,
            "wallpaper" to R.string.change_wallpaper,
        )

    /** The widget an action opens. */
    fun popup(a: String) =
        a.takeIf { it.startsWith("widget:") }?.drop(7)?.toLongOrNull()?.let { Store.byId(it) }

    fun icon(a: String) =
        when (a) {
            "search" -> R.drawable.s_search
            "notifications",
            "quick" -> R.drawable.s_down
            "lock" -> R.drawable.s_lock
            "recents" -> R.drawable.s_recents
            "power" -> R.drawable.s_power
            "overview" -> R.drawable.s_layers
            "widgets" -> R.drawable.s_widget
            "dock" -> R.drawable.s_dock
            "hidden" -> R.drawable.s_hidden
            "private" -> R.drawable.s_private
            "first" -> R.drawable.s_main
            "wallpaper" -> R.drawable.s_wallpaper
            "drawer" -> R.drawable.s_drawer
            else -> R.drawable.s_settings
        }

    fun label(a: String): String =
        when {
            a.isEmpty() -> words(R.string.nothing)
            a.startsWith("app:") ->
                Apps.find(a.drop(4)).let {
                    if (it == null) words(R.string.an_app_that_is)
                    else if (Apps.isHidden(it.key)) words(R.string.a_hidden_app) else it.label
                }
            a.startsWith("short:") ->
                a.drop(6)
                    .split("|", limit = 3)
                    .takeIf { it.size == 3 }
                    ?.let { (p, u, id) ->
                        Apps.shortcut(p, id, u.toLongOrNull() ?: 0)?.shortLabel?.toString()
                    } ?: words(R.string.a_shortcut)
            a.startsWith("folder:") -> words(R.string.open_a_folder)
            a.startsWith("widget:") -> popup(a)?.title ?: words(R.string.a_widget_that_is)
            else -> words(own.firstOrNull { it.first == a }?.second ?: R.string.nothing)
        }

    @SuppressLint("WrongConstant", "PrivateApi")
    fun expand(c: Context, method: String): Boolean =
        try {
            Class.forName("android.app.StatusBarManager")
                .getMethod(method)
                .invoke(c.getSystemService("statusbar"))
            true
        } catch (e: Exception) {
            Log.error("opening the notification shade", e)

            false
        }

    fun screen(c: Context, what: Int) {
        if (ScreenService.now?.performGlobalAction(what) == true) return
        Toast.makeText(
                c,
                words(R.string.turn_on_in_list, words(R.string.screen_service)),
                Toast.LENGTH_LONG,
            )
            .show()
        try {
            c.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {}
    }

    fun dotsAllowed(c: Context) =
        Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners")
            .orEmpty()
            .split(":")
            .any {
                ComponentName.unflattenFromString(it) == ComponentName(c, DotsService::class.java)
            }
}

/**
 * Only used for the lock, recents and power menu gestures. It subscribes to no events and can't
 * read the screen.
 */
class ScreenService : AccessibilityService() {
    override fun onServiceConnected() {
        now = this
    }

    override fun onDestroy() {
        now = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        var now: ScreenService? = null
    }
}
