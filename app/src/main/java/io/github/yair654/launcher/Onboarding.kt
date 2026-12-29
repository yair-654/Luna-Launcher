package io.github.yair654.launcher

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.window.OnBackInvokedDispatcher
import java.util.Random

/**
 * The first start, in four steps under a moon that fills up. Every step can be skipped, and what a
 * backup brings skips those it answers.
 */
class Onboarding(private val act: HomeActivity) {
    private val ui = Ui(act, true)
    private val first = FirstRun(act)
    private val sky = Sky(act)
    private val body = FrameLayout(act)
    private val foot = LinearLayout(act)
    private var step = 0
    private lateinit var dialog: Dialog

    fun show() {
        dialog =
            object : Dialog(act, android.R.style.Theme_Material_NoActionBar) {
                @Deprecated("") override fun onBackPressed() = back()
            }
        if (Build.VERSION.SDK_INT >= 33)
            dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                back()
            }
        val col =
            LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = Words.direction
                addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                addView(foot, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                foot.setPadding(20.dp, 6.dp, 20.dp, 14.dp)
            }
        val root =
            FrameLayout(act).apply {
                addView(sky, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                setOnApplyWindowInsetsListener { _, i ->
                    val b = Ui.bars(i)
                    col.setPadding(b.left, b.top + moonRoom, b.right, b.bottom)
                    sky.inset = b.top
                    i
                }
            }
        dialog.setContentView(root)
        dialog.window!!.apply {
            setBackgroundDrawable(ColorDrawable(NIGHT))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            Ui.edgeToEdge(this)
        }
        dialog.setOnDismissListener { act.onboarding = null }
        dialog.show()
        go(0)
    }

    /** Less of the screen for the moon when there is little of it. */
    private val moonRoom = if (act.resources.configuration.screenHeightDp > 640) 168.dp else 104.dp

    private fun back() {
        if (step > 0) go(step - 1)
    }

    fun close() = dialog.dismiss()

    fun go(n: Int) {
        val on = n >= step
        step = n
        sky.fill(n)
        val new =
            ScrollView(act).apply {
                isVerticalScrollBarEnabled = false
                isFillViewport = true
                addView(
                    ui.column().apply {
                        contentDescription = words(R.string.step_of, n + 1, STEPS)
                        make(n)
                    }
                )
            }
        val old = body.getChildAt(0)
        body.addView(new, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val way = (if (on) 1 else -1) * if (Words.direction == View.LAYOUT_DIRECTION_RTL) -1 else 1
        if (old != null) {
            new.alpha = 0f
            Motion.run(
                320,
                step = {
                    new.alpha = it
                    new.translationX = way * (1 - it) * 60.dp
                    old.alpha = (1 - it * 2).coerceAtLeast(0f)
                    old.translationX = -way * it * 60.dp
                },
                end = { body.removeView(old) },
            )
        }
    }

    /** Coming back from Android's own screens. */
    fun resumed() {
        if (step == STEPS - 1) go(step)
    }

    /** A backup was put in place: all that is left is to become the home screen. */
    fun imported() = go(STEPS - 1)

    private fun finish() {
        first.start()
        Prefs.firstRun.value = false
        close()
        if (HomeActivity.widgetsWait) {
            HomeActivity.widgetsWait = false
            act.home.post { act.offerWidgets() }
        }
    }

    private fun LinearLayout.make(n: Int) {
        when (n) {
            0 -> from()
            1 -> grid()
            2 -> icons()
            else -> home()
        }
    }

    private fun LinearLayout.title(s: Int, under: Int) {
        addView(
            ui.text(words(s), 28f, Color.WHITE, true).apply {
                isAccessibilityHeading = true
                setPadding(28.dp, 14.dp, 28.dp, 0)
            }
        )
        addView(
            ui.text(words(under), 15.5f, SOFT).apply {
                setPadding(28.dp, 6.dp, 28.dp, 18.dp)
                setLineSpacing(3f.dp, 1f)
            }
        )
    }

    private fun buttons(quiet: Int?, main: Int?, skip: () -> Unit, go: () -> Unit) {
        foot.removeAllViews()
        fun add(b: View, start: Int) =
            foot.addView(
                b,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = start },
            )
        quiet?.let { add(ui.button(words(it), false, skip), 0) }
        main?.let { add(ui.button(words(it), true, go), if (quiet != null) 10.dp else 0) }
    }

    private fun card(pic: Int, name: Int, about: Int, go: () -> Unit) =
        ui.row(words(name), words(about), null, go).apply {
            setPadding(18.dp, 18.dp, 20.dp, 18.dp)
            background =
                android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22FFFFFF),
                    ui.round(CARD, 26f.dp),
                    ui.round(Color.WHITE, 26f.dp),
                )
            addView(
                FrameLayout(act).apply {
                    background = ui.round(0x1FFFFFFF, 23f.dp)
                    addView(
                        ui.pic(pic, MOON),
                        FrameLayout.LayoutParams(23.dp, 23.dp, Gravity.CENTER),
                    )
                },
                0,
                LinearLayout.LayoutParams(46.dp, 46.dp).apply { marginEnd = 16.dp },
            )
            layoutParams =
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(20.dp, 0, 20.dp, 10.dp)
                }
        }

    private fun LinearLayout.from() {
        title(R.string.where_are_you_coming, R.string.backups_are_read_here)
        addView(
            card(R.drawable.s_layers, R.string.from_nova_launcher, R.string.with_a_backup_you) {
                FirstRun.pick(act)
            }
        )
        addView(
            card(R.drawable.s_backup, R.string.from_a_luna_backup, R.string.from_another_phone_or) {
                FirstRun.pick(act, FirstRun.RESTORE)
            }
        )
        addView(
            card(R.drawable.s_look, R.string.start_fresh, R.string.set_things_up_in) { fresh() }
        )
        buttons(R.string.skip, null, { fresh() }) {}
    }

    private fun fresh() {
        first.start()
        go(1)
    }

    private fun LinearLayout.shown(of: String) =
        Preview(act, ui, of, false).also {
            addView(
                it,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(20.dp, 0, 20.dp, 18.dp)
                },
            )
        }

    /** A row of choices, one of them on. */
    private fun LinearLayout.pills(
        names: List<String>,
        now: Int,
        across: Int,
        picked: (Int) -> Unit,
    ) {
        val all = ArrayList<View>()
        fun dress(on: Int) =
            all.forEachIndexed { n, v ->
                v.background = ui.round(if (n == on) MOON else CARD, 22f.dp)
                (v as android.widget.TextView).setTextColor(if (n == on) NIGHT else Color.WHITE)
                v.isSelected = n == on
            }
        for (part in names.indices.chunked(across)) addView(
            LinearLayout(act).apply {
                setPadding(16.dp, 0, 16.dp, 8.dp)
                for (n in part) {
                    val v =
                        ui.text(names[n], 14.5f, Color.WHITE).apply {
                            typeface = Type.of(act, 500)
                            gravity = Gravity.CENTER
                            textAlignment = View.TEXT_ALIGNMENT_GRAVITY
                            minHeight = 46.dp
                            setPadding(8.dp, 6.dp, 8.dp, 6.dp)
                            isFocusable = true
                            setOnClickListener {
                                Motion.buzz(this, false)
                                dress(n)
                                picked(n)
                            }
                        }
                    all += v
                    addView(
                        v,
                        LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                            marginStart = 4.dp
                            marginEnd = 4.dp
                        },
                    )
                }
            }
        )
        dress(now)
    }

    private fun LinearLayout.grid() {
        title(R.string.how_much_fits_on, R.string.every_number_can_be)
        val view = shown("home")
        // Columns, rows and the size of icons.
        val sizes = listOf(Triple(4, 5, 135), Triple(5, 5, 120), Triple(6, 7, 100))
        fun now() = Triple(Prefs.deskCols.value, Prefs.deskRows.value, Prefs.deskIcon.value)
        val names = listOf(R.string.roomy, R.string.balanced, R.string.full)
        pills(
            names.mapIndexed { n, s -> "${words(s)}\n${sizes[n].first} × ${sizes[n].second}" },
            sizes.indexOf(now()),
            3,
        ) { n ->
            val (c, r, icon) = sizes[n]
            Prefs.deskCols.value = c
            Prefs.deskRows.value = r
            Prefs.deskIcon.value = icon
            view.show("desk_cols")
        }
        buttons(R.string.skip, R.string.next, { go(2) }) { go(2) }
    }

    private fun LinearLayout.icons() {
        title(R.string.how_should_icons_look, R.string.the_same_shape_for)
        val view = shown("icons")
        val shapes = Prefs.iconShape.options
        pills(
            shapes.map { words(it.second) },
            shapes.indexOfFirst { it.first == Prefs.iconShape.value },
            3,
        ) { n ->
            Prefs.iconShape.value = shapes[n].first
            view.show("icon_shape")
        }
        val packs = IconPacks.all()
        if (packs.isNotEmpty()) {
            val v = ui.text(packName(packs), 15f, MOON)
            addView(
                ui.row(words(R.string.icon_pack), null, v) {
                        ui.choose(
                            words(R.string.icon_pack),
                            listOf(words(R.string.none)) + packs.map { it.name },
                            packs.indexOfFirst { it.id == Prefs.iconPack.value } + 1,
                        ) { n ->
                            Prefs.iconPack.value = if (n == 0) "" else packs[n - 1].id
                            v.text = packName(packs)
                            view.show("icon_pack")
                        }
                    }
                    .apply {
                        background = ui.round(CARD, 22f.dp)
                        layoutParams =
                            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                                setMargins(20.dp, 6.dp, 20.dp, 8.dp)
                            }
                    }
            )
        }
        buttons(R.string.skip, R.string.next, { go(3) }) { go(3) }
    }

    private fun packName(l: List<IconPacks.Found>) =
        l.firstOrNull { it.id == Prefs.iconPack.value }?.name ?: words(R.string.none)

    private fun LinearLayout.home() {
        if (FirstRun.isHome(act)) {
            title(R.string.youre_home, R.string.swipe_up_for_all)
            buttons(null, R.string.lets_go, {}) { finish() }
        } else {
            title(R.string.make_it_your_home, R.string.the_home_button_and)
            buttons(R.string.later, R.string.use_luna, { finish() }) { FirstRun.askHome(act) }
        }
    }

    /** The night the steps stand under, with its moon: a thin one at first, and full at the end. */
    private inner class Sky(c: Context) : View(c) {
        var inset = 0
            set(v) {
                field = v
                invalidate()
            }

        private var lit = 0f
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stars =
            Random(12).let { r ->
                List(46) { floatArrayOf(r.nextFloat(), r.nextFloat(), .5f + r.nextFloat()) }
            }

        fun fill(n: Int) {
            val from = lit
            val to = listOf(.14f, .42f, .72f, 1f)[n]
            Motion.run(
                700,
                step = {
                    lit = from + (to - from) * it
                    invalidate()
                },
            )
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            pen.shader =
                LinearGradient(0f, 0f, 0f, h, 0xFF1B2338.toInt(), NIGHT, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, pen)
            pen.shader = null
            for ((x, y, size) in stars.map { Triple(it[0], it[1], it[2]) }) {
                // Fewer the lower, where the words are, and paler beside a full moon.
                pen.color = Color.argb((150 * (1 - y) * (1 - lit * .5f)).toInt(), 255, 255, 255)
                c.drawCircle(x * w, y * h * .5f, size * 1f.dp, pen)
            }
            val r = moonRoom * .27f
            val x = w / 2
            val y = inset + moonRoom * .56f
            pen.shader =
                RadialGradient(
                    x,
                    y,
                    r * 2.6f,
                    Color.argb((70 * lit).toInt(), 243, 241, 236),
                    0x00F3F1EC,
                    Shader.TileMode.CLAMP,
                )
            c.drawCircle(x, y, r * 2.6f, pen)
            pen.shader = null
            pen.color = 0xFF2B3450.toInt()
            c.drawCircle(x, y, r, pen)
            pen.color = MOON
            c.drawPath(moon(x, y, r, lit), pen)
        }
    }

    companion object {
        const val STEPS = 4
        private const val NIGHT = 0xFF0D111C.toInt()
        private const val MOON = 0xFFF3F1EC.toInt()
        private const val SOFT = 0xFFA9B1C6.toInt()
        private const val CARD = 0x1AFFFFFF

        /** The bright part of a growing moon: a half circle, and half an ellipse beside it. */
        fun moon(x: Float, y: Float, r: Float, lit: Float) =
            Path().apply {
                addArc(RectF(x - r, y - r, x + r, y + r), -90f, 180f)
                val e = r * (1 - 2 * lit)
                val inner = RectF(x - kotlin.math.abs(e), y - r, x + kotlin.math.abs(e), y + r)
                arcTo(inner, 90f, if (e > 0) -180f else 180f, false)
                close()
            }
    }
}
