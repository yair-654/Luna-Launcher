package io.github.yair654.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings

/**
 * What apps can do, according to the intents they handle: open web pages, send mail, make calls.
 * App names are never used to guess.
 */
object Abilities {
    private class Ability(
        words: String,
        val asks: List<Intent>,
        val kind: Int? = null,
        val service: String? = null,
    ) {
        val words = words.split(",").map { Search.plain(it) }
    }

    private fun view(address: String, type: String? = null) =
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(address), type)

    private fun app(kind: String) =
        Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_$kind")

    private val all by lazy {
        listOf(
            Ability(
                "browser,internet,web,דפדפן,אינטרנט,גלישה",
                listOf(
                    view("https://www.example.com").addCategory(Intent.CATEGORY_BROWSABLE),
                    app("BROWSER"),
                ),
            ),
            Ability(
                "email,mail,inbox,אימייל,מייל,דואר",
                listOf(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), app("EMAIL")),
            ),
            Ability(
                "messages,sms,texting,הודעות,הודעה,סמס,מסרונים",
                listOf(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")), app("MESSAGING")),
            ),
            Ability(
                "phone,calls,dialer,טלפון,שיחות,שיחה,חיוג,חייגן",
                listOf(Intent(Intent.ACTION_DIAL)),
            ),
            Ability("contacts,people,אנשי קשר", listOf(app("CONTACTS"))),
            Ability(
                "maps,navigation,gps,directions,מפות,מפה,ניווט",
                listOf(view("geo:0,0"), app("MAPS")),
                ApplicationInfo.CATEGORY_MAPS,
            ),
            Ability(
                "camera,photo,מצלמה,צילום",
                listOf(
                    Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                    Intent(MediaStore.ACTION_IMAGE_CAPTURE),
                ),
            ),
            Ability(
                "gallery,photos,pictures,images,גלריה,תמונות",
                listOf(view("content://media/1", "image/jpeg"), app("GALLERY")),
                ApplicationInfo.CATEGORY_IMAGE,
            ),
            Ability(
                "video,movies,סרטונים,סרטון,וידאו",
                listOf(view("content://media/1", "video/mp4")),
                ApplicationInfo.CATEGORY_VIDEO,
            ),
            Ability(
                "music,audio,songs,מוזיקה,שירים,אודיו",
                listOf(view("content://media/1", "audio/mpeg"), app("MUSIC")),
                ApplicationInfo.CATEGORY_AUDIO,
            ),
            Ability(
                "clock,alarm,timer,שעון,שעון מעורר,טיימר",
                listOf(Intent(AlarmClock.ACTION_SET_ALARM), Intent(AlarmClock.ACTION_SET_TIMER)),
            ),
            Ability(
                "calendar,events,לוח שנה,יומן,אירועים",
                listOf(app("CALENDAR"), view("content://com.android.calendar/time/0")),
            ),
            Ability("calculator,מחשבון", listOf(app("CALCULATOR"))),
            Ability(
                "files,folders,downloads,קבצים,תיקיות,הורדות",
                listOf(app("FILES"), Intent("android.intent.action.VIEW_DOWNLOADS")),
            ),
            Ability(
                "store,apps,install,חנות,חנות אפליקציות,התקנה",
                listOf(view("market://details?id=android"), app("MARKET")),
            ),
            Ability(
                "pdf,documents,מסמכים,מסמך",
                listOf(view("content://media/1", "application/pdf")),
            ),
            Ability(
                "books,ebook,epub,ספרים,ספר",
                listOf(view("content://media/1", "application/epub+zip")),
            ),
            Ability(
                "notes,פתקים,פתק,הערות",
                listOf(
                    Intent("android.intent.action.CREATE_NOTE"),
                    Intent("com.google.android.gms.actions.CREATE_NOTE").setType("text/plain"),
                ),
            ),
            Ability("weather,forecast,מזג אוויר,תחזית", listOf(app("WEATHER"))),
            Ability("fitness,workout,כושר,אימון", listOf(app("FITNESS"))),
            Ability("vpn", emptyList(), service = "android.net.VpnService"),
            Ability("settings,wifi,bluetooth,הגדרות", listOf(Intent(Settings.ACTION_SETTINGS))),
            Ability("games,משחקים,משחק", emptyList(), ApplicationInfo.CATEGORY_GAME),
            Ability("social,רשתות חברתיות", emptyList(), ApplicationInfo.CATEGORY_SOCIAL),
            Ability("news,חדשות", emptyList(), ApplicationInfo.CATEGORY_NEWS),
        )
    }

    private var can: Map<Ability, Set<String>> = emptyMap()

    /** Slow, never call it on the main thread. */
    @Suppress("DEPRECATION")
    fun learn(c: Context) {
        val pm = c.packageManager
        can =
            all.associateWith { a ->
                val by =
                    a.asks
                        .flatMap { pm.queryIntentActivities(it, PackageManager.MATCH_ALL) }
                        .map { it.activityInfo.packageName }
                val behind =
                    a.service
                        ?.let { pm.queryIntentServices(Intent(it), 0) }
                        .orEmpty()
                        .map { it.serviceInfo.packageName }
                (by + behind).toSet()
            }
    }

    /** Whether the app can do one of these, each named by its first word in the list above. */
    fun does(a: AppInfo, vararg what: String) =
        can.any { (b, by) -> b.words[0] in what && a.cn.packageName in by }

    private fun any(a: AppInfo, fits: (String) -> Boolean) =
        can.any { (b, by) ->
            (a.cn.packageName in by ||
                b.kind != null && a.info?.applicationInfo?.category == b.kind) && b.words.any(fits)
        }

    /** Whether [q], made plain, is a word for something the app can do. */
    fun has(a: AppInfo, q: String) = q.length > 2 && any(a) { it.startsWith(q) }

    /** Same, but allows a typo. */
    fun nearly(a: AppInfo, q: String) = q.length > 4 && any(a) { Search.near(it, q) }
}
