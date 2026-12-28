package io.github.yair654.launcher

import android.app.Activity
import android.app.Dialog
import android.util.Base64
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout

private fun LinearLayout.save(ui: Ui, go: () -> Unit) =
    ui.button(words(R.string.save), true, go).apply {
        layoutParams =
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(20.dp, 14.dp, 20.dp, 8.dp)
            }
    }

/** Name field. When the name was changed, the original is shown below and a tap restores it. */
private fun LinearLayout.name(ui: Ui, now: String, own: String, changed: (String) -> Unit) {
    lateinit var back: View
    val field =
        ui.field(now.ifEmpty { own }, own.ifEmpty { words(R.string.name) }) { s ->
            back.visibility =
                if (own.isEmpty() || s.trim() == own || s.isBlank()) View.GONE else View.VISIBLE
            changed(if (s.trim() == own) "" else s)
        }
    back = ui.row(words(R.string.use_the_original_name), own) { field.setText(own) }
    back.visibility = if (now.isEmpty() || now == own || own.isEmpty()) View.GONE else View.VISIBLE
    addView(field)
    addView(back)
}

/** An app's name and icon, wherever it shows. */
class AppSheet(private val act: Activity, private val files: Files) {
    private val ui = Ui(act)

    fun show(a: AppInfo, done: () -> Unit = {}) {
        val e = Apps.edit(a.key)
        var label = e?.optString("label").orEmpty()
        var icon = e?.optString("icon").orEmpty()
        ui.sheet(words(R.string.edit_name_and_icon)) { d ->
            val pic = ImageView(act)
            fun showIcon() {
                pic.setImageBitmap(if (icon.isNotEmpty()) Icons.chosen(icon) else null)
                if (icon.isEmpty()) Icons.own(a) { pic.setImageBitmap(it) }
            }
            showIcon()
            addView(
                ui.row(words(R.string.icon), words(R.string.tap_to_change_it)) {
                        Pickers(act).icon({
                            files.picture {
                                icon = "img:" + Base64.encodeToString(it, Base64.NO_WRAP)
                                showIcon()
                            }
                        }) {
                            icon = it
                            showIcon()
                        }
                    }
                    .apply { addView(pic, LinearLayout.LayoutParams(48.dp, 48.dp)) }
            )
            name(ui, label, a.name) { label = it }
            addView(
                ui.toggle(
                    words(R.string.hide_this_app),
                    words(R.string.it_leaves_the_drawer),
                    { Apps.isHidden(a.key) },
                    { Apps.hide(a.key, it) },
                )
            )
            addView(
                save(ui) {
                    d.dismiss()
                    Apps.setEdit(a.key, label, icon)
                    done()
                }
            )
        }
    }
}

/**
 * Changing one thing: its name, its icon, what a swipe on it does, and for a folder how it opens.
 */
class EditSheet(private val act: HomeActivity) {
    private val ui = Ui(act)

    /** [secret]: the lock was passed for this folder, so hidden apps may be named here. */
    fun item(i: Item, secret: Boolean = false): Dialog {
        val n = i.copy()
        val drawer = i.container == Item.DRAWER
        return ui.sheet(
            if (i.isFolder && !i.cover) words(R.string.edit_folder)
            else words(R.string.edit_name_and_icon)
        ) { d ->
            val pic = ImageView(act)
            fun showIcon() {
                val b = n.icon
                if (b != null)
                    pic.setImageBitmap(
                        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.let {
                            Icons.fit(it)
                        }
                    )
                else {
                    pic.setImageBitmap(null)
                    IconView(act).let { v ->
                        v.bind(n, Look.desk())
                        v.layout(0, 0, 80.dp, 110.dp)
                        pic.setImageBitmap(v.snapshot())
                        if (!n.isFolder || n.cover)
                            Icons.item(if (n.isFolder) Store.inside(i).firstOrNull() ?: n else n) {
                                pic.setImageBitmap(it)
                            }
                    }
                }
            }
            showIcon()
            val upText = ui.text("", 14f, ui.p.accentText)
            fun swipeText() {
                upText.text =
                    if (n.swipeUp.isEmpty() && n.isFolder && n.cover)
                        words(R.string.opens_the_folder)
                    else Actions.label(n.swipeUp)
            }
            swipeText()
            addView(
                ui.row(words(R.string.icon), null, null) {
                        Pickers(act).icon({
                            act.files.picture {
                                n.icon = it
                                showIcon()
                            }
                        }) { ref ->
                            n.icon =
                                if (ref.isEmpty()) null
                                else Icons.chosen(ref)?.let { Icons.bytes(it) }
                            showIcon()
                        }
                    }
                    .apply { addView(pic, LinearLayout.LayoutParams(48.dp, 48.dp)) }
            )
            val own =
                if (i.kind == Kind.APP) Apps.of(i)?.name.orEmpty()
                else
                    IconView.labelOf(
                        Item(
                            kind = i.kind,
                            target = i.target,
                            user = i.user,
                            extra = i.extra,
                            id = i.id,
                            flags = i.flags,
                        )
                    )
            // An app's name can be of this place alone, or the same everywhere: here, in the drawer
            // and in search.
            val app = if (i.kind == Kind.APP) Apps.of(i)?.takeIf { !it.secret } else null
            val shared = app?.let { Apps.edit(it.key)?.optString("label") }.orEmpty()
            var called = n.title?.ifEmpty { null } ?: shared
            val before = shared.isNotEmpty() && called == shared
            var everywhere = before
            name(ui, called, own) { called = it.trim() }
            if (app != null)
                addView(
                    ui.toggle(
                        words(R.string.use_this_name_everywhere),
                        words(R.string.in_the_app_drawer),
                        { everywhere },
                        { everywhere = it },
                    )
                )
            if (i.isFolder) {
                if (!drawer) {
                    lateinit var mark: View
                    addView(
                        ui.toggle(
                            words(R.string.looks_like_one_app),
                            words(R.string.it_shows_its_first),
                            { n.cover },
                            {
                                n.cover = it
                                mark.visibility = if (it) View.VISIBLE else View.GONE
                                showIcon()
                                swipeText()
                            },
                        )
                    )
                    mark =
                        ui.toggle(
                            words(R.string.show_a_small_arrow),
                            words(R.string.a_hint_that_there),
                            { n.marked },
                            { n.marked = it },
                        )
                    mark.visibility = if (n.cover) View.VISIBLE else View.GONE
                    addView(mark)
                }
                addView(
                    ui.toggle(
                        words(R.string.ask_for_the_phones),
                        words(R.string.fingerprint_face_or_pin),
                        { n.locked },
                        { n.locked = it },
                    )
                )
                addView(
                    ui.row(words(R.string.apps_in_this_folder), words(R.string.add_or_take_out)) {
                        contents(i, secret)
                    }
                )
            }
            if (!drawer) {
                for (up in listOf(true, false)) {
                    val v =
                        (if (up) upText
                            else ui.text(Actions.label(n.swipeDown), 14f, ui.p.accentText))
                            .apply { maxWidth = 170.dp }
                    addView(
                        ui.row(
                            if (up) words(R.string.when_you_swipe_up)
                            else words(R.string.when_you_swipe_down),
                            null,
                            v,
                        ) {
                            Pickers(act).action(
                                if (up) words(R.string.swipe_up) else words(R.string.swipe_down),
                                if (up) n.swipeUp else n.swipeDown,
                            ) { s ->
                                if (up) {
                                    n.swipeUp = s
                                    swipeText()
                                } else {
                                    n.swipeDown = s
                                    v.text = Actions.label(s)
                                }
                            }
                        }
                    )
                }
            }
            addView(
                save(ui) {
                    d.dismiss()
                    i.title =
                        when {
                            called.isNotEmpty() -> called.takeIf { !everywhere }
                            // Its real name here, and still another one elsewhere.
                            !everywhere && !before && shared.isNotEmpty() -> own
                            else -> null
                        }
                    i.icon = n.icon
                    i.cover = n.cover
                    i.marked = n.marked
                    i.locked = n.locked
                    i.swipeUp = n.swipeUp
                    i.swipeDown = n.swipeDown
                    Store.save(i)
                    if (app != null && (everywhere || before)) {
                        Apps.setEdit(
                            app.key,
                            called.takeIf { everywhere },
                            Apps.edit(app.key)?.optString("icon"),
                        )
                        if (everywhere)
                            Store.items
                                .filter {
                                    it.kind == Kind.APP && it.title != null && Apps.of(it) === app
                                }
                                .onEach { it.title = null }
                                .let { Store.save(*it.toTypedArray()) }
                    }
                    act.home.sync()
                    act.home.drawer.refresh()
                }
            )
        }
    }

    /**
     * Which apps are in a folder. Hidden ones show only past the lock, and nothing says that there
     * are any.
     */
    fun contents(f: Item, secret: Boolean) {
        val inside = Store.inside(f)
        val before = inside.filter { it.kind == Kind.APP }.map { it.appKey }
        val order =
            before.mapNotNull { Apps.find(it) } +
                (if (secret || !Prefs.hiddenAuth.value) Apps.all else Apps.visible).filter {
                    it.key !in before
                }
        Pickers(act).apps("Apps in the folder", order, before) { now ->
            if (now == before || Store.byId(f.id) == null) return@apps
            inside.filter { it.kind == Kind.APP && it.appKey !in now }.forEach { Store.delete(it) }
            var r = (inside.maxOfOrNull { it.rank } ?: -1) + 1
            Store.save(
                *now.filter { it !in before }
                    .map {
                        Item(
                            kind = Kind.APP,
                            container = f.id,
                            target = it.substringBefore('|'),
                            user = it.substringAfter('|').toLong(),
                            rank = r++,
                        )
                    }
                    .toTypedArray()
            )
            Store.tidyFolder(f)
            act.home.sync()
            act.home.drawer.refresh()
        }
    }
}
