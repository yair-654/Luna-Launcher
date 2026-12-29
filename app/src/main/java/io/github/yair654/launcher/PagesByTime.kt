package io.github.yair654.launcher

import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormatSymbols
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

/** Home screen pages that show only at certain hours. */
object PagesByTime {
    /**
     * When a page shows. [from] and [until] are minutes of the day, and [days] are numbered as in
     * [Calendar], 1 for Sunday.
     */
    data class Rule(
        val from: Int = 8 * 60,
        val until: Int = 17 * 60,
        val days: Set<Int> = (1..7).toSet(),
    ) {
        /** Hours over midnight belong to the day they begin on. */
        fun fits(day: Int, minute: Int): Boolean {
            val before = if (day == 1) 7 else day - 1
            return if (from < until) day in days && minute in from until until
            else day in days && minute >= from || before in days && minute < until
        }
    }

    /** The pages left out when this was last looked at. */
    var now = emptySet<Int>()
        private set

    fun rules(): Map<Int, Rule> =
        try {
            JSONObject(Prefs.pageRules.value).let { o ->
                o.keys()
                    .asSequence()
                    // Pages could follow Do Not Disturb once. Those are always there now.
                    .filter { !o.getJSONObject(it).optBoolean("quiet") }
                    .map { k ->
                        val r = o.getJSONObject(k)
                        val days = r.optJSONArray("days") ?: JSONArray((1..7).toList())
                        k.toInt() to
                            Rule(
                                r.optInt("from").coerceIn(0, 24 * 60 - 1),
                                r.optInt("until").coerceIn(0, 24 * 60 - 1),
                                (0 until days.length()).map { days.getInt(it) }.toSet(),
                            )
                    }
                    .toMap()
            }
        } catch (_: Exception) {
            emptyMap()
        }

    private fun save(l: Map<Int, Rule>) {
        val o = JSONObject()
        for ((page, r) in l) o.put(
            "$page",
            JSONObject()
                .put("from", r.from)
                .put("until", r.until)
                .put("days", JSONArray(r.days.sorted())),
        )
        Prefs.pageRules.value = o.toString()
    }

    fun set(page: Int, r: Rule?) = save(if (r == null) rules() - page else rules() + (page to r))

    /** Pages were added, removed or changed places: [to] tells where each is now, or null. */
    fun moved(to: (Int) -> Int?) {
        val l = rules()
        if (l.isNotEmpty()) save(l.mapNotNull { (n, r) -> to(n)?.let { it to r } }.toMap())
    }

    fun hidden(): Set<Int> {
        val l = rules()
        if (l.isEmpty()) {
            now = emptySet()
            return now
        }
        val t = Calendar.getInstance()
        return hidden(
            l,
            t.get(Calendar.DAY_OF_WEEK),
            t.get(Calendar.HOUR_OF_DAY) * 60 + t.get(Calendar.MINUTE),
        )
    }

    /** The main page is always there, whatever was set for it before it became that. */
    fun hidden(l: Map<Int, Rule>, day: Int, minute: Int): Set<Int> {
        now = l.filter { (n, r) -> n != Prefs.defaultPage.value && !r.fits(day, minute) }.keys
        return now
    }

    // In the settings

    private fun clock(c: Context, minute: Int) =
        DateFormat.getTimeFormat(c)
            .format(
                Calendar.getInstance()
                    .apply {
                        set(Calendar.HOUR_OF_DAY, minute / 60)
                        set(Calendar.MINUTE, minute % 60)
                    }
                    .time
            )

    private fun dayNames() = DateFormatSymbols.getInstance(Words.locale).shortWeekdays

    fun told(c: Context, r: Rule?): String =
        when {
            r == null -> words(R.string.always_there)
            r.days.size == 7 -> words(R.string.page_hours, clock(c, r.from), clock(c, r.until))
            else ->
                words(
                    R.string.page_hours_days,
                    r.days.sorted().joinToString(" ") { dayNames()[it] },
                    clock(c, r.from),
                    clock(c, r.until),
                )
        }

    /** What is on a page, so it can be told from the others. */
    private fun content(page: Int) =
        Store.on(Item.DESK, page)
            .sortedWith(compareBy({ it.y }, { it.x }))
            .map { if (it.isWidget) it.title.orEmpty() else IconView.labelOf(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(4)
            .joinToString(", ")
            .ifEmpty { words(R.string.an_empty_page) }

    fun show(ui: Ui, done: () -> Unit) {
        val c = ui.c
        ui.sheet(words(R.string.scheduled_pages)) { d ->
            addView(ui.note(words(R.string.a_page_that_is)))
            val l = rules()
            for (n in 0 until Prefs.pages.value) {
                val main = n == Prefs.defaultPage.value
                addView(
                    ui.row(
                        words(R.string.page_number, n + 1),
                        content(n) +
                            "\n" +
                            if (main) words(R.string.your_main_page) else told(c, l[n]),
                        null,
                        if (main) null
                        else {
                            {
                                d.dismiss()
                                choose(ui, n) {
                                    done()
                                    show(ui, done)
                                }
                            }
                        },
                    )
                )
            }
        }
    }

    private fun choose(ui: Ui, page: Int, done: () -> Unit) {
        val r = rules()[page]
        ui.choose(
            words(R.string.when_should_it_show),
            listOf(R.string.always_there, R.string.at_certain_hours).map { words(it) },
            if (r == null) 0 else 1,
        ) { n ->
            if (n == 1) hours(ui, page, r ?: Rule(), done)
            else {
                set(page, null)
                done()
            }
        }
    }

    private fun hours(ui: Ui, page: Int, was: Rule, done: () -> Unit) {
        val c = ui.c
        var r = was
        ui.sheet(words(R.string.page_number, page + 1)) { d ->
            fun time(title: Int, get: () -> Int, set: (Int) -> Unit) {
                val v = ui.text(clock(c, get()), 16f, ui.p.accentText, true)
                addView(
                    ui.row(words(title), null, v) {
                        TimePickerDialog(
                                c,
                                if (ui.p.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert
                                else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
                                { _, h, m ->
                                    set(h * 60 + m)
                                    v.text = clock(c, get())
                                },
                                get() / 60,
                                get() % 60,
                                DateFormat.is24HourFormat(c),
                            )
                            .show()
                    }
                )
            }
            time(R.string.from, { r.from }) { r = r.copy(from = it) }
            time(R.string.until, { r.until }) { r = r.copy(until = it) }
            addView(ui.section(words(R.string.on_these_days)))
            addView(
                LinearLayout(c).apply {
                    setPadding(16.dp, 4.dp, 16.dp, 8.dp)
                    val first = Calendar.getInstance(Words.locale).firstDayOfWeek
                    for (k in 0..6) {
                        val day = (first - 1 + k) % 7 + 1
                        addView(
                            day(ui, dayNames()[day], { day in r.days }) {
                                val now = if (day in r.days) r.days - day else r.days + day
                                // Without any day it would never show.
                                if (now.isNotEmpty()) r = r.copy(days = now)
                            },
                            LinearLayout.LayoutParams(0, 44.dp, 1f).apply {
                                marginStart = 2.dp
                                marginEnd = 2.dp
                            },
                        )
                    }
                }
            )
            addView(
                ui.button(words(R.string.save), true) {
                    d.dismiss()
                    set(page, r)
                    done()
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(20.dp, 14.dp, 20.dp, 8.dp)
                },
            )
        }
    }

    private fun day(ui: Ui, name: String, on: () -> Boolean, tap: () -> Unit): View =
        TextView(ui.c).apply {
            text = name
            textSize = 13f
            typeface = Type.of(context, 500)
            gravity = android.view.Gravity.CENTER
            isSingleLine = true
            fun dress() {
                background = ui.round(if (on()) ui.p.accent else ui.p.fill, 14f.dp)
                setTextColor(if (on()) ui.p.onAccent else ui.p.soft)
                isSelected = on()
            }
            dress()
            setOnClickListener {
                tap()
                dress()
            }
        }
}
