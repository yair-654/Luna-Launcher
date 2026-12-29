package io.github.yair654.launcher

/** Finding a setting by typing, in English or in Hebrew, whichever the launcher speaks. */
object SettingsSearch {
    /**
     * A row on a page of the settings, or the page itself when [row] is below zero. Texts are in
     * every language there is.
     */
    class Find(
        val page: String,
        val row: Int,
        val title: String,
        val names: List<String>,
        val everyday: List<String> = emptyList(),
        val options: List<String> = emptyList(),
        var about: List<String> = emptyList(),
    )

    /**
     * What fits, best first: by its name, by an everyday word for it, by what can be chosen in it
     * or the heading it is under, and by its explanation. Guesses at a spelling mistake come only
     * when nothing else fits.
     */
    fun sort(all: List<Find>, q: String): List<Find> {
        val plain = Search.plain(q)
        val n = plain.length
        if (n == 0) return emptyList()
        fun List<String>.say() = any { Search.mentions(it, q) }
        val found =
            all.map { f ->
                    val name = f.names.maxOf { Search.fit(it, q) }
                    f to
                        when {
                            name >= Search.STARTS -> 600 + name
                            name > 0 -> 500 + name
                            n < 2 -> 0
                            f.everyday.any { Search.plain(it).startsWith(plain) } -> 450
                            f.everyday.say() -> 400
                            f.options.say() -> 300
                            n > 2 && f.about.say() -> 200
                            else -> 0
                        }
                }
                .filter { it.second > 0 }
                .sortedWith(
                    compareByDescending<Pair<Find, Int>> { it.second }.thenBy { it.first.row >= 0 }
                )
                .map { it.first }
        return found.ifEmpty {
            all.filter { f -> f.names.any { Search.guess(it, q) } } +
                all.filter { f ->
                    f.names.none { Search.guess(it, q) } && f.everyday.any { Search.guess(it, q) }
                }
        }
    }

    fun everyday(id: Int) = words[id]?.split(",").orEmpty()

    /** What people may type for a setting that is called something else. */
    private val words =
        mapOf(
            R.string.columns to "grid,grid size,layout,per row,רשת,גודל הרשת,טורים",
            R.string.rows to "grid,grid size,layout,רשת,גודל הרשת",
            R.string.half_steps to
                "half cell,subgrid,between icons,free placement,חצי תא,מיקום חופשי,רשת",
            R.string.icon_size to
                "app size,bigger icons,smaller icons,גודל האייקונים,אייקונים גדולים,להגדיל,להקטין",
            R.string.show_app_names to
                "labels,app labels,text under icons,hide names,תוויות,כיתוב,טקסט מתחת לאייקונים",
            R.string.name_size to "font size,text size,label size,גודל גופן,גודל טקסט,גודל הכתב",
            R.string.name_color to "font color,text color,label color,צבע גופן,צבע טקסט,צבע הכתב",
            R.string.shadow_behind_names to "text shadow,label shadow,צל טקסט",
            R.string.left_and_right to "margin,padding,side space,שוליים,ריווח,מרווח",
            R.string.top to "margin,padding,space above,שוליים,ריווח,מרווח",
            R.string.bottom_above_the_dock to "margin,padding,space below,שוליים,ריווח,מרווח",
            R.string.animation_between_pages to
                "transition,scroll effect,page effect,אפקט,אפקט גלילה,מעבר",
            R.string.endless_pages to "infinite scroll,loop,wrap around,גלילה אינסופית,לולאה",
            R.string.page_indicator to "page dots,page line,נקודות,קו הדפים",
            R.string.wallpaper_moves_with_the to
                "background,wallpaper scrolling,parallax,רקע,תמונת רקע",
            R.string.show_a_search_bar to "google bar,search widget,שורת חיפוש",
            R.string.lock_the_layout to
                "lock home screen,lock desktop,prevent moving,edit mode,נעילת מסך הבית,מניעת הזזה",
            R.string.add_new_apps_to to
                "auto add,new icons,installed apps,הוספה אוטומטית,אפליקציות שהותקנו",
            R.string.hide_the_status_bar to
                "full screen,fullscreen,notification bar,clock,battery,מסך מלא,שורת ההתראות,סוללה",
            R.string.darken_behind_the_status to
                "gradient,notification bar,shade,שורת ההתראות,הצללה",
            R.string.show_the_dock to
                "hide dock,hotseat,bottom bar,favorites,הסתרת המגש,סרגל תחתון,מועדפים",
            R.string.icons_in_the_dock to "dock columns,number of icons,עמודות,כמות סמלים",
            R.string.dock_pages to "more docks,swipe the dock,עוד מגשים",
            R.string.endless_dock_pages to "infinite scroll,loop,גלילה אינסופית,לולאה",
            R.string.shape to "background,style,panel,רקע,סגנון",
            R.string.color to "colour,tint,גוון",
            R.string.round_corners to "radius,rounded,square,פינות מעוגלות,רדיוס,מרובע",
            R.string.above_and_below_the to "height,padding,margin,גובה,ריווח,שוליים",
            R.string.under_the_dock to "height,margin,bottom space,גובה,שוליים",
            R.string.space_around_widgets to "margin,padding,gap,שוליים,ריווח",
            R.string.let_widgets_overlap to "on top of each other,stack,זה על זה,שכבות",
            R.string.style to
                "list,vertical,horizontal,scroll direction,pages,רשימה,אנכי,אופקי,כיוון גלילה",
            R.string.space_left_and_right to "margin,padding,שוליים,ריווח",
            R.string.sort_apps to "order,alphabetical,a to z,abc,סדר,סידור,לפי האלפבית",
            R.string.most_used_apps_at to
                "frequent,favorites,suggestions,popular,מועדפים,הצעות,בשימוש תכוף",
            R.string.letters_along_the_side to
                "alphabet,fast scroll,scrollbar,abc,index,אלפבית,גלילה מהירה,פס גלילה",
            R.string.lines_for_long_names to "two lines,wrap,truncate,label,שתי שורות,שם ארוך",
            R.string.search_bar to "position,hide search,מיקום,הסתרת החיפוש",
            R.string.show_tabs to "categories,groups,קטגוריות,קבוצות",
            R.string.folders_first to "folder order,sort folders,סדר התיקיות",
            R.string.animation_between_tabs to "transition,scroll effect,אפקט,מעבר",
            R.string.endless_tabs to "infinite scroll,loop,גלילה אינסופית,לולאה",
            R.string.close_after_opening_an to "stay open,close drawer,להישאר פתוח",
            R.string.remember_my_place to "last position,scroll position,מיקום אחרון",
            R.string.show_private_space_while to "secure,private apps,אפליקציות פרטיות",
            R.string.recent_and_new_apps to "suggestions,history,last used,הצעות,היסטוריה",
            R.string.shortcuts_inside_apps to "long press,app shortcuts,לחיצה ארוכה",
            R.string.open_the_keyboard_with to "automatic keyboard,type right away,מקלדת אוטומטית",
            R.string.search_the_web_too to "internet,browser,google,online,דפדפן,גוגל,רשת",
            R.string.search_engine to "google,duckduckgo,browser,גוגל,דפדפן",
            R.string.enter_on_the_keyboard to "return key,open first app,מקש אנטר",
            R.string.sums_and_units to
                "currency,calculator,math,convert,conversion,kilometers,miles,מטבע,מטבעות,מחשבון,המרה,חשבון",
            R.string.what_a_folder_shows to
                "folder icon,folder preview,folder style,סמל התיקייה,תצוגה מקדימה",
            R.string.background_shape to "folder icon,folder background,circle,סמל התיקייה,עיגול",
            R.string.background_color to "colour,transparent,transparency,opacity,שקוף,שקיפות,גוון",
            R.string.background_color_light_mode to
                "colour,transparent,transparency,opacity,white,day,שקוף,שקיפות,גוון,לבן,יום",
            R.string.background_color_dark_mode to
                "colour,transparent,transparency,opacity,black,night,שקוף,שקיפות,גוון,שחור,לילה",
            R.string.thin_frame to "border,outline,stroke,קו מתאר,גבול",
            R.string.make_new_folders_this to
                "cover folder,first app,swipe up folder,תיקיית כיסוי,אפליקציה ראשונה",
            R.string.most_columns to "folder grid,folder size,גודל התיקייה,רשת",
            R.string.show_the_folders_name to "folder title,folder label,כותרת התיקייה",
            R.string.choose_apps_to_hide to "hidden,secret,invisible,private,סודי,נסתר,פרטי",
            R.string.put_a_hidden_app to "hidden shortcut,קיצור דרך",
            R.string.open_with_a_gesture to "swipe,hidden,החלקה",
            R.string.open_with_a_secret to "password,code,סיסמה,קוד",
            R.string.ask_for_your_fingerprint to
                "password,lock,security,biometric,face,סיסמה,נעילה,אבטחה,פנים",
            R.string.no_notification_dots_on to "badges,unread,תגים",
            R.string.leave_out_their_widgets to "hide widgets",
            R.string.double_tap_on_apps to "gesture,icons,מחווה,סמלים",
            R.string.swipe_up to "gesture,drawer,מחווה",
            R.string.swipe_down to "gesture,notifications,מחווה,התראות",
            R.string.double_tap to
                "gesture,turn off screen,sleep,lock,double click,מחווה,כיבוי מסך,לחיצה כפולה",
            R.string.pinch_in to "gesture,zoom,מחווה,צביטה",
            R.string.spread_two_fingers to "gesture,zoom,pinch out,מחווה",
            R.string.home_button_when_you to "gesture,מחווה",
            R.string.back_button_on_the to "gesture,מחווה",
            R.string.lock_screen_recent_apps to
                "accessibility,turn off screen,sleep,נגישות,כיבוי מסך",
            R.string.icon_pack to "theme,themes,icons,ערכת נושא,ערכות נושא,אייקונים",
            R.string.icon_shape to "circle,square,squircle,adaptive,עיגול,ריבוע,אייקונים",
            R.string.reshape_old_icons to "legacy,adaptive,white background,רקע לבן",
            R.string.one_color_icons to
                "themed icons,monochrome,material you,minimal,single color,סמלים ערוכים,מונוכרום,ערכת נושא",
            R.string.font_of_app_names to "typeface,text style,typography,פונט,סגנון טקסט",
            R.string.change_an_apps_name to
                "rename,edit,label,custom icon,שינוי שם,עריכה,סמל מותאם",
            R.string.accent_color to "theme,material you,highlight,buttons,ערכת נושא,כפתורים",
            R.string.my_own_color to "custom,theme,accent,ערכת נושא",
            R.string.dark_mode to
                "night mode,black,light mode,dark theme,theme,מצב לילה,מצב כהה,מצב בהיר,שחור,ערכת נושא",
            R.string.language to "hebrew,english,locale,translation,עברית,אנגלית,תרגום",
            R.string.speed to "animation,faster,slower,duration,אנימציה,מהר,לאט",
            R.string.when_an_app_opens to "animation,launch,transition,אנימציה,הפעלה",
            R.string.vibration to "haptic,haptics,vibrate,feedback,ויברציה,משוב",
            R.string.blur_the_background to "glass,transparent,frosted,זכוכית,שקיפות",
            R.string.blur_strength to "glass,amount,זכוכית",
            R.string.rotate_with_the_phone to "landscape,orientation,auto rotate,לרוחב,כיוון המסך",
            R.string.notification_access to "badges,permission,unread,תגים,הרשאה",
            R.string.show to "badges,unread,count,numbers,תגים,מספרים,שלא נקראו",
            R.string.size to "badge size,גודל התג",
            R.string.corner_of_the_icon to "badge position,מיקום התג",
            R.string.show_on_folders to "badges,תגים",
            R.string.bring_in_a_nova to "migrate,transfer,restore,העברה,שחזור",
            R.string.save_a_backup to "export,file,ייצוא,קובץ",
            R.string.restore_a_backup to "import,load,file,ייבוא,קובץ",
            R.string.include_in_the_phones to "cloud,google,seedvault,new phone,ענן,גוגל,טלפון חדש",
            R.string.keep_a_log_of to
                "bug,crash,report,debug,logcat,error,feedback,באג,קריסה,דיווח,שגיאה,תקלה",
            R.string.view_the_log to
                "bug,crash,report,debug,logcat,error,feedback,באג,קריסה,דיווח,שגיאה,תקלה",
            R.string.scheduled_pages to
                "schedule,time,hours,focus,work mode,automatic,לוח זמנים,שעות,מיקוד,עבודה",
            R.string.suggest_tabs to
                "categories,category,automatic,sort,organize,groups,קטגוריות,סידור,ארגון,אוטומטי",
            R.string.save_a_backup_every to
                "auto backup,automatic,schedule,weekly,גיבוי אוטומטי,שבועי,תזמון",
            R.string.widgets to "stack,stacks,pop up,popup,ערימה,חלון קופץ",
            R.string.reset_all_settings to
                "default,defaults,factory,start over,ברירת מחדל,התחלה מחדש",
        )
}
