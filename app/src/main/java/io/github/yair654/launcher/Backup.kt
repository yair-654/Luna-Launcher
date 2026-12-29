package io.github.yair654.launcher

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONObject

/** The launcher's own backup format: a JSON file with all settings and items. */
object Backup {
    /** What belongs to this phone alone. */
    private val skip =
        setOf(
            "first_run",
            "open_counts",
            "last_opens",
            "auto_backup_folder",
            "auto_backup_last",
            "auto_backup_failed",
        )

    /** What a backup without hidden apps doesn't tell. */
    private val secret = setOf("hidden_apps", "hidden_code")

    /**
     * Everything as it is now. Without [hidden], nothing in it says which apps are hidden: they are
     * missing from folders, tabs and gestures too.
     */
    fun take(hidden: Boolean = true): JSONObject {
        val keys = if (hidden) emptySet() else Prefs.hidden.value
        val from = keys.map { it.substringBefore('/') to it.substringAfterLast('|') }.toSet()
        fun names(action: String) =
            action.startsWith("app:") && action.drop(4) in keys ||
                action.startsWith("short:") &&
                    action.drop(6).split("|").let { it[0] to it.getOrNull(1) } in from
        fun shows(i: Item) =
            when (i.kind) {
                Kind.APP -> i.appKey !in keys
                Kind.SHORTCUT,
                Kind.WIDGET -> (i.target.substringBefore('/') to "${i.user}") !in from
                else -> true
            }

        val s = JSONObject()
        Prefs.all.values
            .filter {
                it.key !in skip && Prefs.sp.contains(it.key) && (hidden || it.key !in secret)
            }
            .forEach { p ->
                @Suppress("UNCHECKED_CAST") val text = (p as Pref<Any>).text(p.value)
                s.put(
                    p.key,
                    when {
                        keys.isEmpty() -> text
                        names(text) -> ""
                        p === Prefs.appEdits ->
                            JSONObject(text).also { e -> keys.forEach { e.remove(it) } }.toString()
                        p === Prefs.tabs -> Tab.without(keys)
                        else -> text
                    },
                )
            }
        val left = Store.items.filter { shows(it) }
        val l = JSONArray()
        for (i in left) {
            // A folder of hidden apps alone, or a stack of their widgets, isn't there either.
            if (i.holds && Store.inside(i).let { it.isNotEmpty() && it.none { k -> shows(k) } })
                continue
            l.put(
                JSONObject()
                    .put("id", i.id)
                    .put("kind", i.kind.name)
                    .put("container", i.container)
                    .put("screen", i.screen)
                    .put("x", i.x)
                    .put("y", i.y)
                    .put("w", i.w)
                    .put("h", i.h)
                    .put("target", i.target)
                    .put("user", i.user)
                    .put("extra", i.extra)
                    .put("title", i.title)
                    .put("rank", i.rank)
                    .put("up", i.swipeUp.takeIf { !names(it) }.orEmpty())
                    .put("down", i.swipeDown.takeIf { !names(it) }.orEmpty())
                    .put("flags", i.flags)
                    .put("icon", i.icon?.let { Base64.encodeToString(it, Base64.NO_WRAP) })
            )
        }
        return JSONObject()
            .put("launcher", 1)
            .put("without_hidden", !hidden)
            .put("settings", s)
            .put("items", l)
    }

    fun write(o: OutputStream, all: JSONObject = take()) =
        o.use { it.write(all.toString(1).toByteArray()) }

    /**
     * Parses everything before changing anything. Widgets have to be allowed again, so they come
     * back as placeholders.
     */
    fun read(i: InputStream) = put(open(i))

    fun open(i: InputStream): JSONObject {
        val j =
            try {
                JSONObject(i.use { text(it) })
            } catch (e: StackOverflowError) {
                throw IllegalArgumentException("not a backup", e)
            }
        require(j.optInt("launcher") >= 1) { "not a backup" }
        return j
    }

    fun leavesOutHidden(j: JSONObject) = j.optBoolean("without_hidden")

    fun put(j: JSONObject) {
        val s = j.getJSONObject("settings")
        val l = j.getJSONArray("items")
        val items =
            (0 until l.length())
                .map { l.getJSONObject(it) }
                .mapNotNull { o ->
                    val k =
                        Kind.entries.firstOrNull { it.name == o.getString("kind") }
                            ?: return@mapNotNull null
                    Item(
                        o.getLong("id"),
                        k,
                        o.getLong("container"),
                        o.getInt("screen"),
                        o.getInt("x"),
                        o.getInt("y"),
                        o.getInt("w").coerceAtLeast(1),
                        o.getInt("h").coerceAtLeast(1),
                        o.optString("target"),
                        o.optLong("user"),
                        o.optString("extra"),
                        if (o.isNull("title")) null else o.getString("title"),
                        if (o.isNull("icon")) null
                        else Base64.decode(o.getString("icon"), Base64.NO_WRAP),
                        0,
                        o.optInt("rank"),
                        o.optString("up"),
                        o.optString("down"),
                        o.optInt("flags"),
                    )
                }
        require(items.map { it.id }.toSet().size == items.size) { "damaged" }
        Prefs.all.values
            .filter { it.key !in skip && !(leavesOutHidden(j) && it.key in secret) }
            .forEach { p -> if (s.has(p.key)) p.setText(s.getString(p.key)) else p.reset() }
        Prefs.firstRun.value = false
        Store.replaceAll(items)
        Store.items.filter { it.kind == Kind.STACK }.forEach { Store.tidyFolder(it) }
        Store.refit()
    }

    /** The user can pick any file, so don't load something huge into memory. */
    private fun text(i: InputStream): String {
        val o = ByteArrayOutputStream()
        val b = ByteArray(65536)
        while (true) {
            val n = i.read(b)
            if (n < 0) return o.toByteArray().decodeToString()
            require(o.size() + n <= MOST) { "too big" }
            o.write(b, 0, n)
        }
    }

    private const val MOST = 30_000_000
}
