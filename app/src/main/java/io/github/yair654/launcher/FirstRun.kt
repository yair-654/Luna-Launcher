package io.github.yair654.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout

/** The first start, and bringing a Nova layout in at any time. */
class FirstRun(private val a: Activity) {
    private val ui = Ui(a)

    fun show() =
        ui.sheet(words(R.string.welcome, words(R.string.app_name))) { d ->
            addView(ui.note(words(R.string.coming_from_nova_first)))
            addView(
                ui.button(words(R.string.bring_in_my_nova), true) {
                    d.dismiss()
                    pick(a)
                },
                wide(),
            )
            addView(
                ui.button(words(R.string.start_fresh)) {
                    d.dismiss()
                    start()
                },
                wide(),
            )
            d.setOnCancelListener { start() }
        }

    private fun wide() =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(20.dp, 6.dp, 20.dp, 6.dp)
        }

    /** Puts phone, messages, browser and camera in the dock. */
    fun start() {
        if (!Prefs.firstRun.value) return
        Prefs.firstRun.value = false
        if (Store.items.isNotEmpty()) return
        val pm = a.packageManager
        val want =
            listOf(
                Intent(Intent.ACTION_DIAL),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")),
                Intent("android.media.action.STILL_IMAGE_CAMERA"),
            )
        want
            .mapNotNull { i -> pm.resolveActivity(i, 0)?.activityInfo?.packageName }
            .distinct()
            .mapNotNull { p -> Apps.visible.firstOrNull { it.cn.packageName == p && !it.work } }
            .forEachIndexed { n, app ->
                Store.save(
                    Item(
                        kind = Kind.APP,
                        container = Item.DOCK,
                        x = n * 2,
                        target = app.key.substringBefore('|'),
                        user = app.serial,
                    )
                )
            }
        (a as? HomeActivity)?.home?.sync()
    }

    fun import(u: Uri) {
        Thread {
                val r =
                    try {
                        a.contentResolver.openInputStream(u)!!.use { NovaImport(a).read(it) }
                    } catch (e: Exception) {
                        Log.error("reading a Nova backup", e)
                        e
                    }
                Handler(Looper.getMainLooper()).post {
                    if (!a.isFinishing)
                        if (r is NovaImport.Result) confirm(r)
                        else
                            ui.sheet(words(R.string.that_file_couldnt_be)) { d ->
                                addView(ui.note(words(R.string.it_doesnt_look_like)))
                                addView(
                                    ui.button(words(R.string.choose_another), true) {
                                        d.dismiss()
                                        pick(a)
                                    },
                                    wide(),
                                )
                            }
                }
            }
            .start()
    }

    private fun confirm(r: NovaImport.Result) =
        ui.sheet(words(R.string.found_in_your_nova)) { d ->
            addView(
                ui.row(
                    listOf(
                            R.plurals.pages to r.pages,
                            R.plurals.apps to r.apps,
                            R.plurals.folders to r.folders,
                            R.plurals.widgets to r.widgets,
                            R.plurals.shortcuts to r.shortcuts,
                        )
                        .filter { it.second > 0 }
                        .joinToString(", ") { counted(it.first, it.second) }
                )
            )
            addView(
                ui.row(
                    listOf(
                            R.plurals.settings to r.settings.size,
                            R.plurals.hidden_apps to r.hidden.size,
                        )
                        .filter { it.second > 0 }
                        .joinToString(", ") { counted(it.first, it.second) }
                )
            )
            r.notes.forEach { addView(ui.note(it)) }
            if (r.widgets > 0) addView(ui.note(words(R.string.android_wants_your_ok)))
            if (r.unknown.isNotEmpty())
                addView(
                    ui.row(words(R.string.copy_the_names_of), words(R.string.only_the_names_like)) {
                        a.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(
                                ClipData.newPlainText(null, r.unknown.joinToString("\n"))
                            )
                    }
                )
            if (Store.items.isNotEmpty()) addView(ui.note(words(R.string.this_replaces_your_home)))
            addView(
                ui.button(words(R.string.use_it), true) {
                    d.dismiss()
                    Backup.keep(a)
                    NovaImport.apply(r)
                    Log.note(
                        "Nova import: ${r.apps} apps, ${r.folders} folders, ${r.widgets} widgets, " +
                            "${r.pages} pages, ${r.settings.size} settings"
                    )
                    Icons.clear()
                    (a as? HomeActivity)?.home?.let {
                        it.restyle()
                        it.desk.jump(Prefs.defaultPage.value)
                    } ?: Apps.changed()
                    if (r.widgets > 0) {
                        HomeActivity.widgetsWait = true
                        (a as? HomeActivity)?.let {
                            HomeActivity.widgetsWait = false
                            it.home.post { it.offerWidgets() }
                        }
                    }
                },
                wide(),
            )
            d.setOnCancelListener { start() }
        }

    companion object {
        const val IMPORT = 40

        @Suppress("DEPRECATION")
        fun pick(a: Activity) {
            try {
                a.startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE),
                    IMPORT,
                )
            } catch (_: Exception) {}
        }

        fun isHome(a: Activity) =
            a.packageManager
                .resolveActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
                )
                ?.activityInfo
                ?.packageName == a.packageName

        @Suppress("DEPRECATION")
        fun askHome(a: Activity) {
            if (Build.VERSION.SDK_INT >= 29)
                a.getSystemService(RoleManager::class.java).let {
                    if (
                        it.isRoleAvailable(RoleManager.ROLE_HOME) &&
                            !it.isRoleHeld(RoleManager.ROLE_HOME)
                    ) {
                        a.startActivityForResult(
                            it.createRequestRoleIntent(RoleManager.ROLE_HOME),
                            41,
                        )
                        return
                    }
                }
            try {
                a.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } catch (_: Exception) {}
        }
    }
}
