package io.github.yair654.launcher

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt
import org.w3c.dom.Element

/**
 * Reads a Nova backup, a zip with the layout (nova.db) and settings (nova.xml). The format isn't
 * documented. Part of this comes from the notes of the open source Vulcan launcher (MIT). Anything
 * unknown is reported and skipped, and nothing changes until everything was read.
 */
class NovaImport(private val c: Context) {
    class Result(
        val items: List<Item>,
        val settings: List<Pair<Pref<*>, String>>,
        val hidden: Set<String>,
        val pages: Int,
        val notes: List<String>,
        val unknown: List<String>,
        val tabs: List<Tab> = emptyList(),
        val edits: Map<String, Pair<String, String>> = emptyMap(),
    ) {
        val apps = items.count { it.kind == Kind.APP }
        val folders = items.count { it.isFolder }
        val widgets = items.count { it.kind == Kind.WIDGET }
        val shortcuts = items.count { it.kind == Kind.SHORTCUT || it.kind == Kind.LINK }
    }

    private val settings = LinkedHashMap<Pref<*>, String>()
    private val notes = ArrayList<String>()
    private val used = HashSet<String>()

    fun read(input: InputStream): Result {
        val dir =
            File(c.cacheDir, "import").apply {
                deleteRecursively()
                mkdirs()
            }
        try {
            var size = 0L
            ZipInputStream(input).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = e.name.substringAfterLast('/')
                    // Extract only these two, under fixed names.
                    if (name != "nova.db" && name != "nova.xml") continue
                    File(dir, name).outputStream().use { o ->
                        val b = ByteArray(65536)
                        while (true) {
                            val n = z.read(b)
                            if (n < 0) break
                            size += n
                            require(size < 200_000_000) { "too big" }
                            o.write(b, 0, n)
                        }
                    }
                }
            }
            val db = File(dir, "nova.db")
            val xml = File(dir, "nova.xml")
            require(db.exists()) { "not a Nova backup" }
            val prefs = if (xml.exists()) xml(xml) else emptyMap()
            val sets = if (xml.exists()) sets(xml) else emptyMap()
            return SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use {
                layout(it, prefs, sets)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun root(f: File) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement

    private fun children(e: Element) =
        (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }

    private fun xml(f: File): Map<String, String> =
        children(root(f))
            .filter { it.tagName != "set" }
            .associate {
                it.getAttribute("name") to
                    (if (it.tagName == "string") it.textContent else it.getAttribute("value"))
            }

    private fun sets(f: File): Map<String, List<String>> =
        children(root(f))
            .filter { it.tagName == "set" }
            .associate { it.getAttribute("name") to children(it).map { s -> s.textContent } }

    private fun Cursor.s(n: String) =
        getColumnIndex(n).let { if (it < 0 || isNull(it)) null else getString(it) }

    private fun Cursor.d(n: String) =
        getColumnIndex(n).let { if (it < 0 || isNull(it)) 0.0 else getDouble(it) }

    private fun Cursor.l(n: String) =
        getColumnIndex(n).let { if (it < 0 || isNull(it)) 0L else getLong(it) }

    private class Raw(
        val id: Long,
        val container: Long,
        val type: Int,
        val screen: Int,
        val x: Double,
        val y: Double,
        val w: Double,
        val h: Double,
        val title: String?,
        val intent: String?,
        val icon: ByteArray?,
        val provider: String?,
        val user: Long,
        val more: Map<String, String>,
        val flags: Int,
        val up: String?,
        val down: String?,
        val chosen: ByteArray?,
        val rank: Int,
        val z: Int,
    )

    private fun layout(
        db: SQLiteDatabase,
        prefs: Map<String, String>,
        sets: Map<String, List<String>>,
    ): Result {
        icons = icons(db)
        val groups2 = drawer(db)
        val raw = ArrayList<Raw>()
        db.rawQuery("SELECT * FROM favorites", null).use { q ->
            flagged = q.getColumnIndex("novaFlags") >= 0
            ranked = q.getColumnIndex("rank") >= 0
            while (q.moveToNext()) {
                val own =
                    q.s("customIconSource")?.let {
                        icons[it.substringAfterLast("/customIcons/", "").toLongOrNull()]?.picture
                    }
                val named =
                    q.s("iconPackage")?.let { p ->
                        q.s("iconResource")?.let { n ->
                            try {
                                val res = c.packageManager.getResourcesForApplication(p)
                                res.getIdentifier(n, null, p)
                                    .takeIf { it != 0 }
                                    ?.let { Icons.picture(res.getDrawable(it, null)) }
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }
                val icon =
                    own
                        ?: named
                        ?: q.getColumnIndex("icon").let {
                            if (it < 0 || q.isNull(it) || q.getType(it) != Cursor.FIELD_TYPE_BLOB)
                                null
                            else q.getBlob(it)
                        }
                val more =
                    q.columnNames
                        .filter { n ->
                            listOf("swipe", "tap", "gesture").any { n.contains(it, true) }
                        }
                        .mapNotNull { n -> q.s(n)?.let { n to it } }
                        .toMap()
                raw +=
                    Raw(
                        q.l("_id"),
                        q.l("container"),
                        q.d("itemType").toInt(),
                        q.d("screen").toInt(),
                        q.d("cellX"),
                        q.d("cellY"),
                        q.d("spanX"),
                        q.d("spanY"),
                        q.s("title"),
                        q.s("intent"),
                        icon,
                        q.s("appWidgetProvider"),
                        q.l("profileId"),
                        more,
                        q.l("novaFlags").toInt(),
                        q.s("flingUpIntent"),
                        q.s("flingDownIntent"),
                        own,
                        q.l("rank").toInt(),
                        q.l("zOrder").toInt(),
                    )
            }
        }
        val grid = Regex("(\\d+)\\s*x\\s*(\\d+)").find(prefs["desktop_grid"].orEmpty())
        used += "desktop_grid"
        val desk = raw.filter { it.container == Item.DESK && it.type >= 0 }
        val most = { f: (Raw) -> Double -> desk.maxOfOrNull(f) ?: 0.0 }
        var rows =
            grid?.groupValues?.get(1)?.toInt() ?: most { it.y + it.h }.roundToInt().coerceAtLeast(5)
        var cols =
            grid?.groupValues?.get(2)?.toInt() ?: most { it.x + it.w }.roundToInt().coerceAtLeast(5)
        // Half places are kept either as 1.5, or as whole numbers on a grid twice as fine.
        val fraction =
            desk.any { listOf(it.x, it.y, it.w, it.h).any { v -> abs(v - v.roundToInt()) > .1 } }
        val fine =
            !fraction &&
                grid != null &&
                (most { it.x + it.w } > cols || most { it.y + it.h } > rows)
        fun half(v: Double) = if (fine) v.roundToInt() else (v * 2).roundToInt()
        rows = rows.coerceIn(Prefs.deskRows.min, Prefs.deskRows.max)
        cols = cols.coerceIn(Prefs.deskCols.min, Prefs.deskCols.max)
        settings[Prefs.deskRows] = "$rows"
        settings[Prefs.deskCols] = "$cols"
        if (fraction || fine || prefs["desktop_grid"].orEmpty().contains("subgrid"))
            settings[Prefs.halfCells] = "true"

        // One dock page keeps its place in both columns; with more, one is the page and the other
        // the place on it.
        val paged =
            raw.any { it.container == Item.DOCK && it.type >= 0 && it.screen.toDouble() != it.x }
        val dockRaw = raw.filter { it.container == Item.DOCK && it.type >= 0 }
        val dockCols =
            (prefs["dock_grid_cols"]?.toDoubleOrNull()?.toInt()
                    ?: (dockRaw.maxOfOrNull { it.x }?.toInt()?.plus(1) ?: 5))
                .coerceIn(Prefs.dockCols.min, Prefs.dockCols.max)
        used += "dock_grid_cols"
        settings[Prefs.dockCols] = "$dockCols"

        // Nova's folders that follow a drawer group are named by a number under -200, given in the
        // folder's own link.
        val groups =
            raw.filter { it.type == 2 }
                .mapNotNull { f ->
                    Regex("FOLDER(?:%3A|:)(-\\d+)").find(f.intent.orEmpty())?.let {
                        it.groupValues[1].toLong() to f.id
                    }
                }
                .toMap()
        val folderIds = raw.filter { it.type == 2 }.map { it.id }.toMutableSet()
        // A drawer folder that was put on the home screen is only a link to it there: it becomes a
        // folder with the same apps.
        val linked = HashMap<Long, DrawerGroup>()
        for (f in raw) if (f.container == Item.DESK || f.container == Item.DOCK)
            Regex("/FOLDER(?:%3A|:)(\\d+)").find(f.intent.orEmpty())?.let { m ->
                groups2
                    .firstOrNull { it.folder && it.id == m.groupValues[1].toLong() }
                    ?.takeIf { it.apps.isNotEmpty() }
                    ?.let { linked[f.id] = it }
            }
        var spare = (raw.maxOfOrNull { it.id } ?: 0L) + 1
        // Pages keep their order; numbers that were skipped close up.
        val screens =
            desk
                .map { it.screen }
                .distinct()
                .sorted()
                .let { l ->
                    if ((l.maxOrNull() ?: 0) < Prefs.pages.max) (0..(l.maxOrNull() ?: 0)).toList()
                    else l.take(Prefs.pages.max)
                }
        val items = ArrayList<Item>()
        var lost = 0
        for (r in raw.sortedWith(compareBy({ it.screen }, { it.y }, { it.x }))) {
            if (r.type < 0) continue
            val parent = groups[r.container] ?: r.container
            if (parent != Item.DESK && parent != Item.DOCK && parent !in folderIds) continue
            val i =
                linked[r.id]?.let { g ->
                    Item(
                            r.id,
                            Kind.FOLDER,
                            parent,
                            title = r.title?.ifBlank { null } ?: g.name.ifBlank { null },
                            icon = r.chosen,
                        )
                        .also {
                            swipes(it, r)
                            g.apps.forEachIndexed { n, k ->
                                items +=
                                    Item(
                                        spare++,
                                        Kind.APP,
                                        r.id,
                                        rank = n,
                                        target = k.substringBefore('|'),
                                        user = k.substringAfter('|').toLong(),
                                    )
                            }
                        }
                }
                    ?: item(r, parent)
                    ?: run {
                        lost++
                        continue
                    }
            when (parent) {
                Item.DESK -> {
                    i.rank = r.z
                    i.screen = screens.indexOf(r.screen).coerceAtLeast(0)
                    i.x = half(r.x)
                    i.y = half(r.y)
                    i.w = half(r.w).coerceAtLeast(if (i.kind == Kind.WIDGET) 1 else 2)
                    i.h = half(r.h).coerceAtLeast(if (i.kind == Kind.WIDGET) 1 else 2)
                }
                Item.DOCK -> {
                    i.screen =
                        (if (paged) r.screen + (r.x / dockCols).toInt()
                            else (r.x / dockCols).toInt())
                            .coerceIn(0, Prefs.dockPages.max - 1)
                    i.x = (r.x % dockCols * 2).roundToInt().coerceIn(0, dockCols * 2 - 2)
                    i.y = 0
                    if (i.kind == Kind.WIDGET) {
                        lost++
                        continue
                    }
                }
                else ->
                    i.rank =
                        if (ranked) r.rank else r.screen * 10000 + (r.y * 100).toInt() + r.x.toInt()
            }
            items += i
        }
        items
            .filter { it.container == Item.DOCK }
            .maxOfOrNull { it.screen + 1 }
            ?.let { settings[Prefs.dockPages] = "$it" }
        items
            .filter { it.isFolder }
            .forEach { f ->
                items
                    .filter { it.container == f.id }
                    .sortedBy { it.rank }
                    .forEachIndexed { n, k -> k.rank = n }
            }
        items.removeAll { f -> f.isFolder && items.none { it.container == f.id } }
        if (lost > 0) notes += counted(R.plurals.lost, lost)

        // Folders that open their first app by a swipe.
        for (f in items.filter { it.isFolder && it.swipeUp == FIRST }) f.swipeUp =
            items
                .filter { it.container == f.id && it.kind == Kind.APP }
                .minByOrNull { it.rank }
                ?.let { "app:${it.appKey}" } ?: ""
        items.forEach {
            if (it.swipeUp == FIRST) it.swipeUp = ""
            if (it.swipeDown == FIRST) it.swipeDown = ""
        }
        // Drawer folders. Those Nova sorted by itself stay behind, as they never showed.
        for (g in groups2.filter { it.folder && !it.auto && it.apps.isNotEmpty() }) {
            val f =
                Item(
                    spare++,
                    Kind.FOLDER,
                    Item.DRAWER,
                    title = g.name.ifBlank { words(R.string.folder) },
                )
            items += f
            g.apps.forEachIndexed { n, k ->
                items +=
                    Item(
                        spare++,
                        Kind.APP,
                        f.id,
                        rank = n,
                        target = k.substringBefore('|'),
                        user = k.substringAfter('|').toLong(),
                    )
            }
        }
        val tabs =
            groups2
                .filter { it.tab && it.apps.isNotEmpty() }
                .map { Tab(it.name.ifBlank { words(R.string.tab) }, it.apps, it.alone) }

        looks(prefs, xmlThere = prefs.isNotEmpty())
        // Laid over each other in Nova: allowed here too, or they would be pulled apart.
        val lies =
            items
                .filter { it.container == Item.DESK }
                .groupBy { it.screen }
                .values
                .any { l -> l.any { a -> l.any { b -> a !== b && a.box.hits(b.box) } } }
        if (lies) settings[Prefs.overlap] = "true"
        // A dock that closes by itself writes "off" each time it does; one with something in it was
        // there.
        if (
            prefs["dock_enable"] == "false" &&
                prefs["dock_autoclose"] != "true" &&
                items.none { it.container == Item.DOCK }
        )
            settings[Prefs.dock] = "false"
        else settings[Prefs.dock] = "true"
        settings[Prefs.dockHidden] = "false"
        used += "dock_enable"
        used += "dock_autoclose"
        prefs["desktop_default_page"]?.toIntOrNull()?.let { p ->
            settings[Prefs.defaultPage] = "${screens.indexOf(p).coerceAtLeast(0)}"
        }
        gestures(prefs)
        val hidden =
            (hidden(db, sets) + groups2.firstOrNull { it.id == -1L }?.apps.orEmpty())
                .map { here(it) }
                .filter { Apps.installed(it) }
                .toSet()
        val tables =
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { q ->
                generateSequence { if (q.moveToNext()) q.getString(0) else null }.toList()
            }
        // Only the names of settings and columns, no values, so the user can report what the import
        // doesn't know yet.
        val unknown =
            prefs.keys.filter { it !in used }.sorted() +
                sets.keys.sorted().map { "set $it" } +
                tables.map { t ->
                    "table $t: " +
                        db.rawQuery("SELECT * FROM ${quoted(t)} LIMIT 0", null).use {
                            it.columnNames.joinToString(", ")
                        }
                }
        used += "workspace_screen_count"
        val pages =
            maxOf(
                    (items.filter { it.container == Item.DESK }.maxOfOrNull { it.screen } ?: 0) + 1,
                    prefs["workspace_screen_count"]?.toIntOrNull() ?: 1,
                )
                .coerceAtMost(Prefs.pages.max)
        return Result(items, settings.toList(), hidden, pages, notes, unknown, tabs, edits(db))
    }

    private class Picture(val source: String, val picture: ByteArray?)

    private var icons: Map<Long?, Picture> = emptyMap()
    /** Whether this Nova says itself which names are the user's. */
    private var flagged = false
    /** Whether it says itself in what order a folder's apps are. */
    private var ranked = false

    private class DrawerGroup(
        val id: Long,
        val name: String,
        type: String,
        flags: Int,
        val alone: Boolean,
        val apps: List<String>,
    ) {
        val tab = type == "TAB_APP_GROUP"
        val folder = type == "FOLDER_APP_GROUP"
        val auto = flags and 128 != 0
    }

    /** Not every Nova version has all tables. */
    private fun <T> rows(db: SQLiteDatabase, table: String, f: (Cursor) -> T?): List<T> =
        try {
            db.rawQuery("SELECT * FROM $table LIMIT 5000", null).use { q ->
                generateSequence { if (q.moveToNext()) q else null }.mapNotNull { f(it) }.toList()
            }
        } catch (_: Exception) {
            emptyList()
        }

    private fun icons(db: SQLiteDatabase): Map<Long?, Picture> =
        rows(db, "customIcons") { q ->
                q.l("_id") to
                    Picture(q.s("source").orEmpty(), whole(q.blob("icon"), q.blob("adaptivefg")))
            }
            .toMap()

    private fun Cursor.blob(n: String) =
        getColumnIndex(n).let {
            if (it < 0 || isNull(it)) null else getBlob(it).takeIf { b -> b.size < 1_000_000 }
        }

    /** Nova keeps an icon made for shapes in two layers: a square background, and what is on it. */
    private fun whole(back: ByteArray?, front: ByteArray?): ByteArray? {
        if (back == null || front == null) return back
        fun read(b: ByteArray) = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)
        return Icons.bytes(Icons.layers(read(back) ?: return front, read(front) ?: return back))
    }

    /** "package/class#user" as one of our keys. */
    private fun key(s: String?, user: Long? = null): String? {
        val t = s?.substringAfter('{')?.substringBefore('}') ?: return null
        val cn =
            android.content.ComponentName.unflattenFromString(t.substringBefore('#')) ?: return null
        if (cn.className.startsWith("FOLDER")) return null
        val u = user ?: t.substringAfter('#', "-1").toLongOrNull() ?: -1
        return "${cn.packageName}/${cn.className}|${if (u <= 0) Apps.mySerial else u}"
    }

    /** The drawer's tabs and folders, and as number -1 the hidden apps. */
    private fun drawer(db: SQLiteDatabase): List<DrawerGroup> {
        val inside =
            rows(db, "appgroups") { q -> key(q.s("component"))?.let { q.l("groupId") to it } }
                .groupBy({ it.first }, { it.second })
        val l =
            rows(db, "drawer_groups") { q ->
                    q.l("tabOrder") to
                        DrawerGroup(
                            q.l("_id"),
                            q.s("title").orEmpty().trim(),
                            q.s("groupType").orEmpty(),
                            q.l("flags").toInt(),
                            q.l("hideApps") != 0L,
                            inside[q.l("_id")].orEmpty().distinct(),
                        )
                }
                .sortedBy { it.first }
                .map { it.second }
        return l + DrawerGroup(-1, "", "", 0, false, inside[-1L].orEmpty())
    }

    /** Names and icons given to apps in the drawer: a name, and an icon the way ours are kept. */
    private fun edits(db: SQLiteDatabase): Map<String, Pair<String, String>> =
        rows(db, "allapps") { q ->
                val k = key(q.s("componentName"), q.l("profileId")) ?: return@rows null
                val pic =
                    q.s("customIconSource")?.let {
                        icons[it.substringAfterLast("/customIcons/", "").toLongOrNull()]
                    }
                val fromPack =
                    pic?.let {
                            Regex("^android\\.resource://([\\w.]+)/drawable/(\\w+)$")
                                .find(it.source)
                        }
                        ?.takeIf { IconPacks.open(it.groupValues[1]) != null }
                val icon =
                    fromPack?.let { "pack:${it.groupValues[1]}:${it.groupValues[2]}" }
                        ?: pic?.picture?.let {
                            "img:" +
                                android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP)
                        }
                        ?: ""
                val name = q.s("title").orEmpty().trim()
                if (name.isEmpty() && icon.isEmpty()) null else k to (name to icon)
            }
            .toMap()

    // Newer Androids write a field that older ones refuse the whole link for.
    private fun clean(s: String) = s.replace(Regex("extendedLaunchFlags=[^;]*;"), "")

    private fun parse(s: String?): Intent? =
        if (s.isNullOrEmpty()) null
        else
            try {
                Intent.parseUri(clean(s), 0)
            } catch (_: Exception) {
                null
            }

    /** What a swipe on an icon does, and whether a tap on a folder opens its first app. */
    private fun swipes(i: Item, r: Raw): Item {
        r.up?.let { i.swipeUp = action(it) }
        r.down?.let { i.swipeDown = action(it) }
        if (i.isFolder && r.flags and SWIPE_OPENS != 0) {
            i.cover = true
            i.swipeUp = ""
        }
        for ((n, v) in r.more) {
            val a = action(v)
            if (n.contains("swipe", true)) {
                if (n.contains("down", true)) i.swipeDown = a
                else if (i.isFolder && a.isEmpty() && v !in setOf("0", "false")) i.cover = true
                else i.swipeUp = a
            } else if (
                i.isFolder &&
                    n.contains("tap", true) &&
                    v.isNotBlank() &&
                    v !in setOf("0", "false", "folder", "FOLDER")
            )
                i.cover = true
        }
        // It shows the icon of the app it looks like, also after that app changes its own.
        if (i.cover) i.icon = null
        return i
    }

    private fun item(r: Raw, parent: Long): Item? {
        val intent = parse(r.intent)
        val user = if (r.user <= 0) Apps.mySerial else r.user
        val cn = intent?.component
        return when (r.type) {
            2 ->
                swipes(
                    Item(
                        r.id,
                        Kind.FOLDER,
                        parent,
                        title = r.title?.ifBlank { null },
                        icon = r.chosen,
                    ),
                    r,
                )
            4,
            5 ->
                r.provider
                    ?.takeIf { !it.startsWith("com.teslacoilsw") }
                    ?.let { p ->
                        android.content.ComponentName.unflattenFromString(p)?.let {
                            Item(
                                    r.id,
                                    Kind.WIDGET,
                                    parent,
                                    target = it.flattenToString(),
                                    user = user,
                                )
                                .apply { tight = r.flags and NO_MARGIN != 0 }
                        }
                    }
            6 -> {
                val pkg = intent?.`package` ?: cn?.packageName
                val id = intent?.getStringExtra("shortcut_id")
                if (pkg == null || id == null) null
                else
                    swipes(
                        Item(
                            r.id,
                            Kind.SHORTCUT,
                            parent,
                            target = pkg,
                            user = user,
                            extra = id,
                            title = r.title,
                        ),
                        r,
                    )
            }
            0,
            1 ->
                if (intent == null) null
                else if (
                    cn?.packageName?.startsWith("com.teslacoilsw") == true ||
                        r.intent!!.contains("teslacoilsw")
                )
                    action(r.intent)
                        .takeIf { it.isNotEmpty() }
                        ?.let {
                            Item(
                                r.id,
                                Kind.LINK,
                                parent,
                                extra = "action:$it",
                                title = r.title,
                                icon = r.icon,
                            )
                        }
                else if (
                    cn != null &&
                        (r.type == 0 ||
                            intent.action == Intent.ACTION_MAIN &&
                                intent.hasCategory(Intent.CATEGORY_LAUNCHER))
                ) {
                    val i =
                        Item(
                            r.id,
                            Kind.APP,
                            parent,
                            target = "${cn.packageName}/${cn.className}",
                            user = user,
                        )
                    // A name is kept when it was changed, or when the app isn't here to ask;
                    // otherwise the app's own is used, in the phone's language.
                    val own = Apps.find(i.appKey)?.name
                    if (
                        !r.title.isNullOrBlank() &&
                            r.title != own &&
                            (r.flags and OWN_NAME != 0 || !flagged)
                    )
                        i.title = r.title
                    // Only an icon that was chosen: Nova also keeps copies of the apps' own.
                    i.icon = r.chosen
                    swipes(i, r)
                } else
                    swipes(
                        Item(
                            r.id,
                            Kind.LINK,
                            parent,
                            extra = clean(r.intent!!),
                            title = r.title,
                            icon = r.icon,
                        ),
                        r,
                    )
            else -> null
        }
    }

    /** One of Nova's own actions, or an app, as one of ours. */
    private fun action(v: String?): String {
        val s = v.orEmpty()
        if (s.isBlank()) return ""
        Regex("LAUNCHER_ACTION=([A-Z_]+)").find(s)?.let {
            return DOES[it.groupValues[1]] ?: ""
        }
        val u = s.uppercase()
        val nova =
            u.contains("TESLACOIL") || !s.contains("intent", true) && !s.contains("component", true)
        if (nova)
            return when {
                u.contains("DRAWER") -> "drawer"
                u.contains("QUICK") -> "quick"
                u.contains("NOTIFICATION") -> "notifications"
                u.contains("RECENT") -> "recents"
                u.contains("LOCK") && u.contains("SCREEN") || u.contains("SLEEP") -> "lock"
                u.contains("PREVIEW") || u.contains("OVERVIEW") -> "overview"
                u.contains("SEARCH") -> "search"
                u.contains("DOCK") -> "dock"
                u.contains("SETTING") -> "settings"
                u.contains("DEFAULT") && u.contains("PAGE") -> "first"
                u.contains("VOICE") || u.contains("ASSIST") -> "assist"
                else -> ""
            }
        val i = parse(s) ?: return ""
        i.getStringExtra("shortcut_id")?.let { id ->
            (i.`package` ?: i.component?.packageName)?.let {
                return "short:$it|${Apps.mySerial}|$id"
            }
        }
        return i.component?.let { "app:${it.packageName}/${it.className}|${Apps.mySerial}" } ?: ""
    }

    private fun looks(given: Map<String, String>, xmlThere: Boolean) {
        // Nova writes down only what was changed, so what is missing was the way Nova comes.
        val p = if (xmlThere) COMES + given else given
        fun <T> take(key: String, to: Pref<T>, f: (String) -> String? = { it }) {
            val v = p[key] ?: return
            used += key
            f(v)?.let { if (to.parse(it) != null) settings[to] = it }
        }
        // "1.35:true:11.0:...": how big icons are, whether they have names, and the names' size.
        fun cells(key: String, icon: IntPref, label: BoolPref, size: IntPref) {
            val v = p[key]?.split(":") ?: return
            used += key
            val same = key != "desktop_cellspecs" && v.getOrNull(7) == "true"
            (if (same) p["desktop_cellspecs"]?.substringBefore(':') else v.getOrNull(0))
                ?.toFloatOrNull()
                ?.let {
                    settings[icon] = "${((it * 20).roundToInt() * 5).coerceIn(icon.min, icon.max)}"
                }
            v.getOrNull(1)?.toBooleanStrictOrNull()?.let { settings[label] = "$it" }
            v.getOrNull(2)?.toFloatOrNull()?.let {
                settings[size] = "${it.roundToInt().coerceIn(size.min, size.max)}"
            }
        }
        cells("desktop_cellspecs", Prefs.deskIcon, Prefs.deskLabels, Prefs.deskLabelSize)
        cells("dock_cellspecs", Prefs.dockIcon, Prefs.dockLabels, Prefs.dockLabelSize)
        cells("drawer_cellspecs", Prefs.drawerIcon, Prefs.drawerLabels, Prefs.drawerLabelSize)
        p["desktop_cellspecs"]?.split(":")?.let { v ->
            v.getOrNull(4)?.toBooleanStrictOrNull()?.let { settings[Prefs.deskShadow] = "$it" }
            v.getOrNull(5)?.let { f -> if (Prefs.font.parse(f) != null) settings[Prefs.font] = f }
            v.getOrNull(3)?.toLongOrNull()?.toInt()?.let { c ->
                if (c != NO_COLOR && c ushr 24 != 0) settings[Prefs.deskLabelColor] = "$c"
            }
        }
        p["drawer_cellspecs"]?.split(":")?.getOrNull(6)?.let {
            settings[Prefs.drawerLines] = if (it == "false") "2" else "1"
        }
        p["folder_cellspecs"]?.split(":")?.getOrNull(1)?.let {
            settings[Prefs.folderLabels] = "${it != "false"}"
            used += "folder_cellspecs"
        }
        val bool = { v: String -> v.lowercase().takeIf { it == "true" || it == "false" } }
        take("desktop_infinite_scroll", Prefs.deskInfinite, bool)
        take("desktop_lock", Prefs.lockDesk, bool)
        take("dock_infinite_scroll", Prefs.dockInfinite, bool)
        take("drawer_infinite_scroll", Prefs.drawerInfinite, bool)
        used += "desktop_default_page"
        take("desktop_scroll_indicator", Prefs.indicator) {
            if (it == "NONE") "none" else if (it == "LINE") "line" else "dots"
        }
        val margin = { v: String ->
            mapOf("NONE" to "0", "SMALL" to "8", "MEDIUM" to "20", "LARGE" to "36")[v]
        }
        take("desktop_width_margin", Prefs.padSide, margin)
        take("desktop_height_margin", Prefs.padTop, margin)
        take("desktop_height_margin", Prefs.padBottom, margin)
        p["drawer_grid"]?.let { v ->
            used += "drawer_grid"
            Regex("(\\d+)x(\\d+)").find(v)?.let {
                settings[Prefs.drawerRows] =
                    "${it.groupValues[1].toInt().coerceIn(Prefs.drawerRows.min, Prefs.drawerRows.max)}"
                settings[Prefs.drawerCols] =
                    "${it.groupValues[2].toInt().coerceIn(Prefs.drawerCols.min, Prefs.drawerCols.max)}"
            }
        }
        take("drawer_background_color", Prefs.drawerColor)
        take("drawer_background_color", Prefs.drawerColorNight)
        take("drawer_searchbar_position", Prefs.drawerSearch) {
            it.lowercase().takeIf { v -> v == "top" || v == "bottom" } ?: "none"
        }
        val effect = { v: String ->
            mapOf(
                "NONE" to "none",
                "SIMPLE" to "none",
                "CUBE" to "cube",
                "CUBE_IN" to "cube_in",
                "CUBE_OUT" to "cube",
                "CARD_STACK" to "stack",
                "CARDSTACK" to "stack",
                "STACK" to "stack",
                "FLIP" to "flip",
                "REVOLVING_DOOR" to "door",
                "ZOOM" to "zoom",
                "IN_AND_OUT" to "zoom",
                "THROW" to "throw",
                "ACCORDION" to "accordion",
                "TABLET" to "tilt",
                "WINDMILL" to "windmill",
                "FADE" to "fade",
                "ZOOMFADE" to "zoom",
            )[v.uppercase()]
        }
        take("scroll_effect", Prefs.deskEffect, effect)
        take("desktop_scroll_effect", Prefs.deskEffect, effect)
        take("desktop_transition_effect", Prefs.deskEffect, effect)
        take("drawer_scroll_effect", Prefs.drawerEffect, effect)
        take("widget_overlap", Prefs.overlap, bool)
        take("auto_add_shortcuts", Prefs.addNewApps, bool)
        take("drawer_fastscroll", Prefs.drawerScroller, bool)
        take("drawer_folders_before_apps", Prefs.drawerFoldersFirst, bool)
        take("drawer_autoclose", Prefs.drawerCloseOnOpen, bool)
        take("drawer_predictive_apps", Prefs.drawerFrequent, bool)
        take("drawer_swipe_haptic", Prefs.haptics, bool)
        take("drawer_user_reset", Prefs.drawerRemember) { if (it == "false") "true" else "false" }
        take("drawer_tabbar_position", Prefs.drawerTabBar) { "${it != "NONE"}" }
        take("drawer_style", Prefs.drawerStyle) {
            mapOf(
                "VERTICAL" to "vertical",
                "HORIZONTAL" to "horizontal",
                "HORIZONTAL_PAGINATED" to "horizontal",
                "LIST" to "list",
                "VERTICAL_LIST" to "list",
            )[it]
        }
        take("wallpaper_scrolling", Prefs.wallpaperScroll) { "${it != "DISABLED" && it != "OFF"}" }
        take("widget_corner_radius", Prefs.widgetRound)
        take("searchbar_placement", Prefs.homeSearch) {
            mapOf(
                "DOCK_ABOVE_ICONS" to "above",
                "DOCK_BELOW_ICONS" to "below",
                "PERSISTENT" to "above",
                "NONE" to "none",
            )[it]
        }
        take("show_notification_bar", Prefs.hideStatus) { if (it == "false") "true" else "false" }
        take("screen_orientation", Prefs.rotate) { "${it == "UNSPECIFIED" || it == "AUTO"}" }
        take("night_mode", Prefs.night) {
            mapOf("OFF" to "off", "NEVER" to "off", "ALWAYS" to "on")[it] ?: "system"
        }
        take("activity_animation", Prefs.openAnim) {
            mapOf(
                "SYSTEM" to "system",
                "ICS" to "system",
                "CIRCLE" to "reveal",
                "MARSHMALLOW" to "reveal",
                "PSEUDO_PIE" to "reveal",
                "JELLYBEAN" to "reveal",
                "SLIDE_UP" to "slide",
                "SLIDE" to "slide",
            )[it]
        }
        val shape = { v: String ->
            when {
                v.startsWith("{") -> null
                v.contains("SQUIRCLE") -> "squircle"
                v == "CIRCLE" || v == "ROUND" -> "circle"
                v == "SQUARE" -> "square"
                v.contains("SQUARE") -> "rounded"
                v == "TEARDROP" -> "teardrop"
                v == "DEFAULT" || v == "NONE" || v.contains("PLATFORM") -> "system"
                else -> null
            }
        }
        take("adaptive_icon_shape", Prefs.iconShape, shape)
        take("adaptive_icon_reshape", Prefs.iconReshape) { "${it == "ON" || it == "ALWAYS"}" }
        if (p["unread_count"] != null) {
            used += "unread_count"
            used += "unread_count_provider"
            settings[Prefs.dots] =
                if (p["unread_count"] != "true") "off"
                else if (p["unread_count_provider"] == "NUMERIC") "count" else "dot"
        }
        take("unread_count_position", Prefs.dotCorner) { v ->
            v.split("_")
                .takeIf { it.size == 2 }
                ?.let { "${it[0].take(1)}${it[1].take(1)}".lowercase() }
        }
        // "background:preview:clip:color:..." and
        // "WINDOW:alpha:color:corners:card:name:rows:columns:..."
        p["folder_icon_config"]?.split(":")?.let { f ->
            used += "folder_icon_config"
            settings[Prefs.folderShape] =
                when (
                    f[0]
                ) { // Nova's "none" leaves the small icons without anything that holds them
                    // together; here they get the icons' own shape.
                    "NONE" -> "icon"
                    "SQUIRCLE" -> "squircle"
                    "SQUARE" -> "rounded"
                    else -> "circle"
                }
            f.getOrNull(1)?.let { v ->
                settings[Prefs.folderPreview] =
                    when {
                        v == "GRID_9" -> "grid9"
                        v.startsWith("STACK") || v.startsWith("FAN") -> "stack"
                        v.startsWith("LINE") -> "line"
                        else -> "full"
                    }
            }
        }
        p["folder_window_config"]
            ?.split(":")
            ?.takeIf { it.size >= 8 }
            ?.let { f ->
                used += "folder_window_config"
                f[3].toIntOrNull()?.let {
                    settings[Prefs.folderRadius] =
                        "${it.coerceIn(Prefs.folderRadius.min, Prefs.folderRadius.max)}"
                }
                settings[Prefs.folderTitle] = "${f[5] != "false"}"
                f[7].toIntOrNull()?.let {
                    settings[Prefs.folderCols] =
                        "${it.coerceIn(Prefs.folderCols.min, Prefs.folderCols.max)}"
                }
            }
        // "on:{corners}:space:behind the buttons"
        p["dock_background"]?.let { v ->
            used += "dock_background"
            val round =
                Regex("\\{(\\d+):")
                    .findAll(v)
                    .mapNotNull { it.groupValues[1].toIntOrNull() }
                    .maxOrNull() ?: 0
            settings[Prefs.dockStyle] =
                if (!v.startsWith("true")) "none"
                else if (round > 0 && !v.endsWith(":true")) "panel" else "edge"
            if (v.startsWith("true"))
                settings[Prefs.dockRadius] =
                    "${round.coerceIn(Prefs.dockRadius.min, Prefs.dockRadius.max)}"
        }
        p["theme_icon_pack"]?.let { v ->
            used += "theme_icon_pack"
            v.split(":")
                .drop(1)
                .lastOrNull { Regex("[A-Za-z]\\w*(\\.\\w+)+").matches(it) }
                ?.takeIf { !it.startsWith("com.teslacoilsw") }
                ?.let { pack ->
                    if (IconPacks.open(pack) != null) settings[Prefs.iconPack] = pack
                    else notes += words(R.string.your_icon_pack_isnt)
                }
        }
    }

    private fun gestures(p: Map<String, String>) {
        for ((k, v) in p) {
            val n = k.lowercase()
            if (
                !n.contains("gesture") &&
                    !n.startsWith("swipe") &&
                    !n.startsWith("pinch") &&
                    n != "home_button_intent"
            )
                continue
            if (n == "gesture_swipe_left" || n == "gesture_swipe_right") continue
            val two = n.contains("two") || n.contains("2")
            val dbl = n.contains("double")
            val id =
                when {
                    dbl && n.contains("up") -> "dup"
                    dbl && n.contains("down") -> "ddown"
                    dbl -> "double"
                    n.contains("pinch") -> if (n.contains("out")) "out" else "in"
                    n.contains("rotat") ->
                        if (n.contains("counter") || n.contains("ccw")) "ccw" else "cw"
                    n.contains("up") -> if (two) "up2" else "up"
                    n.contains("down") -> if (two) "down2" else "down"
                    n.contains("home") -> "home"
                    else -> null
                } ?: continue
            val a = action(v)
            if (a.isEmpty()) continue
            used += k
            settings[Prefs.gestures.first { it.first.key == "g_$id" }.first] = a
        }
    }

    /** An app that renamed its start screen since the backup is still the same app. */
    private fun here(key: String) =
        if (Apps.find(key) != null) key
        else
            Apps.all
                .filter {
                    it.cn.packageName == key.substringBefore('/') &&
                        it.serial == key.substringAfter('|').toLongOrNull()
                }
                .singleOrNull()
                ?.key ?: key

    private fun quoted(table: String) = "\"${table.replace("\"", "\"\"")}\""

    /** Hidden apps, from wherever a list of apps has "hid" in its name. */
    private fun hidden(db: SQLiteDatabase, sets: Map<String, List<String>>): Set<String> {
        val out = HashSet<String>()
        fun add(s: String) {
            key(s)?.let { out += it }
        }
        sets.filterKeys { it.contains("hid", true) }.values.flatten().forEach { add(it) }
        val tables =
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { q ->
                generateSequence { if (q.moveToNext()) q.getString(0) else null }.toList()
            }
        for (t in tables.filter { it.contains("hid", true) }) db.rawQuery(
                "SELECT * FROM ${quoted(t)}",
                null,
            )
            .use { q ->
                while (q.moveToNext()) for (n in 0 until q.columnCount) if (
                    q.getType(n) == Cursor.FIELD_TYPE_STRING
                )
                    add(q.getString(n))
            }
        return out
    }

    companion object {
        private const val FIRST = "first item"
        // Nova's marks on an icon: no space around a widget, a name of the user's own, a folder
        // whose tap opens its first app.
        private const val NO_MARGIN = 1
        private const val OWN_NAME = 2
        private const val SWIPE_OPENS = 4
        /** Nova's number for "no color of its own". */
        private const val NO_COLOR = 262914
        private val DOES =
            mapOf(
                "APP_DRAWER" to "drawer",
                "APP_SEARCH" to "search",
                "GLOBAL_SEARCH" to "search",
                "TEXT_SEARCH" to "search",
                "GOOGLE_SEARCH" to "search",
                "ASSIST" to "assist",
                "VOICE_SEARCH" to "assist",
                "EXPAND_STATUS_BAR" to "notifications",
                "EXPAND_STATUS_SETTINGS_BAR" to "quick",
                "SHOW_RECENT_APPS" to "recents",
                "SHOW_PREVIEWS" to "overview",
                "GOTO_DEFAULT_SCREEN" to "first",
                "TOGGLE_DOCK" to "dock",
                "SCREEN_OFF" to "lock",
                "NOVA_SETTINGS" to "settings",
                "FIRST_ITEM_IN_FOLDER" to FIRST,
            )
        /** How Nova looks before anything is changed. */
        private val COMES =
            mapOf(
                "desktop_cellspecs" to "1.25:true:13.0:262914:true:sans-serif-condensed:true:false",
                "dock_cellspecs" to "1.25:false:13.0:262914:true:sans-serif-condensed:true:true",
                "drawer_cellspecs" to "1.25:true:13.0:262914:false:sans-serif-condensed:true:true",
                "desktop_scroll_indicator" to "LINE",
                "folder_icon_config" to "NONE:GRID",
                "widget_corner_radius" to "16",
                "folder_window_config" to "WINDOW:255:x:24:true:true:3:4",
            )

        /** Puts a read backup in place of what is on the home screen now. */
        fun apply(r: Result) {
            r.settings.forEach { (p, v) -> p.setText(v) }
            Prefs.pages.value = r.pages
            Prefs.pageRules.reset()
            if (r.hidden.isNotEmpty()) Prefs.hidden.value += r.hidden
            if (r.tabs.isNotEmpty())
                Tab.save(Tab.all().filter { t -> r.tabs.none { it.name == t.name } } + r.tabs)
            if (r.edits.isNotEmpty()) {
                val all = org.json.JSONObject(Prefs.appEdits.value)
                for ((k, e) in r.edits) all.put(
                    k,
                    org.json.JSONObject().apply {
                        if (e.first.isNotEmpty()) put("label", e.first)
                        if (e.second.isNotEmpty()) put("icon", e.second)
                    },
                )
                Prefs.appEdits.value = all.toString()
                Apps.dropCaches()
            }
            Store.replaceAll(r.items)
            Store.refit()
            Prefs.firstRun.value = false
        }
    }
}
