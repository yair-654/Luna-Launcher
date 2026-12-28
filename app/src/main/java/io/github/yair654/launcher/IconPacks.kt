package io.github.yair654.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.util.Calendar
import java.util.zip.ZipFile
import kotlin.math.roundToInt
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * The icon packs there are: apps that say they are one, and packs added from a file, which are kept
 * here and never installed. A pack is known by its package, or by "file!" and its package.
 */
object IconPacks {
    class Found(val id: String, val name: String, val icon: Drawable?) {
        val fromFile
            get() = id.startsWith(FILE)
    }

    private const val FILE = "file!"
    private lateinit var context: Context
    private val dir
        get() = File(context.filesDir, "packs").apply { mkdirs() }

    fun init(c: Context) {
        context = c
    }

    // Intent actions and categories that icon packs declare for various launchers.
    private val actions =
        listOf(
            "org.adw.launcher.THEMES",
            "org.adw.launcher.icons.ACTION_PICK_ICON",
            "com.novalauncher.THEME",
            "com.gau.go.launcherex.theme",
            "com.dlto.atom.launcher.THEME",
            "net.oneplus.launcher.icons.ACTION_PICK_ICON",
        )
    private val categories =
        listOf(
            "com.anddoes.launcher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.fede.launcher.THEME_ICONPACK",
        )

    fun all(): List<Found> {
        val pm = context.packageManager
        val asked =
            actions.map { Intent(it) } +
                categories.map { Intent(Intent.ACTION_MAIN).addCategory(it) }
        val installed =
            asked
                .flatMap { pm.queryIntentActivities(it, 0) }
                .map { it.activityInfo.packageName }
                .distinct()
                .mapNotNull { p ->
                    try {
                        Found(
                            p,
                            pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString(),
                            pm.getApplicationIcon(p),
                        )
                    } catch (_: Exception) {
                        null
                    }
                }
        val files =
            dir.listFiles()
                .orEmpty()
                .filter { it.extension == "apk" }
                .mapNotNull { f ->
                    archive(f)?.let {
                        Found(
                            FILE + it.packageName,
                            pm.getApplicationLabel(it).toString(),
                            pm.getApplicationIcon(it),
                        )
                    }
                }
        return (installed + files).sortedBy { it.name.lowercase() }
    }

    fun name(id: String) = all().firstOrNull { it.id == id }?.name

    // Parsing a pack is slow, so keep the last one.
    private val open = LruCache<String, IconPack>(3)

    fun open(id: String): IconPack? = open.get(id) ?: read(id)?.also { open.put(id, it) }

    fun forget() = open.evictAll()

    private fun read(id: String): IconPack? =
        try {
            val pm = context.packageManager
            if (id.startsWith(FILE)) {
                val pkg = id.removePrefix(FILE)
                archive(File(dir, "$pkg.apk"))?.let {
                    IconPack(pkg, pm.getResourcesForApplication(it))
                }
            } else IconPack(id, pm.getResourcesForApplication(id))
        } catch (e: Exception) {
            Log.error("reading an icon pack", e)

            null
        }

    private fun archive(f: File) =
        context.packageManager.getPackageArchiveInfo(f.path, 0)?.applicationInfo?.apply {
            sourceDir = f.path
            publicSourceDir = f.path
        }

    /**
     * Keeps a pack from a file, and tells its id; null when it isn't one. Only its pictures are
     * ever used: no code in it runs. A bundle of several files, as some sites give, has the pack in
     * it as base.apk.
     */
    fun add(u: Uri): String? {
        val got = File(context.cacheDir, "pack.apk")
        try {
            context.contentResolver.openInputStream(u)!!.use { i ->
                got.outputStream().use { i.copyTo(it) }
            }
            if (archive(got) == null) {
                val inner = File(context.cacheDir, "base.apk")
                ZipFile(got).use { z ->
                    val e = z.getEntry("base.apk") ?: return null
                    z.getInputStream(e).use { i -> inner.outputStream().use { i.copyTo(it) } }
                }
                inner.renameTo(got)
            }
            val pkg = archive(got)?.packageName ?: return null
            val pack =
                IconPack(pkg, context.packageManager.getResourcesForApplication(archive(got)!!))
            if (pack.isEmpty) return null
            got.copyTo(File(dir, "$pkg.apk"), overwrite = true)
            forget()
            return FILE + pkg
        } catch (e: Exception) {
            Log.error("adding an icon pack", e)

            return null
        } finally {
            got.delete()
        }
    }

    fun remove(id: String) {
        File(dir, id.removePrefix(FILE) + ".apk").delete()
        forget()
        if (Prefs.iconPack.value == id) Prefs.iconPack.value = ""
    }
}

/**
 * An icon pack: which picture stands for which app, and a frame for the apps it has none for. Packs
 * of all launchers are made the same way.
 */
class IconPack(private val pkg: String, private val res: Resources) {
    private val names = HashMap<String, String>()
    private val calendars = HashMap<String, String>()
    private val backs = ArrayList<String>()
    private var mask: String? = null
    private var upon: String? = null
    private var scale = 1f

    init {
        parser("appfilter")?.let { x ->
            while (x.next() != XmlPullParser.END_DOCUMENT) if (
                x.eventType == XmlPullParser.START_TAG
            )
                when (x.name) {
                    "item" ->
                        component(x.getAttributeValue(null, "component"))?.let { c ->
                            x.getAttributeValue(null, "drawable")?.let { names.putIfAbsent(c, it) }
                        }
                    "calendar" ->
                        component(x.getAttributeValue(null, "component"))?.let { c ->
                            x.getAttributeValue(null, "prefix")?.let { calendars[c] = it }
                        }
                    "iconback" ->
                        for (i in 0 until x.attributeCount) if (
                            x.getAttributeName(i).startsWith("img")
                        )
                            backs += x.getAttributeValue(i)
                    "iconmask" ->
                        mask = x.getAttributeValue(null, "img1") ?: x.getAttributeValue(null, "img")
                    "iconupon" ->
                        upon = x.getAttributeValue(null, "img1") ?: x.getAttributeValue(null, "img")
                    "scale" ->
                        scale =
                            x.getAttributeValue(null, "factor")?.toFloatOrNull()?.coerceIn(.2f, 2f)
                                ?: 1f
                }
        }
    }

    // "ComponentInfo{package/class}", with the class sometimes written short.
    private fun component(s: String?): String? {
        val t = s?.substringAfter('{', "")?.substringBefore('}') ?: return null
        return ComponentName.unflattenFromString(t)?.flattenToString()
    }

    private fun parser(file: String): XmlPullParser? {
        val id = res.getIdentifier(file, "xml", pkg)
        if (id != 0) return res.getXml(id)
        return try {
            XmlPullParserFactory.newInstance().newPullParser().apply {
                setInput(res.assets.open("$file.xml"), "UTF-8")
            }
        } catch (_: Exception) {
            null
        }
    }

    fun drawable(name: String): Drawable? {
        val id =
            res.getIdentifier(name, "drawable", pkg).takeIf { it != 0 }
                ?: res.getIdentifier(name, "mipmap", pkg)
        return if (id == 0) null
        else
            try {
                res.getDrawableForDensity(id, Icons.density(), null)
            } catch (_: Exception) {
                null
            }
    }

    fun icon(c: ComponentName): Drawable? {
        val k = c.flattenToString()
        calendars[k]?.let { p ->
            drawable(p + Calendar.getInstance().get(Calendar.DAY_OF_MONTH))?.let {
                return it
            }
        }
        return names[k]?.let { drawable(it) }
    }

    val isEmpty
        get() = names.isEmpty() && backs.isEmpty() && mask == null && upon == null

    val hasCalendar
        get() = calendars.isNotEmpty()

    /** The pack's frame around an app it has no icon for; null when the pack brings none. */
    fun dress(own: Drawable): Bitmap? {
        if (backs.isEmpty() && mask == null && upon == null) return null
        val s = Icons.px
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val inner = Icons.plain(own, (s * scale).roundToInt().coerceAtLeast(1))
        val layer = c.saveLayer(null, null)
        c.drawBitmap(inner, (s - inner.width) / 2f, (s - inner.height) / 2f, null)
        mask
            ?.let { drawable(it) }
            ?.let {
                c.drawBitmap(
                    Icons.plain(it, s),
                    0f,
                    0f,
                    Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) },
                )
            }
        c.restoreToCount(layer)
        if (backs.isNotEmpty())
            drawable(
                    backs[
                        Math.floorMod(
                            inner.getPixel(inner.width / 2, inner.height / 2),
                            backs.size,
                        )]
                )
                ?.let {
                    c.drawBitmap(
                        Icons.plain(it, s),
                        0f,
                        0f,
                        Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER) },
                    )
                }
        upon?.let { drawable(it) }?.let { c.drawBitmap(Icons.plain(it, s), 0f, 0f, null) }
        return out
    }

    /** Everything in the pack, for choosing one by hand. */
    fun allNames(): List<String> {
        val out = LinkedHashSet<String>()
        parser("drawable")?.let { x ->
            while (x.next() != XmlPullParser.END_DOCUMENT) if (
                x.eventType == XmlPullParser.START_TAG && x.name == "item"
            )
                x.getAttributeValue(null, "drawable")?.let { out += it }
        }
        out += names.values
        return out.toList()
    }
}
