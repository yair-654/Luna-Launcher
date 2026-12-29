package io.github.yair654.launcher

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors

enum class Kind {
    APP,
    SHORTCUT,
    LINK,
    FOLDER,
    WIDGET,
    /** Widgets in one place, one of them showing. They are in it like apps in a folder. */
    STACK,
}

/**
 * One thing on the home screen, in the dock or in a folder. Places and sizes are in half cells
 * (Grid.kt).
 */
class Item(
    var id: Long = 0,
    val kind: Kind,
    var container: Long = DESK,
    var screen: Int = 0,
    var x: Int = 0,
    var y: Int = 0,
    var w: Int = 2,
    var h: Int = 2,
    /** An app: "package/class". A shortcut: its package. A widget: its provider. */
    var target: String = "",
    var user: Long = 0,
    /** A shortcut's id, a link's intent as text, or which widget of a stack shows. */
    var extra: String = "",
    /** The user's own name for it, or null for the app's. */
    var title: String? = null,
    var icon: ByteArray? = null,
    var widgetId: Int = 0,
    var rank: Int = 0,
    var swipeUp: String = "",
    var swipeDown: String = "",
    var flags: Int = 0,
) {
    val box
        get() = Box(id, x, y, w, h)

    val isFolder
        get() = kind == Kind.FOLDER

    /** Takes its place like a widget: a frame to resize it, and no name. */
    val isWidget
        get() = kind == Kind.WIDGET || kind == Kind.STACK

    val holds
        get() = kind == Kind.FOLDER || kind == Kind.STACK

    /** Looks like its first app and opens it on a tap; a swipe up opens the folder. */
    var cover by Flag(1)
    /** Needs the phone's lock before it opens. */
    var locked by Flag(2)
    /** A cover folder that shows it is one, with a small mark. */
    var marked by Flag(4)
    /** A widget without the space around it. */
    var tight by Flag(8)
    val appKey
        get() = "$target|$user"

    fun copy() =
        Item(
            id,
            kind,
            container,
            screen,
            x,
            y,
            w,
            h,
            target,
            user,
            extra,
            title,
            icon,
            widgetId,
            rank,
            swipeUp,
            swipeDown,
            flags,
        )

    private class Flag(val bit: Int) {
        operator fun getValue(i: Item, p: kotlin.reflect.KProperty<*>) = i.flags and bit != 0

        operator fun setValue(i: Item, p: kotlin.reflect.KProperty<*>, on: Boolean) {
            i.flags = if (on) i.flags or bit else i.flags and bit.inv()
        }
    }

    companion object {
        const val DESK = -100L
        const val DOCK = -101L
        /** Folders that live in the app drawer. */
        const val DRAWER = -102L
        /** Widgets that aren't on a page: a swipe or a gesture opens them. */
        const val POPUP = -103L
    }
}

/**
 * All items on the home screen, dock and folders. The in-memory list is only used on the main
 * thread, and changes are written to the database in the background, in order.
 */
object Store {
    val items = ArrayList<Item>()
    private lateinit var db: SQLiteDatabase
    private val writer = Executors.newSingleThreadExecutor()
    private var nextId = 1L

    private class Helper(c: Context) : SQLiteOpenHelper(c, "home.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) =
            db.execSQL(
                "CREATE TABLE items (id INTEGER PRIMARY KEY, kind TEXT, container INTEGER, screen INTEGER, x INTEGER, y INTEGER, w INTEGER, h INTEGER, " +
                    "target TEXT, user INTEGER, extra TEXT, title TEXT, icon BLOB, widgetId INTEGER, rank INTEGER, swipeUp TEXT, swipeDown TEXT, flags INTEGER)"
            )

        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}
    }

    fun open(c: Context) {
        db = Helper(c).writableDatabase
        items.clear()
        db.rawQuery("SELECT * FROM items ORDER BY id", null).use { q ->
            fun s(n: String) = q.getString(q.getColumnIndexOrThrow(n))
            fun i(n: String) = q.getInt(q.getColumnIndexOrThrow(n))
            fun l(n: String) = q.getLong(q.getColumnIndexOrThrow(n))
            while (q.moveToNext()) {
                val kind = Kind.entries.firstOrNull { it.name == s("kind") } ?: continue
                items +=
                    Item(
                        l("id"),
                        kind,
                        l("container"),
                        i("screen"),
                        i("x"),
                        i("y"),
                        i("w"),
                        i("h"),
                        s("target") ?: "",
                        l("user"),
                        s("extra") ?: "",
                        s("title"),
                        q.getBlob(q.getColumnIndexOrThrow("icon")),
                        i("widgetId"),
                        i("rank"),
                        s("swipeUp") ?: "",
                        s("swipeDown") ?: "",
                        i("flags"),
                    )
            }
        }
        nextId = (items.maxOfOrNull { it.id } ?: 0) + 1
    }

    private fun values(i: Item) =
        ContentValues().apply {
            put("id", i.id)
            put("kind", i.kind.name)
            put("container", i.container)
            put("screen", i.screen)
            put("x", i.x)
            put("y", i.y)
            put("w", i.w)
            put("h", i.h)
            put("target", i.target)
            put("user", i.user)
            put("extra", i.extra)
            put("title", i.title)
            put("icon", i.icon)
            put("widgetId", i.widgetId)
            put("rank", i.rank)
            put("swipeUp", i.swipeUp)
            put("swipeDown", i.swipeDown)
            put("flags", i.flags)
        }

    fun save(vararg changed: Item) {
        for (i in changed) {
            if (i.id == 0L) i.id = nextId++
            if (items.none { it === i }) items += i
        }
        val rows = changed.map { values(it) }
        write {
            rows.forEach {
                db.insertWithOnConflict("items", null, it, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    /**
     * Takes something out, and what is in it when it is a folder. Answers all that went, so its
     * widgets can be let go.
     */
    fun delete(i: Item): List<Item> {
        val gone = listOf(i) + if (i.holds) inside(i) else emptyList()
        items.removeAll(gone.toSet())
        val ids = gone.map { it.id }
        write { ids.forEach { db.delete("items", "id = ?", arrayOf(it.toString())) } }
        return gone
    }

    /** Replaces the layout in one transaction. */
    fun replaceAll(new: List<Item>) {
        items.clear()
        items += new
        nextId = (new.maxOfOrNull { it.id } ?: 0) + 1
        val rows = new.map { values(it) }
        write {
            db.delete("items", null, null)
            rows.forEach { db.insertOrThrow("items", null, it) }
        }
    }

    private fun write(job: () -> Unit) =
        writer.execute {
            db.beginTransaction()
            try {
                job()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

    fun flush() {
        writer.submit {}.get()
    }

    fun on(container: Long, screen: Int) =
        items.filter { it.container == container && it.screen == screen }

    fun inside(folder: Item) =
        items.filter { it.container == folder.id }.sortedWith(compareBy({ it.rank }, { it.id }))

    /**
     * What shows of a folder. In the drawer a hidden app stays hidden inside a folder too; on the
     * home screen it was put there on purpose.
     */
    fun seen(folder: Item) =
        inside(folder).let { l ->
            if (folder.container == Item.DRAWER) l.filter { !Apps.isHidden(it.appKey) } else l
        }

    fun byId(id: Long) = items.firstOrNull { it.id == id }

    /**
     * Puts something in the first free place from a page on, adding a page at the end when all are
     * full.
     */
    fun placeAnywhere(i: Item, from: Int = 0) {
        val cols = Prefs.deskCols.value
        val rows = Prefs.deskRows.value
        i.container = Item.DESK
        i.w = i.w.coerceAtMost(cols * 2)
        i.h = i.h.coerceAtMost(rows * 2)
        val count = Prefs.pages.value
        val away = PagesByTime.now
        for (page in from..count) {
            if (page in away) continue
            if (page == count && count >= Prefs.pages.max) break
            val b =
                Grid.first(
                    on(Item.DESK, page).filter { it !== i }.map { it.box },
                    i.id,
                    i.w,
                    i.h,
                    cols,
                    rows,
                ) ?: continue
            i.screen = page
            i.x = b.x
            i.y = b.y
            if (page == count) Prefs.pages.value = count + 1
            return
        }
        i.screen = count - 1
        i.x = 0
        i.y = 0 // Thirty full pages: it goes on top, and is never lost.
    }

    /**
     * After the grid's size changed: whatever no longer fits moves to free places, on its own page
     * when there is room.
     */
    fun refit() {
        val cols = Prefs.deskCols.value
        val rows = Prefs.deskRows.value
        for (page in 0 until Prefs.pages.value) {
            val here = on(Item.DESK, page)
            val out =
                Grid.misfits(here.map { it.box }, cols, rows, Prefs.overlap.value).mapNotNull { b ->
                    here.firstOrNull { it.id == b.id }
                }
            out.forEach { it.screen = -1 }
            for (i in out) {
                i.w = i.w.coerceAtMost(cols * 2)
                i.h = i.h.coerceAtMost(rows * 2)
                val b =
                    Grid.nearest(
                        on(Item.DESK, page).map { it.box },
                        i.id,
                        i.x.coerceIn(0, cols * 2 - i.w),
                        i.y.coerceIn(0, rows * 2 - i.h),
                        i.w,
                        i.h,
                        cols,
                        rows,
                        1,
                    )
                if (b != null) {
                    i.screen = page
                    i.x = b.x
                    i.y = b.y
                } else placeAnywhere(i, page)
            }
            if (out.isNotEmpty()) save(*out.toTypedArray())
        }
        val dc = Prefs.dockCols.value
        for (i in
            items.filter {
                it.container == Item.DOCK &&
                    (it.x + it.w > dc * 2 || it.screen >= Prefs.dockPages.value)
            }) {
            val spot =
                (0 until Prefs.dockPages.value).firstNotNullOfOrNull { p ->
                    Grid.first(
                            on(Item.DOCK, p).filter { it !== i }.map { it.box },
                            i.id,
                            2,
                            2,
                            dc,
                            1,
                        )
                        ?.let { p to it }
                }
            if (spot != null) {
                i.screen = spot.first
                i.x = spot.second.x
                i.y = 0
            } else placeAnywhere(i)
            save(i)
        }
    }

    /** Widgets for a swipe that was changed or taken away since. */
    fun loosePopups(): List<Item> {
        val used =
            items.flatMap { listOf(it.swipeUp, it.swipeDown) }.toSet() +
                Prefs.gestures.map { it.first.value }
        return items.filter { it.container == Item.POPUP && "widget:${it.id}" !in used }
    }

    /** A folder or stack left with one thing becomes that thing; an empty one goes. */
    fun tidyFolder(f: Item) {
        if (items.none { it === f }) return
        val left = inside(f)
        if (left.size > 1 || f.container == Item.DRAWER && left.isNotEmpty()) return
        left.firstOrNull()?.let {
            it.container = f.container
            it.screen = f.screen
            it.x = f.x
            it.y = f.y
            it.w = f.w
            it.h = f.h
            it.rank = f.rank
            save(it)
        }
        delete(f)
    }
}
