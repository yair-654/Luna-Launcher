package io.github.yair654.launcher

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import kotlin.reflect.KProperty

/** One setting, with its default and allowed values. */
sealed class Pref<T>(val key: String, val def: T) {
    init {
        Prefs.all[key] = this
    }

    abstract fun read(sp: SharedPreferences): T

    abstract fun put(e: SharedPreferences.Editor, value: T)

    /** A value from a backup, or null when this setting can't take it. */
    abstract fun parse(text: String): T?

    open fun text(value: T): String = value.toString()

    // Wrong type in a damaged file: use the default.
    var value: T
        get() =
            try {
                read(Prefs.sp)
            } catch (_: ClassCastException) {
                def
            }
        set(v) {
            Prefs.sp.edit().also { put(it, v) }.apply()
        }

    fun setText(text: String): Boolean {
        value = parse(text) ?: return false
        return true
    }

    fun reset() = Prefs.sp.edit().remove(key).apply()

    operator fun getValue(o: Any?, p: KProperty<*>): T = value
}

class BoolPref(key: String, def: Boolean) : Pref<Boolean>(key, def) {
    override fun read(sp: SharedPreferences) = sp.getBoolean(key, def)

    override fun put(e: SharedPreferences.Editor, value: Boolean) {
        e.putBoolean(key, value)
    }

    override fun parse(text: String) = text.toBooleanStrictOrNull()
}

class IntPref(
    key: String,
    def: Int,
    val min: Int,
    val max: Int,
    val step: Int = 1,
    val unit: String = "",
) : Pref<Int>(key, def) {
    /** While a slider is being moved: seen by the preview, and not yet kept. */
    var trial: Int? = null

    override fun read(sp: SharedPreferences) = (trial ?: sp.getInt(key, def)).coerceIn(min, max)

    override fun put(e: SharedPreferences.Editor, value: Int) {
        e.putInt(key, value.coerceIn(min, max))
    }

    override fun parse(text: String) = text.toDoubleOrNull()?.toInt()?.takeIf { it in min..max }
}

class ColorPref(key: String, def: Int) : Pref<Int>(key, def) {
    override fun read(sp: SharedPreferences) = sp.getInt(key, def)

    override fun put(e: SharedPreferences.Editor, value: Int) {
        e.putInt(key, value)
    }

    override fun parse(text: String) = text.toLongOrNull()?.toInt()
}

class ChoicePref(key: String, def: String, val options: List<Pair<String, Int>>) :
    Pref<String>(key, def) {
    override fun read(sp: SharedPreferences) =
        sp.getString(key, def)!!.takeIf { v -> options.any { it.first == v } } ?: def

    override fun put(e: SharedPreferences.Editor, value: String) {
        e.putString(key, value)
    }

    override fun parse(text: String) = text.takeIf { v -> options.any { it.first == v } }

    fun label(v: String = value) = words(options.first { it.first == v }.second)
}

class TextPref(key: String, def: String) : Pref<String>(key, def) {
    override fun read(sp: SharedPreferences) = sp.getString(key, def)!!

    override fun put(e: SharedPreferences.Editor, value: String) {
        e.putString(key, value)
    }

    override fun parse(text: String) = text
}

class SetPref(key: String) : Pref<Set<String>>(key, emptySet()) {
    override fun read(sp: SharedPreferences): Set<String> = HashSet(sp.getStringSet(key, def)!!)

    override fun put(e: SharedPreferences.Editor, value: Set<String>) {
        e.putStringSet(key, HashSet(value))
    }

    override fun text(value: Set<String>) = value.sorted().joinToString("\n")

    override fun parse(text: String) = text.split("\n").filter { it.isNotBlank() }.toSet()
}

object Prefs {
    lateinit var sp: SharedPreferences
    val all = LinkedHashMap<String, Pref<*>>()

    fun init(c: Context) {
        sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    /** Runs once after an update, to fix what older versions stored. */
    fun update(step: (Int) -> Unit) {
        val was = sp.getInt(STEP, 0)
        if (was >= STEPS) return
        if (sp.all.isNotEmpty()) step(was)
        sp.edit().putInt(STEP, STEPS).apply()
    }

    private const val STEP = "update_step"
    private const val STEPS = 3

    private val effects =
        listOf(
            "none" to R.string.plain_slide,
            "fade" to R.string.fade,
            "zoom" to R.string.zoom,
            "cube" to R.string.cube,
            "cube_in" to R.string.inside_cube,
            "stack" to R.string.card_stack,
            "flip" to R.string.flip,
            "door" to R.string.revolving_door,
            "tilt" to R.string.tilt,
            "windmill" to R.string.windmill,
            "accordion" to R.string.accordion,
            "throw" to R.string.effect_throw,
        )
    private val shapes =
        listOf(
            "none" to R.string.no_background,
            "circle" to R.string.circle,
            "squircle" to R.string.squircle,
            "rounded" to R.string.rounded_square,
            "square" to R.string.square,
            "teardrop" to R.string.teardrop,
        )

    // Home screen
    val deskCols = IntPref("desk_cols", 5, 2, 12)
    val deskRows = IntPref("desk_rows", 5, 2, 14)
    val halfCells = BoolPref("half_cells", true)
    val overlap = BoolPref("widget_overlap", false)
    val widgetRound = IntPref("widget_round", 16, 0, 40, 2, "dp")
    val widgetGap = IntPref("widget_gap", 4, 0, 16, 1, "dp")
    val homeSearch =
        ChoicePref(
            "home_search",
            "none",
            listOf(
                "none" to R.string.off,
                "above" to R.string.above_the_dock,
                "below" to R.string.below_the_dock,
            ),
        )
    val padSide = IntPref("desk_pad_side", 8, 0, 80, 2, "dp")
    val padTop = IntPref("desk_pad_top", 8, 0, 120, 2, "dp")
    val padBottom = IntPref("desk_pad_bottom", 4, 0, 120, 2, "dp")
    val deskIcon = IntPref("desk_icon", 120, 40, 200, 5, "%")
    val deskLabels = BoolPref("desk_labels", true)
    val deskLabelSize = IntPref("desk_label_size", 13, 8, 22, 1, "sp")
    val deskLabelColor = ColorPref("desk_label_color", 0xFFFFFFFF.toInt())
    val deskShadow = BoolPref("desk_label_shadow", true)
    val deskEffect = ChoicePref("desk_effect", "none", effects)
    val deskInfinite = BoolPref("desk_infinite", false)
    val wallpaperScroll = BoolPref("wallpaper_scroll", true)
    val pages = IntPref("pages", 1, 1, 30)
    val defaultPage = IntPref("default_page", 0, 0, 29)
    /** When pages show that aren't always there; [PagesByTime] reads and writes it. */
    val pageRules = TextPref("page_rules", "{}")
    val indicator =
        ChoicePref(
            "indicator",
            "dots",
            listOf("none" to R.string.off, "dots" to R.string.dots, "line" to R.string.line),
        )
    val lockDesk = BoolPref("desk_lock", false)
    val addNewApps = BoolPref("add_new_apps", false)
    val hideStatus = BoolPref("statusbar_hidden", false)
    val topShade = BoolPref("top_shade", false)

    // Dock
    val dock = BoolPref("dock", true)
    val dockCols = IntPref("dock_cols", 5, 1, 12)
    val dockPages = IntPref("dock_pages", 1, 1, 5)
    val dockIcon = IntPref("dock_icon", 120, 40, 200, 5, "%")
    val dockLabels = BoolPref("dock_labels", false)
    val dockLabelSize = IntPref("dock_label_size", 12, 8, 22, 1, "sp")
    val dockPadV = IntPref("dock_pad_v", 10, 0, 60, 1, "dp")
    val dockPadSide = IntPref("dock_pad_side", 8, 0, 80, 2, "dp")
    val dockBottom = IntPref("dock_bottom", 0, 0, 80, 2, "dp")
    val dockInfinite = BoolPref("dock_infinite", true)
    val dockStyle =
        ChoicePref(
            "dock_style",
            "none",
            listOf(
                "none" to R.string.no_background,
                "edge" to R.string.full_width,
                "panel" to R.string.floating_round_corners,
            ),
        )
    val dockColor = ColorPref("dock_color", 0x66000000)
    val dockRadius = IntPref("dock_radius", 20, 0, 48, 1, "dp")
    val dockHidden = BoolPref("dock_hidden", false)

    // App drawer
    val drawerStyle =
        ChoicePref(
            "drawer_style",
            "vertical",
            listOf(
                "vertical" to R.string.scroll_down,
                "horizontal" to R.string.pages_swiped_sideways,
                "list" to R.string.list_with_names,
            ),
        )
    val drawerCols = IntPref("drawer_cols", 5, 2, 12)
    val drawerRows = IntPref("drawer_rows", 6, 2, 14)
    val drawerIcon = IntPref("drawer_icon", 120, 40, 200, 5, "%")
    val drawerLabels = BoolPref("drawer_labels", true)
    val drawerLabelSize = IntPref("drawer_label_size", 13, 8, 22, 1, "sp")
    val drawerLines = IntPref("drawer_label_lines", 1, 1, 2)
    val drawerPadSide = IntPref("drawer_pad_side", 8, 0, 60, 2, "dp")
    val drawerSearch =
        ChoicePref(
            "drawer_search",
            "top",
            listOf(
                "none" to R.string.off,
                "top" to R.string.at_the_top,
                "bottom" to R.string.at_the_bottom,
            ),
        )
    val drawerKeyboard = BoolPref("drawer_keyboard", false)
    val drawerScroller = BoolPref("drawer_scroller", true)
    val drawerFrequent = BoolPref("drawer_frequent", false)
    val searchRecent = BoolPref("search_recent", true)
    val searchEnter =
        ChoicePref(
            "search_enter",
            "app",
            listOf("app" to R.string.opens_the_first_app, "web" to R.string.searches_the_web),
        )
    /** Read by [PhoneBackup] too, which runs without the rest of the launcher. */
    val phoneBackup = BoolPref(PhoneBackup.KEY, false)
    val searchShortcuts = BoolPref("search_shortcuts", true)
    val webSearch = BoolPref("web_search", true)
    val webEngine =
        ChoicePref(
            "web_engine",
            "browser",
            listOf(
                "browser" to R.string.your_browsers_own,
                "duckduckgo" to R.string.duckduckgo,
                "google" to R.string.google,
                "startpage" to R.string.startpage,
                "brave" to R.string.brave_search,
                "bing" to R.string.bing,
                "ecosia" to R.string.ecosia,
                "qwant" to R.string.qwant,
                "kagi" to R.string.kagi,
                "own" to R.string.another_one,
            ),
        )
    val webOwn = TextPref("web_own", "")
    val answers = BoolPref("search_answers", true)
    val privateShown = BoolPref("private_shown", true)
    val drawerSort =
        ChoicePref(
            "drawer_sort",
            "name",
            listOf(
                "name" to R.string.by_name,
                "new" to R.string.newest_first,
                "used" to R.string.most_used,
            ),
        )
    val drawerEffect = ChoicePref("drawer_effect", "none", effects)
    val drawerInfinite = BoolPref("drawer_infinite", false)
    val drawerTabBar = BoolPref("drawer_tab_bar", true)
    val drawerRemember = BoolPref("drawer_remember", false)
    val drawerCloseOnOpen = BoolPref("drawer_close", true)
    val drawerColor = ColorPref("drawer_color", 0xF2FFFFFF.toInt())
    val drawerColorNight = ColorPref("drawer_color_night", 0xF2121417.toInt())
    val drawerFoldersFirst = BoolPref("drawer_folders_first", true)

    // Folders
    val folderPreview =
        ChoicePref(
            "folder_preview",
            "grid",
            listOf(
                "grid" to R.string.four_apps_in_a,
                "full" to R.string.four_apps_filling_it,
                "grid9" to R.string.nine_apps_in_a,
                "stack" to R.string.a_pile,
                "line" to R.string.three_in_a_line,
                "first" to R.string.only_the_first_app,
            ),
        )
    val folderShape =
        ChoicePref("folder_shape", "icon", listOf("icon" to R.string.same_as_the_app) + shapes)
    val folderFrame = BoolPref("folder_frame", true)
    val folderBack = ColorPref("folder_back", 0x4DFFFFFF)
    val folderCols = IntPref("folder_cols", 4, 2, 6)
    val folderLabels = BoolPref("folder_labels", true)
    val folderColor = ColorPref("folder_color", 0xFFFFFFFF.toInt())
    val folderColorNight = ColorPref("folder_color_night", 0xFF1C1F22.toInt())
    val folderRadius = IntPref("folder_radius", 26, 0, 40, 1, "dp")
    val folderCover = BoolPref("folder_cover_new", false)
    val folderTitle = BoolPref("folder_title", true)

    // Look and feel
    val accent =
        ChoicePref(
            "accent",
            "phone",
            listOf(
                "phone" to R.string.phones_own_color,
                "ink" to R.string.black_and_white,
                "own" to R.string.my_own_color,
            ),
        )
    val accentColor = ColorPref("accent_color", 0xFF1F4E79.toInt())
    val iconPack = TextPref("icon_pack", "")
    val iconShape =
        ChoicePref(
            "icon_shape",
            "system",
            listOf("system" to R.string.same_as_the_phone) + shapes.drop(1),
        )
    val iconReshape = BoolPref("icon_reshape", true)
    val themed = BoolPref("icon_one_color", false)
    val themedRest =
        ChoicePref(
            "icon_one_color_rest",
            "own",
            listOf("own" to R.string.keep_their_own_icon, "all" to R.string.one_color_too),
        )
    val font =
        ChoicePref(
            "font",
            "sans-serif",
            listOf(
                "sans-serif" to R.string.normal,
                "sans-serif-medium" to R.string.medium,
                "sans-serif-light" to R.string.light,
                "sans-serif-condensed" to R.string.condensed,
                "serif" to R.string.serif,
                "monospace" to R.string.typewriter,
            ),
        )
    val glass = BoolPref("glass", false)
    val glassStrength = IntPref("glass_strength", 24, 4, 60, 4)
    val speed = IntPref("speed", 100, 40, 250, 10, "%")
    val openAnim =
        ChoicePref(
            "open_anim",
            "reveal",
            listOf(
                "system" to R.string.the_phones_own,
                "reveal" to R.string.grow_from_the_icon,
                "slide" to R.string.slide_up,
                "none" to R.string.none,
            ),
        )
    val language =
        ChoicePref(
            "language",
            "phone",
            listOf(
                "phone" to R.string.same_as_the_phone,
                "en" to R.string.english,
                "he" to R.string.hebrew,
            ),
        )
    val haptics = BoolPref("haptics", true)
    val rotate = BoolPref("rotate", false)
    val night =
        ChoicePref(
            "night",
            "system",
            listOf(
                "system" to R.string.follow_the_phone,
                "on" to R.string.always_dark,
                "off" to R.string.always_light,
            ),
        )

    // Notification dots
    val dots =
        ChoicePref(
            "dots",
            "dot",
            listOf("off" to R.string.off, "dot" to R.string.a_dot, "count" to R.string.how_many),
        )
    val dotColor = ColorPref("dot_color", 0xFFE5484D.toInt())
    val dotSize = IntPref("dot_size", 100, 60, 180, 10, "%")
    val dotCorner =
        ChoicePref(
            "dot_corner",
            "tr",
            listOf(
                "tr" to R.string.top_right,
                "tl" to R.string.top_left,
                "br" to R.string.bottom_right,
                "bl" to R.string.bottom_left,
            ),
        )
    val dotFolders = BoolPref("dot_folders", true)

    // Hidden apps
    val hidden = SetPref("hidden_apps")
    val hiddenAuth = BoolPref("hidden_auth", false)
    val hiddenNoDots = BoolPref("hidden_no_dots", true)
    val hiddenNoWidgets = BoolPref("hidden_no_widgets", true)
    val hiddenCode = TextPref("hidden_code", "")

    // Gestures. A value is an action in the form Actions.kt describes.
    /** Off, an app opens at once; on, it waits a moment for a second tap. */
    val tapApps = BoolPref("tap_apps", false)
    val gestures =
        listOf(
            TextPref("g_up", "drawer") to R.string.swipe_up,
            TextPref("g_down", "notifications") to R.string.swipe_down,
            TextPref("g_double", "") to R.string.double_tap,
            TextPref("g_up2", "") to R.string.swipe_up_with_two,
            TextPref("g_down2", "") to R.string.swipe_down_with_two,
            TextPref("g_in", "overview") to R.string.pinch_in,
            TextPref("g_out", "") to R.string.spread_two_fingers,
            TextPref("g_cw", "") to R.string.turn_two_fingers_clockwise,
            TextPref("g_ccw", "") to R.string.turn_two_fingers_counterclockwise,
            TextPref("g_dup", "") to R.string.double_tap_then_swipe,
            TextPref("g_ddown", "") to R.string.double_tap_then_swipe_down,
            TextPref("g_home", "") to R.string.home_button_when_you,
            TextPref("g_back", "") to R.string.back_button_on_the,
        )

    fun gesture(id: String) = gestures.first { it.first.key == "g_$id" }.first.value

    val log = BoolPref("log", true)

    // Automatic backups
    /** The folder the user gave us, as an address, or nothing when they are off. */
    val autoFolder = TextPref("auto_backup_folder", "")
    /** When the last one was saved, in milliseconds. */
    val autoLast = TextPref("auto_backup_last", "")
    val autoFailed = BoolPref("auto_backup_failed", false)
    /** Hidden apps go in even though the phone's lock guards them here. */
    val autoHidden = BoolPref("auto_backup_hidden", false)

    // Kept by the launcher itself
    val appEdits = TextPref("app_edits", "{}")
    val tabs = TextPref("drawer_tabs", "[]")
    val opens = TextPref("open_counts", "{}")
    val lastOpens = TextPref("last_opens", "{}")
    val firstRun = BoolPref("first_run", true)

    /** Whether a view with this setup should use its dark colors now. */
    fun dark(c: Context) =
        when (night.value) {
            "on" -> true
            "off" -> false
            else ->
                c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
        }
}
