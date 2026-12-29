package io.github.yair654.launcher

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** A list of anything, each row made and filled by the caller. */
class Rows<T>(
    var items: List<T>,
    private val make: (ViewGroup) -> View,
    private val fill: (View, T) -> Unit,
) : RecyclerView.Adapter<Rows.H>() {
    class H(v: View) : RecyclerView.ViewHolder(v)

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(p: ViewGroup, t: Int) = H(make(p))

    override fun onBindViewHolder(h: H, n: Int) = fill(h.itemView, items[n])

    fun show(l: List<T>) {
        items = l
        @Suppress("NotifyDataSetChanged") notifyDataSetChanged()
    }
}

/**
 * The screens for choosing something: an app, what a gesture does, an icon, a color. Home and
 * settings both use them.
 */
class Pickers(private val a: Activity) {
    private val ui = Ui(a)
    private val p = ui.p

    fun full(title: String, make: LinearLayout.(Dialog) -> Unit): Dialog {
        val d =
            Dialog(
                a,
                if (p.dark) android.R.style.Theme_Material_NoActionBar
                else android.R.style.Theme_Material_Light_NoActionBar,
            )
        val col = ui.column().apply { setBackgroundColor(p.bg) }
        col.addView(
            ui.text(title, 30f, p.ink, true).apply { setPadding(24.dp, 28.dp, 24.dp, 10.dp) }
        )
        col.make(d)
        col.setOnApplyWindowInsetsListener { v, i ->
            val b = Ui.bars(i)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            i
        }
        d.setContentView(col)
        d.window!!.apply {
            setBackgroundDrawable(ColorDrawable(p.bg))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            Ui.edgeToEdge(this)
            lightBars(this, !p.dark)
        }
        d.show()
        return d
    }

    private fun appRow() =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24.dp, 9.dp, 24.dp, 9.dp)
            background = ui.press()
            isFocusable = true
            layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            addView(ImageView(a), LinearLayout.LayoutParams(44.dp, 44.dp))
            addView(
                ui.text("", 16f),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginStart = 16.dp
                    marginEnd = 12.dp
                },
            )
        }

    private fun fillApp(v: View, app: AppInfo) {
        v as LinearLayout
        val im = v.getChildAt(0) as ImageView
        (v.getChildAt(1) as TextView).text = app.label
        v.tag = app.key
        im.setImageBitmap(null)
        Icons.app(app) { if (v.tag == app.key) im.setImageBitmap(it) }
    }

    /** One app. [from] is the visible list unless the caller already passed the lock. */
    fun app(title: String, from: List<AppInfo> = Apps.visible, picked: (AppInfo) -> Unit) =
        full(title) { d ->
            val rows =
                Rows<AppInfo>(from, { appRow() }) { v, x ->
                    fillApp(v, x)
                    v.setOnClickListener {
                        d.dismiss()
                        picked(x)
                    }
                }
            addView(
                ui.field("", words(R.string.find_an_app), p.card) { q ->
                    rows.show(if (q.isBlank()) from else Search.apps(q, from))
                }
            )
            addView(
                RecyclerView(a).apply {
                    layoutManager = LinearLayoutManager(a)
                    adapter = rows
                },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
            )
        }

    /**
     * Several apps, each with a switch. Told the whole choice when closed. Chosen ones come first.
     */
    fun apps(
        title: String,
        from: List<AppInfo>,
        now: Collection<String>,
        about: String? = null,
        done: (List<String>) -> Unit,
    ): Dialog {
        val on = LinkedHashSet(now)
        val first = from.sortedByDescending { it.key in on }
        return full(title) { d ->
                if (about != null) addView(ui.note(about))
                val rows =
                    Rows<AppInfo>(first, { appRow().apply { addView(Toggle(a, false, p)) } }) { v, x
                        ->
                        // The switch is made anew for each app, so a reused row never shows a
                        // switch moving by itself.
                        v as LinearLayout
                        v.removeViewAt(2)
                        val s = Toggle(a, x.key in on, p)
                        v.addView(s)
                        fillApp(v, x)
                        v.contentDescription =
                            words(if (x.key in on) R.string.is_on else R.string.is_off, x.label)
                        v.setOnClickListener {
                            if (!on.remove(x.key)) on += x.key
                            s.set(x.key in on)
                            v.contentDescription =
                                words(if (x.key in on) R.string.is_on else R.string.is_off, x.label)
                        }
                    }
                addView(
                    ui.field("", words(R.string.find_an_app), p.card) { q ->
                        rows.show(if (q.isBlank()) first else Search.apps(q, from))
                    }
                )
                addView(
                    RecyclerView(a).apply {
                        layoutManager = LinearLayoutManager(a)
                        adapter = rows
                    },
                    LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
                )
                addView(
                    ui.button(words(R.string.done), true) { d.dismiss() },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        setMargins(20.dp, 10.dp, 20.dp, 14.dp)
                    },
                )
            }
            .apply { setOnDismissListener { done(on.toList()) } }
    }

    /** What a gesture or a swipe on an icon does. */
    fun action(title: String, now: String, picked: (String) -> Unit) =
        ui.sheet(title) { d ->
            fun pick(s: String) {
                d.dismiss()
                picked(s)
            }
            addView(
                ui.row(words(R.string.open_an_app)) {
                    d.dismiss()
                    app(words(R.string.open_an_app)) { picked("app:${it.key}") }
                }
            )
            if (Apps.canShortcut())
                addView(
                    ui.row(words(R.string.open_an_apps_shortcut)) {
                        d.dismiss()
                        app(words(R.string.whose_shortcut)) {
                            shortcut(it) { s -> picked("short:$s") }
                        }
                    }
                )
            (a as? HomeActivity)?.let { home ->
                addView(
                    ui.row(words(R.string.open_a_widget), words(R.string.over_the_home_screen)) {
                        d.dismiss()
                        WidgetPicker(home, words(R.string.which_widget)) { i ->
                                i.container = Item.POPUP
                                Store.save(i)
                                picked("widget:${i.id}")
                            }
                            .show()
                    }
                )
            }
            addView(ui.rule())
            for ((k, s) in listOf("" to R.string.nothing) + Actions.own) addView(
                ui.row(words(s), null, if (k == now) ui.tick() else null) { pick(k) }
            )
        }

    private fun shortcut(app: AppInfo, picked: (String) -> Unit) {
        val l = Apps.shortcuts(app)
        if (l.isEmpty()) {
            android.widget.Toast.makeText(
                    a,
                    words(R.string.no_shortcuts, app.label),
                    android.widget.Toast.LENGTH_SHORT,
                )
                .show()
            return
        }
        ui.choose(app.label, l.map { it.shortLabel.toString() }) { n ->
            picked("${app.cn.packageName}|${app.serial}|${l[n].id}")
        }
    }

    /** An icon: the app's own again (""), one from a pack, or a picture. */
    fun icon(gallery: () -> Unit, picked: (String) -> Unit) =
        ui.sheet(words(R.string.icon)) { d ->
            fun line(s: String, go: () -> Unit) =
                addView(
                    ui.row(s) {
                        d.dismiss()
                        go()
                    }
                )
            line(words(R.string.back_to_the_apps)) { picked("") }
            line(words(R.string.a_picture_from_the), gallery)
            val packs = IconPacks.all()
            if (packs.isEmpty()) addView(ui.note(words(R.string.to_choose_from_an)))
            else addView(ui.section(words(R.string.from_an_icon_pack)))
            for (p in packs) line(p.name) { fromPack(p.id, p.name, picked) }
        }

    private fun fromPack(pkg: String, name: String, picked: (String) -> Unit) =
        full(name) { d ->
            val pack = IconPacks.open(pkg) ?: return@full
            val all = pack.allNames()
            val main = Handler(Looper.getMainLooper())
            val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
            d.setOnDismissListener { pool.shutdownNow() }
            val rows =
                Rows<String>(
                    all,
                    {
                        ImageView(a).apply {
                            setPadding(10.dp, 10.dp, 10.dp, 10.dp)
                            background = ui.press()
                            layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, 72.dp)
                        }
                    },
                ) { v, n ->
                    v as ImageView
                    v.tag = n
                    v.setImageDrawable(null)
                    v.contentDescription = n.replace('_', ' ')
                    if (!pool.isShutdown)
                        pool.execute {
                            if (v.tag == n) {
                                val x = pack.drawable(n)
                                main.post { if (v.tag == n) v.setImageDrawable(x) }
                            }
                        }
                    v.setOnClickListener {
                        d.dismiss()
                        picked("pack:$pkg:$n")
                    }
                }
            addView(
                ui.field("", words(R.string.search_icons, all.size), p.card) { q ->
                    val s = Search.plain(q).replace(' ', '_')
                    rows.show(all.filter { it.lowercase().contains(s) })
                }
            )
            addView(
                RecyclerView(a).apply {
                    layoutManager = GridLayoutManager(a, 5)
                    adapter = rows
                },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
            )
        }

    /** A color with how solid it is, and a way back to the one the launcher came with. */
    fun color(
        title: String,
        now: Int,
        clear: Boolean = true,
        first: Int? = null,
        picked: (Int) -> Unit,
    ) {
        val hsv = FloatArray(3)
        Color.colorToHSV(now, hsv)
        var alpha = if (clear) Color.alpha(now) / 255f else 1f
        ui.sheet(title) { d ->
            val show = View(a)
            var writing = false
            lateinit var hex: EditText
            lateinit var bars: List<Bar>
            fun value() = Color.HSVToColor((alpha * 255).toInt(), hsv)
            fun paint(fromText: Boolean = false) {
                show.background = Checks(value())
                bars.forEach { it.invalidate() }
                if (!fromText) {
                    writing = true
                    hex.setText(String.format("%06X", value() and 0xFFFFFF))
                    writing = false
                }
            }
            fun hue(h: Float) = Color.HSVToColor(floatArrayOf(h, 1f, 1f))
            bars =
                listOf(
                    Bar(
                        a,
                        words(R.string.hue),
                        p,
                        { hsv[0] / 360f },
                        { hsv[0] = it * 360f },
                        { IntArray(7) { hue(it * 60f) } },
                    ),
                    Bar(
                        a,
                        words(R.string.strength),
                        p,
                        { hsv[1] },
                        { hsv[1] = it },
                        {
                            intArrayOf(
                                Color.HSVToColor(floatArrayOf(hsv[0], 0f, hsv[2])),
                                Color.HSVToColor(floatArrayOf(hsv[0], 1f, hsv[2])),
                            )
                        },
                    ),
                    Bar(
                        a,
                        words(R.string.brightness),
                        p,
                        { hsv[2] },
                        { hsv[2] = it },
                        {
                            intArrayOf(
                                Color.BLACK,
                                Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f)),
                            )
                        },
                    ),
                ) +
                    if (clear)
                        listOf(
                            Bar(
                                a,
                                words(R.string.how_solid),
                                p,
                                { alpha },
                                { alpha = it },
                                { intArrayOf(value() and 0xFFFFFF, value() or 0xFF000000.toInt()) },
                            )
                        )
                    else emptyList()
            hex =
                ui.field("", "RRGGBB") { s ->
                    if (!writing && s.length == 6)
                        s.toIntOrNull(16)?.let {
                            Color.colorToHSV(it or 0xFF000000.toInt(), hsv)
                            paint(true)
                        }
                }
            hex.layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(
                show,
                LinearLayout.LayoutParams(MATCH_PARENT, 64.dp).apply {
                    setMargins(20.dp, 6.dp, 20.dp, 6.dp)
                },
            )
            for (b in bars) {
                b.moved = { paint() }
                addView(ui.text(b.name, 13f, p.soft).apply { setPadding(20.dp, 8.dp, 20.dp, 0) })
                addView(b, LinearLayout.LayoutParams(MATCH_PARENT, 40.dp))
            }
            addView(hex)
            addView(
                LinearLayout(a).apply {
                    setPadding(20.dp, 8.dp, 20.dp, 10.dp)
                    if (first != null)
                        addView(
                            ui.button(words(R.string.reset)) {
                                d.dismiss()
                                picked(first)
                            },
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                                marginEnd = 10.dp
                            },
                        )
                    addView(
                        ui.button(words(R.string.use_this_color), true) {
                            d.dismiss()
                            picked(value())
                        },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.6f),
                    )
                }
            )
            paint()
        }
    }

    /** A color over a checkerboard, so how solid it is can be seen. */
    class Checks(private val color: Int, private val radius: Float = 12f.dp) :
        android.graphics.drawable.Drawable() {
        private val pen = Paint()

        override fun draw(c: Canvas) {
            val s = 8.dp
            val b = bounds
            c.save()
            c.clipPath(
                android.graphics.Path().apply {
                    addRoundRect(
                        android.graphics.RectF(b),
                        minOf(radius, b.height() / 2f),
                        minOf(radius, b.height() / 2f),
                        android.graphics.Path.Direction.CW,
                    )
                }
            )
            for (y in 0..b.height() / s) for (x in 0..b.width() / s) {
                pen.color = if ((x + y) % 2 == 0) 0xFFBBBBBB.toInt() else 0xFFEEEEEE.toInt()
                c.drawRect(
                    b.left + x * s.toFloat(),
                    b.top + y * s.toFloat(),
                    b.left + (x + 1f) * s,
                    b.top + (y + 1f) * s,
                    pen,
                )
            }
            c.drawColor(color)
            c.restore()
            pen.isAntiAlias = true
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 1f.dp
            pen.color = 0x40808080
            val r = android.graphics.RectF(b)
            r.inset(.5f.dp, .5f.dp)
            val q = minOf(radius, b.height() / 2f)
            c.drawRoundRect(r, q, q, pen)
            pen.style = Paint.Style.FILL
        }

        override fun setAlpha(a: Int) {}

        override fun setColorFilter(f: android.graphics.ColorFilter?) {}

        @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    class Bar(
        c: Context,
        val name: String,
        private val p: Paper,
        private val get: () -> Float,
        private val set: (Float) -> Unit,
        private val colors: () -> IntArray,
    ) : View(c) {
        var moved: () -> Unit = {}
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            contentDescription = name
            layoutDirection = LAYOUT_DIRECTION_LTR
        }

        override fun onDraw(c: Canvas) {
            val l = 20f.dp
            val r = width - 20f.dp
            // On a checkerboard and with an edge, so a bar that ends in white or in nothing is
            // still seen whole.
            Checks(0, 8f.dp)
                .apply { setBounds((l - 8.dp).toInt(), 12.dp, (r + 8.dp).toInt(), 28.dp) }
                .draw(c)
            pen.shader = LinearGradient(l, 0f, r, 0f, colors(), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(l - 8.dp, 12f.dp, r + 8.dp, 28f.dp, 8f.dp, 8f.dp, pen)
            pen.shader = null
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 1f.dp
            pen.color = 0x40808080
            c.drawRoundRect(l - 7.5f.dp, 12.5f.dp, r + 7.5f.dp, 27.5f.dp, 7.5f.dp, 7.5f.dp, pen)
            pen.style = Paint.Style.FILL
            val x = l + (r - l) * get().coerceIn(0f, 1f)
            pen.color = p.bg
            c.drawCircle(x, 20f.dp, 13f.dp, pen)
            pen.color = p.ink
            c.drawCircle(x, 20f.dp, 10f.dp, pen)
            pen.color = p.bg
            c.drawCircle(x, 20f.dp, 4f.dp, pen)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN)
                parent.requestDisallowInterceptTouchEvent(true)
            set(((e.x - 20.dp) / (width - 40.dp)).coerceIn(0f, 1f))
            moved()
            return true
        }
    }

    companion object {
        /** A picture of the user's, made square and small enough to keep. */
        fun square(b: Bitmap, size: Int): Bitmap {
            val s = minOf(b.width, b.height)
            return Bitmap.createScaledBitmap(
                Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s),
                size,
                size,
                true,
            )
        }

        /** Dark signs on light bars, or the other way round; the top and the bottom can differ. */
        @Suppress("DEPRECATION")
        fun lightBars(w: android.view.Window, top: Boolean, bottom: Boolean = top) {
            val v = w.decorView
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val a = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                val b = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                v.windowInsetsController?.setSystemBarsAppearance(
                    (if (top) a else 0) or (if (bottom) b else 0),
                    a or b,
                )
            } else {
                val a = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                val b = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                v.systemUiVisibility =
                    v.systemUiVisibility and
                        (a or b).inv() or
                        (if (top) a else 0) or
                        (if (bottom) b else 0)
            }
        }
    }
}
