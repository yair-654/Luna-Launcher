package io.github.yair654.launcher

import android.content.pm.ApplicationInfo

/**
 * Tabs for the drawer that fit the apps on this phone. What an app is comes from a short list of
 * well-known ones, then from what the app says about itself, and then from what it can do.
 */
object TabIdeas {
    enum class Sort(val title: Int) {
        CHAT(R.string.chat),
        MEDIA(R.string.photos_and_media),
        GAMES(R.string.games),
        TRAVEL(R.string.travel),
        MONEY(R.string.money),
        SHOPPING(R.string.shopping),
        READING(R.string.news_and_books),
        HEALTH(R.string.health),
        TOOLS(R.string.tools),
    }

    /** Fewer than this don't need a tab. */
    private const val LEAST = 3

    /** Packages, or how they begin when they end with a dot. */
    private val known =
        mapOf(
            Sort.CHAT to
                "com.whatsapp,com.whatsapp.w4b,org.thoughtcrime.securesms,org.telegram.,org.thunderdog.challegram," +
                    "com.facebook.orca,com.facebook.katana,com.facebook.lite,com.instagram.,com.snapchat.android," +
                    "com.twitter.android,com.zhiliaoapp.musically,com.discord,com.linkedin.android,com.reddit.," +
                    "com.google.android.apps.messaging,com.google.android.gm,com.google.android.dialer," +
                    "com.google.android.contacts,com.google.android.apps.tachyon,com.google.android.apps.dynamite," +
                    "com.microsoft.teams,com.microsoft.office.outlook,com.skype.raider,us.zoom.videomeetings,com.Slack," +
                    "com.viber.voip,jp.naver.line.android,com.tencent.mm,im.vector.app,io.element.android.," +
                    "ch.threema.app,ch.protonmail.android,com.fsck.k9,net.thunderbird.,com.pinterest,org.joinmastodon.",
            Sort.MEDIA to
                "com.google.android.youtube,com.google.android.apps.youtube.,com.google.android.apps.photos," +
                    "com.google.android.GoogleCamera,com.spotify.music,com.netflix.mediaclient,com.amazon.avod.," +
                    "com.disney.,org.videolan.vlc,com.audible.application,com.soundcloud.android," +
                    "com.shazam.android,com.plexapp.android,org.jellyfin.,deezer.android.app," +
                    "au.com.shiftyjelly.pocketcasts,com.adobe.lrmobile,com.niksoftware.snapseed,com.canva.editor",
            Sort.TRAVEL to
                "com.google.android.apps.maps,com.waze,com.ubercab," +
                    "com.citymapper.,com.booking,com.airbnb.android,net.osmand,app.organicmaps,me.lyft.android,com.skyscanner.," +
                    "net.skyscanner.,com.tripadvisor.",
            Sort.MONEY to
                "com.paypal.,com.google.android.apps.walletnfcrel," +
                    "com.revolut.,com.transferwise.,com.binance.,com.coinbase.," +
                    "com.venmo,com.squareup.cash,com.chase.",
            Sort.SHOPPING to
                "com.amazon.mShop.android.shopping,com.alibaba.aliexpresshd,com.ebay.mobile,com.einnovation.temu," +
                    "com.zzkko,com.contextlogic.wish,com.etsy.android,com.ikea.,com.walmart.,com.target.ui," +
                    "com.ubercab.eats,com.mcdonalds.",
            Sort.READING to
                "com.amazon.kindle,com.google.android.apps.magazines,com.google.android.apps.books," +
                    "com.medium.reader,flipboard.app," +
                    "org.wikipedia,com.ideashower.readitlater.pro,org.readera,com.faultexception.reader",
            Sort.HEALTH to
                "com.google.android.apps.fitness,com.fitbit.,com.strava,com.sec.android.app.shealth,com.myfitnesspal.," +
                    "com.google.android.apps.healthdata,com.garmin.,com.runtastic.,com.calm.android," +
                    "com.headspace.",
        )

    /** What the app says it is, or what the store it came from said when it was installed. */
    private val said =
        mapOf(
            ApplicationInfo.CATEGORY_GAME to Sort.GAMES,
            ApplicationInfo.CATEGORY_SOCIAL to Sort.CHAT,
            ApplicationInfo.CATEGORY_AUDIO to Sort.MEDIA,
            ApplicationInfo.CATEGORY_VIDEO to Sort.MEDIA,
            ApplicationInfo.CATEGORY_IMAGE to Sort.MEDIA,
            ApplicationInfo.CATEGORY_MAPS to Sort.TRAVEL,
            ApplicationInfo.CATEGORY_NEWS to Sort.READING,
            ApplicationInfo.CATEGORY_PRODUCTIVITY to Sort.TOOLS,
        )

    private val byName by lazy {
        known
            .flatMap { (s, l) -> l.split(",").map { it to s } }
            .sortedByDescending { it.first.length }
    }

    fun sort(pkg: String): Sort? =
        byName
            .firstOrNull { (p, _) -> if (p.endsWith(".")) pkg.startsWith(p) else pkg == p }
            ?.second

    /**
     * Null for an app that nothing is known about. It stays in the main tab, rather than in a wrong
     * one.
     */
    fun sort(a: AppInfo): Sort? =
        sort(a.cn.packageName)
            ?: said[a.info?.applicationInfo?.category]
            ?: when {
                Abilities.does(a, "phone", "messages", "contacts", "email") -> Sort.CHAT
                // File managers and assistants open nearly anything, so what is more exact goes
                // first.
                Abilities.does(
                    a,
                    "files",
                    "calculator",
                    "clock",
                    "calendar",
                    "notes",
                    "settings",
                    "store",
                ) -> Sort.TOOLS
                Abilities.does(a, "maps") -> Sort.TRAVEL
                Abilities.does(a, "camera", "gallery", "music", "video") -> Sort.MEDIA
                Abilities.does(a, "books") -> Sort.READING
                Abilities.does(a, "fitness") -> Sort.HEALTH
                Abilities.does(a, "browser", "pdf", "vpn", "weather") -> Sort.TOOLS
                else -> null
            }

    /**
     * The biggest first. What there is a tab of the same name for already isn't suggested again.
     */
    fun all(): List<Pair<Sort, List<AppInfo>>> {
        val have = Tab.all().map { it.name.lowercase() }.toSet()
        return Apps.visible
            .filter { !it.work && !it.secret && !it.self }
            .groupBy { sort(it) }
            .mapNotNull { (s, l) -> s?.let { it to l } }
            .filter { (s, l) -> l.size >= LEAST && words(s.title).lowercase() !in have }
            .sortedByDescending { it.second.size }
    }

    /** The names of the first few, and how many more there are. */
    fun names(l: List<AppInfo>): String {
        val few = l.take(if (l.size > 5) 4 else 5).joinToString(", ") { it.label }
        return if (l.size > 5) words(R.string.names_and_more, few, l.size - 4) else few
    }

    /** Shows them all, and makes only what is left on. */
    fun show(ui: Ui, say: (String) -> Unit, done: () -> Unit = {}) {
        val l = all()
        if (l.isEmpty()) {
            say(words(R.string.there_arent_enough_apps))
            return
        }
        val on = l.map { it.first }.toMutableSet()
        ui.sheet(words(R.string.suggest_tabs)) { d ->
            addView(ui.note(words(R.string.your_apps_by_what)))
            for ((s, apps) in l) addView(
                ui.toggle(
                    words(s.title),
                    names(apps),
                    { s in on },
                    { if (it) on += s else on -= s },
                )
            )
            addView(
                ui.button(words(R.string.make_these_tabs), true) {
                    d.dismiss()
                    if (on.isNotEmpty()) {
                        Tab.save(
                            Tab.all() +
                                l.filter { it.first in on }
                                    .map { (s, apps) ->
                                        Tab(words(s.title), apps.map { it.key }, false)
                                    }
                        )
                        Prefs.drawerTabBar.value = true
                        done()
                    }
                },
                android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { setMargins(20.dp, 14.dp, 20.dp, 8.dp) },
            )
        }
    }
}
