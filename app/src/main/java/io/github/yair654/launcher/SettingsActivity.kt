package io.github.yair654.launcher

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/** All settings pages, in the order they are shown. */
class SettingsActivity : Activity() {
    private lateinit var ui: Ui
    private val files = Files(this)
    private lateinit var root: FrameLayout
    private var page: String? = null
    private var top = false
    private val at = HashMap<String, Int>()
    private var scroll: ScrollView? = null
    private var inset = 0

    private val names =
        listOf(
            "home" to (R.string.home_screen to R.string.grid_icons_pages_search),
            "dock" to (R.string.dock to R.string.the_row_of_icons),
            "widgets" to (R.string.widgets to R.string.corners_space_overlapping),
            "folders" to (R.string.folders to R.string.how_they_look_and),
            "drawer" to (R.string.app_drawer to R.string.your_list_of_apps),
            "search" to (R.string.search to R.string.apps_the_web_sums),
            "hidden" to (R.string.hidden_apps to R.string.keep_apps_out_of),
            "gestures" to (R.string.gestures to R.string.what_swipes_taps_and),
            "dots" to (R.string.notification_dots to R.string.marks_on_apps_with),
            "icons" to (R.string.icons to R.string.icon_packs_shapes_names),
            "look" to (R.string.look_and_feel to R.string.colors_dark_mode_animations),
            "backup" to (R.string.backup_and_import to R.string.save_restore_bring_in),
            "about" to (R.string.about to R.string.privacy_and_what_it),
        )

    private val pages = names.map { (k, t) -> k to (words(t.first) to words(t.second)) }

    private val signs =
        mapOf(
            "home" to R.drawable.s_home,
            "dock" to R.drawable.s_dock,
            "widgets" to R.drawable.s_widget,
            "folders" to R.drawable.s_folder,
            "drawer" to R.drawable.s_drawer,
            "search" to R.drawable.s_search,
            "hidden" to R.drawable.s_hidden,
            "gestures" to R.drawable.s_gesture,
            "dots" to R.drawable.s_dots,
            "icons" to R.drawable.s_icons,
            "look" to R.drawable.s_look,
            "backup" to R.drawable.s_backup,
            "about" to R.drawable.s_info,
        )

    override fun attachBaseContext(c: Context) = super.attachBaseContext(Words.wrap(c))

    /** The language this screen was made in. */
    private val spoken = Prefs.language.value

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Apps.listen(appsChanged)
        actionBar?.hide()
        Ui.edgeToEdge(window)
        // For the previews, which are cut out of the page to see the wallpaper behind it.
        window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        page = b?.getString("page") ?: asked(intent)
        // Opened straight on a page from the home screen: Back goes back there.
        top = b?.getBoolean("top") ?: (page != null)
        // Said here, since a window that is made again in another language keeps its old direction.
        root = FrameLayout(this).apply { layoutDirection = Words.direction }
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, i ->
            val s = Ui.bars(i)
            val new = s.top != inset
            inset = s.top
            v.setPadding(s.left, 0, s.right, s.bottom)
            if (new) build()
            i
        }
        if (Build.VERSION.SDK_INT >= 33)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                back()
            }
        if (page == "hidden") {
            page = null
            val straight = top
            build()
            go("hidden")
            top = straight
        } else build()
    }

    private val appsChanged: () -> Unit = { preview?.refresh() }

    override fun onDestroy() {
        Apps.unlisten(appsChanged)
        super.onDestroy()
    }

    override fun onSaveInstanceState(o: Bundle) {
        super.onSaveInstanceState(o)
        o.putString("page", page)
        o.putBoolean("top", top)
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        build()
    }

    override fun onResume() {
        super.onResume()
        if (page in setOf("dots", null, "gestures", "hidden")) build()
    }

    override fun onStop() {
        super.onStop()
        Auth.forget()
        if (page == "hidden" && Prefs.hiddenAuth.value) {
            secret?.dismiss()
            page = null
            top = false
        }
    }

    /**
     * The list of hidden apps while it is open: it closes with the page when a lock guards them.
     */
    private var secret: android.app.Dialog? = null

    /** The settings are exported, so any app can send anything here. */
    private fun asked(i: Intent) =
        try {
            i.getStringExtra("page")?.takeIf { p -> names.any { it.first == p } }
        } catch (_: RuntimeException) {
            null
        }

    /**
     * Opened again while it is still in recent apps: a page that was asked for comes up, and
     * without one it stays where it was.
     */
    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        val p = asked(i) ?: return
        if (p == page) {
            top = true
            return
        }
        go(p)
        top = true
    }

    @Deprecated("") override fun onBackPressed() = back()

    private fun back() {
        if (page == null || top) finish()
        else {
            page = null
            build()
            slide(false)
        }
    }

    fun go(p: String) {
        if (p == "hidden" && hiddenLocked()) {
            Auth.run(this) {
                page = p
                build()
                slide(true)
            }
            return
        }
        page = p
        top = false
        build()
        slide(true)
    }

    private fun hiddenLocked() = Prefs.hiddenAuth.value && Prefs.hidden.value.isNotEmpty()

    private fun behindLock(go: () -> Unit) = if (hiddenLocked()) Auth.run(this, go) else go()

    private fun slide(fwd: Boolean) {
        root.getChildAt(0)?.apply {
            translationX = (if (fwd) 40f else -40f).dp
            alpha = 0f
            animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(Motion.time(180))
                .setInterpolator(Motion.out)
                .start()
        }
    }

    private fun build() {
        scroll?.let { s -> at[s.tag as String] = s.scrollY }
        ui = Ui(this)
        root.setBackgroundColor(ui.p.bg)
        window.decorView.setBackgroundColor(ui.p.bg)
        Pickers.lightBars(window, !ui.p.dark)
        val col = ui.column()
        val p = page
        // Recent apps shows a picture of the page it was left on, and of this one it shows none.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(p != "hidden")
        else if (p == "hidden") window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        preview = null
        // The title and the preview stay in place, and the settings scroll under them.
        val still = ui.column().apply { setBackgroundColor(ui.p.bg) }
        if (p == null) front(col)
        else {
            still.addView(head(pages.first { it.first == p }.second.first))
            if (
                p in
                    setOf(
                        "home",
                        "dock",
                        "widgets",
                        "folders",
                        "drawer",
                        "dots",
                        "icons",
                        "look",
                    ) && resources.configuration.screenHeightDp > 480
            ) {
                preview = Preview(this, ui, p)
                still.addView(
                    preview,
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        setMargins(20.dp, 0, 20.dp, 10.dp)
                    },
                )
            }
            fill(col, p)
            ui.cards(col)
        }
        col.addView(View(this), LinearLayout.LayoutParams(1, 48.dp))
        root.removeAllViews()
        scroll =
            ScrollView(this).apply {
                tag = p ?: ""
                addView(col)
                isVerticalScrollBarEnabled = false
                still.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                val y = at[p ?: ""] ?: 0
                post { scrollTo(0, y) }
            }
        root.addView(still, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun head(s: String) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10.dp, inset + 18.dp, 20.dp, 14.dp)
            addView(
                ui.pic(R.drawable.s_back).apply {
                    setPadding(12.dp, 12.dp, 12.dp, 12.dp)
                    if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                        scaleX = -1f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    contentDescription = words(R.string.back)
                    isFocusable = true
                    background = ui.press(24f.dp)
                    setOnClickListener { back() }
                },
                LinearLayout.LayoutParams(48.dp, 48.dp).apply { marginEnd = 4.dp },
            )
            addView(ui.text(s, 26f, ui.p.ink, true).apply { isAccessibilityHeading = true })
        }

    private fun front(c: LinearLayout) =
        with(ui) {
            c.addView(
                LinearLayout(this@SettingsActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(28.dp, inset + 30.dp, 20.dp, 18.dp)
                    addView(
                        column().apply {
                            addView(
                                text(words(R.string.app_name), 34f, p.ink, true).apply {
                                    letterSpacing = -.02f
                                }
                            )
                            addView(
                                text(
                                    words(
                                        R.string.version,
                                        packageManager.getPackageInfo(packageName, 0).versionName!!,
                                    ),
                                    13.5f,
                                    p.soft,
                                )
                            )
                        },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                    )
                    addView(
                        android.widget.ImageView(this@SettingsActivity).apply {
                            setImageResource(R.mipmap.ic_launcher)
                        },
                        LinearLayout.LayoutParams(60.dp, 60.dp),
                    )
                }
            )
            if (!FirstRun.isHome(this@SettingsActivity))
                c.addView(
                    group(
                        listOf(
                            row(
                                words(R.string.use_as_home, words(R.string.app_name)),
                                words(R.string.until_you_do_it),
                                text(words(R.string.turn_on), 15f, p.accentText, true),
                            ) {
                                FirstRun.askHome(this@SettingsActivity)
                            }
                        )
                    )
                )
            val list = column()
            val finder = Finder(list)
            fun show(q: String) {
                finder.stop()
                if (q.isNotBlank()) {
                    finder.find(q)
                    return
                }
                list.removeAllViews()
                for (l in
                    listOf(
                        pages.take(4),
                        pages.subList(4, 7),
                        pages.subList(7, 9),
                        pages.subList(9, 11),
                        pages.drop(11),
                    )) list.addView(
                    group(l.map { (k, t) -> big(k, t.first, t.second) { go(k) } }).apply {
                        (layoutParams as LinearLayout.LayoutParams).bottomMargin = 10.dp
                    }
                )
            }
            c.addView(
                field("", words(R.string.search_settings), p.card) { show(it) }
                    .apply {
                        setOnFocusChangeListener { _, on -> if (on) finder.prepare() }
                        layoutParams =
                            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                                bottomMargin = 8.dp
                            }
                    }
            )
            show("")
            c.addView(list)
        }

    private fun big(k: String, t: String, sub: String, go: () -> Unit) =
        ui.row(t, sub, null, go).apply {
            setPadding(16.dp, 13.dp, 20.dp, 13.dp)
            addView(
                FrameLayout(context).apply {
                    background = ui.round(ui.p.tint, 21f.dp)
                    addView(
                        ui.pic(signs.getValue(k), ui.p.accentText),
                        FrameLayout.LayoutParams(22.dp, 22.dp, Gravity.CENTER),
                    )
                },
                0,
                LinearLayout.LayoutParams(42.dp, 42.dp).apply { marginEnd = 16.dp },
            )
            ((getChildAt(1) as LinearLayout).getChildAt(0) as android.widget.TextView).apply {
                textSize = 17f
                typeface = Type.of(context, 500)
            }
        }

    /** The part of a row with its title and what is under it, or null for headings and notes. */
    private fun column(v: View): LinearLayout? =
        if (v !is LinearLayout) null
        else if (v.orientation == LinearLayout.VERTICAL)
            (v.getChildAt(0) as? LinearLayout)?.let { column(it) }
        else v.getChildAt(0) as? LinearLayout

    private fun title(v: View): String? = (column(v)?.getChildAt(0) as? TextView)?.text?.toString()

    private fun rowsOf(p: String): List<View> {
        val c = ui.column().also { fill(it, p) }
        return (0 until c.childCount).map { c.getChildAt(it) }
    }

    /**
     * Finds settings by what is typed. All pages have to be made once to know what is on them, so
     * that is done in small steps between the letters, and typing never waits for it.
     */
    private inner class Finder(private val list: LinearLayout) {
        private val all = ArrayList<SettingsSearch.Find>()
        private val left = ArrayDeque(names)
        private var next: Runnable? = null

        fun stop() {
            list.tag = null
            next?.let { list.removeCallbacks(it) }
            next = null
        }

        private fun soon(ms: Long = 0, step: () -> Unit) {
            next = Runnable(step).also { list.postDelayed(it, ms) }
        }

        fun prepare() {
            if (next == null && left.isNotEmpty())
                soon {
                    next = null
                    read()
                    prepare()
                }
        }

        fun find(q: String) {
            soon(if (left.isEmpty()) 80 else 0) {
                if (left.isEmpty()) show(q)
                else {
                    read()
                    find(q)
                }
            }
        }

        /** The best come first, and what doesn't fit on the screen anyway comes in a moment. */
        private fun show(q: String) {
            val found = ArrayDeque(SettingsSearch.sort(all, q))
            val made = HashMap<String, List<View>>()
            var card: LinearLayout? = null
            fun step() {
                val until = SystemClock.uptimeMillis() + 12
                val rows = ArrayList<View>()
                while (
                    found.isNotEmpty() && (rows.isEmpty() || SystemClock.uptimeMillis() < until)
                ) {
                    val f = found.removeFirst()
                    rowOf(f, made)?.let { rows += it }
                }
                if (card == null) {
                    list.removeAllViews()
                    if (rows.isEmpty()) list.addView(ui.note(words(R.string.no_setting_with_that)))
                    else card = ui.group(rows).also { list.addView(it) }
                } else rows.forEach { ui.join(card!!, it) }
                if (found.isNotEmpty()) soon { step() }
                else {
                    next = null
                    list.tag = q
                }
            }
            step()
        }

        private fun rowOf(f: SettingsSearch.Find, made: HashMap<String, List<View>>): View? {
            val (name, sub) = pages.first { it.first == f.page }.second
            if (f.row < 0) return big(f.page, name, sub) { go(f.page) }
            // A row can be gone by now, when it only shows with another setting.
            val v = made.getOrPut(f.page) { rowsOf(f.page) }.getOrNull(f.row) ?: return null
            if (title(v) != f.title) return null
            (v.parent as ViewGroup).removeView(v)
            column(v)
                ?.addView(ui.text(name, 12.5f, ui.p.accentText).apply { setPadding(0, 3.dp, 0, 0) })
            return v
        }

        /** What is on the next page, as texts. */
        private fun read() {
            val ids = HashMap<String, Int>()
            Words.heard = ids
            try {
                val (k, t) = left.removeFirst()
                read(k, t, ids)
            } finally {
                Words.heard = null
            }
        }

        private fun read(k: String, t: Pair<Int, Int>, ids: Map<String, Int>) {
            fun every(s: String) =
                (listOf(s) + ids[s]?.let { Words.everywhere(it) }.orEmpty()).distinct()
            val whole =
                SettingsSearch.Find(
                    k,
                    -1,
                    words(t.first),
                    every(words(t.first)),
                    about = every(words(t.second)),
                )
            all += whole
            // What is behind the phone's lock isn't told here either.
            if (k == "hidden" && Prefs.hiddenAuth.value) return
            var section = emptyList<String>()
            var last: SettingsSearch.Find? = null
            rowsOf(k).forEachIndexed { n, v ->
                val name = title(v)
                val said = (v as? TextView)?.text?.toString()
                if (name != null) {
                    val under = (column(v)?.getChildAt(1) as? TextView)?.text?.toString()
                    @Suppress("UNCHECKED_CAST")
                    val options = v.getTag(R.id.options) as? List<String>
                    last =
                        SettingsSearch.Find(
                                k,
                                n,
                                name,
                                every(name),
                                ids[name]?.let { SettingsSearch.everyday(it) }.orEmpty(),
                                options.orEmpty().flatMap { every(it) } + section,
                                under?.let { every(it) }.orEmpty(),
                            )
                            .also { all += it }
                } else if (said != null && v.isAccessibilityHeading) {
                    section = every(said)
                    last = null
                } else if (said != null) (last ?: whole).also { it.about += every(said) }
            }
        }
    }

    private fun LinearLayout.color(
        t: String,
        pref: ColorPref,
        sub: String? = null,
        clear: Boolean = true,
        also: () -> Unit = {},
    ) {
        val chip =
            View(this@SettingsActivity).apply { background = Pickers.Checks(pref.value, 14f.dp) }
        addView(
            ui.row(t, sub) {
                    Pickers(this@SettingsActivity).color(t, pref.value, clear, pref.def) {
                        pref.value = it
                        chip.background = Pickers.Checks(it, 14f.dp)
                        preview?.show(pref.key)
                        also()
                    }
                }
                .apply {
                    addView(
                        chip,
                        LinearLayout.LayoutParams(40.dp, 28.dp).apply { marginStart = 16.dp },
                    )
                }
        )
    }

    /** Both colors only when the phone goes from light to dark and back, or else the one in use. */
    private fun LinearLayout.backs(day: ColorPref, night: ColorPref) =
        when (Prefs.night.value) {
            "on" -> color(words(R.string.background_color), night)
            "off" -> color(words(R.string.background_color), day)
            else -> {
                color(words(R.string.background_color_light_mode), day)
                color(words(R.string.background_color_dark_mode), night)
            }
        }

    private fun LinearLayout.on(t: String, pref: BoolPref, sub: String? = null) =
        addView(
            ui.toggle(
                t,
                sub,
                { pref.value },
                {
                    pref.value = it
                    preview?.show(pref.key)
                },
            )
        )

    private fun LinearLayout.num(t: String, pref: IntPref, sub: String? = null) =
        addView(ui.slider(t, sub, pref, { preview?.show(pref.key) }) { preview?.show(pref.key) })

    private fun LinearLayout.pick(t: String, pref: ChoicePref, sub: String? = null) =
        addView(ui.choice(t, sub, pref) { preview?.show(pref.key) })

    private fun LinearLayout.h(s: String) = addView(ui.section(s))

    private fun LinearLayout.say(s: String) = addView(ui.note(s))

    private var preview: Preview? = null

    private fun fill(c: LinearLayout, p: String) {
        when (p) {
            "home" ->
                with(c) {
                    h(words(R.string.grid))
                    num(words(R.string.columns), Prefs.deskCols, words(R.string.icons_side_by_side))
                    num(words(R.string.rows), Prefs.deskRows, words(R.string.icons_from_top_to))
                    on(
                        words(R.string.half_steps),
                        Prefs.halfCells,
                        words(R.string.place_icons_and_widgets),
                    )
                    h(words(R.string.icons_and_names))
                    num(words(R.string.icon_size), Prefs.deskIcon)
                    on(words(R.string.show_app_names), Prefs.deskLabels)
                    num(words(R.string.name_size), Prefs.deskLabelSize)
                    color(words(R.string.name_color), Prefs.deskLabelColor)
                    on(
                        words(R.string.shadow_behind_names),
                        Prefs.deskShadow,
                        words(R.string.easier_to_read_on),
                    )
                    h(words(R.string.space_around_the_icons))
                    num(words(R.string.left_and_right), Prefs.padSide)
                    num(words(R.string.top), Prefs.padTop)
                    num(words(R.string.bottom_above_the_dock), Prefs.padBottom)
                    h(words(R.string.pages))
                    pick(words(R.string.animation_between_pages), Prefs.deskEffect)
                    on(
                        words(R.string.endless_pages),
                        Prefs.deskInfinite,
                        words(R.string.swiping_past_the_last),
                    )
                    pick(
                        words(R.string.page_indicator),
                        Prefs.indicator,
                        words(R.string.shows_which_page_you),
                    )
                    on(
                        words(R.string.wallpaper_moves_with_the),
                        Prefs.wallpaperScroll,
                        words(R.string.needs_a_wallpaper_wider),
                    )
                    addView(
                        ui.row(words(R.string.scheduled_pages), words(R.string.show_a_page_only)) {
                            if (Prefs.pages.value < 2) toast(words(R.string.add_another_page_to))
                            else PagesByTime.show(ui) {}
                        }
                    )
                    h(words(R.string.search_bar))
                    pick(
                        words(R.string.show_a_search_bar),
                        Prefs.homeSearch,
                        words(R.string.tap_it_to_search),
                    )
                    h(words(R.string.more))
                    on(
                        words(R.string.lock_the_layout),
                        Prefs.lockDesk,
                        words(R.string.nothing_can_be_moved),
                    )
                    on(
                        words(R.string.add_new_apps_to),
                        Prefs.addNewApps,
                        words(R.string.each_app_you_install),
                    )
                    on(
                        words(R.string.hide_the_status_bar),
                        Prefs.hideStatus,
                        words(R.string.the_clock_and_battery),
                    )
                    on(
                        words(R.string.darken_behind_the_status),
                        Prefs.topShade,
                        words(R.string.easier_to_read_on),
                    )
                }
            "dock" ->
                with(c) {
                    on(words(R.string.show_the_dock), Prefs.dock)
                    num(words(R.string.icons_in_the_dock), Prefs.dockCols)
                    num(
                        words(R.string.dock_pages),
                        Prefs.dockPages,
                        words(R.string.with_more_than_one),
                    )
                    on(
                        words(R.string.endless_dock_pages),
                        Prefs.dockInfinite,
                        words(R.string.swiping_past_the_last),
                    )
                    h(words(R.string.icons_and_names))
                    num(words(R.string.icon_size), Prefs.dockIcon)
                    on(words(R.string.show_app_names), Prefs.dockLabels)
                    num(words(R.string.name_size), Prefs.dockLabelSize)
                    h(words(R.string.background))
                    pick(words(R.string.shape), Prefs.dockStyle)
                    color(words(R.string.color), Prefs.dockColor)
                    num(words(R.string.round_corners), Prefs.dockRadius)
                    h(words(R.string.space))
                    num(words(R.string.above_and_below_the), Prefs.dockPadV)
                    num(words(R.string.left_and_right), Prefs.dockPadSide)
                    num(
                        words(R.string.under_the_dock),
                        Prefs.dockBottom,
                        words(R.string.lifts_the_dock_off),
                    )
                }
            "widgets" ->
                with(c) {
                    num(
                        words(R.string.round_corners),
                        Prefs.widgetRound,
                        words(R.string.n0_is_square_widgets),
                    )
                    num(
                        words(R.string.space_around_widgets),
                        Prefs.widgetGap,
                        words(R.string.one_widget_can_also),
                    )
                    on(
                        words(R.string.let_widgets_overlap),
                        Prefs.overlap,
                        words(R.string.then_hold_a_widget),
                    )
                    say(words(R.string.to_change_a_widgets))
                    say(words(R.string.put_one_widget_on))
                }
            "drawer" ->
                with(c) {
                    h(words(R.string.layout))
                    pick(words(R.string.style), Prefs.drawerStyle)
                    num(
                        words(R.string.columns),
                        Prefs.drawerCols,
                        words(R.string.icons_side_by_side),
                    )
                    num(words(R.string.rows), Prefs.drawerRows, words(R.string.how_many_fit_on))
                    num(words(R.string.space_left_and_right), Prefs.drawerPadSide)
                    pick(words(R.string.sort_apps), Prefs.drawerSort)
                    on(
                        words(R.string.most_used_apps_at),
                        Prefs.drawerFrequent,
                        words(R.string.counted_only_on_this),
                    )
                    on(
                        words(R.string.letters_along_the_side),
                        Prefs.drawerScroller,
                        words(R.string.slide_over_them_to),
                    )
                    h(words(R.string.icons_and_names))
                    num(words(R.string.icon_size), Prefs.drawerIcon)
                    on(words(R.string.show_app_names), Prefs.drawerLabels)
                    num(words(R.string.name_size), Prefs.drawerLabelSize)
                    num(words(R.string.lines_for_long_names), Prefs.drawerLines)
                    pick(words(R.string.search_bar), Prefs.drawerSearch)
                    h(words(R.string.tabs_and_folders))
                    on(words(R.string.show_tabs), Prefs.drawerTabBar)
                    on(
                        words(R.string.folders_first),
                        Prefs.drawerFoldersFirst,
                        words(R.string.off_folders_are_sorted),
                    )
                    pick(words(R.string.animation_between_tabs), Prefs.drawerEffect)
                    on(
                        words(R.string.endless_tabs),
                        Prefs.drawerInfinite,
                        words(R.string.swiping_past_the_last_tab),
                    )
                    addView(
                        ui.row(words(R.string.suggest_tabs), words(R.string.sorts_your_apps_by)) {
                            TabIdeas.show(ui, ::toast) {
                                toast(words(R.string.done))
                                build()
                            }
                        }
                    )
                    say(words(R.string.to_make_a_tab))
                    h(words(R.string.background))
                    backs(Prefs.drawerColor, Prefs.drawerColorNight)
                    h(words(R.string.more))
                    on(words(R.string.close_after_opening_an), Prefs.drawerCloseOnOpen)
                    on(
                        words(R.string.remember_my_place),
                        Prefs.drawerRemember,
                        words(R.string.opens_at_the_tab),
                    )
                    if (Build.VERSION.SDK_INT >= 35)
                        on(
                            words(R.string.show_private_space_while),
                            Prefs.privateShown,
                            words(R.string.off_its_tab_shows),
                        )
                }
            "search" ->
                with(c) {
                    h(words(R.string.apps))
                    on(
                        words(R.string.recent_and_new_apps),
                        Prefs.searchRecent,
                        words(R.string.tap_the_search_bar),
                    )
                    on(
                        words(R.string.shortcuts_inside_apps),
                        Prefs.searchShortcuts,
                        words(R.string.like_a_chat_a),
                    )
                    on(words(R.string.open_the_keyboard_with), Prefs.drawerKeyboard)
                    say(words(R.string.apps_are_found_by))
                    h(words(R.string.the_web))
                    on(
                        words(R.string.search_the_web_too),
                        Prefs.webSearch,
                        words(R.string.under_the_apps_it),
                    )
                    val own = Prefs.webOwn.value.takeIf { Prefs.webEngine.value == "own" }
                    addView(
                        ui.choice(
                            words(R.string.search_engine),
                            own?.let { Uri.parse(it).host } ?: words(R.string.your_browsers_own_is),
                            Prefs.webEngine,
                        ) {
                            if (Prefs.webEngine.value == "own") ownEngine() else build()
                        }
                    )
                    pick(words(R.string.enter_on_the_keyboard), Prefs.searchEnter)
                    h(words(R.string.answers))
                    on(
                        words(R.string.sums_and_units),
                        Prefs.answers,
                        words(R.string.type_18_of_240),
                    )
                    say(words(R.string.worked_out_on_your))
                }
            "folders" ->
                with(c) {
                    h(words(R.string.on_the_home_screen))
                    pick(words(R.string.what_a_folder_shows), Prefs.folderPreview)
                    pick(
                        words(R.string.background_shape),
                        Prefs.folderShape,
                        words(R.string.behind_the_small_icons),
                    )
                    color(words(R.string.background_color), Prefs.folderBack)
                    on(
                        words(R.string.thin_frame),
                        Prefs.folderFrame,
                        words(R.string.a_fine_line_around),
                    )
                    h(words(R.string.folders_that_look_like))
                    on(
                        words(R.string.make_new_folders_this),
                        Prefs.folderCover,
                        words(R.string.shows_the_first_app),
                    )
                    say(words(R.string.to_change_a_folder))
                    h(words(R.string.when_it_opens))
                    num(
                        words(R.string.most_columns),
                        Prefs.folderCols,
                        words(R.string.small_folders_stay_small),
                    )
                    on(words(R.string.show_app_names), Prefs.folderLabels)
                    on(words(R.string.show_the_folders_name), Prefs.folderTitle)
                    backs(Prefs.folderColor, Prefs.folderColorNight)
                    num(words(R.string.round_corners), Prefs.folderRadius)
                }
            "hidden" ->
                with(c) {
                    val n = Apps.all.count { !it.secret && it.key in Prefs.hidden.value }
                    addView(
                        ui.row(
                            words(R.string.choose_apps_to_hide),
                            (if (n == 0) words(R.string.none_hidden)
                            else counted(R.plurals.hidden_apps, n)),
                        ) {
                            secret =
                                Pickers(this@SettingsActivity).apps(
                                    words(R.string.hidden_apps),
                                    Apps.all.filter { !it.secret },
                                    Prefs.hidden.value,
                                ) { now ->
                                    Prefs.hidden.value = now.toSet()
                                    Apps.changed()
                                    if (page == "hidden") build()
                                }
                        }
                    )
                    if (n > 0)
                        addView(
                            ui.row(
                                words(R.string.put_a_hidden_app),
                                words(R.string.on_its_own_or),
                            ) {
                                Pickers(this@SettingsActivity).app(
                                    words(R.string.which_app),
                                    Apps.all.filter { Apps.isHidden(it.key) },
                                ) {
                                    place(it)
                                }
                            }
                        )
                    say(words(R.string.hidden_apps_dont_show))
                    h(words(R.string.how_to_open_them))
                    val by =
                        Prefs.gestures
                            .filter { it.first.value == "hidden" }
                            .joinToString(", ") { words(it.second) }
                    addView(
                        ui.row(
                            words(R.string.open_with_a_gesture),
                            if (by.isEmpty()) words(R.string.choose_a_swipe_or) else by,
                        ) {
                            gestureForHidden()
                        }
                    )
                    addView(
                        ui.row(
                            words(R.string.open_with_a_secret),
                            Prefs.hiddenCode.value.let {
                                if (it.isEmpty()) words(R.string.type_a_word_of)
                                else words(R.string.typing_shows_them, it)
                            },
                        ) {
                            secretWord()
                        }
                    )
                    h(words(R.string.privacy))
                    on(
                        words(R.string.ask_for_your_fingerprint),
                        Prefs.hiddenAuth,
                        words(R.string.before_hidden_apps_are),
                    )
                    on(words(R.string.no_notification_dots_on), Prefs.hiddenNoDots)
                    on(
                        words(R.string.leave_out_their_widgets),
                        Prefs.hiddenNoWidgets,
                        words(R.string.they_wont_show_in),
                    )
                    say(words(R.string.android_still_shows_hidden))
                }
            "gestures" ->
                with(c) {
                    fun some(vararg k: String) {
                        for (id in k) {
                            val (g, name) = Prefs.gestures.first { it.first.key == "g_$id" }
                            val v =
                                ui.text(Actions.label(g.value), 15f, ui.p.accentText).apply {
                                    maxWidth = 180.dp
                                    textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                                }
                            addView(
                                ui.row(words(name), null, v) {
                                    Pickers(this@SettingsActivity).action(words(name), g.value) {
                                        g.value = it
                                        v.text = Actions.label(it)
                                    }
                                }
                            )
                        }
                    }
                    h(words(R.string.one_finger))
                    some("up", "down", "double", "dup", "ddown")
                    on(
                        words(R.string.double_tap_on_apps),
                        Prefs.tapApps,
                        words(R.string.apps_then_open_a),
                    )
                    h(words(R.string.two_fingers))
                    some("up2", "down2", "in", "out", "cw", "ccw")
                    h(words(R.string.buttons))
                    some("home", "back")
                    say(words(R.string.an_app_or_folder))
                    h(words(R.string.permission))
                    addView(
                        ui.row(
                            words(R.string.lock_screen_recent_apps),
                            if (ScreenService.now != null) words(R.string.allowed)
                            else words(R.string.these_three_need_androids),
                            if (ScreenService.now != null) ui.tick()
                            else ui.text(words(R.string.allow), 15f, ui.p.accentText, true),
                        ) {
                            open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        }
                    )
                    if (ScreenService.now == null) restricted()
                }
            "icons" ->
                with(c) {
                    val now =
                        Prefs.iconPack.value.takeIf { it.isNotEmpty() }?.let { IconPacks.name(it) }
                    addView(
                        ui.row(
                            words(R.string.icon_pack),
                            words(R.string.choose_one_you_installed),
                            ui.text(now ?: words(R.string.none), 15f, ui.p.accentText),
                        ) {
                            packs()
                        }
                    )
                    pick(words(R.string.icon_shape), Prefs.iconShape)
                    on(
                        words(R.string.reshape_old_icons),
                        Prefs.iconReshape,
                        words(R.string.puts_icons_without_a),
                    )
                    addView(
                        ui.toggle(
                            words(R.string.one_color_icons),
                            words(
                                if (Build.VERSION.SDK_INT >= 31 && Prefs.accent.value == "phone")
                                    R.string.simple_icons_in_a
                                else R.string.simple_icons_in_your
                            ),
                            { Prefs.themed.value },
                            {
                                Prefs.themed.value = it
                                Icons.recolor()
                                build()
                            },
                        )
                    )
                    if (Prefs.themed.value && Build.VERSION.SDK_INT >= 33)
                        pick(
                            words(R.string.apps_without_a_one),
                            Prefs.themedRest,
                            words(R.string.not_every_app_comes),
                        )
                    h(words(R.string.names))
                    pick(words(R.string.font_of_app_names), Prefs.font)
                    val changed =
                        Apps.all.filter {
                            !it.secret &&
                                Apps.edit(it.key) != null &&
                                (!Apps.isHidden(it.key) || !Prefs.hiddenAuth.value)
                        }
                    addView(
                        ui.row(
                            words(R.string.change_an_apps_name),
                            if (changed.isEmpty()) words(R.string.none_changed_yet)
                            else counted(R.plurals.apps_changed, changed.size),
                        ) {
                            rename(changed)
                        }
                    )
                    say(words(R.string.to_change_one_apps))
                }
            "look" ->
                with(c) {
                    h(words(R.string.color))
                    addView(
                        ui.choice(
                            words(R.string.accent_color),
                            if (Build.VERSION.SDK_INT >= 31)
                                words(R.string.for_buttons_and_switches)
                            else words(R.string.for_buttons_and_switches_2),
                            Prefs.accent,
                        ) {
                            build()
                        }
                    )
                    color(
                        words(R.string.my_own_color),
                        Prefs.accentColor,
                        words(R.string.pick_any_color),
                        false,
                    ) {
                        Prefs.accent.value = "own"
                        build()
                    }
                    addView(
                        ui.choice(
                            words(R.string.dark_mode),
                            words(R.string.for_the_drawer_folders),
                            Prefs.night,
                        ) {
                            build()
                        }
                    )
                    addView(
                        ui.choice(words(R.string.language), null, Prefs.language) {
                            if (spoken != Prefs.language.value) recreate()
                        }
                    )
                    h(words(R.string.animations))
                    num(words(R.string.speed), Prefs.speed, words(R.string.higher_is_faster))
                    pick(words(R.string.when_an_app_opens), Prefs.openAnim)
                    on(words(R.string.vibration), Prefs.haptics, words(R.string.a_light_tick_when))
                    h(words(R.string.glass))
                    on(
                        words(R.string.blur_the_background),
                        Prefs.glass,
                        if (Glass.can(this@SettingsActivity)) words(R.string.behind_the_drawer_and)
                        else words(R.string.not_available_right_now),
                    )
                    num(words(R.string.blur_strength), Prefs.glassStrength)
                    h(words(R.string.screen))
                    on(words(R.string.rotate_with_the_phone), Prefs.rotate)
                }
            "dots" ->
                with(c) {
                    if (!Actions.dotsAllowed(this@SettingsActivity)) {
                        addView(
                            ui.row(
                                words(R.string.notification_access),
                                words(R.string.needed_to_know_which),
                                ui.text(words(R.string.allow), 15f, ui.p.accentText, true),
                            ) {
                                open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            }
                        )
                        restricted()
                    }
                    h(words(R.string.look))
                    pick(words(R.string.show), Prefs.dots)
                    color(words(R.string.color), Prefs.dotColor, clear = false)
                    num(words(R.string.size), Prefs.dotSize)
                    pick(words(R.string.corner_of_the_icon), Prefs.dotCorner)
                    on(
                        words(R.string.show_on_folders),
                        Prefs.dotFolders,
                        words(R.string.when_an_app_inside),
                    )
                    say(words(R.string.a_folder_that_looks))
                }
            "about" ->
                with(c) {
                    say(words(R.string.no_ads_no_tracking))
                    h(words(R.string.if_something_goes_wrong))
                    addView(
                        ui.toggle(
                            words(R.string.keep_a_log_of),
                            words(R.string.it_stays_on_this),
                            { Prefs.log.value },
                            {
                                Prefs.log.value = it
                                if (!it) Log.clear()
                                build()
                            },
                        )
                    )
                    if (Prefs.log.value)
                        addView(
                            ui.row(words(R.string.view_the_log), words(R.string.read_it_share_it)) {
                                log()
                            }
                        )
                    h(words(R.string.open_source_parts))
                    fun part(name: String, by: String, text: String) =
                        addView(ui.row(name, by) { license(name, text) })
                    part(
                        "Rubik",
                        "Hubert & Fischer, Meir Sadan, Cyreal. SIL Open Font License 1.1",
                        "rubik",
                    )
                    part("Material Symbols", "Google. Apache License 2.0", "apache")
                    part("EvalEx", "Udo Klimaschewski. Apache License 2.0", "apache")
                    part(
                        "AndroidX RecyclerView",
                        "The Android Open Source Project. Apache License 2.0",
                        "apache",
                    )
                    part("Kotlin", "JetBrains. Apache License 2.0", "apache")
                    part("Unicode CLDR", "Unicode, Inc. Unicode License v3", "unicode")
                }
            "backup" ->
                with(c) {
                    h(words(R.string.from_nova))
                    addView(
                        ui.row(
                            words(R.string.bring_in_a_nova),
                            words(R.string.pages_folders_widgets_hidden),
                        ) {
                            FirstRun.pick(this@SettingsActivity)
                        }
                    )
                    h(words(R.string.this_launcher))
                    addView(
                        ui.row(
                            words(R.string.save_a_backup),
                            words(R.string.everything_in_one_file),
                        ) {
                            // The file has the hidden apps in it, so their lock guards it too.
                            behindLock { create("luna-backup", "json", "application/json", SAVE) }
                        }
                    )
                    addView(
                        ui.row(
                            words(R.string.restore_a_backup),
                            words(R.string.replaces_your_home_screen),
                        ) {
                            openBackup()
                        }
                    )
                    on(
                        words(R.string.include_in_the_phones),
                        Prefs.phoneBackup,
                        words(R.string.when_the_phone_backs),
                    )
                    automatic()
                    h(words(R.string.reset))
                    addView(
                        ui.row(
                            words(R.string.reset_all_settings),
                            words(R.string.your_home_screen_folders),
                        ) {
                            ui.ask(
                                words(R.string.reset_all_settings_2),
                                words(R.string.your_home_screen_hidden),
                                words(R.string.reset),
                            ) {
                                val keep =
                                    setOf(
                                        "hidden_apps",
                                        "app_edits",
                                        "drawer_tabs",
                                        "pages",
                                        "page_rules",
                                        "first_run",
                                        "open_counts",
                                        "last_opens",
                                        "hidden_auth",
                                        "desk_cols",
                                        "desk_rows",
                                        "dock_cols",
                                        "dock_pages",
                                        "widget_overlap",
                                        "auto_backup_folder",
                                        "auto_backup_last",
                                        "auto_backup_failed",
                                        "auto_backup_hidden",
                                    )
                                Prefs.all.values.filter { it.key !in keep }.forEach { it.reset() }
                                Icons.clear()
                                build()
                            }
                        }
                    )
                }
        }
    }

    private fun LinearLayout.automatic() {
        h(words(R.string.automatic_backups))
        val c = this@SettingsActivity
        val name = if (AutoBackup.on) AutoBackup.folderName(c) else null
        addView(
            ui.toggle(
                words(R.string.save_a_backup_every),
                words(R.string.into_a_folder_you),
                { AutoBackup.on },
                { on ->
                    if (on) pickFolder()
                    else {
                        letGoOf(Prefs.autoFolder.value)
                        Prefs.autoFolder.reset()
                        Prefs.autoLast.reset()
                        Prefs.autoFailed.reset()
                    }
                    build()
                },
            )
        )
        if (!AutoBackup.on) return
        val last = Prefs.autoLast.value.toLongOrNull()
        addView(
            ui.row(
                words(R.string.backup_folder),
                if (name == null || Prefs.autoFailed.value) words(R.string.the_last_one_couldnt)
                else if (last == null) words(R.string.into_folder, name)
                else
                    words(
                        R.string.into_folder_last,
                        name,
                        android.text.format.DateUtils.formatDateTime(
                            c,
                            last,
                            android.text.format.DateUtils.FORMAT_SHOW_DATE,
                        ),
                    ),
            ) {
                pickFolder()
            }
        )
        if (hiddenLocked())
            addView(
                ui.toggle(
                    words(R.string.include_hidden_apps),
                    words(R.string.off_the_backups_leave),
                    { Prefs.autoHidden.value },
                    { on ->
                        if (!on) Prefs.autoHidden.value = false
                        else {
                            // It goes on only after both the warning and the lock.
                            build()
                            ui.ask(
                                words(R.string.put_hidden_apps_in),
                                words(R.string.anyone_who_opens_a),
                                words(R.string.include_them),
                            ) {
                                Auth.forget()
                                Auth.run(c) {
                                    Prefs.autoHidden.value = true
                                    build()
                                }
                            }
                        }
                    },
                )
            )
    }

    @Suppress("DEPRECATION")
    private fun pickFolder() =
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), FOLDER)
        } catch (_: Exception) {}

    /** Gives back the right to a folder that isn't used any more. */
    private fun letGoOf(folder: String) =
        contentResolver.persistedUriPermissions
            .filter { it.uri.toString() == folder }
            .forEach {
                contentResolver.releasePersistableUriPermission(
                    it.uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }

    /** One tap to choose which gesture shows the hidden apps; the one before gives it up. */
    private fun gestureForHidden() {
        val l = Prefs.gestures.filter { it.first.key !in setOf("g_up", "g_home", "g_back") }
        val now = l.indexOfFirst { it.first.value == "hidden" }
        ui.choose(
            words(R.string.show_hidden_apps_with),
            listOf(words(R.string.no_gesture)) +
                l.map { (g, n) ->
                    if (g.value.isEmpty() || g.value == "hidden") words(n)
                    else words(R.string.now_does, words(n), Actions.label(g.value))
                },
            now + 1,
        ) { n ->
            Prefs.gestures.filter { it.first.value == "hidden" }.forEach { it.first.value = "" }
            if (n > 0) l[n - 1].first.value = "hidden"
            build()
        }
    }

    private fun packs(): Dialog =
        ui.sheet(words(R.string.icon_pack)) { d ->
            fun use(id: String) {
                d.dismiss()
                Prefs.iconPack.value = id
                build()
            }
            val now = Prefs.iconPack.value
            addView(
                ui.row(words(R.string.none), null, if (now.isEmpty()) ui.tick() else null) {
                    use("")
                }
            )
            val all = IconPacks.all()
            for (p in all) addView(
                ui.row(
                        p.name,
                        if (p.fromFile) words(R.string.from_a_file) else null,
                        if (p.id == now) ui.tick() else null,
                    ) {
                        use(p.id)
                    }
                    .apply {
                        addView(
                            ImageView(context).apply { setImageDrawable(p.icon) },
                            0,
                            LinearLayout.LayoutParams(36.dp, 36.dp).apply { marginEnd = 16.dp },
                        )
                    }
            )
            addView(ui.rule())
            addView(
                ui.row(words(R.string.add_from_a_file), words(R.string.an_icon_packs_apk)) {
                    d.dismiss()
                    files.pack { id ->
                        Prefs.iconPack.value = id
                        Icons.clear()
                        Apps.changed()
                        build()
                    }
                }
            )
            val added = all.filter { it.fromFile }
            if (added.isNotEmpty())
                addView(
                    ui.row(words(R.string.remove_a_pack_added)) {
                        d.dismiss()
                        ui.choose(words(R.string.remove), added.map { it.name }) { n ->
                            IconPacks.remove(added[n].id)
                            Icons.clear()
                            Apps.changed()
                            build()
                        }
                    }
                )
            if (all.isEmpty()) addView(ui.note(words(R.string.icon_packs_are_apps)))
        }

    /** Changes one of the apps whose name or icon was changed before, or any other. */
    private fun rename(changed: List<AppInfo>) {
        val rest = Apps.visible.filter { it !in changed }
        Pickers(this).app(words(R.string.names_and_icons), changed + rest) {
            AppSheet(this, files).show(it) { build() }
        }
    }

    private fun license(name: String, file: String) =
        Pickers(this).full(name) { _ ->
            addView(
                ScrollView(context).apply {
                    addView(
                        ui.text(
                                // Its lines are broken for a wider page than a phone.
                                assets
                                    .open("licenses/$file.txt")
                                    .bufferedReader()
                                    .readText()
                                    .trim()
                                    .replace(Regex("(?<=\\S)\\n[ \\t]*(?=\\S)"), " "),
                                12.5f,
                                ui.p.soft,
                            )
                            .apply {
                                layoutDirection = View.LAYOUT_DIRECTION_LTR
                                setPadding(24.dp, 8.dp, 24.dp, 24.dp)
                            }
                    )
                },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
            )
        }

    private fun log() =
        Pickers(this).full(words(R.string.the_log)) { d ->
            val report = Log.read(context)
            addView(
                ScrollView(context).apply {
                    addView(
                        ui.text(report, 12.5f, ui.p.soft).apply {
                            layoutDirection = View.LAYOUT_DIRECTION_LTR
                            setTextIsSelectable(true)
                            setPadding(24.dp, 8.dp, 24.dp, 24.dp)
                        }
                    )
                },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
            )
            fun button(name: Int, main: Boolean = false, click: () -> Unit) =
                addView(
                    ui.button(words(name), main, click),
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        setMargins(20.dp, 8.dp, 20.dp, 0)
                    },
                )
            button(R.string.share, true) {
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Luna log")
                            .putExtra(Intent.EXTRA_TEXT, report),
                        null,
                    )
                )
            }
            button(R.string.save_as_a_file) { create("luna-log", "txt", "text/plain", SAVE_LOG) }
            button(R.string.clear) {
                Log.clear()
                d.dismiss()
            }
        }

    private fun ownEngine() =
        ui.sheet(words(R.string.another_search_engine)) { d ->
            var w = Prefs.webOwn.value
            addView(ui.note(words(R.string.search_for_something_on)))
            addView(ui.field(w, "https://example.com/search?q=%s") { w = it.trim() })
            addView(
                ui.button(words(R.string.save), true) {
                    if (Actions.webAddress(w)) {
                        Prefs.webOwn.value = w
                        d.dismiss()
                    } else toast(words(R.string.it_has_to_start))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(20.dp, 12.dp, 20.dp, 8.dp)
                },
            )
            d.setOnDismissListener {
                if (!Actions.webAddress(Prefs.webOwn.value)) Prefs.webEngine.value = "browser"
                build()
            }
        }

    private fun secretWord() =
        ui.sheet(words(R.string.secret_word)) { d ->
            var w = Prefs.hiddenCode.value
            addView(ui.note(words(R.string.type_this_word_in)))
            addView(ui.field(w, words(R.string.for_example_sunrise)) { w = it.trim() })
            addView(
                ui.button(words(R.string.save), true) {
                    Prefs.hiddenCode.value = w
                    d.dismiss()
                    build()
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(20.dp, 12.dp, 20.dp, 8.dp)
                },
            )
        }

    /** Newer Androids hold these two permissions back from apps that didn't come from a store. */
    private fun LinearLayout.restricted() {
        if (Build.VERSION.SDK_INT >= 33)
            addView(
                ui.row(
                    words(R.string.android_says_restricted_setting),
                    words(R.string.tap_here_then_the),
                ) {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null),
                            )
                        )
                    } catch (_: Exception) {}
                }
            )
    }

    /** A hidden app onto the home screen, or into a folder there. */
    private fun place(a: AppInfo) {
        val folders = Store.items.filter { it.isFolder && it.container != Item.DRAWER }
        ui.choose(
            a.label,
            listOf(words(R.string.on_its_own)) +
                folders.map { f ->
                    words(
                        if (f.cover) R.string.in_cover_folder else R.string.in_folder,
                        IconView.labelOf(f).ifEmpty {
                            Store.inside(f).joinToString(", ") { IconView.labelOf(it) }
                        },
                    )
                },
        ) { n ->
            val i = Item(kind = Kind.APP, target = a.key.substringBefore('|'), user = a.serial)
            if (n == 0) Store.placeAnywhere(i)
            else
                folders[n - 1].let { f ->
                    i.container = f.id
                    i.rank = (Store.inside(f).maxOfOrNull { it.rank } ?: -1) + 1
                }
            Store.save(i)
            Apps.changed()
            toast(words(R.string.done))
        }
    }

    private fun open(a: String) =
        try {
            startActivity(Intent(a))
        } catch (_: Exception) {}

    @Suppress("DEPRECATION")
    private fun create(name: String, ending: String, type: String, code: Int) {
        val day =
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
        try {
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .setType(type)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_TITLE, "$name-$day.$ending"),
                code,
            )
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun openBackup() =
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE),
                LOAD,
            )
        } catch (_: Exception) {}

    private fun toast(s: String) =
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    @Deprecated("")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        if (q == Auth.REQUEST) {
            Auth.result(r == RESULT_OK)
            return
        }
        val u: Uri = d?.data?.takeIf { r == RESULT_OK } ?: return
        when (q) {
            SAVE ->
                try {
                    Backup.write(contentResolver.openOutputStream(u, "wt")!!)
                    toast(words(R.string.backup_saved))
                } catch (e: Exception) {
                    Log.error("saving a backup", e)

                    toast(words(R.string.the_backup_couldnt_be))
                }
            SAVE_LOG ->
                try {
                    contentResolver.openOutputStream(u, "wt")!!.use {
                        it.write(Log.read(this).toByteArray())
                    }
                    toast(words(R.string.log_saved))
                } catch (_: Exception) {
                    toast(words(R.string.the_log_couldnt_be))
                }
            LOAD ->
                FirstRun(this).restore(u) {
                    if (spoken != Prefs.language.value) recreate() else build()
                }
            FOLDER -> {
                contentResolver.takePersistableUriPermission(
                    u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                val was = Prefs.autoFolder.value
                Prefs.autoFolder.value = u.toString()
                if (was != u.toString()) letGoOf(was)
                AutoBackup.save(this) { ok ->
                    toast(words(if (ok) R.string.backup_saved else R.string.the_backup_couldnt_be))
                    if (page == "backup") build()
                }
            }
            FirstRun.IMPORT -> FirstRun(this).import(u)
            Files.REQUEST -> files.result(u)
        }
    }

    companion object {
        const val SAVE = 50
        const val LOAD = 51
        const val SAVE_LOG = 52
        const val FOLDER = 53
    }
}
