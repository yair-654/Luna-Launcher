package io.github.yair654.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Loads and draws icons: from the icon pack, the user's own image, or the app. */
object Icons {
    private lateinit var context: Context
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)
    private val cache =
        object : LruCache<String, Bitmap>(48 * 1024) {
            override fun sizeOf(k: String, b: Bitmap) = b.byteCount / 1024 + 1
        }
    private var pack: IconPack? = null
    private var packFor: String? = null
    /** Goes up when all icons change, so results for the old look are dropped. */
    @Volatile private var age = 0
    /** Rendered once at the largest size in use, and scaled down where needed. */
    val px
        get() =
            (context.resources.displayMetrics.density *
                    52 *
                    maxOf(100, Prefs.deskIcon.value, Prefs.dockIcon.value, Prefs.drawerIcon.value) /
                    100)
                .roundToInt()
                .coerceAtMost(400)

    fun init(c: Context) {
        context = c
    }

    fun clear() {
        age++
        cache.evictAll()
        IconPacks.forget()
        synchronized(this) {
            pack = null
            packFor = null
        }
    }

    fun forget(pkg: String) {
        cache
            .snapshot()
            .keys
            .filter { it.startsWith("$pkg/") || it.startsWith("s:$pkg/") }
            .forEach { cache.remove(it) }
    }

    fun forgetKey(key: String) {
        cache.remove(key)
    }

    private fun load(key: String, make: () -> Bitmap?, done: (Bitmap) -> Unit) {
        cache.get(key)?.let {
            done(it)
            return
        }
        val a = age
        pool.execute {
            val b =
                cache.get(key)
                    ?: try {
                        make()
                    } catch (e: Exception) {
                        Log.error("drawing an icon", e)
                        null
                    } catch (e: OutOfMemoryError) {
                        Log.error("drawing an icon", e)
                        null
                    }
                    ?: return@execute
            main.post {
                if (a == age) {
                    cache.put(key, b)
                    done(b)
                }
            }
        }
    }

    fun app(a: AppInfo, done: (Bitmap) -> Unit) = load(a.key, { drawApp(a) }, done)

    /** The icon of anything on the home screen that isn't a folder or a widget. */
    fun item(i: Item, done: (Bitmap) -> Unit) {
        i.icon?.let { own ->
            load(
                "own:${i.id}:${own.contentHashCode()}",
                { BitmapFactory.decodeByteArray(own, 0, own.size)?.let { fit(it) } },
                done,
            )
            return
        }
        when (i.kind) {
            Kind.APP -> Apps.of(i)?.let { app(it, done) } ?: load("missing", { missing() }, done)
            Kind.SHORTCUT ->
                load(
                    "s:${i.target}/${i.extra}|${i.user}",
                    {
                        Apps.shortcut(i.target, i.extra, i.user)?.let { s ->
                            Apps.launcher.getShortcutIconDrawable(s, density())?.let { shape(it) }
                        } ?: missing()
                    },
                    done,
                )
            Kind.LINK ->
                if (i.extra.startsWith("action:")) load(i.extra, { action(i.extra.drop(7)) }, done)
                else load("missing", { missing() }, done)
            else -> load("missing", { missing() }, done)
        }
    }

    /** The icon of one of the launcher's own actions: a picture of what it does. */
    private fun action(a: String): Bitmap {
        val s = px
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        val m = s * .04f
        pen.color = 0xF2FFFFFF.toInt()
        c.drawPath(shapePath(Prefs.iconShape.value, RectF(m, m, s - m, s - m)), pen)
        pen.color = 0xFF191C20.toInt()
        if (a == "drawer")
            for (x in -1..1) for (y in -1..1) {
                c.drawCircle(s / 2f + x * s * .17f, s / 2f + y * s * .17f, s * .05f, pen)
            }
        else
            context.getDrawable(Actions.icon(a))?.let { d ->
                val q = (s * .25f).roundToInt()
                d.setTint(0xFF15181B.toInt())
                d.setBounds(q, q, s - q, s - q)
                d.draw(c)
            }
        return b
    }

    fun density() = context.resources.displayMetrics.densityDpi.let { if (it >= 480) 640 else 480 }

    /** The app's icon without the one the user chose for it, for going back to it. */
    fun own(a: AppInfo, done: (Bitmap) -> Unit) = load("${a.key}#own", { drawOwn(a) }, done)

    private fun drawApp(a: AppInfo): Bitmap {
        Apps.edit(a.key)
            ?.optString("icon")
            ?.takeIf { it.isNotEmpty() }
            ?.let { chosen(it) }
            ?.let {
                return badge(it, a)
            }
        return drawOwn(a)
    }

    private fun drawOwn(a: AppInfo): Bitmap {
        val p = pack()
        p?.icon(a.cn)?.let {
            return badge(plain(it), a)
        }
        val own = a.info?.getIcon(density()) ?: context.packageManager.defaultActivityIcon
        return badge(p?.dress(own) ?: shape(own), a)
    }

    /**
     * A chosen icon, kept as text: "pack:<package>:<drawable>", or a picture of the user's as
     * base64.
     */
    fun chosen(ref: String): Bitmap? =
        when {
            ref.startsWith("pack:") ->
                ref.split(":")
                    .takeIf { it.size == 3 }
                    ?.let { (_, pkg, name) ->
                        IconPacks.open(pkg)?.drawable(name)?.let { plain(it) }
                    }
            ref.startsWith("img:") ->
                android.util.Base64.decode(ref.drop(4), android.util.Base64.NO_WRAP).let {
                    BitmapFactory.decodeByteArray(it, 0, it.size)?.let { b -> fit(b) }
                }
            else -> null
        }

    private fun badge(b: Bitmap, a: AppInfo): Bitmap {
        if (!a.work) return b
        val d =
            context.packageManager.getUserBadgedIcon(
                android.graphics.drawable.BitmapDrawable(context.resources, b),
                a.user,
            )
        return plain(d)
    }

    fun plain(d: Drawable, size: Int = px): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val iw = d.intrinsicWidth
        val ih = d.intrinsicHeight
        val k = if (iw > 0 && ih > 0) size.toFloat() / maxOf(iw, ih) else 0f
        val w = if (k > 0) (iw * k).roundToInt() else size
        val h = if (k > 0) (ih * k).roundToInt() else size
        d.setBounds((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2)
        d.draw(Canvas(b))
        return b
    }

    /**
     * An app's own icon in the chosen shape. Icons that aren't made for shapes stay as they are
     * unless asked.
     */
    private fun shape(d: Drawable): Bitmap {
        val s = px
        val adaptive = d as? AdaptiveIconDrawable
        if (adaptive == null && !Prefs.iconReshape.value) return fit(plain(d))
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        // The shape is 92% of the icon, like on most phones, so full icons don't look bigger than
        // others.
        val m = s * 0.04f
        val area = RectF(m, m, s - m, s - m)
        val mask =
            if (Prefs.iconShape.value == "system") systemPath(area)
            else shapePath(Prefs.iconShape.value, area)
        val layer = c.saveLayer(null, null)
        c.save()
        c.translate(area.left, area.top)
        if (adaptive != null) {
            val size = area.width()
            val extra = (size * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt()
            for (part in listOf(adaptive.background, adaptive.foreground)) {
                part ?: continue
                part.setBounds(-extra, -extra, size.roundToInt() + extra, size.roundToInt() + extra)
                part.draw(c)
            }
        } else {
            c.drawColor(0xFFFFFFFF.toInt())
            val inner = plain(d, (area.width() * 0.68f).roundToInt())
            c.drawBitmap(
                inner,
                (area.width() - inner.width) / 2,
                (area.height() - inner.height) / 2,
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }
        c.restore()
        c.drawPath(
            Path().apply {
                fillType = Path.FillType.INVERSE_WINDING
                addPath(mask)
            },
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            },
        )
        c.restoreToCount(layer)
        return b
    }

    /** Old apps have plain square icons. Cut those to the icon shape too. */
    fun fit(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        if (w < 8 || h < 8) return b
        // Where the picture itself begins, in from each side along its middle.
        fun solid(x: Int, y: Int) = b.getPixel(x, y) ushr 24 > 200
        val l = (0 until w).firstOrNull { solid(it, h / 2) } ?: return b
        val r = (w - 1 downTo 0).first { solid(it, h / 2) }
        val t = (0 until h).firstOrNull { solid(w / 2, it) } ?: return b
        val d = (h - 1 downTo 0).first { solid(w / 2, it) }
        val bw = r - l + 1
        val bh = d - t + 1
        if (bw < w * .6f || bh < h * .6f || minOf(bw, bh) < maxOf(bw, bh) * .85f) return b
        val q = maxOf(1, (minOf(bw, bh) * .06f).toInt())
        if (
            listOf(l + q to t + q, r - q to t + q, l + q to d - q, r - q to d - q).any { (x, y) ->
                !solid(x, y)
            }
        )
            return b
        val s = px
        val m = s * .04f
        val area = RectF(m, m, s - m, s - m)
        val shader =
            android.graphics
                .BitmapShader(
                    b,
                    android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP,
                )
                .apply {
                    setLocalMatrix(
                        Matrix().apply {
                            setRectToRect(
                                ((l + r + 1) / 2f to (t + d + 1) / 2f).let { (x, y) ->
                                    val z = minOf(bw, bh) / 2f - .5f
                                    RectF(x - z, y - z, x + z, y + z)
                                },
                                area,
                                Matrix.ScaleToFit.FILL,
                            )
                        }
                    )
                }
        return Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888).also {
            Canvas(it)
                .drawPath(
                    shapePath(Prefs.iconShape.value, area),
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        this.shader = shader
                    },
                )
        }
    }

    /** The two layers of an icon made for shapes, as one square: the part of them that shows. */
    fun layers(back: Bitmap, front: Bitmap): Bitmap {
        val s = px
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val e = s * AdaptiveIconDrawable.getExtraInsetFraction()
        val all = RectF(-e, -e, s + e, s + e)
        Canvas(out).apply {
            val p = Paint(Paint.FILTER_BITMAP_FLAG)
            drawBitmap(back, null, all, p)
            drawBitmap(front, null, all, p)
        }
        return out
    }

    /** The shape behind a folder's small icons. */
    fun folderShape() =
        Prefs.folderShape.value.let {
            if (it == "icon" || it == "none") Prefs.iconShape.value else it
        }

    private val rounds = HashMap<String, Float>()

    /** How round a shape's corners are, from 0 for a square to .5 for a circle. */
    fun roundness(shape: String): Float =
        rounds
            .getOrPut(shape) {
                val r =
                    android.graphics.Region().apply {
                        setPath(
                            shapePath(shape, RectF(0f, 0f, 200f, 200f)),
                            android.graphics.Region(0, 0, 200, 200),
                        )
                    }
                ((0 until 100).firstOrNull { r.contains(it, it) } ?: 0) / 200f / .293f
            }
            .coerceIn(0f, .5f)

    private fun systemPath(r: RectF) =
        Path(AdaptiveIconDrawable(ColorDrawable(0), null).iconMask).apply {
            transform(
                Matrix().apply {
                    setRectToRect(RectF(0f, 0f, 100f, 100f), r, Matrix.ScaleToFit.FILL)
                }
            )
        }

    fun shapePath(name: String, r: RectF): Path =
        Path().apply {
            val w = r.width()
            when (name) {
                "square" -> addRoundRect(r, w * .06f, w * .06f, Path.Direction.CW)
                "rounded" -> addRoundRect(r, w * .22f, w * .22f, Path.Direction.CW)
                "teardrop" -> {
                    val q = w * .5f
                    addRoundRect(
                        r,
                        floatArrayOf(q, q, q, q, w * .12f, w * .12f, q, q),
                        Path.Direction.CW,
                    )
                }
                "squircle" -> {
                    // x^4 + y^4 = 1, walked round in small steps.
                    for (i in 0 until 90) {
                        val t = Math.toRadians(i * 4.0)
                        fun p(v: Double) = Math.signum(v) * Math.sqrt(Math.abs(v))
                        val x = r.centerX() + (p(Math.cos(t)) * w / 2).toFloat()
                        val y = r.centerY() + (p(Math.sin(t)) * w / 2).toFloat()
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                "system" -> addPath(systemPath(r))
                else -> addOval(r, Path.Direction.CW)
            }
        }

    private fun missing(): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val r = RectF(px * .1f, px * .1f, px * .9f, px * .9f)
        Canvas(b)
            .drawPath(
                shapePath("squircle", r),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x66FFFFFF
                    style = Paint.Style.STROKE
                    strokeWidth = px * .04f
                    pathEffect =
                        android.graphics.DashPathEffect(floatArrayOf(px * .1f, px * .07f), 0f)
                },
            )
        return b
    }

    fun picture(d: Drawable): ByteArray = bytes(plain(d))

    fun bytes(b: Bitmap): ByteArray =
        ByteArrayOutputStream()
            .also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            .toByteArray()

    // Icon packs

    private fun pack(): IconPack? =
        synchronized(this) {
            val want = Prefs.iconPack.value
            if (packFor != want) {
                packFor = want
                pack = if (want.isEmpty()) null else IconPacks.open(want)
            }
            pack
        }

    /** Calendar icons show today's date, so they are drawn again when the day changes. */
    fun newDay() {
        if (pack()?.hasCalendar == true) clear()
    }
}
