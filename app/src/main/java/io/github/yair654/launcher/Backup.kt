package io.github.yair654.launcher

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONObject

/** The launcher's own backup format: a JSON file with all settings and items. */
object Backup {
    private val skip = setOf("first_run", "open_counts", "last_opens")

    fun write(o: OutputStream) {
        val s = JSONObject()
        Prefs.all.values
            .filter { it.key !in skip && Prefs.sp.contains(it.key) }
            .forEach { p ->
                @Suppress("UNCHECKED_CAST") s.put(p.key, (p as Pref<Any>).text(p.value))
            }
        val l = JSONArray()
        for (i in Store.items) l.put(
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
                .put("up", i.swipeUp)
                .put("down", i.swipeDown)
                .put("flags", i.flags)
                .put("icon", i.icon?.let { Base64.encodeToString(it, Base64.NO_WRAP) })
        )
        o.use {
            it.write(
                JSONObject()
                    .put("launcher", 1)
                    .put("settings", s)
                    .put("items", l)
                    .toString(1)
                    .toByteArray()
            )
        }
    }

    /** Saved automatically before an import or a restore, so it can be undone. */
    private fun before(c: android.content.Context) = java.io.File(c.filesDir, "before.json")

    fun keep(c: android.content.Context) {
        if (Store.items.isNotEmpty())
            try {
                write(before(c).outputStream())
            } catch (e: Exception) {
                Log.error("keeping a copy before a restore", e)
            }
    }

    fun kept(c: android.content.Context) = before(c).takeIf { it.exists() }?.lastModified()

    fun goBack(c: android.content.Context) {
        val b = before(c).readBytes()
        keep(c)
        read(b.inputStream())
    }

    /**
     * Parses everything before changing anything. Widgets have to be allowed again, so they come
     * back as placeholders.
     */
    fun read(i: InputStream) {
        val j =
            try {
                JSONObject(i.use { text(it) })
            } catch (e: StackOverflowError) {
                throw IllegalArgumentException("not a backup", e)
            }
        require(j.optInt("launcher") >= 1) { "not a backup" }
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
            .filter { it.key !in skip }
            .forEach { p -> if (s.has(p.key)) p.setText(s.getString(p.key)) else p.reset() }
        Prefs.firstRun.value = false
        Store.replaceAll(items)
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
