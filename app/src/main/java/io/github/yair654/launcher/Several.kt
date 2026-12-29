package io.github.yair654.launcher

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout

/** Choosing several things on the home screen, to move or remove them together. */
class Several(private val home: HomeView, first: Item) {
    val chosen = LinkedHashSet<Item>().apply { add(first) }
    private val ui = Ui(home.act, true)
    private val count = ui.text("", 15f, Color.WHITE, true)
    private val bar = bar()

    fun show() {
        home.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        bar.setPadding(12.dp, 0, 12.dp, home.bars.foot + 10.dp)
        bar.translationY = 220f.dp
        bar.animate()
            .translationY(0f)
            .setDuration(Motion.time(240))
            .setInterpolator(Motion.out)
            .start()
        changed()
    }

    val top
        get() = bar.top

    private fun bar(): View =
        ui.column().apply {
            layoutDirection = Words.direction
            clipChildren = false
            clipToPadding = false
            isClickable = true
            addView(
                ui.column().apply {
                    background = ui.round(ui.p.card and 0xFFFFFF or (0xF2 shl 24), 26f.dp)
                    elevation = 6f.dp
                    addView(count.apply { setPadding(20.dp, 14.dp, 20.dp, 0) })
                    addView(
                        ui.text(words(R.string.hold_one_of_them), 13.5f, ui.p.soft).apply {
                            setPadding(20.dp, 2.dp, 20.dp, 0)
                        }
                    )
                    addView(
                        ui.tools(
                                listOf(
                                    ui.tool(R.drawable.s_folder, words(R.string.new_folder)) {
                                        folder()
                                    },
                                    ui.tool(
                                        R.drawable.s_delete,
                                        words(R.string.remove),
                                        0xFFFF8A80.toInt(),
                                    ) {
                                        val l = chosen.toList()
                                        home.endSeveral()
                                        home.remove(l)
                                    },
                                    ui.tool(
                                        R.drawable.s_check,
                                        words(R.string.done),
                                        ui.p.accentText,
                                    ) {
                                        home.endSeveral()
                                    },
                                )
                            )
                            .apply {
                                background = null
                                elevation = 0f
                            }
                    )
                }
            )
        }

    fun toggle(i: Item) {
        if (!chosen.remove(i)) chosen += i
        if (chosen.isEmpty()) home.endSeveral() else changed()
        Motion.buzz(home, false)
    }

    private fun changed() {
        count.text = counted(R.plurals.chosen, chosen.size)
        home.markChosen()
    }

    /** In the place of the first of them. Folders that were chosen too stay as they are. */
    private fun folder() {
        val l = chosen.filter { !it.isFolder }
        if (l.size < 2) {
            home.act.say(words(R.string.choose_at_least_two))
            return
        }
        val f = makeFolder(l)
        home.endSeveral()
        home.sync()
        if (f.container == Item.DESK) home.desk.goTo(f.screen)
    }

    fun leave() {
        // Fading out, but no longer touchable.
        home.overlay.add(bar)
        bar.animate()
            .translationY(bar.height.toFloat() + 40.dp)
            .setDuration(Motion.time(180))
            .withEndAction { home.overlay.remove(bar) }
            .start()
    }

    companion object {
        fun makeFolder(l: List<Item>): Item {
            val at = l[0]
            val f =
                Item(
                        kind = Kind.FOLDER,
                        container = at.container,
                        screen = at.screen,
                        x = at.x,
                        y = at.y,
                        w = at.w,
                        h = at.h,
                    )
                    .apply { cover = Prefs.folderCover.value }
            Store.save(f)
            l.forEachIndexed { n, i ->
                i.container = f.id
                i.rank = n
                i.w = 2
                i.h = 2
            }
            Store.save(*l.toTypedArray())
            return f
        }
    }
}
