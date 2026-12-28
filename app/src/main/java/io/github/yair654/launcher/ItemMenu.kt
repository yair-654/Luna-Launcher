package io.github.yair654.launcher

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/** The long press menu. A cover folder gets the same menu as its cover app. */
class ItemMenu(private val home: HomeView, private val v: IconView) {
    private val act = home.act
    private val ui = Ui(act)
    private val p = ui.p
    private val scrim = FrameLayout(act)
    private lateinit var box: View

    private fun line(
        s: String,
        icon: android.graphics.drawable.Drawable? = null,
        pic: Int = 0,
        go: () -> Unit,
    ) =
        LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 48.dp
            setPadding(18.dp, 6.dp, 18.dp, 6.dp)
            background = ui.press()
            isFocusable = true
            if (icon != null)
                addView(
                    ImageView(act).apply { setImageDrawable(icon) },
                    LinearLayout.LayoutParams(24.dp, 24.dp).apply { marginEnd = 14.dp },
                )
            if (pic != 0)
                addView(
                    ui.pic(pic, p.soft),
                    LinearLayout.LayoutParams(22.dp, 22.dp).apply {
                        marginStart = 1.dp
                        marginEnd = 15.dp
                    },
                )
            addView(
                ui.text(s, 15.5f, p.ink).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            setOnClickListener {
                home.closeMenu()
                go()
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
        val col =
            ui.column().apply {
                layoutDirection = Words.direction
                setPadding(0, 8.dp, 0, 8.dp)
            }
        // The app's own shortcuts first. A held shortcut can be carried to the home screen.
        val short = app?.let { Apps.shortcuts(it).take(5) }.orEmpty()
        for (s in short) col.addView(
            line(
                    s.shortLabel?.toString() ?: s.id,
                    try {
                        Apps.launcher.getShortcutIconDrawable(s, 0)
                    } catch (_: Exception) {
                        null
                    },
                ) {
                    try {
                        Apps.launcher.startShortcut(s, null, null)
                    } catch (_: Exception) {
                        act.say(words(R.string.this_shortcut_no_longer))
                    }
                }
                .apply {
                    setOnLongClickListener {
                        if (!locked) {
                            home.closeMenu()
                            val n =
                                Item(
                                    kind = Kind.SHORTCUT,
                                    target = s.`package`,
                                    extra = s.id,
                                    user = app!!.serial,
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
        )
        if (short.isNotEmpty()) col.addView(ui.rule())

        if (i != null && !locked) {
            // Editing a folder shows what is in it, so a private one asks for the lock first.
            val secret =
                i.isFolder &&
                    (i.locked ||
                        Prefs.hiddenAuth.value &&
                            Store.inside(i).drop(1).any { Apps.isHidden(it.appKey) })
            col.addView(
                line(
                    if (i.isFolder && !i.cover) words(R.string.edit_folder)
                    else words(R.string.edit_name_and_icon),
                    pic = R.drawable.s_edit,
                ) {
                    act.guarded(secret) { EditSheet(act).item(i, secret) }
                }
            )
            // A cover folder gets an app's menu, so nothing gives away that it's a folder.
            if (i.isFolder && !i.cover) {
                col.addView(
                    line(words(R.string.choose_apps), pic = R.drawable.s_add) {
                        act.guarded(secret) { EditSheet(act).contents(i, secret) }
                    }
                )
                if (Store.inside(i).size > 2)
                    col.addView(
                        line(words(R.string.sort_a_to_z), pic = R.drawable.s_sort) { sort(i) }
                    )
            }
            if (i.container == Item.DRAWER)
                col.addView(
                    line(words(R.string.remove_folder), pic = R.drawable.s_delete) {
                        act.letGo(Store.delete(i))
                        home.drawer.refresh()
                    }
                )
            else
                col.addView(
                    line(words(R.string.remove), pic = R.drawable.s_close) { home.remove(i) }
                )
        }
        // Private apps can't be added, renamed or get another icon.
        if (v.app != null && !v.app!!.secret) {
            val a = v.app!!
            col.addView(
                line(words(R.string.edit_name_and_icon), pic = R.drawable.s_edit) {
                    AppSheet(act, act.files).show(a)
                }
            )
            if (!Prefs.lockDesk.value)
                col.addView(
                    line(words(R.string.add_to_home_screen), pic = R.drawable.s_add) {
                        val n =
                            Item(
                                kind = Kind.APP,
                                target = a.key.substringBefore('|'),
                                user = a.serial,
                            )
                        Store.placeAnywhere(n, home.desk.current)
                        Store.save(n)
                        home.sync()
                        act.say(words(R.string.added_to_page, n.screen + 1))
                    }
                )
            col.addView(
                line(words(R.string.hide), pic = R.drawable.s_hidden) {
                    Apps.hide(a.key, true)
                    home.sync()
                    act.say(words(R.string.hidden_to_see_it))
                }
            )
        }
        if (app != null) {
            col.addView(
                line(words(R.string.app_info), pic = R.drawable.s_info) { act.appInfo(app) }
            )
            if (act.canUninstall(app))
                col.addView(
                    line(words(R.string.uninstall), pic = R.drawable.s_delete) {
                        act.uninstall(app)
                    }
                )
        }
        if (i != null && locked)
            col.addView(
                line(words(R.string.unlock_the_home_screen), pic = R.drawable.s_unlock) {
                    Prefs.lockDesk.value = false
                }
            )

        box =
            ScrollView(act).apply {
                addView(col)
                isVerticalScrollBarEnabled = false
                background =
                    GradientDrawable().apply {
                        setColor(p.card)
                        cornerRadius = 24f.dp
                    }
                clipToOutline = true
                elevation = 14f.dp
            }
        scrim.setOnClickListener { home.closeMenu() }
        val w = 236.dp
        box.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((home.height * .7f).toInt(), View.MeasureSpec.AT_MOST),
        )
        val h = box.measuredHeight
        val at = IntArray(2)
        val me = IntArray(2)
        v.getLocationInWindow(at)
        home.getLocationInWindow(me)
        val r = v.iconRect()
        r.offset((at[0] - me[0]).toFloat(), (at[1] - me[1]).toFloat())
        val above = r.top - h - 8.dp > home.bars.top
        val x =
            (if (r.centerX() < home.width / 2) r.left - 4.dp else r.right + 4.dp - w)
                .toInt()
                .coerceIn(8.dp, (home.width - w - 8.dp).coerceAtLeast(8.dp))
        val y =
            (if (above) r.top - h - 8.dp else r.bottom + 8.dp)
                .toInt()
                .coerceIn(
                    home.bars.top + 4.dp,
                    (home.height - h - home.bars.bottom - 4.dp).coerceAtLeast(home.bars.top + 4.dp),
                )
        scrim.addView(
            box,
            FrameLayout.LayoutParams(w, h).apply {
                leftMargin = x
                topMargin = y
            },
        )
        home.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        box.pivotX = r.centerX() - x
        box.pivotY = if (above) h.toFloat() else 0f
        box.scaleX = .85f
        box.scaleY = .85f
        box.alpha = 0f
        box.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(Motion.time(150))
            .setInterpolator(Motion.out)
            .start()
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
        home.removeView(scrim)
    }
}
