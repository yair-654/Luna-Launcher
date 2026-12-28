package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.ShortcutInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** What the search in the drawer shows: an answer, apps, shortcuts inside apps, and the web. */
@SuppressLint("ViewConstructor")
class Results(private val act: HomeActivity, private val icon: () -> IconView) : RecyclerView(act) {
    class Heading(val text: String)

    class Web(val text: String, val query: String)

    private var look = Look.drawer(Color.BLACK)
    private var ink = Color.BLACK
    private var accent = Color.BLACK
    private var cell = 0
    private var columns = 1
    private var cells: List<Any> = emptyList()

    init {
        clipToPadding = false
        itemAnimator = null
        overScrollMode = OVER_SCROLL_NEVER
    }

    /**
     * As the drawer around it. [cell] is how tall an app is there, whatever room the keyboard
     * leaves.
     */
    fun dress(look: Look, ink: Int, accent: Int, cell: Int, end: Int) {
        this.look = look
        this.ink = ink
        this.accent = accent
        this.cell = if (cell > 0) cell else look.icon + 40.dp
        columns = if (look.row) 1 else Prefs.drawerCols.value
        val pad = Prefs.drawerPadSide.value.dp
        setPaddingRelative(pad, 4.dp, pad + end, 24.dp)
    }

    fun show(l: List<Any>) {
        cells = l
        layoutManager =
            GridLayoutManager(context, columns).apply {
                spanSizeLookup =
                    object : GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(p: Int) = if (cells[p] is AppInfo) 1 else columns
                    }
            }
        adapter = Cells()
    }

    fun firstApp(): View? = layoutManager?.findViewByPosition(cells.indexOfFirst { it is AppInfo })

    private inner class Cells : Adapter<Rows.H>() {
        override fun getItemCount() = cells.size

        override fun getItemViewType(p: Int) =
            when (cells[p]) {
                is AppInfo -> 0
                is Heading -> 1
                is Answer -> 2
                is ShortcutInfo -> 3
                else -> 4
            }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            Rows.H(
                when (t) {
                    0 -> icon().apply { layoutParams = LayoutParams(MATCH_PARENT, cell) }
                    1 -> heading()
                    2 -> AnswerCard()
                    else -> Line()
                }
            )

        override fun onBindViewHolder(h: Rows.H, p: Int) {
            val v = h.itemView
            when (val c = cells[p]) {
                is AppInfo -> {
                    v.tag = null
                    (v as IconView).bind(c, look)
                }
                is Heading -> (v as TextView).text = c.text
                is Answer -> (v as AnswerCard).show(c)
                is ShortcutInfo -> (v as Line).show(c)
                is Web -> (v as Line).show(c)
            }
        }
    }

    private fun shade(alpha: Int) = ink and 0xFFFFFF or (alpha shl 24)

    private fun round(color: Int, r: Float) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = r
        }

    private fun press(r: Float) =
        RippleDrawable(ColorStateList.valueOf(shade(0x1F)), null, round(Color.WHITE, r))

    private fun text(size: Float, color: Int, weight: Int) =
        TextView(context).apply {
            textSize = size
            setTextColor(color)
            typeface = Type.of(context, weight)
            ellipsize = TextUtils.TruncateAt.END
            maxLines = 1
            textAlignment = TEXT_ALIGNMENT_VIEW_START
        }

    private fun heading() =
        text(13f, accent, 600).apply {
            layoutParams = LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            setPaddingRelative(12.dp, 14.dp, 12.dp, 4.dp)
        }

    /** A shortcut inside an app, or the way to the browser. */
    private inner class Line : LinearLayout(context) {
        private val pic = ImageView(context)
        private val title = text(15f, ink, 400).apply { maxLines = 2 }
        private val sub = text(13f, shade(0xB3), 400)

        init {
            layoutParams = LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 56.dp
            setPaddingRelative(16.dp, 6.dp, 16.dp, 6.dp)
            isFocusable = true
            background = press(20f.dp)
            addView(pic, LayoutParams(24.dp, 24.dp).apply { marginEnd = 14.dp })
            addView(
                LinearLayout(context).apply {
                    orientation = VERTICAL
                    addView(title)
                    addView(sub)
                },
                LayoutParams(0, WRAP_CONTENT, 1f),
            )
        }

        fun show(w: Web) {
            pic.setImageResource(R.drawable.s_search)
            pic.setColorFilter(accent)
            title.text = w.text
            sub.visibility = GONE
            setOnClickListener { act.web(w.query) }
        }

        fun show(s: ShortcutInfo) {
            pic.clearColorFilter()
            pic.setImageDrawable(
                try {
                    Apps.launcher.getShortcutIconDrawable(s, 0)
                } catch (_: Exception) {
                    null
                }
            )
            title.text = s.shortLabel ?: s.longLabel
            sub.text =
                Apps.all
                    .firstOrNull { it.cn.packageName == s.`package` && it.user == s.userHandle }
                    ?.label
            sub.visibility = if (sub.text.isNullOrEmpty()) GONE else VISIBLE
            setOnClickListener {
                try {
                    Apps.launcher.startShortcut(s, null, null)
                } catch (_: Exception) {
                    act.say(words(R.string.this_shortcut_no_longer))
                }
            }
        }
    }

    fun copy(a: Answer) {
        context
            .getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(a.asked, a.copy))
        // Android 13 and newer show their own message.
        if (Build.VERSION.SDK_INT < 33) act.say(words(R.string.copied))
    }

    /**
     * What the search worked out by itself: how it understood the question, and the result. A tap
     * copies it.
     */
    private inner class AnswerCard : LinearLayout(context) {
        private val ask = text(14f, shade(0xB3), 400)
        private val big = text(28f, ink, 600).apply { maxLines = 2 }

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(20.dp, 14.dp, 16.dp, 14.dp)
            isFocusable = true
            layoutParams =
                RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(8.dp, 8.dp, 8.dp, 8.dp)
                }
            background = round(shade(0x12), 24f.dp)
            foreground = press(24f.dp)
            addView(
                LinearLayout(context).apply {
                    orientation = VERTICAL
                    addView(ask)
                    addView(big.apply { setPadding(0, 2.dp, 0, 0) })
                },
                LayoutParams(0, WRAP_CONTENT, 1f),
            )
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.s_copy)
                    setColorFilter(accent)
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LayoutParams(22.dp, 22.dp).apply { marginStart = 12.dp },
            )
        }

        fun show(a: Answer) {
            ask.text = a.asked
            big.text = a.result
            big.textSize = if (a.result.length > 26) 19f else if (a.result.length > 18) 23f else 28f
            contentDescription = words(R.string.answer_copy, a.asked, a.result)
            setOnClickListener { copy(a) }
        }
    }
}
