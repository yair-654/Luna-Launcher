package io.github.yair654.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import java.text.Collator
import org.json.JSONObject

class AppInfo(
    val cn: ComponentName,
    val user: UserHandle,
    val serial: Long,
    val name: String,
    val installed: Long,
    val info: LauncherActivityInfo?,
) {
    val key = "${cn.packageName}/${cn.className}|$serial"
    val label
        get() = Apps.edit(key)?.optString("label")?.takeIf { it.isNotEmpty() } ?: name

    val secret
        get() = Apps.isPrivate(user)

    val work
        get() = serial != Apps.mySerial && !secret

    val self
        get() = cn.packageName == Apps.myPackage

    val updated by lazy {
        try {
            Apps.updateTime(cn.packageName)
        } catch (_: Exception) {
            installed
        }
    }
}

/** The apps on the phone, kept up to date. The list is only ever changed on the main thread. */
object Apps {
    var all: List<AppInfo> = emptyList()
        private set

    var ready = false
        private set

    private var byKey = HashMap<String, AppInfo>()
    private val listeners = LinkedHashSet<() -> Unit>()
    lateinit var launcher: LauncherApps
    private lateinit var users: UserManager
    var mySerial = 0L
        private set

    lateinit var myPackage: String
        private set

    private val main = Handler(Looper.getMainLooper())
    private val back by lazy { Handler(HandlerThread("apps").apply { start() }.looper) }
    private lateinit var context: Context
    /** Told of a new app, for "add new apps to the home screen", and of one the user removed. */
    var onAdded: ((AppInfo) -> Unit)? = null
    var onRemoved: ((pkg: String, serial: Long) -> Unit)? = null

    fun init(c: Context) {
        context = c
        myPackage = c.packageName
        launcher = c.getSystemService(LauncherApps::class.java)
        users = c.getSystemService(UserManager::class.java)
        mySerial = users.getSerialNumberForUser(Process.myUserHandle())
        launcher.registerCallback(
            object : LauncherApps.Callback() {
                override fun onPackageAdded(p: String, u: UserHandle) = reload { fresh ->
                    fresh
                        .filter { it.cn.packageName == p && it.user == u }
                        .forEach { onAdded?.invoke(it) }
                }

                override fun onPackageChanged(p: String, u: UserHandle) {
                    Icons.forget(p)
                    Search.forget(p)
                    reload()
                }

                override fun onPackageRemoved(p: String, u: UserHandle) {
                    // Updates also send a remove, so only drop icons of apps that are really gone.
                    val gone =
                        try {
                            launcher.getApplicationInfo(p, 0, u) == null
                        } catch (_: Exception) {
                            true
                        }
                    Icons.forget(p)
                    Search.forget(p)
                    reload {
                        if (gone && all.none { it.cn.packageName == p && it.user == u })
                            onRemoved?.invoke(p, users.getSerialNumberForUser(u))
                    }
                }

                override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) =
                    reload()

                override fun onPackagesUnavailable(
                    p: Array<out String>,
                    u: UserHandle,
                    r: Boolean,
                ) = reload()

                override fun onPackagesSuspended(p: Array<out String>, u: UserHandle) = reload()

                override fun onPackagesUnsuspended(p: Array<out String>, u: UserHandle) = reload()
            },
            main,
        )
        // A profile (work, or Android 15's private space) was locked, unlocked, made or removed.
        c.registerReceiver(
            object : android.content.BroadcastReceiver() {
                override fun onReceive(x: Context, i: android.content.Intent) {
                    // App names change with the language.
                    if (i.action == android.content.Intent.ACTION_LOCALE_CHANGED) Search.forget()
                    reload()
                }
            },
            android.content.IntentFilter().apply {
                for (a in
                    listOf(
                        "android.intent.action.PROFILE_AVAILABLE",
                        "android.intent.action.PROFILE_UNAVAILABLE",
                        "android.intent.action.PROFILE_ACCESSIBLE",
                        "android.intent.action.PROFILE_INACCESSIBLE",
                        "android.intent.action.PROFILE_ADDED",
                        "android.intent.action.PROFILE_REMOVED",
                        android.content.Intent.ACTION_MANAGED_PROFILE_AVAILABLE,
                        android.content.Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE,
                        android.content.Intent.ACTION_MANAGED_PROFILE_ADDED,
                        android.content.Intent.ACTION_MANAGED_PROFILE_REMOVED,
                        android.content.Intent.ACTION_LOCALE_CHANGED,
                    )) addAction(a)
            },
        )
        reload()
    }

    // Android 15's private space: a profile of its own, that only the home app may see, and only
    // while it says so.
    private val kinds = java.util.concurrent.ConcurrentHashMap<UserHandle, Boolean>()

    fun isPrivate(u: UserHandle): Boolean =
        if (android.os.Build.VERSION.SDK_INT < 35 || u == Process.myUserHandle()) false
        else
            kinds[u]
                ?: try {
                    (launcher.getLauncherUserInfo(u)?.userType ==
                            UserManager.USER_TYPE_PROFILE_PRIVATE)
                        .also { kinds[u] = it }
                } catch (_: Exception) {
                    false
                }

    /** The private space, when there is one and Android shows it to us. */
    val space: UserHandle?
        get() =
            if (android.os.Build.VERSION.SDK_INT < 35) null
            else
                try {
                    launcher.profiles.firstOrNull { isPrivate(it) }
                } catch (_: Exception) {
                    null
                }

    fun spaceLocked(u: UserHandle) =
        try {
            users.isQuietModeEnabled(u)
        } catch (_: Exception) {
            true
        }

    /** Android asks for the lock itself before it opens. False when it doesn't let us ask. */
    fun lockSpace(u: UserHandle, on: Boolean): Boolean =
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) users.requestQuietModeEnabled(on, u)
            true
        } catch (_: Exception) {
            false
        }

    /**
     * Whether an app of this key is on the phone at all, also when it is switched off for now. Apps
     * of a profile that can't be looked into count as there.
     */
    fun installed(key: String): Boolean {
        if (byKey[key] != null || key.substringAfter('|').toLongOrNull() != mySerial) return true
        return try {
            context.packageManager.getApplicationInfo(
                key.substringBefore('/'),
                android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES,
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    private var spaceWas: Pair<UserHandle?, Boolean>? = null

    /**
     * Android doesn't always report that the private space was locked or unlocked while we were
     * away.
     */
    fun recheck() {
        if (android.os.Build.VERSION.SDK_INT >= 35)
            back.post {
                val s = space
                val now = s to (s == null || spaceLocked(s))
                if (now != spaceWas) {
                    val first = spaceWas == null
                    spaceWas = now
                    if (!first) reload()
                }
            }
    }

    @Suppress("DEPRECATION")
    fun updateTime(pkg: String) = context.packageManager.getPackageInfo(pkg, 0).lastUpdateTime

    private fun query(): List<AppInfo> =
        launcher.profiles
            .flatMap { u ->
                // Don't list anything from a locked private space, not even names.
                if (isPrivate(u) && spaceLocked(u)) return@flatMap emptyList()
                val serial = users.getSerialNumberForUser(u)
                // A locked or disappearing profile shouldn't break the rest of the list.
                try {
                        launcher.getActivityList(null, u)
                    } catch (_: SecurityException) {
                        emptyList()
                    }
                    .map {
                        AppInfo(
                            it.componentName,
                            u,
                            serial,
                            it.label.toString().trim().ifEmpty { it.componentName.packageName },
                            it.firstInstallTime,
                            it,
                        )
                    }
            }
            .distinctBy { it.key }

    fun reload(then: ((List<AppInfo>) -> Unit)? = null) {
        back.post {
            val l = query()
            main.post {
                set(l)
                then?.invoke(l)
            }
            Search.learn(context, l)
            Abilities.learn(context)
        }
    }

    /** Also used by tests, with apps of their own. */
    fun set(l: List<AppInfo>) {
        val order = Collator.getInstance().apply { strength = Collator.SECONDARY }
        all =
            l.sortedWith { a, b ->
                order.compare(a.label, b.label).takeIf { it != 0 } ?: a.key.compareTo(b.key)
            }
        byKey = HashMap(all.associateBy { it.key })
        ready = true
        changed()
    }

    fun listen(l: () -> Unit) {
        listeners += l
    }

    fun unlisten(l: () -> Unit) {
        listeners -= l
    }

    fun changed() = listeners.toList().forEach { it() }

    fun find(key: String): AppInfo? = byKey[key]

    /**
     * The app a home screen icon is for. An app that renamed its start screen in an update is still
     * found, by its package.
     */
    fun of(i: Item): AppInfo? =
        byKey[i.appKey]
            ?: all.filter {
                    it.serial == i.user && it.cn.packageName == i.target.substringBefore('/')
                }
                .singleOrNull()

    fun userOf(serial: Long): UserHandle =
        users.getUserForSerialNumber(serial) ?: Process.myUserHandle()

    fun paused(a: AppInfo) = users.isQuietModeEnabled(a.user)

    /**
     * Apps that may be shown. The drawer, search, suggestions and pickers all use this and not
     * [all].
     */
    val visible: List<AppInfo>
        get() {
            val h = Prefs.hidden.value
            return all.filter { it.key !in h && !it.secret }
        }

    /** The private space's own apps, while it is open. They show in its tab and nowhere else. */
    val inSpace: List<AppInfo>
        get() {
            val h = Prefs.hidden.value
            return all.filter { it.secret && it.key !in h }
        }

    fun isHidden(key: String) = key in Prefs.hidden.value

    fun hide(key: String, on: Boolean) {
        Prefs.hidden.value = Prefs.hidden.value.let { if (on) it + key else it - key }
        changed()
    }

    // The user's own names and icons for apps, wherever they show.
    private var edits: JSONObject? = null

    fun edit(key: String): JSONObject? =
        (edits ?: JSONObject(Prefs.appEdits.value).also { edits = it }).optJSONObject(key)

    fun setEdit(key: String, label: String?, icon: String?) {
        val all = JSONObject(Prefs.appEdits.value)
        val e = JSONObject()
        if (!label.isNullOrBlank()) e.put("label", label.trim())
        if (!icon.isNullOrEmpty()) e.put("icon", icon)
        if (e.length() == 0) all.remove(key) else all.put(key, e)
        Prefs.appEdits.value = all.toString()
        edits = null
        Icons.forgetKey(key)
        set(this.all)
    }

    fun dropCaches() {
        edits = null
        counts = null
        lasts = null
    }

    // How often each app was opened, for sorting only.
    private var counts: JSONObject? = null

    private fun counts() = counts ?: JSONObject(Prefs.opens.value).also { counts = it }

    private var lasts: JSONObject? = null

    private fun lasts() = lasts ?: JSONObject(Prefs.lastOpens.value).also { lasts = it }

    /** Hidden and private apps aren't counted. */
    fun opened(a: AppInfo) {
        if (isHidden(a.key) || a.secret || a.self) return
        val c = counts()
        c.put(a.key, c.optInt(a.key) + 1)
        Prefs.opens.value = c.toString()
        val l = lasts()
        l.put(a.key, System.currentTimeMillis())
        if (l.length() > 40)
            l.keys().asSequence().minByOrNull { k -> l.optLong(k) }?.let { l.remove(it) }
        Prefs.lastOpens.value = l.toString()
    }

    fun recent(n: Int): List<AppInfo> {
        val l = lasts()
        return visible.filter { l.has(it.key) }.sortedByDescending { l.optLong(it.key) }.take(n)
    }

    /** New on the phone, or updated, in the last two weeks. */
    fun fresh(n: Int): List<AppInfo> {
        val since = System.currentTimeMillis() - 14 * 86_400_000L
        return visible
            .filter { !it.self && it.updated > since }
            .sortedByDescending { it.updated }
            .take(n)
    }

    fun openCount(key: String) = counts().optInt(key)

    fun frequent(n: Int) =
        visible.filter { openCount(it.key) > 0 }.sortedByDescending { openCount(it.key) }.take(n)

    fun canShortcut() =
        try {
            launcher.hasShortcutHostPermission()
        } catch (_: Exception) {
            false
        }

    fun shortcuts(a: AppInfo): List<ShortcutInfo> {
        if (!canShortcut()) return emptyList()
        val q =
            LauncherApps.ShortcutQuery()
                .setPackage(a.cn.packageName)
                .setActivity(a.cn)
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                )
        return try {
            launcher
                .getShortcuts(q, a.user)
                .orEmpty()
                .filter { it.isEnabled }
                .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank }))
        } catch (_: Exception) {
            emptyList()
        }
    }

    // Cached while typing.
    private var inside: List<ShortcutInfo> = emptyList()
    private var insideAt = 0L

    private fun insides(users: List<UserHandle>): List<ShortcutInfo> {
        val now = SystemClock.uptimeMillis()
        if (insideAt == 0L || now - insideAt > 10_000) {
            insideAt = now
            val all =
                LauncherApps.ShortcutQuery()
                    .setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                    )
            inside =
                users.flatMap { u ->
                    try {
                        launcher.getShortcuts(all, u).orEmpty()
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
        }
        return inside
    }

    /**
     * Shortcuts inside apps whose name fits, like a chat or a playlist. Never of hidden or private
     * apps.
     */
    fun findShortcuts(q: String): List<ShortcutInfo> {
        if (Search.plain(q).length < 2 || !canShortcut()) return emptyList()
        val shown = visible.map { it.cn.packageName to it.user }.toSet()
        return insides(shown.map { it.second }.distinct())
            .filter { it.isEnabled && (it.`package` to it.userHandle) in shown }
            .map { s ->
                s to
                    maxOf(
                        Search.score(s.shortLabel?.toString().orEmpty(), q),
                        Search.score(s.longLabel?.toString().orEmpty(), q),
                    )
            }
            .filter { it.second >= 50 }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { it.`package` to it.shortLabel?.toString() }
            .take(5)
    }

    fun shortcut(pkg: String, id: String, serial: Long): ShortcutInfo? {
        if (!canShortcut()) return null
        val q =
            LauncherApps.ShortcutQuery()
                .setPackage(pkg)
                .setShortcutIds(listOf(id))
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                )
        return try {
            launcher.getShortcuts(q, userOf(serial))?.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Android drops shortcuts that no launcher pins, so pin ours again whenever one is added or
     * removed.
     */
    fun pinShortcuts(pkg: String, serial: Long) {
        if (!canShortcut()) return
        val ids =
            Store.items
                .filter { it.kind == Kind.SHORTCUT && it.target == pkg && it.user == serial }
                .map { it.extra }
                .distinct()
        try {
            launcher.pinShortcuts(pkg, ids, userOf(serial))
        } catch (_: Exception) {}
    }
}
