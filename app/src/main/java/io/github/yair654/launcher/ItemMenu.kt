package io.github.yair654.launcher

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** The long press menu. A cover folder gets the same menu as its cover app. */
class ItemMenu(private val home: HomeView, private val v: IconView) {
    private val act = home.act
    private val ui = Ui(act)
    private val p = ui.p
    private val scrim = FrameLayout(act)

    private fun line(pic: View, name: String) =
        LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 52.dp
            setPadding(16.dp, 6.dp, 18.dp, 6.dp)
            isFocusable = true
            addView(pic, LinearLayout.LayoutParams(26.dp, 26.dp).apply { marginEnd = 14.dp })
            addView(
                ui.text(name, 15.5f, p.ink).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
        }

    /** One of the app's own shortcuts. Held, it goes on the home screen. */
    private fun shortcut(s: android.content.pm.ShortcutInfo, app: AppInfo, locked: Boolean) =
        line(
                ImageView(act).apply {
                    setImageDrawable(
                        try {
                            Apps.launcher.getShortcutIconDrawable(s, 0)
                        } catch (_: Exception) {
                            null
                        }
                    )
                },
                s.shortLabel?.toString() ?: s.id,
            )
            .apply {
                setOnClickListener {
                    home.closeMenu()
                    try {
                        Apps.launcher.startShortcut(s, null, null)
                    } catch (_: Exception) {
                        act.say(words(R.string.this_shortcut_no_longer))
                    }
                }
                setOnLongClickListener {
                    if (!locked) {
                        home.closeMenu()
                        val n =
                            Item(
                                kind = Kind.SHORTCUT,
                                target = s.`package`,
                                extra = s.id,
                                user = app.serial,
                                title = s.shortLabel?.toString(),
                            )
                        Store.placeAnywhere(n, home.desk.current)
                        Store.save(n)
                        Apps.pinShortcuts(n.target, n.user)
                        home.sync()
                        home.drawer.slide(false)
                        home.desk.goTo(n.screen)
                    }
                    true
                }
            }

    fun show() {
        val i = v.item
        val app =
            v.app
                ?: i?.let {
                    if (it.isFolder)
                        (if (it.cover) Store.inside(it).firstOrNull()?.let(Apps::of) else null)
                    else if (it.kind == Kind.APP) Apps.of(it) else null
                }
        val fromDrawer = v.app != null || i?.container == Item.DRAWER
        val locked = Prefs.lockDesk.value && !fromDrawer
        val short = app?.let { Apps.shortcuts(it).take(5) }.orEmpty()

        val tools = ArrayList<View>()
        fun tool(pic: Int, name: Int, whole: Int = name, color: Int = p.ink, go: () -> Unit) {
            tools +=
                ui.tool(pic, words(name), color) {
                        home.closeMenu()
                        go()
                    }
                    .apply { contentDescription = words(whole) }
        }
        if (i != null && !locked) {
            // Editing a folder shows what is in it, so a private one asks for the lock first.
            val secret =
                i.isFolder &&
                    (i.locked ||
                        Prefs.hiddenAuth.value &&
                            Store.inside(i).drop(1).any { Apps.isHidden(it.appKey) })
            // A cover folder gets an app's menu, so nothing gives away that it's a folder.
            val folder = i.isFolder && !i.cover
            tool(
                R.drawable.s_edit,
                R.string.edit,
                if (folder) R.string.edit_folder else R.string.edit_name_and_icon,
            ) {
                act.guarded(secret) { EditSheet(act).item(i, secret) }
            }
            if (folder) {
                tool(R.drawable.s_add, R.string.apps, R.string.choose_apps) {
                    act.guarded(secret) { EditSheet(act).contents(i, secret) }
                }
                if (Store.inside(i).size > 2)
                    tool(R.drawable.s_sort, R.string.sort, R.string.sort_a_to_z) { sort(i) }
            }
            if (i.container == Item.DESK)
                tool(R.drawable.s_select, R.string.select, R.string.select_more) { home.choose(i) }
            if (i.container == Item.DRAWER)
                tool(R.drawable.s_close, R.string.remove, R.string.remove_folder) {
                    act.letGo(Store.delete(i))
                    home.drawer.refresh()
                }
            else tool(R.drawable.s_close, R.string.remove) { home.remove(i) }
        }
        // Private apps can't be added, renamed or get another icon.
        if (v.app != null && !v.app!!.secret) {
            val a = v.app!!
            if (!Prefs.lockDesk.value)
                tool(R.drawable.s_add, R.string.add, R.string.add_to_home_screen) {
                    val n =
                        Item(kind = Kind.APP, target = a.key.substringBefore('|'), user = a.serial)
                    Store.placeAnywhere(n, home.desk.current)
                    Store.save(n)
                    home.sync()
                    act.say(words(R.string.added_to_page, n.screen + 1))
                }
            tool(R.drawable.s_edit, R.string.edit, R.string.edit_name_and_icon) {
                AppSheet(act, act.files).show(a)
            }
            tool(R.drawable.s_hidden, R.string.hide) {
                Apps.hide(a.key, true)
                home.sync()
                act.say(words(R.string.hidden_to_see_it))
            }
        }
        if (app != null) {
            tool(R.drawable.s_info, R.string.info, R.string.app_info) { act.appInfo(app) }
            if (act.canUninstall(app))
                tool(
                    R.drawable.s_delete,
                    R.string.uninstall_short,
                    R.string.uninstall,
                    if (p.dark) 0xFFFF8A80.toInt() else 0xFFC62F3B.toInt(),
                ) {
                    act.uninstall(app)
                }
        }
        if (i != null && locked)
            tool(R.drawable.s_unlock, R.string.unlock, R.string.unlock_the_home_screen) {
                Prefs.lockDesk.value = false
            }
        val lines = short.map { shortcut(it, app!!, locked) }.toMutableList<View>()
        if (app != null && !app.secret && !Prefs.lockDesk.value && WidgetPicker.of(act, app).any())
            lines +=
                line(ui.pic(R.drawable.s_widget, p.ink), words(R.string.widgets)).apply {
                    setOnClickListener {
                        home.closeMenu()
                        home.drawer.slide(false)
                        home.closeFolder()
                        WidgetPicker(act).show(app)
                    }
                }
        place(lines, tools)
    }

    /**
     * Two parts over or under the held icon: a strip with what can be done to it, always the nearer
     * one, and the app's shortcuts as pieces of one card.
     */
    private fun place(short: List<View>, tools: List<View>) {
        val at = IntArray(2)
        val me = IntArray(2)
        v.getLocationInWindow(at)
        home.getLocationInWindow(me)
        val r = v.iconRect()
        r.offset((at[0] - me[0]).toFloat(), (at[1] - me[1]).toFloat())
        // The held icon stays bright and grows a little, while the rest steps back.
        val held =
            ImageView(act).apply {
                setImageBitmap(v.snapshot())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        val s = r.width().toInt()
        scrim.addView(
            held,
            FrameLayout.LayoutParams(s, s).apply {
                leftMargin = r.left.toInt()
                topMargin = r.top.toInt()
            },
        )
        held.animate().scaleX(1.12f).scaleY(1.12f).setDuration(Motion.time(220)).start()

        val back = Accent.mix(p.card, p.accent, .05f)
        val room = home.width - home.bars.left - home.bars.right - 16.dp
        val strip =
            ui.tools(tools, room, 62.dp).apply {
                layoutDirection = Words.direction
                background = ui.round(back, 26f.dp)
                elevation = 8f.dp
            }
        val rows =
            ui.column().apply {
                layoutDirection = Words.direction
                short.forEachIndexed { n, x ->
                    val big = 24f.dp
                    val small = 6f.dp
                    val t = if (n == 0) big else small
                    val b = if (n == short.size - 1) big else small
                    val form = floatArrayOf(t, t, t, t, b, b, b, b)
                    fun plate(color: Int) =
                        GradientDrawable().apply {
                            setColor(color)
                            cornerRadii = form
                        }
                    x.background =
                        android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(p.ink and 0x22FFFFFF),
                            plate(back),
                            plate(-1),
                        )
                    x.elevation = 8f.dp
                    addView(
                        x,
                        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                            if (n > 0) topMargin = 3.dp
                        },
                    )
                }
            }
        val w =
            strip.minimumWidth.coerceAtLeast(if (short.isEmpty()) 0 else 248.dp).coerceAtMost(room)
        val gap = 8.dp
        fun size(x: View) =
            x.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.UNSPECIFIED,
            )
        size(strip)
        size(rows)
        val h = strip.measuredHeight + if (short.isEmpty()) 0 else gap + rows.measuredHeight
        val away = 14.dp
        val above = r.top - h - away > home.bars.top
        val x =
            (r.centerX() - w / 2)
                .toInt()
                .coerceIn(
                    home.bars.left + 8.dp,
                    (home.width - home.bars.right - w - 8.dp).coerceAtLeast(home.bars.left + 8.dp),
                )
        val y =
            (if (above) r.top - h - away else r.bottom + away)
                .toInt()
                .coerceIn(
                    home.bars.top + 4.dp,
                    (home.height - h - home.bars.bottom - 4.dp).coerceAtLeast(home.bars.top + 4.dp),
                )
        val box =
            FrameLayout(act).apply {
                clipChildren = false
                clipToPadding = false
                fun put(x: View, top: Int) =
                    addView(
                        x,
                        FrameLayout.LayoutParams(w, x.measuredHeight).apply { topMargin = top },
                    )
                if (short.isNotEmpty()) put(rows, if (above) 0 else strip.measuredHeight + gap)
                put(strip, if (above) h - strip.measuredHeight else 0)
            }
        scrim.clipChildren = false
        scrim.addView(
            box,
            FrameLayout.LayoutParams(w, h).apply {
                leftMargin = x
                topMargin = y
            },
        )
        scrim.setOnClickListener { home.closeMenu() }
        home.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        Motion.run(180, step = { scrim.setBackgroundColor((0x52 * it).toInt() shl 24) })
        // Each part opens out of the icon, the farther ones a moment later.
        val parts = listOf(strip) + if (above) short.reversed() else short
        parts.forEachIndexed { n, part ->
            val down = if (above) 26f.dp else -26f.dp
            part.pivotX = r.centerX() - x
            part.pivotY = if (above) part.measuredHeight.toFloat() else 0f
            part.scaleX = .7f
            part.scaleY = .7f
            part.alpha = 0f
            part.translationY = down
            part
                .animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .alpha(1f)
                .setStartDelay(Motion.time(1 + n * 22))
                .setDuration(Motion.time(260))
                .setInterpolator(android.view.animation.OvershootInterpolator(1.1f))
                .start()
        }
    }

    /**
     * By name. The first app of a folder that looks like one app stays first: it is the one that
     * shows.
     */
    private fun sort(f: Item) {
        val all = Store.inside(f)
        val first = if (f.cover) all.take(1) else emptyList()
        val by = java.text.Collator.getInstance()
        val l =
            first +
                (all - first.toSet()).sortedWith { a, b ->
                    by.compare(IconView.labelOf(a), IconView.labelOf(b))
                }
        l.forEachIndexed { n, k -> k.rank = n }
        Store.save(*l.toTypedArray())
        home.sync()
        home.drawer.refresh()
    }

    fun gone() {
        // Fading out, but no longer touchable.
        home.overlay.add(scrim)
        scrim
            .animate()
            .alpha(0f)
            .setDuration(Motion.time(110))
            .withEndAction { home.overlay.remove(scrim) }
            .start()
    }
}
