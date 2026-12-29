package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** A tab of the drawer: its name and its apps. [alone] keeps those apps out of the main tab. */
class Tab(var name: String, var apps: List<String>, var alone: Boolean) {
    companion object {
        fun all(): List<Tab> =
            try {
                JSONArray(Prefs.tabs.value).let { a ->
                    (0 until a.length())
                        .map { a.getJSONObject(it) }
                        .map { o ->
                            Tab(
                                o.getString("name"),
                                o.getJSONArray("apps").let { l ->
                                    (0 until l.length()).map { l.getString(it) }
                                },
                                o.optBoolean("alone"),
                            )
                        }
                }
            } catch (_: Exception) {
                emptyList()
            }

        fun save(l: List<Tab>) {
            Prefs.tabs.value = text(l)
        }

        /** The tabs as they are kept, with some apps left out. */
        fun without(keys: Set<String>) =
            text(all().onEach { t -> t.apps = t.apps.filter { it !in keys } })

        private fun text(l: List<Tab>) =
            JSONArray()
                .apply {
                    l.forEach {
                        put(
                            JSONObject()
                                .put("name", it.name)
                                .put("apps", JSONArray(it.apps))
                                .put("alone", it.alone)
                        )
                    }
                }
                .toString()
    }
}

@SuppressLint("ViewConstructor")
class Drawer(private val home: HomeView) : FrameLayout(home.act) {
    private val act = home.act
    /** 0 closed, 1 open, anything between while it moves. */
    var open = 0f
        private set

    private val spring = Spring(this, 300f) { set(it) }
    private val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val head = LinearLayout(context)
    private val field = EditText(context)
    /** The search field with a cross at its end while there is something to clear. */
    private val search = FrameLayout(context)
    private val clear = android.widget.ImageView(context)
    private var again = false
    private val more = android.widget.ImageView(context)
    private val tabs = LinearLayout(context)
    private val tabScroll = HorizontalScrollView(context)
    private val pager = Pager(context)
    private val results = Results(act) { icon() }
    private val letters = Letters()
    private var ink = Color.BLACK
    private var look = Look.drawer(ink)
    /** Which tab each page belongs to; with pages side to side a tab can have several. */
    private var pageTab: List<Int> = emptyList()
    private var tabNames: List<String> = emptyList()
    private var stale = true
    /** The private space's tab, or -1. */
    private var spaceTab = -1
    private var awaiting = 0L
    private var stayOn = false
    private var accent = 0
    private var cell = 0

    init {
        visibility = INVISIBLE
        isClickable = true
        layoutDirection = Words.direction
        head.gravity = Gravity.CENTER_VERTICAL
        field.apply {
            isSingleLine = true
            textSize = 17f
            hint = words(R.string.search_apps)
            typeface = Type.of(context, 400)
            setPaddingRelative(20.dp, 12.dp, 48.dp, 12.dp)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                    override fun afterTextChanged(s: android.text.Editable) {
                        clear.visibility = if (s.isEmpty()) GONE else VISIBLE
                        find(s.toString())
                    }
                }
            )
            // Select the old text, so typing replaces it.
            setSelectAllOnFocus(true)
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN)
                    again =
                        isFocused &&
                            android.os.Build.VERSION.SDK_INT >= 30 &&
                            rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) ==
                                false
                false
            }
            setOnClickListener {
                if (again) selectAll()
                again = false
            }
            // Nothing typed yet: show recent and new apps.
            setOnFocusChangeListener { _, _ -> find(text.toString()) }
            setOnEditorActionListener { _, _, _ ->
                enter()
                true
            }
        }
        more.apply {
            setImageResource(R.drawable.s_more)
            scaleType = android.widget.ImageView.ScaleType.CENTER
            contentDescription = words(R.string.more)
            isFocusable = true
            setOnClickListener { menu() }
        }
        clear.apply {
            setImageResource(R.drawable.s_close)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding(14.dp, 14.dp, 14.dp, 14.dp)
            contentDescription = words(R.string.clear)
            isFocusable = true
            visibility = GONE
            setOnClickListener {
                field.setText("")
                keyboard()
            }
        }
        search.addView(field, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        search.addView(clear, LayoutParams(48.dp, 48.dp, Gravity.END))
        head.addView(
            search,
            LinearLayout.LayoutParams(0, 48.dp, 1f).apply {
                setMargins(0, 6.dp, 0, 6.dp)
                marginStart = 16.dp
            },
        )
        head.addView(more, LinearLayout.LayoutParams(48.dp, 48.dp))
        tabScroll.apply {
            isHorizontalScrollBarEnabled = false
            addView(tabs)
            isFillViewport = true
        }
        pager.touch = true
        pager.onMove = { p ->
            colorTabs()
            if (abs(p - pager.current) < .01f) letters.of(listOf(pager.current))
        }
        addView(col, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // Wider than the strip that takes touches: under a finger the letters come out toward the
        // middle.
        addView(letters, LayoutParams(150.dp, MATCH_PARENT, Gravity.END))
    }

    // Building

    fun restyle() {
        val back =
            if (Prefs.dark(context)) Prefs.drawerColorNight.value else Prefs.drawerColor.value
        setBackgroundColor(Glass.thin(act, back))
        // With a see-through drawer the text sits on the wallpaper, which is usually dark.
        ink =
            if (Color.alpha(back) > 110 && IconView.light(back)) 0xFF15181C.toInt() else Color.WHITE
        look = Look.drawer(ink)
        accent =
            Accent.text(
                Accent.of(context, !IconView.light(back or 0xFF000000.toInt())),
                back or 0xFF000000.toInt(),
            )
        field.background =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(ink and 0xFFFFFF or (0x12 shl 24))
                cornerRadius = 24f.dp
            }
        field.setTextColor(ink)
        field.setHintTextColor(ink and 0x88FFFFFF.toInt())
        more.setColorFilter(ink)
        clear.setColorFilter(ink and 0xCCFFFFFF.toInt())
        more.background =
            android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(ink and 0xFFFFFF or (0x22 shl 24)),
                null,
                null,
            )
        col.removeAllViews()
        val where = Prefs.drawerSearch.value
        search.visibility = if (where == "none") INVISIBLE else VISIBLE
        val body =
            FrameLayout(context).apply {
                (pager.parent as? ViewGroup)?.removeView(pager)
                (results.parent as? ViewGroup)?.removeView(results)
                addView(pager)
                addView(results)
            }
        if (where != "bottom") col.addView(head)
        col.addView(tabScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        col.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        if (where == "bottom") col.addView(head)
        results.visibility = GONE
        pager.effect = Prefs.drawerEffect.value
        pager.loop = Prefs.drawerInfinite.value
        inset()
        refresh()
    }

    fun inset() {
        val b = home.bars
        col.setPadding(b.left, b.top, b.right, b.bottom)
        letters.setPadding(0, b.top + 110.dp, 0, b.foot + 24.dp)
    }

    /** Rebuilds when idle, or when it's opened if that comes first. */
    fun refresh() {
        stale = true
        if (open > 0f) build()
        else {
            removeCallbacks(later)
            postDelayed(later, 400)
        }
    }

    private val later = Runnable {
        android.os.Looper.myQueue().addIdleHandler {
            if (stale && home.isAttachedToWindow && !home.desk.moving && !home.drag.active) build()
            false
        }
    }

    private sealed class Cell {
        class A(val app: AppInfo) : Cell()

        class F(val folder: Item) : Cell()
    }

    private fun build() {
        stale = false
        if (width == 0) {
            stale = true
            return
        }
        val visible = Apps.visible
        val own = Tab.all()
        val folders = Store.items.filter { it.container == Item.DRAWER && it.isFolder }
        // A folder's hidden apps don't count: with nothing else in it, it isn't shown.
        val shownFolders = folders.filter { f -> Store.inside(f).any { !Apps.isHidden(it.appKey) } }
        val away =
            own.filter { it.alone }.flatMap { it.apps }.toSet() +
                folders.flatMap { f -> Store.inside(f).map { it.appKey } }
        fun sorted(l: List<AppInfo>) =
            when (Prefs.drawerSort.value) {
                "new" -> l.sortedByDescending { it.installed }
                "used" -> l.sortedByDescending { Apps.openCount(it.key) }
                else -> l
            }
        val mine = sorted(visible.filter { !it.work && it.key !in away })
        val work = visible.filter { it.work && it.key !in away }
        val names = ArrayList<String>()
        val lists = ArrayList<List<Cell>>()
        names += words(R.string.apps)
        lists +=
            if (Prefs.drawerFoldersFirst.value || Prefs.drawerSort.value != "name")
                shownFolders.map { Cell.F(it) } + mine.map { Cell.A(it) }
            else
                java.text.Collator.getInstance().let { co ->
                    (shownFolders.map { Cell.F(it) } + mine.map { Cell.A(it) }).sortedWith { a, b ->
                        co.compare(title(a), title(b))
                    }
                }
        if (work.isNotEmpty()) {
            names += words(R.string.work)
            lists += sorted(work).map { Cell.A(it) }
        }
        val space = Apps.space
        val shut = space != null && Apps.spaceLocked(space)
        spaceTab = -1
        for (t in own) {
            names += t.name
            lists += sorted(visible.filter { it.key in t.apps }).map { Cell.A(it) }
        }
        if (space != null && (!shut || Prefs.privateShown.value)) {
            spaceTab = names.size
            names += words(R.string.private_tab)
            lists += Apps.inSpace.map { Cell.A(it) }
        }
        // Tab numbers shift when tabs come and go, so find the current one by name. If it's gone,
        // go to the first.
        val was = pageTab.getOrNull(pager.current)
        val keep = names.indexOf(tabNames.getOrNull(was ?: 0)).coerceAtLeast(0)
        val part = if (was == null) 0 else pager.current - pageTab.indexOf(was)
        val places =
            tabNames.indices.associate { n ->
                tabNames[n] to pageTab.indexOf(n).takeIf { it >= 0 }?.let { place(it) }
            }
        tabNames = names

        pager.removeAllViews()
        val pages = ArrayList<Int>()
        val h =
            (height -
                    home.bars.top -
                    home.bars.foot -
                    (if (head.parent != null) 60.dp else 0) -
                    (if (names.size > 1 && Prefs.drawerTabBar.value) 44.dp else 0))
                .coerceAtLeast(200.dp)
        cell = cellHeight(h)
        for ((n, l) in lists.withIndex()) {
            if (n == spaceTab) {
                pages += n
                pager.addView(SpacePage(space!!, shut, list(l, h, false)))
                continue
            }
            if (Prefs.drawerStyle.value == "horizontal")
                for (some in
                    l.chunked(Prefs.drawerCols.value * Prefs.drawerRows.value).ifEmpty {
                        listOf(emptyList())
                    }) {
                    pages += n
                    pager.addView(FlatPage(some))
                }
            else {
                pages += n
                pager.addView(list(l, h, n == 0))
            }
        }
        pageTab = pages
        pager.jump(pageTab.indexOf(keep) + part.coerceIn(0, pageTab.count { it == keep } - 1))
        for ((n, s) in names.withIndex()) places[s]?.let {
            listAt(pageTab.indexOf(n))?.layoutManager?.onRestoreInstanceState(it)
        }

        tabs.removeAllViews()
        tabScroll.visibility = if (names.size > 1 && Prefs.drawerTabBar.value) VISIBLE else GONE
        for ((n, s) in names.withIndex()) tabs.addView(
            TextView(context).apply {
                text = s
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(18.dp, 0, 18.dp, 0)
                minWidth = 72.dp
                isFocusable = true
                typeface = Type.of(context, 500)
                // Tabs are gray during a search. Tapping one closes the search first.
                setOnClickListener {
                    leaveSearch()
                    pager.goTo(pageTab.indexOf(n))
                }
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, 44.dp, 1f),
        )
        colorTabs()
        letters.visibility = if (lettered) VISIBLE else GONE
        letters.of(listOf(pager.current))
        if (field.text.isNotEmpty() || field.isFocused) find(field.text.toString())
        if (awaiting > 0 && !shut && space != null) {
            val fresh = android.os.SystemClock.uptimeMillis() - awaiting < 60_000
            awaiting = 0
            if (fresh) post { showSpace() }
        }
    }

    /** How far down the list on a page is. */
    private fun place(n: Int) = listAt(n)?.layoutManager?.onSaveInstanceState()

    /** Set while Android asks for the lock, to jump to the tab once it opens. */
    fun awaitSpace() {
        awaiting = android.os.SystemClock.uptimeMillis()
    }

    fun showSpace() {
        if (stale || spaceTab < 0) {
            visibility = VISIBLE
            build()
        }
        val n = pageTab.indexOf(spaceTab)
        if (n < 0) return
        stayOn = open == 0f
        pager.jump(n)
        slide(true)
    }

    /** The private space: its apps with a way to lock it, or only the way in. */
    private inner class SpacePage(
        space: android.os.UserHandle,
        shut: Boolean,
        val apps: RecyclerView,
    ) : LinearLayout(context) {
        init {
            orientation = VERTICAL
            gravity = if (shut) Gravity.CENTER else Gravity.TOP
            val b =
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    setPadding(20.dp, 12.dp, 22.dp, 12.dp)
                    isFocusable = true
                    background =
                        android.graphics.drawable.GradientDrawable().apply {
                            setColor(ink and 0xFFFFFF or (0x14 shl 24))
                            cornerRadius = 24f.dp
                        }
                    addView(
                        android.widget.ImageView(context).apply {
                            setImageResource(if (shut) R.drawable.s_lock else R.drawable.s_unlock)
                            setColorFilter(accent)
                        },
                        LayoutParams(20.dp, 20.dp),
                    )
                    addView(
                        TextView(context).apply {
                            text =
                                if (shut) words(R.string.unlock_private_space)
                                else words(R.string.lock_private_space)
                            textSize = 15f
                            setTextColor(ink)
                            typeface = Type.of(context, 500)
                            setPaddingRelative(10.dp, 0, 0, 0)
                        }
                    )
                    setOnClickListener {
                        if (shut) awaitSpace()
                        if (!Apps.lockSpace(space, !shut))
                            act.say(words(R.string.android_lets_only_your))
                    }
                }
            addView(
                b,
                LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    if (!shut) {
                        topMargin = 8.dp
                        bottomMargin = 8.dp
                    }
                },
            )
            if (!shut) addView(apps, LayoutParams(MATCH_PARENT, 0, 1f))
        }

        override fun canScrollVertically(d: Int) =
            apps.parent === this && apps.canScrollVertically(d)
    }

    private fun title(c: Cell) =
        when (c) {
            is Cell.A -> c.app.label
            is Cell.F -> IconView.labelOf(c.folder)
        }

    private fun colorTabs() {
        for (i in 0 until tabs.childCount) {
            // The tab in view is marked by the nearest of its pages, so the mark moves with the
            // finger.
            val near =
                pageTab.indices
                    .filter { pageTab[it] == i }
                    .maxOfOrNull { 1 - abs(pager.offset(it)) }
                    ?.coerceIn(0f, 1f) ?: 0f
            (tabs.getChildAt(i) as TextView).apply {
                setTextColor((ink and 0xFFFFFF) or ((130 + 125 * near).toInt() shl 24))
                paint.isUnderlineText = false
                isSelected = near > .5f
                background = if (near > .02f) Under(near, accent) else null
            }
        }
        if (pageTab.isNotEmpty())
            tabs.getChildAt(pageTab.getOrElse(pager.current) { 0 })?.let { t ->
                if (
                    tabScroll.width > 0 &&
                        (t.left < tabScroll.scrollX ||
                            t.right > tabScroll.scrollX + tabScroll.width)
                )
                    tabScroll.smoothScrollTo(t.left - tabScroll.width / 3, 0)
            }
    }

    private class Under(val k: Float, val ink: Int) : android.graphics.drawable.Drawable() {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }

        override fun draw(c: Canvas) {
            val w = bounds.width() * .5f * k
            c.drawRoundRect(
                bounds.exactCenterX() - w / 2,
                bounds.bottom - 7f.dp,
                bounds.exactCenterX() + w / 2,
                bounds.bottom - 3f.dp,
                2f.dp,
                2f.dp,
                pen,
            )
        }

        override fun setAlpha(a: Int) {}

        override fun setColorFilter(f: android.graphics.ColorFilter?) {}

        @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /**
     * The letter an app or a folder is found under. Invisible marks some names begin with don't
     * count.
     */
    private fun initial(s: String): String {
        val f = Search.plain(s).firstOrNull { !Character.isIdentifierIgnorable(it) }
        return if (f == null || !f.isLetter()) "#" else f.uppercase()
    }

    /** The list on a page, also when it is the private space's. */
    private fun listAt(n: Int) =
        pager.getChildAt(n).let { (it as? SpacePage)?.apps ?: it as? RecyclerView }

    /**
     * While a finger is on the letters: a grid has several letters in one row, so the apps of the
     * chosen one stay bright and the rest step back.
     */
    private var spot: String? = null
        set(v) {
            if (field == v) return
            field = v
            listAt(pager.current)?.let { l ->
                for (i in 0 until l.childCount) (l.getChildAt(i) as? IconView)?.let {
                    light(it, v == null)
                }
            }
        }

    private fun light(v: IconView, slow: Boolean = false) {
        val to = if (spot == null || initial(v.label) == spot) 1f else .28f
        v.animate().cancel()
        if (slow) v.animate().alpha(to).setDuration(Motion.time(220)).start() else v.alpha = to
    }

    private fun icon() =
        IconView(context).apply {
            setOnClickListener {
                app?.let { launch(it, this) } ?: item?.let { home.openFolder(it, this) }
            }
        }

    private fun fill(v: IconView, c: Cell) {
        when (c) {
            is Cell.A -> {
                v.tag = null
                v.bind(c.app, look)
            }
            is Cell.F -> {
                v.tag = c.folder
                v.bind(c.folder, look)
            }
        }
    }

    private fun cellHeight(h: Int) =
        if (look.row) maxOf(look.icon + 12.dp, 52.dp) else h / Prefs.drawerRows.value

    private fun list(l: List<Cell>, h: Int, first: Boolean) =
        RecyclerView(context).apply {
            val frequent =
                if (first && Prefs.drawerFrequent.value)
                    Apps.frequent(if (look.row) 5 else Prefs.drawerCols.value).map { Cell.A(it) }
                else emptyList()
            val all = frequent + l
            layoutManager =
                if (look.row) LinearLayoutManager(context)
                else
                    GridLayoutManager(context, Prefs.drawerCols.value).apply {
                        // The often-used row is always a whole row, so the alphabet starts on its
                        // own.
                        if (frequent.isNotEmpty() && frequent.size < spanCount)
                            spanSizeLookup =
                                object : GridLayoutManager.SpanSizeLookup() {
                                    override fun getSpanSize(p: Int) =
                                        if (p == frequent.size - 1) spanCount - frequent.size + 1
                                        else 1
                                }
                    }
            val ch = cellHeight(h)
            adapter =
                Rows<Cell>(
                    all,
                    { icon().apply { layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, ch) } },
                ) { v, c ->
                    fill(v as IconView, c)
                }
            val pad = Prefs.drawerPadSide.value.dp
            setPaddingRelative(pad, 4.dp, pad + if (lettered) 12.dp else 0, 24.dp)
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            itemAnimator = null
            addOnChildAttachStateChangeListener(
                object : RecyclerView.OnChildAttachStateChangeListener {
                    override fun onChildViewAttachedToWindow(v: View) {
                        (v as? IconView)?.let { light(it) }
                    }

                    override fun onChildViewDetachedFromWindow(v: View) {}
                }
            )
            tag =
                Index(
                    all.drop(frequent.size)
                        .mapIndexed { n, c -> frequent.size + n to c }
                        .filter { it.second is Cell.A || !Prefs.drawerFoldersFirst.value }
                        .map { it.first to title(it.second) }
                )
        }

    private inner class FlatPage(l: List<Cell>) : ViewGroup(context) {
        init {
            l.forEach { c -> addView(icon().also { fill(it, c) }) }
        }

        private val c = Prefs.drawerCols.value
        private val r = Prefs.drawerRows.value
        private val pad = Prefs.drawerPadSide.value.dp

        override fun onMeasure(ws: Int, hs: Int) {
            val w = MeasureSpec.getSize(ws)
            val h = MeasureSpec.getSize(hs)
            setMeasuredDimension(w, h)
            for (i in 0 until childCount) getChildAt(i)
                .measure(
                    MeasureSpec.makeMeasureSpec((w - pad * 2) / c, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h / r, MeasureSpec.EXACTLY),
                )
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, rt: Int, b: Int) {
            for (i in 0 until childCount) getChildAt(i).let { v ->
                val n = if (layoutDirection == LAYOUT_DIRECTION_RTL) c - 1 - i % c else i % c
                val x = pad + n * v.measuredWidth
                val y = i / c * v.measuredHeight
                v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            }
        }
    }

    fun redot() {
        if (open > 0f) each(this) { it.redot() }
    }

    private fun each(g: ViewGroup, f: (IconView) -> Unit) {
        for (i in 0 until g.childCount) {
            val v = g.getChildAt(i)
            if (v is IconView) f(v) else if (v is ViewGroup) each(v, f)
        }
    }

    private fun launch(a: AppInfo, v: View?) {
        if (act.open(a, v)) {
            hideKeyboard()
            if (!Prefs.drawerCloseOnOpen.value) return
            postDelayed({ if (!spring.running) jump(false) }, 500)
        }
    }

    // Finding

    private val lettered
        get() =
            Prefs.drawerScroller.value &&
                Prefs.drawerStyle.value != "horizontal" &&
                Prefs.drawerSort.value == "name"

    private var found: List<AppInfo> = emptyList()

    private var answer: Answer? = null

    private fun enter() {
        val a = answer
        if (field.text.isBlank()) return
        if (Prefs.webSearch.value && Prefs.searchEnter.value == "web") web()
        else if (found.isNotEmpty()) launch(found[0], results.firstApp())
        else if (a != null) results.copy(a) else if (Prefs.webSearch.value) web()
    }

    private fun find(q: String) {
        val on = q.isNotBlank()
        val idle = !on && field.isFocused && Prefs.searchRecent.value
        results.visibility = if (on || idle) VISIBLE else GONE
        pager.visibility = if (on || idle) INVISIBLE else VISIBLE
        tabScroll.alpha = if (on || idle) .25f else 1f
        letters.visibility = if (on || idle || !lettered) GONE else VISIBLE
        found = if (on) Search.apps(q) else emptyList()
        if (!on && !idle) {
            results.show(emptyList())
            return
        }
        // The secret word opens the hidden apps, after the lock.
        val code = Prefs.hiddenCode.value
        if (on && code.isNotEmpty() && q.trim().equals(code, true)) {
            field.setText("")
            hideKeyboard()
            act.hiddenApps()
            return
        }
        results.dress(look, ink, accent, cell, if (lettered) 12.dp else 0)
        results.show(if (on) answers(q) else suggestions())
    }

    private fun answers(q: String): List<Any> {
        answer =
            if (Prefs.answers.value) {
                if (!Units.loaded) Answers.warm(context.applicationContext)
                Answers.of(q)
            } else null
        val inside = if (Prefs.searchShortcuts.value) Apps.findShortcuts(q) else emptyList()
        val none = found.isEmpty() && inside.isEmpty() && answer == null
        val web =
            if (Prefs.webEngine.value in setOf("browser", "own"))
                words(R.string.search_the_web_for, q)
            else words(R.string.search_with, Prefs.webEngine.label(), q)
        return listOfNotNull(answer) +
            (if (none) listOf(Results.Heading(words(R.string.no_app_called_that)))
            else emptyList()) +
            found +
            inside +
            if (Prefs.webSearch.value) listOf(Results.Web(web, q.trim())) else emptyList()
    }

    /** Before anything is typed: what was used last, what is new, and then everything. */
    private fun suggestions(): List<Any> {
        val few = if (look.row) 4 else Prefs.drawerCols.value
        val last = Apps.recent(few)
        val new = Apps.fresh(few)
        fun titled(s: String, l: List<AppInfo>) =
            if (l.isEmpty()) emptyList() else listOf(Results.Heading(s)) + l
        val top =
            titled(words(R.string.recent), last) + titled(words(R.string.new_and_updated), new)
        return if (top.isEmpty()) Apps.visible
        else top + titled(words(R.string.all_apps), Apps.visible)
    }

    private fun web() = act.web(field.text.toString().trim())

    private fun hideKeyboard() {
        context
            .getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(windowToken, 0)
        field.clearFocus()
    }

    fun search() {
        slide(true)
        if (Prefs.drawerSearch.value == "none") search.visibility = VISIBLE
        keyboard()
    }

    private fun keyboard() {
        field.requestFocus()
        postDelayed(
            { context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) },
            120,
        )
    }

    private fun menu() {
        val ui = Ui(act)
        val own = Tab.all()
        ui.choose(
            words(R.string.app_drawer),
            listOf(
                words(R.string.new_folder),
                words(R.string.new_tab),
                words(R.string.suggest_tabs),
            ) +
                own.map { words(R.string.edit_the_tab, it.name) } +
                listOf(words(R.string.hidden_apps), words(R.string.drawer_settings)),
        ) { n ->
            when {
                n == 0 ->
                    Pickers(act).apps(
                        words(R.string.what_goes_in_the),
                        Apps.visible,
                        emptyList(),
                    ) { l ->
                        if (l.isNotEmpty()) {
                            val f =
                                Item(
                                    kind = Kind.FOLDER,
                                    container = Item.DRAWER,
                                    title = words(R.string.folder),
                                )
                            Store.save(f)
                            Store.save(
                                *l.mapIndexed { r, k ->
                                        Item(
                                            kind = Kind.APP,
                                            container = f.id,
                                            target = k.substringBefore('|'),
                                            user = k.substringAfter('|').toLong(),
                                            rank = r,
                                        )
                                    }
                                    .toTypedArray()
                            )
                            refresh()
                            EditSheet(act).item(f)
                        }
                    }
                n == 1 -> tab(null)
                n == 2 -> TabIdeas.show(ui, { act.say(it) })
                n - 3 < own.size -> tab(n - 3)
                n == own.size + 3 -> act.settings("hidden")
                else -> act.settings("drawer")
            }
        }
    }

    /** Making or changing a tab. */
    private fun tab(n: Int?) {
        val ui = Ui(act)
        val all = Tab.all().toMutableList()
        val t = n?.let { all[it] } ?: Tab("", emptyList(), false)
        ui.sheet(if (n == null) words(R.string.new_tab) else words(R.string.edit_tab)) { d ->
            addView(ui.field(t.name, words(R.string.name)) { t.name = it.trim() })
            val count = ui.text("${t.apps.size}", 15f, ui.p.accentText)
            addView(
                ui.row(words(R.string.apps), null, count) {
                    Pickers(act).apps(words(R.string.apps_in_this_tab), Apps.visible, t.apps) { l ->
                        t.apps = l
                        count.text = "${l.size}"
                    }
                }
            )
            addView(
                ui.toggle(
                    words(R.string.only_in_this_tab),
                    words(R.string.these_apps_leave_the),
                    { t.alone },
                    { t.alone = it },
                )
            )
            if (n != null)
                addView(
                    ui.row(words(R.string.remove_this_tab), words(R.string.its_apps_stay_on)) {
                        all.removeAt(n)
                        Tab.save(all)
                        d.dismiss()
                    }
                )
            addView(
                ui.button(words(R.string.save), true) {
                        if (t.name.isEmpty()) t.name = words(R.string.tab)
                        if (n == null) all += t
                        Tab.save(all)
                        d.dismiss()
                    }
                    .apply {
                        layoutParams =
                            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                                setMargins(20.dp, 14.dp, 20.dp, 8.dp)
                            }
                    }
            )
        }
    }

    // Moving

    private fun set(v: Float) {
        val was = open
        open = v.coerceIn(0f, 1f)
        if (was == 0f && open > 0f) {
            visibility = VISIBLE
            if (stale) build()
            if (!Prefs.drawerRemember.value && !stayOn) pager.jump(0)
            stayOn = false
            Pickers.lightBars(act.window, ink != Color.WHITE)
        }
        translationY = (1 - open) * height * .75f
        alpha = (open * 1.6f).coerceAtMost(1f)
        home.behind(open)
        home.glass.set("drawer", open)
        if (open == 0f && was > 0f) closed()
    }

    private fun closed() {
        visibility = INVISIBLE
        hideKeyboard()
        find("")
        if (field.text.isNotEmpty()) field.setText("")
        if (!Prefs.drawerRemember.value)
            for (i in 0 until pager.count) listAt(i)?.scrollToPosition(0)
        Pickers.lightBars(act.window, false)
        if (Prefs.drawerSearch.value == "none") search.visibility = INVISIBLE
    }

    private var from = 0f

    /** While closing, touches go to the home screen below. */
    val over
        get() = open > 0f && !leaving

    private val leaving
        get() = spring.running && spring.goal == 0f

    fun grab() {
        spring.stop()
        from = open
        if (stale) {
            visibility = VISIBLE
            build()
        }
    }

    fun pull(by: Float) = set(from + by)

    /** vy in pixels a second, up is negative. */
    fun release(vy: Float) {
        val fast = 420 * resources.displayMetrics.density
        slide(
            if (vy < -fast) true
            else if (vy > fast) false else open > if (from == 0f) .32f else .68f,
            -vy / height.coerceAtLeast(1),
        )
    }

    fun slide(up: Boolean, speed: Float = 0f) {
        if (!up && open == 0f) return
        if (!up) hideKeyboard()
        if (stale && up) {
            visibility = VISIBLE
            build()
        }
        spring.start(open, if (up) 1f else 0f, speed) {
            if (up && Prefs.drawerKeyboard.value && Prefs.drawerSearch.value != "none") keyboard()
        }
    }

    fun jump(up: Boolean) {
        spring.stop()
        set(if (up) 1f else 0f)
    }

    /** Back first empties the search. */
    fun back(): Boolean {
        if (field.text.isEmpty() && results.visibility != VISIBLE) return false
        leaveSearch()
        return true
    }

    private fun leaveSearch() {
        field.setText("")
        hideKeyboard()
        find("")
    }

    // Pulling down from the top of the list closes it.
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var y0 = 0f
    private var x0 = 0f
    private var closing = false
    private var may = false
    private var v: VelocityTracker? = null

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (leaving) return false
                x0 = e.x
                y0 = e.rawY
                closing = false
                v?.recycle()
                v = VelocityTracker.obtain()
                val list: View? =
                    if (results.visibility == VISIBLE) results else pager.getChildAt(pager.current)
                may = !letters.under(e.x, e.y) && list?.canScrollVertically(-1) != true
            }
            MotionEvent.ACTION_MOVE ->
                if (
                    !closing &&
                        may &&
                        e.rawY - y0 > slop &&
                        e.rawY - y0 > abs(e.x - x0) * 1.3f &&
                        home.menu == null &&
                        !home.drag.active
                ) {
                    closing = true
                    y0 = e.rawY
                    grab()
                    val c = MotionEvent.obtain(e)
                    c.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(c)
                    c.recycle()
                    hideKeyboard()
                } else if (e.rawY - y0 < -slop || abs(e.x - x0) > slop) may = false
        }
        MotionEvent.obtain(e).let { m ->
            m.setLocation(e.rawX, e.rawY)
            v?.addMovement(m)
            m.recycle()
        }
        if (!closing) return super.dispatchTouchEvent(e)
        if (e.actionMasked != MotionEvent.ACTION_CANCEL) pull((y0 - e.rawY) / (height * .62f))
        if (
            e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            v!!.computeCurrentVelocity(1000)
            release(if (e.actionMasked == MotionEvent.ACTION_UP) v!!.yVelocity else 0f)
            closing = false
        }
        return true
    }

    // The letters at the side

    private class Index(val names: List<Pair<Int, String>>)

    private inner class Letters : View(context) {
        private var marks: List<Pair<String, Int>> = emptyList()
        private val pen =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Type.of(context, 600)
            }
        private var at = -1

        init {
            contentDescription = words(R.string.jump_to_a_letter)
        }

        fun of(pages: List<Int>) {
            val i = listAt(pages.firstOrNull() ?: 0)?.tag as? Index
            val out = LinkedHashMap<String, Int>()
            i?.names?.forEach { (n, s) -> out.putIfAbsent(initial(s), n) }
            marks = out.toList()
            invalidate()
        }

        // The big letter shows toward the middle of the screen, on whichever side the letters are.
        private val side
            get() = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1

        fun under(x: Float, y: Float) =
            visibility == VISIBLE &&
                marks.isNotEmpty() &&
                abs(x - left - mid()) <= 15.dp &&
                y >= top + top() - 6.dp &&
                y <= top + top() + step() * marks.size + 6.dp

        /** The middle of the strip at the edge. */
        private fun mid() = if (side > 0) width - 15f.dp else 15f.dp

        private fun step() =
            minOf(
                18f.dp,
                (height - paddingTop - paddingBottom) / marks.size.coerceAtLeast(1).toFloat(),
            )

        private fun top() =
            paddingTop + (height - paddingTop - paddingBottom - step() * marks.size) / 2

        override fun onDraw(c: Canvas) {
            val s = step()
            val t = top()
            val small = minOf(11f.dp, s * .8f)
            marks.forEachIndexed { n, (l, _) ->
                // Letters near the finger grow and move out from under it.
                val near = if (at < 0) 0f else (1 - abs(n - at) / 4f).coerceIn(0f, 1f)
                val k = near * near
                pen.textSize = small + (22f.dp - small) * k
                pen.color =
                    if (n == at) accent
                    else (ink and 0xFFFFFF) or ((0xAA + (0x55 * near).toInt()) shl 24)
                c.drawText(
                    l,
                    mid() - side * k * 30.dp,
                    t + s * n + s / 2 - (pen.ascent() + pen.descent()) / 2,
                    pen,
                )
            }
            if (at in marks.indices) {
                val y = (t + s * at + s / 2).coerceIn(top() + 20.dp, height - 40f.dp)
                pen.color = accent
                val far = mid() - side * 92.dp
                c.drawCircle(far, y, 30f.dp, pen)
                pen.color = Accent.on(accent)
                pen.textSize = 30f.dp
                c.drawText(marks[at].first, far, y + 11.dp, pen)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            // Only where the letters are: over and under them, touches are for what is there.
            if (marks.isEmpty() || at < 0 && !under(left + e.x, top + e.y)) return false
            if (e.actionMasked == MotionEvent.ACTION_DOWN)
                parent.requestDisallowInterceptTouchEvent(true)
            if (
                e.actionMasked == MotionEvent.ACTION_UP ||
                    e.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                at = -1
                spot = null
                invalidate()
                return true
            }
            val n = ((e.y - top()) / step()).toInt().coerceIn(0, marks.size - 1)
            if (n != at) {
                at = n
                Motion.buzz(this, false)
                (listAt(pager.current)?.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(marks[n].second, 0)
                spot = marks[n].first
                invalidate()
            }
            return true
        }
    }
}
