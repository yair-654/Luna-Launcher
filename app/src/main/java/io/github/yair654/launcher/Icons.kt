package io.github.yair654.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.abs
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
        if (Prefs.themed.value) inked = inks()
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
        val (back, ink) =
            if (Prefs.themed.value) inks() else 0xF2FFFFFF.toInt() to 0xFF191C20.toInt()
        pen.color = back
        c.drawPath(shapePath(Prefs.iconShape.value, area(s)), pen)
        pen.color = ink
        if (a == "drawer")
            for (x in -1..1) for (y in -1..1) {
                c.drawCircle(s / 2f + x * s * .17f, s / 2f + y * s * .17f, s * .05f, pen)
            }
        else
            context.getDrawable(Actions.icon(a))?.let { d ->
                val q = (s * .25f).roundToInt()
                d.setTint(ink)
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
     * An app's own icon in the chosen shape. Icons without a shape of their own stay as they are
     * unless asked.
     */
    fun shape(d: Drawable): Bitmap {
        if (Prefs.themed.value)
            oneColor(d)?.let {
                return it
            }
        val adaptive = d as? AdaptiveIconDrawable
        if (adaptive != null) {
            val all = layers(adaptive)
            // Some say they are made for shapes, and then draw a box on nothing.
            return (if (isFull(all)) null else cut(all))
                ?: masked { it.drawBitmap(all, 0f, 0f, null) }
        }
        val b = plain(d)
        cut(b, Prefs.iconReshape.value)?.let {
            return it
        }
        if (!Prefs.iconReshape.value) return b
        return masked { c ->
            c.drawColor(0xFFFFFFFF.toInt())
            val r = area(px)
            r.inset(r.width() * .16f, r.width() * .16f)
            c.drawBitmap(b, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    /**
     * Where the shape is in an icon of [s] pixels: 92% of it, like on most phones, so full icons
     * don't look bigger than others.
     */
    private fun area(s: Int) = RectF(s * .04f, s * .04f, s * .96f, s * .96f)

    /** What [draw] draws, cut to the icon shape. */
    private fun masked(draw: (Canvas) -> Unit): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        draw(c)
        c.drawPath(
            Path().apply {
                fillType = Path.FillType.INVERSE_WINDING
                addPath(shapePath(Prefs.iconShape.value, area(px)))
            },
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            },
        )
        return b
    }

    private fun drawLayer(c: Canvas, d: Drawable) {
        val r = area(px)
        val e = (r.width() * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt()
        val size = r.width().roundToInt()
        c.save()
        c.translate(r.left, r.top)
        d.setBounds(-e, -e, size + e, size + e)
        d.draw(c)
        c.restore()
    }

    private fun layers(d: AdaptiveIconDrawable) =
        Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            d.background?.let { drawLayer(c, it) }
            d.foreground?.let { drawLayer(c, it) }
        }

    /** Whether it reaches the corners and the sides, so nothing shows through at any shape. */
    private fun isFull(b: Bitmap): Boolean {
        val r = area(b.width)
        return listOf(.03f, .5f, .97f).all { y ->
            listOf(.03f, .5f, .97f).all { x ->
                b.getPixel((r.left + r.width() * x).toInt(), (r.top + r.height() * y).toInt()) ushr
                    24 > 200
            }
        }
    }

    /** Old apps have square icons, plain or with round corners. Those are cut to the shape too. */
    fun fit(b: Bitmap): Bitmap = cut(b) ?: b

    /** Null for an icon that isn't a box, or a circle when [circles] are wanted too. */
    private fun cut(b: Bitmap, circles: Boolean = false): Bitmap? {
        val w = b.width
        val h = b.height
        if (w < 8 || h < 8) return null
        val dots = IntArray(w * h)
        b.getPixels(dots, 0, w, 0, 0, w, h)
        fun solid(x: Int, y: Int) = dots[y * w + x] ushr 24 > 200
        // Its sides, past a shadow or anything small that sticks out.
        val down = IntArray(w)
        val across = IntArray(h)
        for (y in 0 until h) for (x in 0 until w) if (solid(x, y)) {
            down[x]++
            across[y]++
        }
        val l = down.indexOfFirst { it > h / 4 }
        val r = down.indexOfLast { it > h / 4 }
        val t = across.indexOfFirst { it > w / 4 }
        val d = across.indexOfLast { it > w / 4 }
        if (l < 0 || t < 0) return null
        val bw = r - l + 1
        val bh = d - t + 1
        if (bw < w * .6f || bh < h * .6f || minOf(bw, bh) < maxOf(bw, bh) * .85f) return null
        fun corners(k: Float): List<Pair<Int, Int>> {
            val x = (bw * k).toInt()
            val y = (bh * k).toInt()
            return listOf(l + x to t + y, r - x to t + y, l + x to d - y, r - x to d - y)
        }
        // A box is solid near its corners, however round they are, and a circle all along its edge.
        val round = corners(.12f).any { (x, y) -> !solid(x, y) }
        val circle =
            minOf(bw, bh) > maxOf(bw, bh) * .95f &&
                (0 until 24).all { n ->
                    val a = n * Math.PI / 12
                    solid(
                        (l + bw / 2f + Math.cos(a) * bw * .46f).toInt(),
                        (t + bh / 2f + Math.sin(a) * bh * .46f).toInt(),
                    )
                }
        if (round && !(circles && circle)) return null
        // A round part of something bigger isn't the whole icon.
        val beside = (0 until w).filter { it !in l..r }.sumOf { down[it] }
        if (beside > down.sum() * (if (round) .02f else .1f)) return null
        val corners = corners(if (round) .17f else .12f)
        val qx = (bw * .12f).toInt()
        val qy = (bh * .12f).toInt()
        val sides =
            (0..8).all { n ->
                if (round && n !in 3..5) return@all true
                val x = l + qx + (bw - 1 - 2 * qx) * n / 8
                val y = t + qy + (bh - 1 - 2 * qy) * n / 8
                solid(x, t + qy / 3) &&
                    solid(x, d - qy / 3) &&
                    solid(l + qx / 3, y) &&
                    solid(r - qx / 3, y)
            }
        if (!sides) return null
        // Without its edge and the shadow there, or they would show inside the new shape.
        val e = maxOf(1, (minOf(bw, bh) * .015f).roundToInt())
        fun inner(x: Int, y: Int) =
            solid(x, y) &&
                solid((x - e).coerceAtLeast(l), y) &&
                solid((x + e).coerceAtMost(r), y) &&
                solid(x, (y - e).coerceAtLeast(t)) &&
                solid(x, (y + e).coerceAtMost(d))
        val kept = IntArray(dots.size) { n -> if (inner(n % w, n / w)) dots[n] else 0 }
        val box = Bitmap.createBitmap(kept, w, h, Bitmap.Config.ARGB_8888)
        val s = px
        val area = area(s)
        val half = minOf(bw, bh) / 2f * .985f
        val x = (l + r + 1) / 2f
        val y = (t + d + 1) / 2f
        return masked { c ->
            // Where the shape has more of a corner than the icon had, that corner's color goes on.
            corners.forEachIndexed { n, (cx, cy) ->
                val left = if (n % 2 == 0) 0f else s / 2f
                val top = if (n < 2) 0f else s / 2f
                c.drawRect(
                    left,
                    top,
                    left + s / 2f,
                    top + s / 2f,
                    Paint().apply { color = dots[cy * w + cx] or (0xFF shl 24) },
                )
            }
            c.drawBitmap(
                box,
                Matrix().apply {
                    setRectToRect(
                        RectF(x - half, y - half, x + half, y + half),
                        area,
                        Matrix.ScaleToFit.FILL,
                    )
                },
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }
    }

    // One color for all icons

    /** The colors of one-color icons: what is behind the picture, and the picture. */
    private fun inks(): Pair<Int, Int> {
        val dark = Prefs.dark(context)
        if (Build.VERSION.SDK_INT >= 31 && Prefs.accent.value == "phone")
            return if (dark)
                context.getColor(android.R.color.system_neutral1_800) to
                    context.getColor(android.R.color.system_accent1_200)
            else
                context.getColor(android.R.color.system_accent1_100) to
                    context.getColor(android.R.color.system_accent1_700)
        val a = Accent.of(context, dark)
        val back = Accent.mix(a, if (dark) 0xFF1C1F22.toInt() else 0xFFFFFFFF.toInt(), .84f)
        return back to Accent.text(a, back)
    }

    private var inked: Pair<Int, Int>? = null

    /**
     * The wallpaper, or dark mode, may have changed the colors since the icons were drawn. Answers
     * whether they have to be drawn again.
     */
    fun recolor(): Boolean {
        val now = if (Prefs.themed.value) inks() else null
        if (now == inked) return false
        inked = now
        clear()
        return true
    }

    /** Null when the app brings no picture for this, and the user wants its own icon then. */
    private fun oneColor(d: Drawable): Bitmap? {
        val own =
            if (Build.VERSION.SDK_INT >= 33) (d as? AdaptiveIconDrawable)?.monochrome else null
        if (own == null && Build.VERSION.SDK_INT >= 33 && Prefs.themedRest.value == "own")
            return null
        val (back, ink) = inks()
        val picture = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        if (own != null) drawLayer(Canvas(picture), own.mutate())
        else {
            Canvas(picture).drawBitmap(outline(d), 0f, 0f, null)
        }
        return masked { c ->
            c.drawColor(back)
            c.drawBitmap(
                picture,
                0f,
                0f,
                Paint().apply { colorFilter = PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN) },
            )
        }
    }

    /**
     * A picture made of an ordinary icon: solid where it differs most from what is around its edge,
     * and clear where it is the same.
     */
    private fun outline(d: Drawable): Bitmap {
        val s = px
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val r = area(s)
        val all = if (d is AdaptiveIconDrawable) layers(d) else plain(d)
        if (d is AdaptiveIconDrawable && isFull(all)) c.drawBitmap(all, 0f, 0f, null)
        else {
            val box = cut(all)
            val dots = IntArray(s * s)
            all.getPixels(dots, 0, s, 0, 0, s, s)
            val seen = dots.filter { it ushr 24 > 200 }
            val light = seen.count { android.graphics.Color.luminance(it) > .8f } > seen.size * .8f
            // A white picture would be lost on white.
            c.drawColor(if (light && box == null) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            if (box != null) c.drawBitmap(box, 0f, 0f, null)
            else {
                r.inset(r.width() * .2f, r.width() * .2f)
                c.drawBitmap(all, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
        val dots = IntArray(s * s)
        b.getPixels(dots, 0, s, 0, 0, s, s)
        // The middles of the sides: inside every shape, and rarely part of the picture.
        val m = (s * .09f).toInt()
        val edge = listOf(m to s / 2, s - 1 - m to s / 2, s / 2 to m, s / 2 to s - 1 - m)
        fun around(n: Int) = edge.map { (x, y) -> dots[y * s + x] shr n and 255 }.sorted()[1]
        val er = around(16)
        val eg = around(8)
        val eb = around(0)
        val far =
            IntArray(dots.size) { n ->
                val p = dots[n]
                maxOf(
                    abs((p shr 16 and 255) - er),
                    abs((p shr 8 and 255) - eg),
                    abs((p and 255) - eb),
                )
            }
        val most = far.max().coerceAtLeast(24)
        for (n in dots.indices) {
            val k = ((far[n] / most.toFloat() - .12f) / .5f).coerceIn(0f, 1f)
            dots[n] = (255 * k).roundToInt() shl 24
        }
        return Bitmap.createBitmap(dots, s, s, Bitmap.Config.ARGB_8888)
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

    private val edges = HashMap<String, FloatArray>()

    /**
     * A shape's outline as x and y at each degree around its middle, clockwise from the right, with
     * its sides at -1 and 1.
     */
    fun edge(shape: String): FloatArray =
        edges.getOrPut(shape) {
            val line =
                android.graphics.PathMeasure(shapePath(shape, RectF(0f, 0f, 200f, 200f)), true)
            val out = FloatArray(720)
            val off = FloatArray(360) { 9f }
            val at = FloatArray(2)
            val steps = 7200
            for (i in 0 until steps) {
                line.getPosTan(line.length * i / steps, at, null)
                val x = at[0] / 100 - 1
                val y = at[1] / 100 - 1
                val turn = (Math.toDegrees(kotlin.math.atan2(y, x).toDouble()) + 360) % 360
                val n = turn.roundToInt() % 360
                val d = kotlin.math.abs(turn - turn.roundToInt()).toFloat()
                if (d < off[n]) {
                    off[n] = d
                    out[n * 2] = x
                    out[n * 2 + 1] = y
                }
            }
            out
        }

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
