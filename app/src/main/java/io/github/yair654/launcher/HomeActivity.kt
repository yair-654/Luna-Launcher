package io.github.yair654.launcher

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import android.window.OnBackInvokedDispatcher

class HomeActivity : Activity() {
    lateinit var home: HomeView
    private lateinit var host: WidgetHost
    lateinit var widgets: AppWidgetManager
        private set

    private val main = Handler(Looper.getMainLooper())
    private var shown = false
    /**
     * A widget between being chosen and being ready: Android asks the user things in screens of its
     * own.
     */
    private var pending: Item? = null
    private var ready: () -> Unit = {}
    val files = Files(this)
    var onboarding: Onboarding? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Ui.edgeToEdge(window)
        widgets = AppWidgetManager.getInstance(this)
        host = WidgetHost(applicationContext, HOST)
        home = HomeView(this)
        setContentView(home)
        there = java.lang.ref.WeakReference(this)
        applyWindow()
        Apps.listen(appsChanged)
        Apps.onAdded = { a ->
            if (Prefs.addNewApps.value && !Apps.isHidden(a.key) && !a.secret) {
                val i = Item(kind = Kind.APP, target = a.key.substringBefore('|'), user = a.serial)
                Store.placeAnywhere(i)
                Store.save(i)
                home.sync()
            }
        }
        Apps.onRemoved = { p, u -> appGone(p, u) }
        Dots.listener = { home.redot() }
        Prefs.sp.registerOnSharedPreferenceChangeListener(prefsChanged)
        registerReceiver(
            clock,
            IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
        )
        // Since Android 13 this is the only way to get Back.
        if (Build.VERSION.SDK_INT >= 33)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                back()
            }
        if (Apps.ready) home.sync()
        Store.loosePopups().forEach { Store.delete(it) }
        dropLostWidgets()
        if (Prefs.firstRun.value)
            home.post { if (!isFinishing) onboarding = Onboarding(this).also { it.show() } }
        pinRequest(intent)
        if (Prefs.answers.value) main.postDelayed({ Answers.warm(applicationContext) }, 2500)
    }

    override fun attachBaseContext(c: Context) = super.attachBaseContext(Words.wrap(c))

    override fun onDestroy() {
        onboarding?.close()
        Apps.unlisten(appsChanged)
        Apps.onAdded = null
        Apps.onRemoved = null
        Dots.listener = null
        Prefs.sp.unregisterOnSharedPreferenceChangeListener(prefsChanged)
        unregisterReceiver(clock)
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        shown = true
        registerReceiver(pagesMayChange, IntentFilter(Intent.ACTION_TIME_TICK))
        try {
            host.startListening()
        } catch (e: Exception) {
            Log.error("starting widgets", e)
        }
    }

    override fun onStop() {
        super.onStop()
        shown = false
        unregisterReceiver(pagesMayChange)
        Auth.forget()
        try {
            host.stopListening()
        } catch (_: Exception) {}
        home.settle()
        AutoBackup.check(this)
    }

    override fun onResume() {
        super.onResume()
        if (Icons.recolor()) home.restyle()
        home.onShown()
        Apps.recheck()
        onboarding?.resumed()
        if (widgetsWait && onboarding == null) {
            widgetsWait = false
            home.post { offerWidgets() }
        }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        Icons.recolor()
        applyWindow()
        home.restyle()
    }

    private val appsChanged: () -> Unit = {
        home.sync()
        home.drawer.refresh()
    }

    // Imports and restores change many settings at once, so handle them together.
    private val quiet =
        setOf("open_counts", "last_opens", "first_run", "hidden_code") +
            setOf(
                "auto_backup_folder",
                "auto_backup_last",
                "auto_backup_failed",
                "auto_backup_hidden",
            )
    private val again = Runnable {
        if (spoken != Prefs.language.value) return@Runnable recreate()
        applyWindow()
        home.restyle()
    }
    /** The language this screen was made in. */
    private val spoken = Prefs.language.value
    private val prefsChanged =
        SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
            if (k in quiet) return@OnSharedPreferenceChangeListener
            if (
                k == null ||
                    k in
                        setOf(
                            "icon_pack",
                            "icon_shape",
                            "icon_reshape",
                            "icon_one_color",
                            "icon_one_color_rest",
                            "accent",
                            "accent_color",
                            "night",
                            "desk_icon",
                            "dock_icon",
                            "drawer_icon",
                        )
            )
                Icons.clear()
            if (k == null || k == "app_edits") Apps.dropCaches()
            main.removeCallbacks(again)
            main.post(again)
        }

    private val clock =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_SCREEN_OFF) {
                    Auth.forget()
                    home.lockAway()
                } else {
                    Icons.newDay()
                    home.sync()
                }
            }
        }

    /** Only while the home screen is in view, once a minute. */
    private val pagesMayChange =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = home.hidePages()
        }

    private fun applyWindow() {
        requestedOrientation =
            if (Prefs.rotate.value) ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            else if (resources.configuration.smallestScreenWidthDp >= 600)
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
        if (Build.VERSION.SDK_INT >= 30)
            window.insetsController?.let {
                if (Prefs.hideStatus.value) it.hide(WindowInsets.Type.statusBars())
                else it.show(WindowInsets.Type.statusBars())
                it.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        else
            @Suppress("DEPRECATION")
            if (Prefs.hideStatus.value) window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (pinRequest(i)) return
        if (i.action != Intent.ACTION_MAIN) return
        // Home was pressed while already here, or we're coming back from an app. With gesture
        // navigation Android shows this screen before telling us, so it only counts if we already
        // had the focus for a while.
        val again =
            shown &&
                focused > 0 &&
                SystemClock.uptimeMillis() - focused > 500 &&
                i.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT == 0
        if (home.closeAll() && again) return
        if (home.desk.target != Prefs.defaultPage.value.coerceAtMost(home.desk.count - 1)) {
            if (again) home.goMain() else home.desk.jump(Prefs.defaultPage.value)
        } else if (again)
            Prefs.gesture("home").takeIf { it.isNotEmpty() }?.let { perform(it, null) }
    }

    private var focused = 0L

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        focused = if (has) SystemClock.uptimeMillis() else 0
    }

    @Deprecated("") override fun onBackPressed() = back()

    private fun back() {
        if (!home.closeTop())
            Prefs.gesture("back").takeIf { it.isNotEmpty() }?.let { perform(it, null) }
    }

    // Opening

    private fun bounds(v: View?): Rect? =
        v?.takeIf { it.isAttachedToWindow }
            ?.let { w ->
                val at = IntArray(2)
                w.getLocationOnScreen(at)
                if (w is IconView) {
                    val r = w.iconRect()
                    Rect(
                        at[0] + r.left.toInt(),
                        at[1] + r.top.toInt(),
                        at[0] + r.right.toInt(),
                        at[1] + r.bottom.toInt(),
                    )
                } else Rect(at[0], at[1], at[0] + w.width, at[1] + w.height)
            }

    private fun options(v: View?): Bundle? =
        when (Prefs.openAnim.value) {
            "none" -> ActivityOptions.makeCustomAnimation(this, 0, 0)
            "slide" -> ActivityOptions.makeCustomAnimation(this, R.anim.up, R.anim.stay)
            "reveal" ->
                if (v == null || !v.isAttachedToWindow) null
                else if (v is IconView) {
                    val r = v.iconRect()
                    ActivityOptions.makeClipRevealAnimation(
                        v,
                        r.left.toInt(),
                        r.top.toInt(),
                        r.width().toInt(),
                        r.height().toInt(),
                    )
                } else ActivityOptions.makeClipRevealAnimation(v, 0, 0, v.width, v.height)
            else -> null
        }?.toBundle()

    fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    fun open(a: AppInfo, v: View?): Boolean {
        if (a.self) {
            settings()
            return true
        }
        if (Apps.paused(a)) {
            if (Build.VERSION.SDK_INT >= 29)
                try {
                    getSystemService(UserManager::class.java).requestQuietModeEnabled(false, a.user)
                } catch (_: Exception) {}
            return false
        }
        return try {
            Apps.launcher.startMainActivity(a.cn, a.user, bounds(v), options(v))
            Apps.opened(a)
            true
        } catch (e: Exception) {
            Log.error("opening an app", e)

            say(words(R.string.cant_be_opened, a.label))
            false
        }
    }

    fun open(i: Item, v: View?) {
        when (i.kind) {
            Kind.APP -> Apps.of(i)?.let { open(it, v) } ?: gone(i)
            Kind.SHORTCUT ->
                try {
                    Apps.launcher.startShortcut(
                        i.target,
                        i.extra,
                        bounds(v),
                        options(v),
                        Apps.userOf(i.user),
                    )
                } catch (e: Exception) {
                    Log.error("opening a shortcut", e)

                    if (Apps.canShortcut()) say(words(R.string.this_shortcut_no_longer))
                    else say(words(R.string.shortcuts_work_once_this))
                }
            Kind.LINK ->
                if (i.extra.startsWith("action:")) perform(i.extra.drop(7), v)
                else
                    try {
                        startActivity(
                            Intent.parseUri(i.extra, Intent.URI_INTENT_SCHEME)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            options(v),
                        )
                    } catch (e: Exception) {
                        Log.error("opening a link", e)

                        say(words(R.string.this_shortcut_no_longer))
                    }
            Kind.FOLDER ->
                if (i.cover) Store.inside(i).firstOrNull()?.let { open(it, v) }
                else home.openFolder(i, v)
            Kind.WIDGET,
            Kind.STACK -> {}
        }
    }

    private fun gone(i: Item) =
        Ui(this).ask(
            words(R.string.this_app_isnt_on),
            words(R.string.it_may_be_moving),
            words(R.string.take_it_off),
        ) {
            home.remove(i)
        }

    fun swipe(i: Item, up: Boolean, v: View?): Boolean {
        val own = if (up) i.swipeUp else i.swipeDown
        if (own.isNotEmpty()) {
            perform(own, v)
            return true
        }
        if (up && i.isFolder && i.cover) {
            home.openFolder(i, v)
            return true
        }
        return false
    }

    fun perform(a: String, v: View?) {
        when {
            a.isEmpty() -> {}
            a.startsWith("app:") ->
                Apps.find(a.drop(4))?.let { open(it, v) } ?: say(words(R.string.that_app_is_gone))
            a.startsWith("short:") ->
                a.drop(6)
                    .split("|", limit = 3)
                    .takeIf { it.size == 3 }
                    ?.let { (p, u, id) ->
                        open(
                            Item(
                                kind = Kind.SHORTCUT,
                                target = p,
                                user = u.toLongOrNull() ?: 0,
                                extra = id,
                            ),
                            v,
                        )
                    }
            a.startsWith("folder:") ->
                a.drop(7).toLongOrNull()?.let { Store.byId(it) }?.let { home.openFolder(it, v) }
            a.startsWith("widget:") ->
                Actions.popup(a)?.let { home.popUp(it, v) }
                    ?: say(words(R.string.that_widget_is_gone))
            a == "drawer" -> home.drawer.slide(true)
            a == "search" -> home.drawer.search()
            a == "notifications" ->
                if (!Actions.expand(this, "expandNotificationsPanel"))
                    Actions.screen(
                        this,
                        android.accessibilityservice.AccessibilityService
                            .GLOBAL_ACTION_NOTIFICATIONS,
                    )
            a == "quick" ->
                if (!Actions.expand(this, "expandSettingsPanel"))
                    Actions.screen(
                        this,
                        android.accessibilityservice.AccessibilityService
                            .GLOBAL_ACTION_QUICK_SETTINGS,
                    )
            a == "lock" ->
                Actions.screen(
                    this,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN,
                )
            a == "recents" ->
                Actions.screen(
                    this,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS,
                )
            a == "power" ->
                Actions.screen(
                    this,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG,
                )
            a == "overview" -> home.manage(true)
            a == "widgets" -> WidgetPicker(this).show()
            a == "dock" -> Prefs.dockHidden.value = !Prefs.dockHidden.value
            a == "hidden" -> hiddenApps()
            a == "private" -> privateSpace()
            a == "first" -> home.goMain()
            a == "settings" -> settings()
            a == "phone_settings" -> start(Intent(Settings.ACTION_SETTINGS))
            a == "assist" -> start(Intent(Intent.ACTION_VOICE_COMMAND))
            a == "wallpaper" ->
                start(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SET_WALLPAPER),
                        words(R.string.wallpaper),
                    )
                )
        }
    }

    /** The first of these that something on the phone can open. */
    fun web(q: String) {
        // Ask the default browser directly. Otherwise apps like the phone's own search offer to
        // handle it too.
        val browser =
            packageManager
                .resolveActivity(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com"))
                        .addCategory(Intent.CATEGORY_BROWSABLE),
                    PackageManager.MATCH_DEFAULT_ONLY,
                )
                ?.activityInfo
                ?.packageName
                ?.takeIf { it != "android" }
        val ways =
            Actions.web(q).flatMap { i ->
                if (i.action == Intent.ACTION_WEB_SEARCH && browser != null)
                    listOf(Intent(i).setPackage(browser))
                else listOf(i)
            }
        for (i in ways) try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) {}
        say(words(R.string.no_browser_on_this))
    }

    fun start(i: Intent) =
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            say(words(R.string.no_app_on_the))
        }

    fun settings(page: String? = null) =
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra("page", page)
                // Own task, so settings show up in recent apps.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )

    fun guarded(ask: Boolean, go: () -> Unit) = if (ask) Auth.run(this, go) else go()

    /** The hidden apps, to open one. Behind the phone's lock unless that was turned off. */
    fun hiddenApps() =
        guarded(Prefs.hiddenAuth.value) {
            val l = Apps.all.filter { Apps.isHidden(it.key) }
            if (l.isEmpty()) say(words(R.string.no_apps_are_hidden))
            else
                home.hiddenList =
                    Pickers(this).app(words(R.string.hidden_apps), l) { open(it, null) }
        }

    /** Android 15's private space: opened, or asked to open, in its own tab of the drawer. */
    fun privateSpace() {
        val u =
            Apps.space
                ?: run {
                    say(
                        if (Build.VERSION.SDK_INT < 35) words(R.string.private_space_needs_android)
                        else if (!FirstRun.isHome(this)) words(R.string.android_shows_the_private)
                        else words(R.string.there_is_no_private)
                    )
                    return
                }
        if (Apps.spaceLocked(u)) {
            home.drawer.awaitSpace()
            if (!Apps.lockSpace(u, false)) say(words(R.string.android_lets_only_your))
        } else home.drawer.showSpace()
    }

    fun appInfo(a: AppInfo) =
        try {
            Apps.launcher.startAppDetailsActivity(a.cn, a.user, null, null)
        } catch (_: Exception) {
            say(words(R.string.cant_show_its_page))
        }

    fun canUninstall(a: AppInfo) =
        a.info?.applicationInfo?.let {
            it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 ||
                it.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
        } ?: true

    fun uninstall(a: AppInfo) =
        start(
            Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.cn.packageName, a.cn.className))
                .putExtra(Intent.EXTRA_USER, a.user)
        )

    private fun appGone(pkg: String, serial: Long) {
        val mine =
            Store.items.filter {
                it.user == serial &&
                    it.kind != Kind.FOLDER &&
                    it.kind != Kind.LINK &&
                    it.target.substringBefore('/') == pkg
            }
        val folders = mine.mapNotNull { Store.byId(it.container) }.distinct()
        mine.forEach { letGo(Store.delete(it)) }
        folders.forEach { Store.tidyFolder(it) }
        Prefs.hidden.value
            .filter { it.startsWith("$pkg/") && it.endsWith("|$serial") }
            .takeIf { it.isNotEmpty() }
            ?.let { Prefs.hidden.value -= it.toSet() }
        home.sync()
    }

    // Widgets

    fun widgetView(i: Item): View {
        val info = if (i.widgetId != 0) widgets.getAppWidgetInfo(i.widgetId) else null
        if (info == null) return Placeholder(this, i) { setUp(i) }
        return try {
            host.createView(applicationContext, i.widgetId, info).apply { setPadding(0, 0, 0, 0) }
        } catch (e: Exception) {
            Log.error("showing a widget", e)

            Placeholder(this, i) { setUp(i) }
        }
    }

    /** Widget numbers Android still keeps for us though nothing on the home screen uses them. */
    private fun dropLostWidgets() {
        val used = Store.items.map { it.widgetId }.toSet()
        try {
            host.appWidgetIds.filter { it !in used }.forEach { host.deleteAppWidgetId(it) }
        } catch (_: Exception) {}
    }

    fun letGo(gone: List<Item>) {
        gone
            .filter { it.widgetId != 0 }
            .forEach {
                try {
                    host.deleteAppWidgetId(it.widgetId)
                } catch (_: Exception) {}
            }
        gone
            .filter { it.kind == Kind.SHORTCUT }
            .map { it.target to it.user }
            .distinct()
            .forEach { (p, u) -> Apps.pinShortcuts(p, u) }
    }

    fun provider(i: Item): AppWidgetProviderInfo? {
        val cn = ComponentName.unflattenFromString(i.target) ?: return null
        return try {
            widgets.getInstalledProvidersForProfile(Apps.userOf(i.user)).firstOrNull {
                it.provider == cn
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Gives a placed widget its number, asking the user first where Android needs that, then its
     * own setup screen. [then] comes once it can be shown.
     */
    fun setUp(i: Item, then: () -> Unit = {}) {
        val info =
            provider(i)
                ?: run {
                    say(words(R.string.its_app_isnt_on))
                    return
                }
        val id = host.allocateAppWidgetId()
        i.widgetId = id
        pending = i
        ready = then
        // Set the size before the first update, since some widgets never check again.
        val p = home.page(home.desk.current)
        val d = resources.displayMetrics.density
        val size =
            WidgetView.size(
                (i.w * p.cellW / d).toInt().coerceAtLeast(40),
                (i.h * p.cellH / d).toInt().coerceAtLeast(40),
            )
        if (widgets.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, size))
            configure(i, info)
        else
            @Suppress("DEPRECATION")
            try {
                startActivityForResult(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, size),
                    BIND,
                )
            } catch (e: Exception) {
                Log.error("adding a widget", e)

                widgetDone(false)
            }
    }

    /**
     * After an import: every widget that waits, one after the other. Stopping at one leaves the
     * rest waiting in their places.
     */
    private val queue = ArrayDeque<Item>()

    private fun waiting() =
        Store.items
            .filter { it.kind == Kind.WIDGET && it.widgetId == 0 && provider(it) != null }
            .sortedBy { pageOf(it) }

    private fun pageOf(i: Item) = (Store.byId(i.container) ?: i).screen

    fun offerWidgets() {
        val n = waiting().size
        if (n == 0 || isFinishing) return
        Ui(this).ask(
            counted(R.plurals.turn_on_widgets, n),
            words(R.string.android_asks_for_your),
            words(R.string.turn_on),
        ) {
            queue.clear()
            queue += waiting()
            next()
        }
    }

    private fun next() {
        val i = queue.removeFirstOrNull() ?: return
        if (Store.byId(i.id) !== i) {
            next()
            return
        }
        if (i.container != Item.POPUP) home.desk.goTo(pageOf(i))
        home.post { setUp(i) }
    }

    private fun configure(i: Item, info: AppWidgetProviderInfo) {
        val optional =
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure == null || optional) {
            widgetDone(true)
            return
        }
        try {
            host.startAppWidgetConfigureActivityForResult(this, i.widgetId, 0, CONFIGURE, null)
        } catch (e: Exception) {
            Log.error("setting up a widget", e)

            widgetDone(true)
        }
    }

    fun reconfigure(i: Item) =
        try {
            host.startAppWidgetConfigureActivityForResult(this, i.widgetId, 0, RECONFIGURE, null)
        } catch (_: Exception) {
            say(words(R.string.this_widget_has_no))
        }

    fun canReconfigure(i: Item) =
        i.widgetId != 0 &&
            widgets.getAppWidgetInfo(i.widgetId)?.let {
                it.configure != null &&
                    it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
            } == true

    private fun widgetDone(ok: Boolean) {
        val i = pending ?: return
        pending = null
        if (ok) {
            Store.save(i)
            home.renew(i)
            ready()
            next()
            return
        }
        queue.clear()
        host.deleteAppWidgetId(i.widgetId)
        i.widgetId = 0
        // Remove a new widget that was canceled. An imported one keeps its place to try again.
        if (i.id == 0L) home.sync() else Store.save(i)
    }

    @Deprecated("")
    override fun onActivityResult(q: Int, r: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(q, r, data)
        val ok = r == RESULT_OK
        when (q) {
            Auth.REQUEST -> Auth.result(ok)
            BIND -> {
                val i = pending
                if (ok && i != null)
                    widgets.getAppWidgetInfo(i.widgetId)?.let { configure(i, it) }
                        ?: widgetDone(false)
                else widgetDone(false)
            }
            CONFIGURE -> widgetDone(ok)
            Files.REQUEST -> files.result(data?.data?.takeIf { ok })
            FirstRun.IMPORT -> data?.data?.takeIf { ok }?.let { FirstRun(this).import(it) }
            FirstRun.RESTORE ->
                data
                    ?.data
                    ?.takeIf { ok }
                    ?.let { FirstRun(this).restore(it) { onboarding?.imported() } }
        }
    }

    /** "Add to home screen" from inside an app. */
    private fun pinRequest(i: Intent?): Boolean {
        val rq =
            i?.getParcelableExtra<LauncherApps.PinItemRequest>(LauncherApps.EXTRA_PIN_ITEM_REQUEST)
                ?.takeIf { it.isValid } ?: return false
        val s = rq.shortcutInfo
        val w = rq.getAppWidgetProviderInfo(this)
        val name = s?.shortLabel?.toString() ?: w?.loadLabel(packageManager) ?: return false
        Ui(this).ask(
            words(R.string.add_this, name),
            words(R.string.it_goes_in_the),
            words(R.string.add_it),
        ) {
            if (s != null) {
                if (!rq.accept()) return@ask
                val n =
                    Item(
                        kind = Kind.SHORTCUT,
                        target = s.`package`,
                        extra = s.id,
                        user =
                            getSystemService(UserManager::class.java)
                                .getSerialNumberForUser(s.userHandle),
                        title = name,
                    )
                Store.placeAnywhere(n)
                Store.save(n)
                Apps.pinShortcuts(n.target, n.user)
                home.sync()
                home.desk.goTo(n.screen)
            } else if (w != null) {
                val id = host.allocateAppWidgetId()
                if (
                    !rq.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) })
                ) {
                    host.deleteAppWidgetId(id)
                    return@ask
                }
                val (sw, sh) = home.widgetSize(w)
                val n =
                    Item(
                        kind = Kind.WIDGET,
                        target = w.provider.flattenToString(),
                        user =
                            getSystemService(UserManager::class.java)
                                .getSerialNumberForUser(w.profile),
                        w = sw,
                        h = sh,
                        widgetId = id,
                    )
                Store.placeAnywhere(n)
                Store.save(n)
                home.sync()
                home.desk.goTo(n.screen)
            }
        }
        return true
    }

    companion object {
        /** The one there is, for the previews in the settings. */
        val now
            get() = there?.get()

        private var there: java.lang.ref.WeakReference<HomeActivity>? = null
        var widgetsWait = false
        const val HOST = 1948
        const val BIND = 1
        const val CONFIGURE = 2
        const val RECONFIGURE = 3
    }
}

/**
 * Where a widget will be: one from an import before the user allowed it, or one whose app is away.
 */
class Placeholder(c: Context, private val i: Item, set: () -> Unit) : View(c) {
    private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val name = (c as HomeActivity).provider(i)?.loadLabel(c.packageManager)

    init {
        isClickable = true
        setOnClickListener { set() }
        contentDescription =
            name?.let { words(R.string.set_up, it) } ?: words(R.string.set_up_this_widget)
    }

    override fun onDraw(c: android.graphics.Canvas) {
        pen.color = 0x59101316
        pen.style = android.graphics.Paint.Style.FILL
        c.drawRoundRect(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            Prefs.widgetRound.value.dp.toFloat(),
            Prefs.widgetRound.value.dp.toFloat(),
            pen,
        )
        pen.typeface = Type.of(context, 500)
        pen.color = 0xFFFFFFFF.toInt()
        pen.textSize = 14f.dp
        pen.textAlign = android.graphics.Paint.Align.CENTER
        val lines =
            if (name != null) listOf(name, words(R.string.tap_to_set_up))
            else listOf(words(R.string.widgets_app), words(R.string.isnt_here))
        lines.forEachIndexed { n, s ->
            val t =
                android.text.TextUtils.ellipsize(
                        s,
                        android.text.TextPaint(pen),
                        width - 8f.dp,
                        android.text.TextUtils.TruncateAt.END,
                    )
                    .toString()
            c.drawText(t, width / 2f, height / 2f + (n * 18 - 4).dp, pen)
            pen.color = 0xCCFFFFFF.toInt()
            pen.textSize = 12f.dp
        }
    }
}
