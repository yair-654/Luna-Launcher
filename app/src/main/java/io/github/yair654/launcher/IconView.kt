package io.github.yair654.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How icons look in one place: the home screen, the dock, the drawer and folders each have their
 * own.
 */
class Look(
    val icon: Int,
    val label: Boolean,
    val sp: Int,
    val color: Int,
    val shadow: Boolean,
    val lines: Int = 1,
    val row: Boolean = false,
) {
    companion object {
        /** The size at 100%, in dp. The same as Nova's, so a size there means the same here. */
        const val BASE = 48

        private fun size(percent: Int) = (BASE * percent / 100f).dp.roundToInt()

        fun desk() =
            Look(
                size(Prefs.deskIcon.value),
                Prefs.deskLabels.value,
                Prefs.deskLabelSize.value,
                Prefs.deskLabelColor.value,
                Prefs.deskShadow.value,
            )

        fun dock() =
            Look(
                size(Prefs.dockIcon.value),
                Prefs.dockLabels.value,
                Prefs.dockLabelSize.value,
                Prefs.deskLabelColor.value,
                Prefs.deskShadow.value,
            )

        fun drawer(text: Int) =
            Look(
                size(Prefs.drawerIcon.value),
                Prefs.drawerLabels.value || Prefs.drawerStyle.value == "list",
                Prefs.drawerLabelSize.value,
                text,
                false,
                Prefs.drawerLines.value,
                Prefs.drawerStyle.value == "list",
            )

        fun folder(text: Int) =
            Look(
                size(Prefs.deskIcon.value),
                Prefs.folderLabels.value,
                Prefs.deskLabelSize.value,
                text,
                false,
            )
    }
}

/** An icon with its name and notification dot. */
class IconView(c: Context) : View(c) {
    var item: Item? = null
        private set

    var app: AppInfo? = null
        private set

    var look = Look.desk()
        private set

    var label = ""
        private set

    private var pic: Bitmap? = null
    private var kids: Array<Bitmap?> = emptyArray()
    /** Which of the folder's apps those are. */
    private var shown: List<Int> = emptyList()
    private var text: StaticLayout? = null
    private var dots = 0
    private var dim = false
    /**
     * Drawn as an open ring when something held above would make a folder with it, or go into it.
     */
    var inviting = 0f
        set(v) {
            field = v
            invalidate()
        }

    var words = 1f
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    /** Only its name shows: the picture is in the open folder, or on its way to or from it. */
    var hollow = false
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    /** While several things are being chosen: whether this one is. Null at any other time. */
    var chosen: Boolean? = null
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var token = 0
    /**
     * Made up, for the previews in settings: what is in a folder, how many notifications, and a
     * name.
     */
    var sample: List<Item>? = null
    var count: Int? = null
    var caption: String? = null

    init {
        isClickable = true
        isFocusable = true
        defaultFocusHighlightEnabled = true
    }

    /**
     * Whether it is drawn as a folder. A cover folder isn't, and nothing about it says otherwise.
     */
    val showsFolder
        get() = item?.let { it.isFolder && !it.cover } ?: false

    fun bind(i: Item, l: Look) {
        item = i
        app = null
        look = l
        refresh()
    }

    fun bind(a: AppInfo, l: Look) {
        app = a
        item = null
        look = l
        refresh()
    }

    fun refresh() {
        val t = ++token
        val i = item
        val a = app
        dim = false
        fun got(b: Bitmap) {
            if (t == token) {
                pic = b
                invalidate()
            }
        }
        if (a != null) {
            label = a.label
            kids = emptyArray()
            Icons.app(a, ::got)
            dim = Apps.paused(a)
        } else if (i != null) {
            label = labelOf(i)
            if (i.isFolder) {
                val inside = sample ?: Store.seen(i)
                val own = i.icon
                if (own != null || i.cover || Prefs.folderPreview.value == "first") {
                    kids = emptyArray()
                    if (own != null) Icons.item(i, ::got)
                    else inside.firstOrNull()?.let { Icons.item(it, ::got) } ?: run { pic = null }
                } else {
                    pic = null
                    shown =
                        when (Prefs.folderPreview.value) {
                            "full" -> FolderPanel.corner(inside.size)
                            "grid9" -> (0 until 9).toList()
                            "stack",
                            "line" -> listOf(0, 1, 2)
                            else -> listOf(0, 1, 2, 3)
                        }.filter { it < inside.size }
                    val show = shown.map { inside[it] }
                    if (kids.size != show.size) kids = arrayOfNulls(show.size)
                    show.forEachIndexed { n, k ->
                        Icons.item(k) { b ->
                            if (t == token && n < kids.size) {
                                kids[n] = b
                                invalidate()
                            }
                        }
                    }
                }
            } else {
                kids = emptyArray()
                Icons.item(i, ::got)
                if (i.kind == Kind.APP) Apps.of(i)?.let { dim = Apps.paused(it) }
            }
        }
        caption?.let { label = it }
        contentDescription = label
        text = null
        redot()
        invalidate()
    }

    fun redot() {
        val n = count ?: item?.let { Dots.item(it) } ?: app?.let { Dots.app(it) } ?: 0
        if (n != dots) {
            dots = n
            invalidate()
        }
    }

    private fun layoutText(w: Int) {
        pen.textSize = look.sp * resources.displayMetrics.scaledDensity
        pen.typeface = Typeface.create(Prefs.font.value, Typeface.NORMAL)
        pen.color = look.color
        if (look.shadow) pen.setShadowLayer(3f.dp, 0f, 1f.dp, 0x99000000.toInt())
        else pen.clearShadowLayer()
        text =
            StaticLayout.Builder.obtain(label, 0, label.length, pen, max(1, w))
                .setAlignment(
                    if (look.row) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER
                )
                .setMaxLines(look.lines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .build()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        text = null
    }

    /**
     * The picture's place in the view. The picture and its name are centered together, so a page of
     * them is evenly spaced.
     */
    fun iconRect(): RectF {
        val w = width.toFloat()
        val h = height.toFloat()
        if (look.row) {
            val s = min(look.icon.toFloat(), h - 8.dp)
            val x = if (layoutDirection == LAYOUT_DIRECTION_RTL) w - 16.dp - s else 16f.dp
            return RectF(x, (h - s) / 2, x + s, (h + s) / 2)
        }
        if (look.label && text == null) layoutText((w - 6.dp).roundToInt())
        val textH = if (look.label) lineRoom() else 0f
        val s = min(look.icon.toFloat(), min(w - 2.dp, h - textH - 2.dp)).coerceAtLeast(8f.dp)
        val top = (h - s - textH) / 2
        return RectF((w - s) / 2, top, (w + s) / 2, top + s)
    }

    // Reserve room for all name lines, so icons in a row stay aligned.
    private fun lineRoom(): Float {
        val f = pen.fontMetrics
        return (f.descent - f.ascent) * look.lines + 5.dp
    }

    override fun onDraw(c: Canvas) {
        val r = iconRect()
        if (isPressed) {
            c.save()
            c.scale(.93f, .93f, r.centerX(), r.centerY())
        }
        if (!hollow) drawPicture(c, r)
        if (marked) drawMark(c, r)
        if (isPressed) c.restore()
        if (chosen != null) drawCheck(c, r, chosen == true)
        else if (dots > 0 && (!hollow || words > 0)) {
            if (hollow) {
                c.saveLayerAlpha(null, (255 * words).roundToInt())
                drawDot(c, r)
                c.restore()
            } else drawDot(c, r)
        }
        if (look.label) {
            val t =
                text
                    ?: run {
                        layoutText(
                            (if (look.row) width - look.icon - 48.dp else width - 6.dp).toInt()
                        )
                        text!!
                    }
            c.save()
            if (look.row)
                c.translate(
                    if (layoutDirection == LAYOUT_DIRECTION_RTL) 16f.dp else r.right + 16.dp,
                    (height - t.height) / 2f,
                )
            else c.translate(3f.dp, r.bottom + 5.dp)
            pen.alpha = (Color.alpha(look.color) * words).roundToInt()
            if (words > 0) t.draw(c)
            c.restore()
        }
    }

    fun drawPicture(c: Canvas, r: RectF) {
        paint.alpha = if (dim) 110 else 255
        if (inviting > 0) {
            paint.color = 0x59FFFFFF
            val g = r.width() * .16f * inviting
            c.drawPath(
                Icons.shapePath(
                    Icons.folderShape(),
                    RectF(r.left - g, r.top - g, r.right + g, r.bottom + g),
                ),
                paint,
            )
            paint.color = Color.BLACK
            paint.alpha = 255
        }
        if (item?.isFolder == true && pic == null && (kids.isNotEmpty() || showsFolder)) {
            drawFolder(c, r)
            return
        }
        pic?.let { c.drawBitmap(it, null, r, paint) }
    }

    private val marked
        get() = item?.let { it.isFolder && it.cover && it.marked } == true

    /** The optional mark of a cover folder: two short lines under the icon's corner. */
    private fun drawMark(c: Canvas, r: RectF) {
        paint.color = Color.WHITE
        paint.alpha = if (hollow) (255 * words).roundToInt() else 255
        paint.strokeWidth = 2f.dp
        paint.strokeCap = Paint.Cap.ROUND
        val x = r.centerX()
        val y = r.bottom + 1.dp
        val q = r.width() * .1f
        c.drawLine(x - q, y, x, y - q * .7f, paint)
        c.drawLine(x, y - q * .7f, x + q, y, paint)
    }

    private fun drawFolder(c: Canvas, r: RectF) {
        val s = r.width()
        if (Prefs.folderShape.value != "none") {
            // Same size and shape as app icons, with a thin outline.
            val back = RectF(r).apply { inset(s * MARGIN, s * MARGIN) }
            val color = Prefs.folderBack.value
            paint.color = color
            c.drawPath(Icons.shapePath(Icons.folderShape(), back), paint)
            if (Prefs.folderFrame.value) {
                val h = max(1f, 1f.dp)
                back.inset(h / 2, h / 2)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = h
                paint.color = frame(color)
                c.drawPath(Icons.shapePath(Icons.folderShape(), back), paint)
                paint.style = Paint.Style.FILL
            }
        }
        paint.color = Color.BLACK
        paint.alpha = 255
        val cut = Prefs.folderPreview.value == "full" && Prefs.folderShape.value != "none"
        c.save()
        if (cut)
            c.clipPath(
                Icons.shapePath(
                    Icons.folderShape(),
                    RectF(r).apply { inset(s * MARGIN + 1f.dp, s * MARGIN + 1f.dp) },
                )
            )
        for (n in kids.indices.reversed()) kids[n]?.let {
            c.drawBitmap(it, null, spot(n, kids.size, r), paint)
        }
        c.restore()
    }

    private fun spot(n: Int, of: Int, r: RectF): RectF =
        place(n, of, r).apply {
            // In the same direction as the open folder.
            if (Words.direction == LAYOUT_DIRECTION_RTL) offset(2 * (r.centerX() - centerX()), 0f)
        }

    private fun place(n: Int, of: Int, r: RectF): RectF {
        // The rounder the background, the more room its corners take.
        val z =
            r.width() *
                if (Prefs.folderShape.value == "none") .96f
                else .8f - .26f * Icons.roundness(Icons.folderShape())
        val x0 = r.centerX() - z / 2
        val y0 = r.centerY() - z / 2
        fun at(x: Float, y: Float, s: Float) = RectF(x, y, x + s, y + s)
        return when (Prefs.folderPreview.value) {
            "full" -> {
                val w = r.width()
                val k = w * if (of == 1) .52f else .39f
                val (x, y) =
                    when (of) {
                        1 -> 0f to 0f
                        2 -> (if (n == 0) -.235f else .235f) to 0f
                        3 -> if (n == 0) 0f to -.25f else (if (n == 1) -.235f else .235f) to .16f
                        else -> (if (n % 2 == 0) -.23f else .23f) to (if (n < 2) -.23f else .23f)
                    }
                at(r.centerX() + x * w - k / 2, r.centerY() + y * w - k / 2, k)
            }
            "stack" -> {
                val k = z * (.78f - n * .1f)
                at(x0 + n * z * .2f, r.centerY() - k / 2 - n * z * .04f, k)
            }
            "line" -> {
                val k = z / 3f
                at(
                    r.centerX() - k * of / 2f + n * k + k * .04f,
                    r.centerY() - k / 2 + k * .04f,
                    k * .92f,
                )
            }
            else -> {
                val side = if (Prefs.folderPreview.value == "grid9") 3 else 2
                val k = z / side
                // Center them when there are fewer.
                val used = (of + side - 1) / side
                val drop = (side - used) * k / 2
                at(x0 + (n % side) * k + k * .05f, y0 + drop + (n / side) * k + k * .05f, k * .9f)
            }
        }
    }

    /** Where app n is in this folder's picture now, or null when it isn't in it. */
    fun small(n: Int): RectF? =
        if (kids.isEmpty()) iconRect().takeIf { n == 0 }
        else shown.indexOf(n).takeIf { it in kids.indices }?.let { spot(it, kids.size, iconRect()) }

    private fun drawCheck(c: Canvas, r: RectF, on: Boolean) {
        val q = 10f.dp
        val x = r.right - q * .7f
        val y = r.top + q * .7f
        paint.color = 0x66000000
        c.drawCircle(x, y, q + 1.dp, paint)
        paint.color = if (on) Accent.of(context, true) else 0x40000000
        c.drawCircle(x, y, q, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f.dp
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = if (on) Accent.on(Accent.of(context, true)) else Color.WHITE
        if (on) {
            c.drawLine(x - q * .4f, y + q * .05f, x - q * .1f, y + q * .35f, paint)
            c.drawLine(x - q * .1f, y + q * .35f, x + q * .45f, y - q * .3f, paint)
        } else c.drawCircle(x, y, q - 1.dp, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
    }

    private fun drawDot(c: Canvas, r: RectF) {
        val number = Prefs.dots.value == "count"
        val rad = r.width() * (if (number) .165f else .105f) * Prefs.dotSize.value / 100f
        val corner = Prefs.dotCorner.value
        val x = if (corner.endsWith("r")) r.right - rad * .9f else r.left + rad * .9f
        val y = if (corner.startsWith("t")) r.top + rad * .9f else r.bottom - rad * .9f
        paint.color = 0x40000000
        c.drawCircle(x, y + 1.dp, rad + .5f.dp, paint)
        paint.color = Prefs.dotColor.value
        c.drawCircle(x, y, rad, paint)
        if (number) {
            val s = if (dots > 99) "99+" else dots.toString()
            paint.color = if (light(Prefs.dotColor.value)) 0xFF111111.toInt() else Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = rad * (if (s.length > 2) .85f else 1.2f)
            paint.typeface = Typeface.DEFAULT_BOLD
            c.drawText(s, x, y - (paint.ascent() + paint.descent()) / 2, paint)
        }
        paint.color = Color.BLACK
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    /** The picture alone, to be carried by a finger or grown into an app. */
    fun snapshot(): Bitmap {
        val r = iconRect()
        val s = r.width().roundToInt().coerceAtLeast(1)
        return Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888).also {
            drawPicture(Canvas(it), RectF(0f, 0f, s.toFloat(), s.toFloat()))
        }
    }

    companion object {
        /** Around a folder's background, as app icons have some too. */
        const val MARGIN = .04f

        /** The thin outline of a folder of that color. */
        fun frame(back: Int) =
            (if (light(back)) 0xFFFFFF
            else Accent.mix(back or 0xFF000000.toInt(), Color.WHITE, .5f) and 0xFFFFFF) or
                (0x8C shl 24)

        fun light(c: Int) = Color.red(c) * .299 + Color.green(c) * .587 + Color.blue(c) * .114 > 150

        /** A cover folder without a name of its own is called what its cover is called. */
        fun labelOf(i: Item): String =
            i.title?.takeIf { it.isNotEmpty() }
                ?: when (i.kind) {
                    Kind.APP -> Apps.of(i)?.label ?: ""
                    Kind.SHORTCUT ->
                        Apps.shortcut(i.target, i.extra, i.user)?.shortLabel?.toString() ?: ""
                    Kind.LINK ->
                        if (i.extra.startsWith("action:")) Actions.label(i.extra.drop(7)) else ""
                    Kind.FOLDER ->
                        if (i.cover) Store.seen(i).firstOrNull()?.let { labelOf(it) } ?: "" else ""
                    else -> ""
                }
    }
}
