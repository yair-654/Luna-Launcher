package io.github.yair654.launcher

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** These run on a phone or emulator and clear what the launcher has there. */
@RunWith(AndroidJUnit4::class)
class LogicTest {
    private val c: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun app(pkg: String, name: String) =
        AppInfo(
            ComponentName(pkg, "$pkg.Main"),
            Process.myUserHandle(),
            Apps.mySerial,
            name,
            0,
            null,
        )

    private fun key(pkg: String) = "$pkg/$pkg.Main|${Apps.mySerial}"

    private fun onMain(f: () -> Unit) {
        var failed: Throwable? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                f()
            } catch (e: Throwable) {
                failed = e
            }
        }
        failed?.let { throw it }
    }

    /** On the main thread the real list of apps can't come in and replace the test's own. */
    private fun withApps(f: () -> Unit) = onMain {
        clean()
        f()
    }

    @Before
    fun start() {
        while (!Apps.ready) Thread.sleep(50)
        onMain { clean() }
    }

    private fun clean() {
        Prefs.sp.edit().clear().commit()
        Store.replaceAll(emptyList())
        Apps.dropCaches()
        Apps.set(
            listOf(
                app("a.cam", "Camera"),
                app("a.maps", "Google Maps"),
                app("a.bank", "Bank"),
                app("a.sky", "שמיים"),
                app("a.cafe", "Café Finder"),
            )
        )
    }

    // Answers in the search
    private fun says(q: String, r: String?) {
        Units.load(c)
        assertEquals(q, r, Answers.of(q)?.result)
    }

    @Test
    fun sums() {
        says("0.1+0.2", "= 0.3")
        says("2+3*4", "= 14")
        says("-2^2", "= -4")
        says("2^-3", "= 0.125")
        says("2^3^2", "= 512")
        says("(1+2)(3+4)", "= 21")
        says("1,250*3", "= 3,750")
        says("10/3", "≈ 3.33333333333")
        says("20% of 150", "= 30")
        says("80+15%", "= 92")
        says("100-10%", "= 90")
        says("5!", "= 120")
        says("√9", "= 3")
        says("sqrt(16)", "= 4")
        says("sin(30)", "= 0.5")
        says("log(1000)", "= 3")
        says("17 mod 5", "= 2")
        says("99999999999999999999*3", "= 299,999,999,999,999,999,997")
    }

    @Test
    fun sumsThatCantBe() {
        for (q in listOf("1/0", "9^9^9^9", "99999!", "5+", "(2+3", "tan(90)", "sqrt(-4)")) says(
            q,
            null,
        )
    }

    @Test
    fun wordsAndNumbersAreNoQuestion() {
        for (q in
            listOf(
                "whatsapp",
                "7-eleven",
                "2048",
                "9 to 5",
                "1password",
                "052-123-4567",
                "2026-12-27",
                "4k",
                "m",
                "camera",
                "",
                " ",
                "שמיים",
            )) says(q, null)
    }

    @Test
    fun units() {
        says("72 f to c", "≈ 22.22 °C")
        says("-40 c to f", "= -40 °F")
        says("-300 c to f", null)
        says("5'11 in cm", "= 180.34 centimeters")
        says("5 feet 3 inches in cm", "= 160.02 centimeters")
        says("5 in in cm", "= 12.7 centimeters")
        says("1 mile in feet", "= 5,280 feet")
        says("180 cm to ft", "≈ 5.90551 feet (5′ 10.9″)")
        says("100 Mb to MB", "= 12.5 megabytes")
        says("500 MB to GB", "= 0.5 gigabytes")
        says("30 mpg to l/100km", "≈ 7.84049 liters per 100 kilometers")
        says("8 l/100km to mpg", "≈ 29.4018 miles per gallon")
        says("10 lbs", "= 4.5359237 kilograms")
        says("5 km to kg", null)
        says("20 צלזיוס לפרנהייט", "= 68 °F")
        says("1 uk gallon to l", "= 4.54609 liters")
    }

    /** Every unit to every other of its kind and back is what it was. */
    @Test
    fun unitsThereAndBack() {
        Units.load(c)
        val l = Units.all
        assertTrue(l.size > 100)
        for (a in l) for (b in l) if (a.kind == b.kind) {
            val there = Answers.exact(java.math.BigDecimal(7), a, b)
            val back = Answers.exact(there, b, a)
            assertTrue(
                "${a.id} ${b.id} $back",
                (back - java.math.BigDecimal(7)).abs() < java.math.BigDecimal("1e-20"),
            )
        }
    }

    @Test
    fun webSearch() {
        Prefs.webEngine.value = "duckduckgo"
        assertEquals(
            "https://duckduckgo.com/?q=salt%20%26%20pepper",
            Actions.web("salt & pepper")[0].dataString,
        )
        Prefs.webEngine.value = "own"
        Prefs.webOwn.value = "https://find.example.org/s?q=%s&l=en"
        assertEquals("https://find.example.org/s?q=a%2Bb&l=en", Actions.web("a+b")[0].dataString)
        for (s in
            listOf(
                "https://find.example.org/",
                "find.example.org?q=%s",
                "javascript:%s//a.b",
                "",
            )) assertFalse(s, Actions.webAddress(s))
        Prefs.webOwn.value = ""
        assertEquals(android.content.Intent.ACTION_WEB_SEARCH, Actions.web("x")[0].action)
    }

    @Test
    fun onlyAppsOnThePhoneCountAsHere() {
        assertTrue(Apps.installed("com.android.settings/x|${Apps.mySerial}"))
        assertFalse(Apps.installed("not.here.at.all/x|${Apps.mySerial}"))
    }

    // Grid
    @Test
    fun halfCellIsAPlace() {
        assertTrue(Grid.isFree(listOf(Box(1, 0, 0, 2, 2)), Box(2, 3, 1, 2, 2), 5, 5))
        assertFalse(Grid.isFree(listOf(Box(1, 0, 0, 2, 2)), Box(2, 1, 1, 2, 2), 5, 5))
    }

    @Test
    fun iconMakesRoomByWholeCells() {
        val m = Grid.push(listOf(Box(1, 2, 2, 2, 2)), Box(9, 2, 2, 2, 2), 5, 5)!!
        assertEquals(2, m.size)
        assertEquals(0, m[1].x % 2)
        assertEquals(0, m[1].y % 2)
    }

    @Test
    fun fullPageSaysNo() {
        val all = (0 until 25).map { Box(it + 1L, it % 5 * 2, it / 5 * 2, 2, 2) }
        assertNull(Grid.push(all, Box(99, 0, 0, 2, 2), 5, 5))
    }

    /**
     * Thousands of random pages: whatever is dropped wherever, nothing overlaps, leaves the page or
     * disappears.
     */
    @Test
    fun pushNeverBreaksAPage() {
        val r = Random(5)
        repeat(4000) {
            val cols = 3 + r.nextInt(5)
            val rows = 3 + r.nextInt(5)
            val all = ArrayList<Box>()
            repeat(r.nextInt(22)) { n ->
                val w = if (r.nextInt(4) == 0) 2 + r.nextInt(5) else 2
                val h = if (w == 2) 2 else 2 + r.nextInt(4)
                if (w <= cols * 2 && h <= rows * 2) {
                    val b =
                        Box(n + 1L, r.nextInt(cols * 2 - w + 1), r.nextInt(rows * 2 - h + 1), w, h)
                    if (Grid.isFree(all, b, cols, rows)) all += b
                }
            }
            val d =
                if (all.isNotEmpty() && r.nextBoolean())
                    all[r.nextInt(all.size)].copy(
                        x = r.nextInt(cols * 2 - 1),
                        y = r.nextInt(rows * 2 - 1),
                    )
                else Box(99, r.nextInt(cols * 2 - 1), r.nextInt(rows * 2 - 1), 2, 2)
            val m = Grid.push(all, d, cols, rows) ?: return@repeat
            val end = all.filter { a -> a.id != d.id && m.none { it.id == a.id } } + m
            assertEquals((all.map { it.id } + d.id).toSet(), end.map { it.id }.toSet())
            for (a in end) {
                assertTrue(a.inside(cols, rows))
                assertTrue(end.none { it.id != a.id && it.hits(a) })
            }
        }
    }

    // Changing the grid never loses anything
    @Test
    fun smallerGridKeepsEverything() {
        Prefs.pages.value = 1
        for (i in 0 until 25) Store.save(
            Item(kind = Kind.APP, x = i % 5 * 2, y = i / 5 * 2, target = "a.cam/a.cam.Main")
        )
        Prefs.deskCols.value = 3
        Prefs.deskRows.value = 3
        Store.refit()
        assertEquals(25, Store.items.size)
        for (p in 0 until Prefs.pages.value) {
            val l = Store.on(Item.DESK, p)
            for (a in l) {
                assertTrue(a.box.inside(3, 3))
                assertTrue(l.none { it !== a && it.box.hits(a.box) })
            }
        }
        assertEquals(3, Prefs.pages.value)
    }

    @Test
    fun widgetWiderThanTheGridShrinks() {
        Store.save(Item(kind = Kind.WIDGET, w = 10, h = 4))
        Prefs.deskCols.value = 3
        Store.refit()
        assertTrue(Store.items[0].box.inside(3, 5))
    }

    @Test
    fun smallerDockKeepsEverything() {
        for (i in 0 until 5) Store.save(Item(kind = Kind.APP, container = Item.DOCK, x = i * 2))
        Prefs.dockCols.value = 3
        Store.refit()
        assertEquals(3, Store.items.count { it.container == Item.DOCK })
        assertEquals(2, Store.items.count { it.container == Item.DESK })
    }

    @Test
    fun storeComesBackTheSame() {
        val f =
            Item(kind = Kind.FOLDER, x = 3, y = 1).apply {
                cover = true
                locked = true
            }
        Store.save(f)
        Store.save(
            Item(
                kind = Kind.APP,
                container = f.id,
                target = "a.cam/a.cam.Main",
                icon = byteArrayOf(1, 2, 3),
                swipeUp = "drawer",
                title = "ש",
            )
        )
        Store.flush()
        Store.open(c)
        val g = Store.items.first { it.isFolder }
        assertTrue(g.cover && g.locked && !g.marked)
        assertEquals(3, g.x)
        Store.inside(g).single().let {
            assertArrayEquals(byteArrayOf(1, 2, 3), it.icon)
            assertEquals("drawer", it.swipeUp)
            assertEquals("ש", it.title)
        }
    }

    @Test
    fun folderWithOneThingBecomesIt() {
        val f = Item(kind = Kind.FOLDER, x = 5, y = 3)
        Store.save(f)
        Store.save(Item(kind = Kind.APP, container = f.id, target = "a.cam/a.cam.Main"))
        Store.tidyFolder(f)
        Store.items.single().let {
            assertEquals(Kind.APP, it.kind)
            assertEquals(5, it.x)
            assertEquals(Item.DESK, it.container)
        }
    }

    // Hidden apps: every way they could show
    @Test
    fun hiddenAppShowsNowhere() {
        Apps.opened(Apps.find(key("a.bank"))!!)
        Apps.hide(key("a.bank"), true)
        assertTrue(Apps.visible.none { it.cn.packageName == "a.bank" })
        assertTrue(Search.apps("bank").isEmpty())
        assertTrue(Search.apps("a.bank").isEmpty())
        assertTrue(Apps.frequent(5).isEmpty())
        assertEquals("A hidden app", Actions.label("app:" + key("a.bank")))
    }

    @Test
    fun hiddenAppStillOnHomeScreen() {
        Apps.hide(key("a.bank"), true)
        val i = Item(kind = Kind.APP, target = "a.bank/a.bank.Main", user = Apps.mySerial)
        assertEquals("Bank", IconView.labelOf(i))
        assertNotNull(Apps.of(i))
    }

    @Test
    fun openingAHiddenAppIsNotCounted() {
        Apps.hide(key("a.bank"), true)
        Apps.opened(Apps.find(key("a.bank"))!!)
        assertEquals(0, Apps.openCount(key("a.bank")))
    }

    private fun cover(): Item {
        val f = Item(kind = Kind.FOLDER).apply { cover = true }
        Store.save(f)
        Store.save(
            Item(
                kind = Kind.APP,
                container = f.id,
                target = "a.cam/a.cam.Main",
                user = Apps.mySerial,
                rank = 0,
            ),
            Item(
                kind = Kind.APP,
                container = f.id,
                target = "a.bank/a.bank.Main",
                user = Apps.mySerial,
                rank = 1,
            ),
        )
        return f
    }

    @Test fun coverFolderIsCalledLikeItsCover() = assertEquals("Camera", IconView.labelOf(cover()))

    @Test
    fun coverFolderKeepsQuiet() {
        val f = cover()
        Dots.set(mapOf("a.bank|${Apps.mySerial}" to 3))
        assertEquals("a dot would tell", 0, Dots.item(f))
        Dots.set(mapOf("a.bank|${Apps.mySerial}" to 3, "a.cam|${Apps.mySerial}" to 1))
        assertEquals(1, Dots.item(f))
        f.cover = false
        assertEquals(4, Dots.item(f))
        Apps.hide(key("a.bank"), true)
        assertEquals(1, Dots.item(f))
        f.locked = true
        assertEquals(0, Dots.item(f))
    }

    @Test
    fun drawerFolderHidesHiddenApps() {
        val f = cover()
        f.container = Item.DRAWER
        Apps.hide(key("a.bank"), true)
        assertEquals(1, Store.seen(f).size)
        assertEquals(2, Store.inside(f).size)
    }

    // Search
    @Test
    fun search() = withApps {
        fun first(q: String) = Search.apps(q).firstOrNull()?.name
        assertEquals("Google Maps", first("maps"))
        assertEquals("Google Maps", first("gm"))
        assertEquals("Google Maps", first("googlem"))
        assertEquals("Café Finder", first("cafe"))
        assertEquals("שמיים", first("שמ"))
        assertEquals("Camera", first("CAM"))
        assertEquals("Camera", first("camrea"))
        assertNull(first("zzz"))
        assertNull(first("  "))
    }

    @Test
    fun searchUnderstands() = withApps {
        run {
            Apps.set(
                listOf(
                    app("com.xe.currency", "Xe"),
                    app("com.whatsapp", "WhatsApp"),
                    app("com.waze", "Waze"),
                    app("com.google.android.apps.maps", "Maps"),
                    app("com.android.calculator2", "Calculator"),
                    app("com.spotify.music", "Spotify"),
                    app("a.two", "Bus Nearby"),
                )
            )
            Search.learn(c, Apps.all)
        }
        fun first(q: String) = Search.apps(q).firstOrNull()?.name
        assertEquals("by its package", "Xe", first("currency"))
        assertNull("nothing is guessed from a name", first("מטבע"))
        assertEquals("Hebrew for an English name", "WhatsApp", first("ווטסאפ"))
        assertEquals("Waze", first("וויז"))
        assertEquals("the wrong keyboard", "WhatsApp", first("'ישא"))
        assertEquals("words in any order", "Bus Nearby", first("nearby bus"))
        assertNull(first("qqxz"))
        // Names given on the home screen and in the drawer both count, and the real one still does.
        Apps.setEdit(key("a.two"), "אוטובוסים", null)
        assertEquals("Bus Nearby", first("אוטוב"))
        assertEquals("Bus Nearby", first("bus"))
        Store.save(
            Item(
                kind = Kind.APP,
                target = "a.two/a.two.Main",
                user = Apps.mySerial,
                title = "Rides",
            )
        )
        assertEquals("Bus Nearby", first("rides"))
    }

    @Test
    fun searchByPackageShowsAnAppOnce() = withApps {
        run {
            Apps.set(
                Apps.all +
                    app("org.fdroid.fdroid", "F-Droid") +
                    app("org.froid.fdroid", "Froid") +
                    app("io.github.yair654.launcher", "Luna")
            )
        }
        fun all(q: String) = Search.apps(q).map { it.name }
        assertEquals(listOf("F-Droid", "Froid"), all("fdroid"))
        assertEquals(listOf("Luna"), all("launcher"))
    }

    @Test
    fun searchByFolder() = withApps {
        val money = Item(kind = Kind.FOLDER, title = "Cash")
        val locked = Item(kind = Kind.FOLDER, title = "Private things").apply { this.locked = true }
        run {
            Store.save(money, locked)
            for ((p, f) in listOf("a.bank" to money, "a.sky" to money, "a.cam" to locked)) Store
                .save(
                    Item(
                        kind = Kind.APP,
                        target = "$p/$p.Main",
                        user = Apps.mySerial,
                        container = f.id,
                    )
                )
            Apps.set(Apps.all + app("a.cash", "Cashier") + app("a.pet", "Pet cashew"))
        }
        fun all(q: String) = Search.apps(q).map { it.name }
        // Its own name comes first, then a word in it, and then what is in the folder.
        assertEquals(listOf("Cashier", "Pet cashew", "Bank", "שמיים"), all("cash"))
        assertEquals("the wrong keyboard", listOf("Bank", "שמיים"), all("בשדי").takeLast(2))
        assertFalse("one letter is no folder", all("c").contains("Bank"))
        assertTrue("a lock tells nothing", all("private").isEmpty())
        run { Apps.hide(key("a.bank"), true) }
        assertFalse("hidden stays hidden", all("cash").contains("Bank"))
        assertEquals(
            "a guess only alone",
            listOf("Bank"),
            Search.apps("bnak", Apps.all).map { it.name },
        )
    }

    @Test
    fun settingsAreSorted() {
        fun f(n: String, everyday: String = "", options: String = "", about: String = "") =
            SettingsSearch.Find(
                "home",
                0,
                n,
                listOf(n),
                listOf(everyday).filter { it.isNotEmpty() },
                listOf(options).filter { it.isNotEmpty() },
                listOf(about).filter { it.isNotEmpty() },
            )
        val all =
            listOf(
                f("a", about = "it has a font size in it"),
                f("b", options = "font size"),
                f("c", everyday = "font size"),
                f("Big font size"),
                f("Font size"),
                f("Fnot size"),
            )
        assertEquals(
            listOf("Font size", "Big font size", "c", "b", "a"),
            SettingsSearch.sort(all, "font size").map { it.title },
        )
        assertEquals("Font size", SettingsSearch.sort(all.drop(4), "fotn size").first().title)
        assertTrue(SettingsSearch.sort(all, "zzzz").isEmpty())
        assertTrue(SettingsSearch.sort(all, " ").isEmpty())
    }

    // Languages
    @Test
    fun everyTextIsInHebrew() {
        val he = c.createConfigurationContext(conf("he")).resources
        val en = c.createConfigurationContext(conf("en")).resources
        // Names are the same in every language.
        val same =
            setOf(
                "app_name",
                "english",
                "hebrew",
                "duckduckgo",
                "google",
                "startpage",
                "brave_search",
                "bing",
                "ecosia",
                "qwant",
                "kagi",
            )
        for (f in R.string::class.java.fields) {
            if (f.name in same) continue
            val id = f.getInt(null)
            val s = he.getString(id)
            assertTrue("${f.name}: $s", s.any { it in 'א'..'ת' })
            assertEquals(f.name, marks(en.getString(id)), marks(s))
        }
        for (f in R.plurals::class.java.fields) for (n in listOf(1, 2, 5)) {
            val s = he.getQuantityString(f.getInt(null), n, n)
            assertTrue("${f.name}: $s", s.any { it in 'א'..'ת' })
            assertEquals("${f.name} $n", n > 2, s.contains("$n"))
        }
    }

    private fun conf(l: String) =
        android.content.res.Configuration().apply { setLocale(java.util.Locale.forLanguageTag(l)) }

    /** The places something is put in, in no order. */
    private fun marks(s: String) =
        Regex("%(\\d\\$)?[sd]").findAll(s).map { it.value }.sorted().toList()

    // Backup
    @Test
    fun backupComesBack() {
        Prefs.deskCols.value = 7
        Prefs.hidden.value = setOf(key("a.bank"))
        Prefs.gestures[0].first.value = "app:" + key("a.cam")
        Prefs.drawerColor.value = 0x80123456.toInt()
        cover()
        val o = ByteArrayOutputStream()
        Backup.write(o)
        clean()
        Prefs.dockCols.value = 9
        Backup.read(ByteArrayInputStream(o.toByteArray()))
        assertEquals(7, Prefs.deskCols.value)
        assertEquals(5, Prefs.dockCols.value)
        assertEquals(setOf(key("a.bank")), Prefs.hidden.value)
        assertEquals(0x80123456.toInt(), Prefs.drawerColor.value)
        assertEquals(3, Store.items.size)
        assertTrue(Store.items.first { it.isFolder }.cover)
    }

    @Test
    fun badBackupChangesNothing() {
        cover()
        Prefs.deskCols.value = 6
        for (s in
            listOf(
                "",
                "{}",
                "hello",
                "{\"launcher\":1}",
                "[".repeat(200_000),
                "{\"a\":".repeat(200_000),
                "{\"launcher\":1,\"settings\":{},\"items\":[{\"id\":1}]}",
            )) try {
            Backup.read(ByteArrayInputStream(s.toByteArray()))
            fail(s)
        } catch (_: Exception) {}
        var given = 0L
        val endless =
            object : InputStream() {
                override fun read() = 32.also { given++ }

                override fun read(b: ByteArray, from: Int, n: Int): Int {
                    b.fill(32, from, from + n)
                    given += n
                    return n
                }
            }
        try {
            Backup.read(endless)
            fail("a file with no end")
        } catch (_: IllegalArgumentException) {}
        assertTrue(given < 40_000_000)
        assertEquals(3, Store.items.size)
        assertEquals(6, Prefs.deskCols.value)
    }

    @Test
    fun logLeavesOutWhatIsPrivate() {
        fun says(want: String, s: String) = assertEquals(want, Log.plain(s))
        says(
            "Unable to find [app]; have you declared it?",
            "Unable to find com.some.bank/com.some.bank.Main; have you declared it?",
        )
        says(
            "No Activity found to handle Intent { act=android.intent.action.VIEW dat=[address] }",
            "No Activity found to handle Intent { act=android.intent.action.VIEW dat=https://a.b/c?q=me }",
        )
        says("For input string: [text]", "For input string: \"my secret\"")
        says("[file] is missing", "/storage/emulated/0/Me/private.png is missing")
        val npe = "Attempt to invoke virtual method 'int java.lang.String.length()' on null"
        says(npe, npe)

        Log.clear()
        Prefs.hiddenCode.value = "sunrise"
        Prefs.hiddenAuth.value = true
        Prefs.deskCols.value = 7
        Prefs.webOwn.value = "https://my.own/?q=%s"
        onMain { Apps.hide(key("a.bank"), true) }
        Log.error("opening an app", IllegalStateException("a.bank.Main isn't there"))
        val s = Log.read(c)
        assertTrue(s, "Error while opening an app" in s && "desk_cols=7" in s)
        for (x in listOf("sunrise", "hidden", "my.own", "a.bank")) assertFalse(x, x in s)
    }

    @Test
    fun logStaysSmallAndCanBeTurnedOff() {
        Log.clear()
        repeat(50) { Log.error("doing the same", IllegalStateException("again")) }
        assertEquals(3, Log.read(c).split("doing the same").size - 1)
        repeat(3000) { Log.note("line $it " + "x".repeat(60)) }
        val s = Log.read(c)
        assertTrue(s.length < 110_000)
        assertTrue("the newest stay", "line 2999 " in s)
        Prefs.log.value = false
        Log.clear()
        Log.note("not this")
        assertFalse("not this" in Log.read(c))
    }

    @Test
    fun settingsRefuseNonsense() {
        assertFalse(Prefs.deskCols.setText("99"))
        assertFalse(Prefs.deskEffect.setText("explode"))
        Prefs.sp.edit().putString("desk_cols", "x").commit()
        assertEquals(5, Prefs.deskCols.value)
    }

    // Nova
    private fun nova(
        xml: String,
        half: Boolean,
        trap: Boolean = false,
        fill: (SQLiteDatabase) -> Unit,
    ): ByteArray {
        val f = File.createTempFile("nova", ".db", c.cacheDir)
        f.delete()
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            val t = if (half) "REAL" else "INTEGER"
            d.execSQL(
                "CREATE TABLE favorites (_id INTEGER PRIMARY KEY, title TEXT, intent TEXT, container INTEGER, screen INTEGER, cellX $t, cellY $t, spanX $t, spanY $t, itemType INTEGER, appWidgetId INTEGER, appWidgetProvider TEXT, icon BLOB, profileId INTEGER)"
            )
            fill(d)
            assertTrue(
                d.rawQuery("SELECT count(*) FROM favorites", null).use {
                    it.moveToFirst()
                    it.getInt(0)
                } > 0
            )
        }
        assertTrue(
            "file " + f.length() + " " + File(f.path + "-wal").length(),
            SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
                d.rawQuery("SELECT count(*) FROM favorites", null).use {
                    it.moveToFirst()
                    it.getInt(0)
                }
            } > 0,
        )
        val o = ByteArrayOutputStream()
        ZipOutputStream(o).use { z ->
            z.putNextEntry(ZipEntry("nova.db"))
            z.write(f.readBytes())
            z.putNextEntry(ZipEntry("nova.xml"))
            z.write(
                "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>$xml</map>"
                    .toByteArray()
            )
            if (trap) {
                z.putNextEntry(ZipEntry("../../evil"))
                z.write(1)
            }
        }
        return o.toByteArray()
    }

    private fun SQLiteDatabase.row(
        id: Int,
        type: Int,
        box: Int,
        screen: Int,
        x: Double,
        y: Double,
        w: Double = 1.0,
        h: Double = 1.0,
        title: String? = null,
        intent: String? = null,
        provider: String? = null,
    ) =
        insertOrThrow(
            "favorites",
            null,
            ContentValues().apply {
                put("_id", id)
                put("itemType", type)
                put("container", box)
                put("screen", screen)
                put("cellX", x)
                put("cellY", y)
                put("spanX", w)
                put("spanY", h)
                put("title", title)
                put("intent", intent)
                put("appWidgetProvider", provider)
                put("profileId", 0)
            },
        )

    private fun main(p: String) =
        "#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;launchFlags=0x10200000;extendedLaunchFlags=0x1;component=$p/$p.Main;end"

    /**
     * A file name that tries to get out of its folder: skipped, and from Android 14 the system
     * itself refuses the whole file.
     */
    @Test
    fun trapInABackupWritesNothing() {
        val z =
            nova("", true, trap = true) {
                it.row(1, 0, -100, 0, 0.0, 0.0, title = "A", intent = main("a.a"))
            }
        try {
            NovaImport(c).read(ByteArrayInputStream(z))
            assertTrue(android.os.Build.VERSION.SDK_INT < 34)
        } catch (_: java.util.zip.ZipException) {
            assertTrue(android.os.Build.VERSION.SDK_INT >= 34)
        }
        assertFalse(
            File(c.cacheDir, "../evil").exists() ||
                File(c.cacheDir, "evil").exists() ||
                File(c.cacheDir, "../../evil").exists()
        )
        assertFalse(File(c.cacheDir, "import").exists())
    }

    @Test
    fun novaLayoutWithHalfCells() {
        val zip =
            nova(
                "<string name=\"desktop_grid\">7x4 subgrid</string><int name=\"dock_grid_cols\" value=\"5\" /><string name=\"desktop_cellspecs\">1.35:true:11.0:262914:true:sans-serif-medium:true:false</string><boolean name=\"desktop_infinite_scroll\" value=\"true\" /><string name=\"desktop_scroll_indicator\">NONE</string><string name=\"drawer_grid\">6x4</string><string name=\"something_new\">x</string><set name=\"hidden_apps\"><string>a.bank/a.bank.Main</string></set>",
                true,
            ) { d ->
                d.row(1, 0, -100, 0, 1.5, 0.5, title = "Camera", intent = main("a.cam"))
                d.row(2, 0, -101, 2, 2.0, 0.0, title = "Mine", intent = main("a.maps"))
                d.row(3, 2, -100, 1, 0.0, 3.0, title = "Stuff")
                d.row(4, 0, 3, 0, 1.0, 0.0, intent = main("a.cafe"))
                d.row(5, 0, 3, 0, 0.0, 0.0, intent = main("a.bank"))
                d.row(6, 4, -100, 0, 0.0, 2.5, 4.0, 1.5, provider = "a.w/.Clock")
                d.row(7, 0, -205, 0, 0.0, 0.0, intent = main("a.cam"))
                d.row(8, -1, -100, 0, 0.0, 0.0)
                d.row(
                    9,
                    1,
                    -100,
                    0,
                    3.0,
                    6.0,
                    title = "Drawer",
                    intent = "#Intent;action=com.teslacoilsw.launcher.ACTION;S.x=APP_DRAWER;end",
                )
            }
        val r = NovaImport(c).read(ByteArrayInputStream(zip))
        NovaImport.apply(r)
        assertEquals(7, Prefs.deskRows.value)
        assertEquals(4, Prefs.deskCols.value)
        assertTrue(Prefs.halfCells.value)
        assertEquals(135, Prefs.deskIcon.value)
        assertEquals(11, Prefs.deskLabelSize.value)
        assertTrue(Prefs.deskInfinite.value)
        assertEquals("none", Prefs.indicator.value)
        assertEquals(2, Prefs.pages.value)
        val by = Store.items.associateBy { it.id }
        assertEquals("half places are kept", Box(1, 3, 1, 2, 2), by[1L]!!.box)
        assertNull("the app's own name isn't frozen", by[1L]!!.title)
        assertEquals("Mine", by[2L]!!.title)
        assertEquals(Item.DOCK, by[2L]!!.container)
        assertEquals(0, by[2L]!!.screen)
        assertEquals(4, by[2L]!!.x)
        assertEquals(listOf(5L, 4L), Store.inside(by[3L]!!).map { it.id })
        assertEquals(Box(6, 0, 5, 8, 3), by[6L]!!.box)
        assertEquals(
            "a.w/a.w.Clock",
            ComponentName.unflattenFromString(by[6L]!!.target)!!.let {
                "${it.packageName}/${it.className}"
            },
        )
        assertNull(by[7L])
        assertNull(by[8L])
        assertEquals("action:drawer", by[9L]!!.extra)
        assertTrue(Apps.isHidden(key("a.bank")))
        assertTrue(r.unknown.contains("something_new"))
        assertFalse(Prefs.firstRun.value)
    }

    @Test
    fun novaWithAFinerGridInstead() {
        val r =
            NovaImport(c)
                .read(
                    ByteArrayInputStream(
                        nova("<string name=\"desktop_grid\">5x5 subgrid</string>", false) { d ->
                            d.row(1, 0, -100, 0, 3.0, 0.0, 2.0, 2.0, intent = main("a.cam"))
                            d.row(2, 0, -100, 0, 8.0, 8.0, 2.0, 2.0, intent = main("a.maps"))
                        }
                    )
                )
        assertEquals(3, r.items.first { it.id == 1L }.x)
        assertEquals(8, r.items.first { it.id == 2L }.x)
    }

    @Test
    fun novaDockPages() {
        val r =
            NovaImport(c)
                .read(
                    ByteArrayInputStream(
                        nova("<int name=\"dock_grid_cols\" value=\"5\" />", false) { d ->
                            for (i in 0..4) d.row(
                                i + 1,
                                0,
                                -101,
                                i,
                                i.toDouble(),
                                0.0,
                                intent = main("a.cam"),
                            )
                        }
                    )
                )
        assertEquals(r.notes.toString(), 5, r.items.size)
        assertTrue(r.items.all { it.screen == 0 })
        assertEquals(listOf(0, 2, 4, 6, 8), r.items.map { it.x }.sorted())
    }

    @Test
    fun notNova() {
        for (b in
            listOf(
                ByteArray(0),
                "hello".toByteArray(),
                ByteArrayOutputStream()
                    .also { o ->
                        ZipOutputStream(o).use {
                            it.putNextEntry(ZipEntry("a"))
                            it.write(1)
                        }
                    }
                    .toByteArray(),
            )) try {
            NovaImport(c).read(ByteArrayInputStream(b))
            fail()
        } catch (_: Exception) {}
        assertEquals(0, Store.items.size)
    }

    /**
     * Laid out as a real backup of Nova 8.9 is: its own columns, its drawer's tables, and only the
     * settings that were changed.
     */
    @Test
    fun novaAsItReallyIs() {
        val act = { a: String ->
            "Label$#Intent;action=com.teslacoilsw.launcher.ACTION;launchFlags=0x10000000;component=com.teslacoilsw.launcher/.NovaShortcutHandler;S.LAUNCHER_ACTION=$a;end"
        }
        val pic = byteArrayOf(9, 8, 7)
        val zip =
            nova(
                "<string name=\"desktop_grid\">6x5 subgrid</string><int name=\"dock_grid_cols\" value=\"5\" /><string name=\"gesture_double_tap\">${act("SCREEN_OFF")}</string><string name=\"gesture_swipe_down\">${act("EXPAND_STATUS_SETTINGS_BAR")}</string><string name=\"dock_background\">true:{{22:ROUND}:{22:ROUND}}:8:false</string><boolean name=\"dock_enable\" value=\"false\" /><string name=\"searchbar_placement\">DOCK_BELOW_ICONS</string><boolean name=\"unread_count\" value=\"true\" /><string name=\"unread_count_provider\">NUMERIC</string><int name=\"workspace_screen_count\" value=\"3\" />",
                true,
            ) { d ->
                for (x in
                    listOf(
                        "novaFlags INTEGER",
                        "customIconSource TEXT",
                        "flingUpIntent TEXT",
                        "flingDownIntent TEXT",
                        "rank INTEGER NOT NULL DEFAULT 0",
                        "zOrder INTEGER DEFAULT 0",
                    )) d.execSQL("ALTER TABLE favorites ADD COLUMN $x")
                d.execSQL(
                    "CREATE TABLE drawer_groups (_id INTEGER PRIMARY KEY, title TEXT, groupType TEXT, tabOrder INTEGER, tabColor INTEGER, flags INTEGER, hideApps INTEGER)"
                )
                d.execSQL("CREATE TABLE appgroups (groupId INTEGER, component TEXT)")
                d.execSQL(
                    "CREATE TABLE allapps (componentName TEXT, profileId INTEGER, title TEXT, customIconSource TEXT)"
                )
                d.execSQL(
                    "CREATE TABLE customIcons (_id INTEGER PRIMARY KEY, source TEXT, icon BLOB)"
                )
                d.insertOrThrow(
                    "customIcons",
                    null,
                    ContentValues().apply {
                        put("_id", 4)
                        put("source", "")
                        put("icon", pic)
                    },
                )
                d.row(1, 2, -100, 0, 0.0, 0.0, title = "Mine")
                d.row(2, 0, 1, 0, 1.0, 0.0, intent = main("a.cam"))
                d.row(3, 0, 1, 0, -0.5, -0.5, intent = main("a.bank"))
                d.execSQL("UPDATE favorites SET novaFlags = 4 WHERE _id = 1")
                d.execSQL("UPDATE favorites SET rank = 1 WHERE _id = 3")
                d.row(4, 0, -100, 0, 2.5, 1.0, title = "Google Maps", intent = main("a.maps"))
                d.execSQL(
                    "UPDATE favorites SET flingUpIntent = ?, customIconSource = 'content://x/customIcons/4' WHERE _id = 4",
                    arrayOf(act("APP_SEARCH")),
                )
                d.row(5, 4, -100, 1, 0.0, 0.0, 5.0, 2.0, provider = "a.w/.Clock")
                d.row(6, 4, -100, 1, 1.0, 1.0, 3.0, 2.0, provider = "a.w/.Rain")
                d.execSQL("UPDATE favorites SET novaFlags = 1 WHERE _id = 6")
                d.execSQL("UPDATE favorites SET zOrder = 3 WHERE _id = 5")
                // Two dock pages, with something in the same place on both.
                d.row(7, 0, -101, 0, 1.0, 0.0, intent = main("a.cam"))
                d.row(8, 0, -101, 1, 1.0, 0.0, intent = main("a.maps"))
                d.row(
                    9,
                    1,
                    -100,
                    1,
                    0.0,
                    4.0,
                    intent = "#Intent;component=com.teslacoilsw.launcher/FOLDER%3A21;end",
                )
                d.execSQL(
                    "INSERT INTO drawer_groups VALUES (1,'Apps','TAB_APPS',0,0,0,0),(20,'Money','TAB_APP_GROUP',1,0,0,1),(21,'Trips','FOLDER_APP_GROUP',101,0,0,1),(22,'Social','FOLDER_APP_GROUP',101,0,128,1)"
                )
                d.execSQL(
                    "INSERT INTO appgroups VALUES (20,'a.bank/.Main#-1'),(21,'a.maps/a.maps.Main#-1'),(21,'a.cam/a.cam.Main#-1'),(22,'a.cafe/a.cafe.Main#-1'),(-1,'a.bank/a.bank.Main#-1')"
                )
                d.execSQL(
                    "INSERT INTO allapps VALUES ('a.cam/a.cam.Main',-1,'Snap',''),('a.maps/a.maps.Main',-1,'','content://x/customIcons/4')"
                )
            }
        withApps { NovaImport.apply(NovaImport(c).read(ByteArrayInputStream(zip))) }
        val by = Store.items.associateBy { it.id }
        assertTrue("a tap opens the first app", by[1L]!!.cover)
        assertEquals("", by[1L]!!.swipeUp)
        assertEquals("search", by[4L]!!.swipeUp)
        assertArrayEquals(pic, by[4L]!!.icon)
        assertEquals(5, by[4L]!!.x)
        assertTrue("widgets over each other stay so", Prefs.overlap.value)
        assertEquals(Box(5, 0, 0, 10, 4), by[5L]!!.box)
        assertEquals(Box(6, 2, 2, 6, 4), by[6L]!!.box)
        assertTrue("the first is on top, as in Nova", by[5L]!!.rank > by[6L]!!.rank)
        assertEquals(listOf(2L, 3L), Store.inside(by[1L]!!).map { it.id })
        assertTrue(by[6L]!!.tight)
        assertFalse(by[5L]!!.tight)
        assertEquals(0, by[7L]!!.screen)
        assertEquals(1, by[8L]!!.screen)
        assertEquals(2, by[8L]!!.x)
        assertEquals(2, Prefs.dockPages.value)
        assertTrue("the dock is there", Prefs.dock.value && !Prefs.dockHidden.value)
        assertEquals("panel", Prefs.dockStyle.value)
        assertEquals(22, Prefs.dockRadius.value)
        assertEquals("Trips", by[9L]!!.title)
        assertEquals(listOf(key("a.maps"), key("a.cam")), Store.inside(by[9L]!!).map { it.appKey })
        val inDrawer = Store.items.filter { it.container == Item.DRAWER }
        assertEquals(listOf("Trips"), inDrawer.map { it.title })
        assertEquals(1, Tab.all().size)
        assertEquals("Money", Tab.all()[0].name)
        assertTrue(Tab.all()[0].alone)
        assertEquals(listOf(key("a.bank")), Tab.all()[0].apps)
        assertTrue(Apps.isHidden(key("a.bank")))
        assertFalse(Apps.isHidden(key("a.cam")))
        assertEquals("Snap", Apps.edit(key("a.cam"))!!.getString("label"))
        assertTrue(Apps.edit(key("a.maps"))!!.getString("icon").startsWith("img:"))
        assertEquals("lock", Prefs.gesture("double"))
        assertEquals("quick", Prefs.gesture("down"))
        assertEquals("count", Prefs.dots.value)
        assertEquals("below", Prefs.homeSearch.value)
        assertEquals(3, Prefs.pages.value)
        // Never changed in Nova, so it looked the way Nova comes.
        assertEquals(125, Prefs.deskIcon.value)
        assertEquals(125, Prefs.dockIcon.value)
        assertFalse(Prefs.dockLabels.value)
        assertEquals("icon", Prefs.folderShape.value)
        assertEquals("line", Prefs.indicator.value)
        assertEquals(24, Prefs.folderRadius.value)
        assertEquals(
            "no two things have one number",
            Store.items.size,
            Store.items.map { it.id }.toSet().size,
        )
    }

    @Test
    fun backupBringsEverythingBack() {
        cover()
        Prefs.deskCols.value = 6
        val before = Store.items.map { "${it.id} ${it.kind} ${it.box}" }
        val o = ByteArrayOutputStream()
        Backup.write(o)
        Store.replaceAll(emptyList())
        Prefs.deskCols.value = 8
        Backup.read(o.toByteArray().inputStream())
        assertEquals(before, Store.items.map { "${it.id} ${it.kind} ${it.box}" })
        assertEquals(6, Prefs.deskCols.value)
    }

    @Test
    fun backupWithoutHiddenAppsTellsNothingOfThem() = withApps {
        val bank = key("a.bank")
        Prefs.hidden.value = setOf(bank)
        Prefs.hiddenCode.value = "sunrise"
        Prefs.gestures.first { it.first.key == "g_double" }.first.value = "app:$bank"
        Apps.setEdit(bank, "Money", null)
        Tab.save(listOf(Tab("Mine", listOf(bank, key("a.cam")), false)))
        val f = Item(kind = Kind.FOLDER, title = "Mix")
        val only = Item(kind = Kind.FOLDER, x = 4)
        Store.save(f, only)
        Store.save(
            Item(
                kind = Kind.APP,
                container = f.id,
                target = "a.bank/a.bank.Main",
                user = Apps.mySerial,
            ),
            Item(
                kind = Kind.APP,
                container = f.id,
                target = "a.cam/a.cam.Main",
                user = Apps.mySerial,
            ),
            Item(
                kind = Kind.APP,
                container = only.id,
                target = "a.bank/a.bank.Main",
                user = Apps.mySerial,
            ),
            Item(
                kind = Kind.APP,
                x = 8,
                target = "a.maps/a.maps.Main",
                user = Apps.mySerial,
                swipeUp = "app:$bank",
                swipeDown = "drawer",
            ),
        )
        val all = Backup.take(false)
        val said = all.toString()
        for (s in listOf("a.bank", "sunrise", "Money")) assertFalse("$s is in it", s in said)
        assertTrue(Backup.leavesOutHidden(all))
        Backup.put(all)
        assertEquals("what is hidden here stays so", setOf(bank), Prefs.hidden.value)
        assertEquals("sunrise", Prefs.hiddenCode.value)
        assertEquals("a folder of two and a map", 3, Store.items.size)
        assertEquals("drawer", Store.items.first { it.target.startsWith("a.maps") }.swipeDown)
        assertTrue("with them it says so", "a.bank" in Backup.take().toString())
    }

    @Test
    fun automaticBackupsComeWeekly() {
        val day = 24 * 60 * 60 * 1000L
        val now = 1_000 * day
        assertFalse("off", AutoBackup.isDue(now))
        Prefs.autoFolder.value = "content://somewhere/tree/x"
        assertTrue("the first", AutoBackup.isDue(now))
        Prefs.autoLast.value = "${now - 6 * day}"
        assertFalse(AutoBackup.isDue(now))
        Prefs.autoLast.value = "${now - 7 * day}"
        assertTrue(AutoBackup.isDue(now))
        Prefs.autoLast.value = "${now + 400 * day}"
        assertTrue("the clock was wrong when it was saved", AutoBackup.isDue(now))
        assertFalse("a folder is of this phone alone", "somewhere" in Backup.take().toString())
        Prefs.hidden.value = setOf(key("a.bank"))
        assertTrue(AutoBackup.tells)
        Prefs.hiddenAuth.value = true
        assertFalse("their lock guards them there too", AutoBackup.tells)
        Prefs.autoHidden.value = true
        assertTrue(AutoBackup.tells)
    }

    // Stacks

    private fun widget(x: Int, y: Int, w: Int = 4, h: Int = 4) =
        Item(kind = Kind.WIDGET, x = x, y = y, w = w, h = h, target = "a.b/a.b.W$x", widgetId = 0)
            .also { Store.save(it) }

    @Test
    fun widgetsStackAndComeApart() {
        val a = widget(0, 0)
        val b = widget(4, 0, 2, 2)
        val c = widget(0, 4)
        val s = Stacks.put(b, a)
        assertEquals(Kind.STACK, s.kind)
        assertEquals("in the place of the one below", Box(s.id, 0, 0, 4, 4), s.box)
        assertEquals(listOf(a, b), Store.inside(s))
        assertEquals("the new one shows", "1", s.extra)
        assertSame("a third goes in the same stack", s, Stacks.put(c, s))
        assertEquals(listOf(a, b, c), Store.inside(s))
        val o = ByteArrayOutputStream()
        Backup.write(o)
        Stacks.takeOut(b, s)
        assertEquals(Item.DESK, b.container)
        assertEquals("the size it had", 2 to 2, b.w to b.h)
        Stacks.takeOut(c, s)
        assertNull("a stack of one is that widget", Store.byId(s.id))
        assertEquals(Box(a.id, 0, 0, 4, 4), a.box)
        Backup.read(o.toByteArray().inputStream())
        assertEquals(3, Store.inside(Store.items.first { it.kind == Kind.STACK }).size)
    }

    @Test
    fun stackOntoAWidgetBringsAllOfIt() {
        val s = Stacks.put(widget(4, 0), widget(0, 0))
        val d = widget(0, 4)
        val t = Stacks.put(s, d)
        assertEquals(3, Store.inside(t).size)
        assertNull(Store.byId(s.id))
        assertEquals("all of it goes", 4, Store.delete(t).size)
        assertEquals(0, Store.items.size)
    }

    @Test
    fun popupsStayOnlyWhileSomethingOpensThem() {
        val p = widget(0, 0).also { it.container = Item.POPUP }
        val q = widget(2, 0).also { it.container = Item.POPUP }
        Store.save(p, q)
        Store.save(Item(kind = Kind.APP, target = "a.cam/a.cam.Main", swipeUp = "widget:${p.id}"))
        assertEquals(listOf(q), Store.loosePopups())
        assertSame(p, Actions.popup("widget:${p.id}"))
        assertNull(Actions.popup("widget:x"))
    }

    @Test
    fun recentAndNewApps() {
        val now = System.currentTimeMillis()
        assertEquals(emptyList<AppInfo>(), Apps.recent(5))
        for (k in listOf("a.cam", "a.maps", "a.cam")) {
            Apps.opened(Apps.find(key(k))!!)
            Thread.sleep(3)
        }
        assertEquals(listOf("Camera", "Google Maps"), Apps.recent(5).map { it.name })
        assertEquals(1, Apps.recent(1).size)
        Prefs.hidden.value = setOf(key("a.cam"))
        assertEquals(listOf("Google Maps"), Apps.recent(5).map { it.name })
        Apps.opened(Apps.find(key("a.cam"))!!)
        assertFalse(
            "a hidden app leaves no trace",
            Prefs.lastOpens.value.let { org.json.JSONObject(it).optLong(key("a.cam")) } >
                now + 60_000,
        )
    }

    @Test
    fun foldersAreSmallBoxes() {
        assertEquals(
            listOf(1, 2, 2, 2, 3, 3, 3, 3, 3, 4, 4),
            (1..11).map { FolderPanel.columns(it) },
        )
        Prefs.folderCols.value = 3
        assertEquals(3, FolderPanel.columns(12))
        assertEquals(2, FolderPanel.columns(4))
    }

    @Test
    fun accentCanAlwaysBeRead() {
        for (back in listOf(0xFFFFFFFF.toInt(), 0xFF1C1F22.toInt())) for (col in
            listOf(
                0xFFFFEB3B.toInt(),
                0xFF000000.toInt(),
                0xFFFFFFFF.toInt(),
                0xFF2244AA.toInt(),
                0xFF808080.toInt(),
            )) assertTrue(Accent.contrast(Accent.text(col, back), back) >= 4.4f)
        for (col in
            listOf(
                0xFFFFEB3B.toInt(),
                0xFF000000.toInt(),
                0xFF2244AA.toInt(),
                0xFFFF5533.toInt(),
            )) assertTrue("$col", Accent.contrast(Accent.on(col), col) >= 3f)
    }

    private fun square(col: Int, inset: Int = 0) =
        android.graphics.Bitmap.createBitmap(108, 108, android.graphics.Bitmap.Config.ARGB_8888)
            .also {
                android.graphics
                    .Canvas(it)
                    .drawRect(
                        inset.toFloat(),
                        inset.toFloat(),
                        108f - inset,
                        108f - inset,
                        android.graphics.Paint().apply { color = col },
                    )
            }

    @Test
    fun squarePicturesGetTheShapeAndOthersStay() {
        Prefs.iconShape.value = "circle"
        val b = Icons.fit(square(0xFFFF0000.toInt()))
        assertEquals(0, b.getPixel(b.width / 10, b.height / 10))
        assertEquals(0xFFFF0000.toInt(), b.getPixel(b.width / 2, b.height / 2))
        val round =
            android.graphics.Bitmap.createBitmap(108, 108, android.graphics.Bitmap.Config.ARGB_8888)
                .also {
                    android.graphics
                        .Canvas(it)
                        .drawCircle(
                            54f,
                            54f,
                            50f,
                            android.graphics.Paint().apply { color = 0xFF00FF00.toInt() },
                        )
                }
        assertSame(round, Icons.fit(round))
        val small = square(0xFFFF0000.toInt(), 30)
        assertSame("a small sign on nothing isn't a box", small, Icons.fit(small))
        assertEquals(
            "a box with a little room around it",
            0,
            Icons.fit(square(0xFFFF0000.toInt(), 5)).let {
                it.getPixel(it.width / 10, it.height / 10)
            },
        )
    }

    @Test
    fun roundnessOfShapes() {
        assertEquals(.5f, Icons.roundness("circle"), .02f)
        assertEquals(.22f, Icons.roundness("rounded"), .03f)
        assertTrue(Icons.roundness("square") < .1f)
    }

    @Test
    fun novaIconsHaveBothLayersAndCoversTheirApps() {
        val z =
            nova("", true) { d ->
                d.execSQL(
                    "CREATE TABLE customIcons (_id INTEGER PRIMARY KEY, source TEXT, icon BLOB NOT NULL, adaptivefg BLOB)"
                )
                d.insertOrThrow(
                    "customIcons",
                    null,
                    ContentValues().apply {
                        put("_id", 7)
                        put("source", "x")
                        put("icon", Icons.bytes(square(0xFF0000FF.toInt())))
                        put("adaptivefg", Icons.bytes(square(0xFFFF0000.toInt(), 36)))
                    },
                )
                d.execSQL("ALTER TABLE favorites ADD COLUMN customIconSource TEXT")
                d.execSQL("ALTER TABLE favorites ADD COLUMN novaFlags INTEGER")
                d.row(1, 0, -100, 0, 0.0, 0.0, title = "A", intent = main("a.a"))
                d.row(2, 2, -100, 0, 2.0, 0.0)
                d.row(3, 0, 2, 0, 0.0, 0.0, title = "B", intent = main("a.b"))
                d.row(4, 0, 2, 0, 1.0, 0.0, title = "C", intent = main("a.c"))
                d.execSQL(
                    "UPDATE favorites SET customIconSource = 'content://com.teslacoilsw.launcher.settings/customIcons/7' WHERE _id IN (1, 2)"
                )
                d.execSQL("UPDATE favorites SET novaFlags = 4 WHERE _id = 2")
            }
        val r = NovaImport(c).read(ByteArrayInputStream(z))
        val i = r.items.first { it.id == 1L }
        val b = android.graphics.BitmapFactory.decodeByteArray(i.icon, 0, i.icon!!.size)
        assertEquals("what is on it", 0xFFFF0000.toInt(), b.getPixel(b.width / 2, b.height / 2))
        assertEquals("the background", 0xFF0000FF.toInt(), b.getPixel(3, 3))
        val f = r.items.first { it.id == 2L }
        assertTrue(f.cover)
        assertNull(f.icon)
    }

    @Test
    fun nothingAsksForALockUnlessTurnedOn() {
        assertFalse(Prefs.hiddenAuth.def)
        assertFalse(Item(kind = Kind.FOLDER).locked)
    }

    // Icons

    private fun drawn(draw: (android.graphics.Canvas, android.graphics.Paint) -> Unit) =
        android.graphics.Bitmap.createBitmap(192, 192, android.graphics.Bitmap.Config.ARGB_8888)
            .also { draw(android.graphics.Canvas(it), android.graphics.Paint(1)) }

    private fun of(b: android.graphics.Bitmap) =
        android.graphics.drawable.BitmapDrawable(c.resources, b)

    /** A white box with round corners, a shadow and a blue dot in it. */
    private fun dotted(round: Float) = drawn { k, p ->
        p.color = -1
        p.setShadowLayer(8f, 0f, 4f, 0x66000000)
        k.drawRoundRect(14f, 14f, 178f, 178f, round, round, p)
        p.clearShadowLayer()
        p.color = 0xFF3355FF.toInt()
        k.drawCircle(96f, 96f, 40f, p)
    }

    private fun clear(b: android.graphics.Bitmap, x: Float, y: Float) =
        b.getPixel((b.width * x).toInt(), (b.height * y).toInt()) ushr 24 == 0

    private fun color(b: android.graphics.Bitmap, x: Float, y: Float) =
        b.getPixel((b.width * x).toInt(), (b.height * y).toInt())

    @Test
    fun boxesWithRoundCornersTakeTheShape() {
        for (round in listOf(0f, 20f, 40f, 56f)) {
            Prefs.iconShape.value = "circle"
            Icons.shape(of(dotted(round))).let {
                assertTrue("$round: the corner is gone", clear(it, .12f, .12f))
                assertEquals("$round: white at the edge", -1, color(it, .5f, .06f))
                assertEquals(0xFF3355FF.toInt(), color(it, .5f, .5f))
            }
            Prefs.iconShape.value = "square"
            Icons.shape(of(dotted(round))).let {
                for (x in listOf(.07f, .93f)) for (y in listOf(.07f, .93f)) assertTrue(
                    "$round: a square is white up to its corners",
                    android.graphics.Color.luminance(color(it, x, y)) > .95f,
                )
            }
        }
    }

    @Test
    fun boxOnNothingInsideAShapeIconIsCutToo() {
        Prefs.iconShape.value = "circle"
        val box = drawn { k, p ->
            p.color = -1
            k.drawRoundRect(36f, 36f, 156f, 156f, 24f, 24f, p)
        }
        val d =
            android.graphics.drawable.AdaptiveIconDrawable(
                android.graphics.drawable.ColorDrawable(0),
                of(box),
            )
        Icons.shape(d).let {
            assertEquals("it fills the circle", -1, color(it, .5f, .06f))
            assertTrue(clear(it, .12f, .12f))
        }
    }

    @Test
    fun iconsThatArentBoxesStay() {
        val round = drawn { k, p ->
            p.color = 0xFF00AA00.toInt()
            k.drawCircle(96f, 96f, 90f, p)
        }
        assertSame(round, Icons.fit(round))
        val ring = drawn { k, p ->
            p.color = 0xFF00AA00.toInt()
            p.style = android.graphics.Paint.Style.STROKE
            p.strokeWidth = 12f
            k.drawRect(20f, 20f, 172f, 172f, p)
        }
        assertSame("an open frame isn't a box", ring, Icons.fit(ring))
        val arrow = drawn { k, p ->
            p.color = 0xFF00AA00.toInt()
            k.rotate(45f, 96f, 96f)
            k.drawRect(40f, 40f, 152f, 152f, p)
        }
        assertSame(arrow, Icons.fit(arrow))
    }

    @Test
    fun oneColorIcons() {
        Prefs.iconShape.value = "circle"
        Prefs.themed.value = true
        Prefs.themedRest.value = "all"
        Icons.recolor()
        Icons.shape(of(dotted(30f))).let {
            val back = color(it, .5f, .1f)
            val ink = color(it, .5f, .5f)
            assertNotEquals(back, ink)
            assertEquals("solid", 255, back ushr 24)
            assertTrue("the dot can be seen", Accent.contrast(back, ink) > 3)
            assertTrue(clear(it, .1f, .1f))
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            Prefs.themedRest.value = "own"
            assertEquals(0xFF3355FF.toInt(), color(Icons.shape(of(dotted(30f))), .5f, .5f))
        }
        Prefs.themed.value = false
        Icons.recolor()
    }

    /** All kinds of icons in all shapes, as one picture to look at. */
    @Test
    fun pictureOfAllIcons() {
        val pm = c.packageManager
        val real =
            Apps.launcher
                .getActivityList(null, Process.myUserHandle())
                .mapNotNull { it.getIcon(Icons.density()) }
                .take(14)
        val all =
            listOf(
                of(dotted(0f)),
                of(dotted(36f)),
                of(
                    drawn { k, p ->
                        p.color = 0xFF00AA00.toInt()
                        k.drawCircle(96f, 96f, 90f, p)
                    }
                ),
            ) + real
        val s = Icons.px
        val sheet =
            android.graphics.Bitmap.createBitmap(
                s * all.size,
                s * 8,
                android.graphics.Bitmap.Config.ARGB_8888,
            )
        val k = android.graphics.Canvas(sheet)
        k.drawColor(0xFF45617C.toInt())
        val shapes = Prefs.iconShape.options.map { it.first }
        for (themed in listOf(false, true)) {
            Prefs.themed.value = themed
            Prefs.themedRest.value = "all"
            Icons.recolor()
            (if (themed) shapes.take(2) else shapes).forEachIndexed { y, shape ->
                Prefs.iconShape.value = shape
                all.forEachIndexed { x, d ->
                    k.drawBitmap(
                        Icons.shape(d),
                        s * x.toFloat(),
                        s * (y + if (themed) shapes.size else 0).toFloat(),
                        null,
                    )
                }
            }
        }
        Prefs.themed.value = false
        Icons.recolor()
        c.openFileOutput("icons.png", 0).use {
            sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        assertNotNull(pm)
    }

    // Pages by time, and suggested tabs

    @Test
    fun hoursOfPages() {
        val sunday = 1
        val monday = 2
        val saturday = 7
        val work = PagesByTime.Rule(9 * 60, 17 * 60, setOf(sunday, monday))
        assertTrue(work.fits(sunday, 9 * 60))
        assertTrue(work.fits(monday, 16 * 60 + 59))
        assertFalse("until means before", work.fits(monday, 17 * 60))
        assertFalse("another day", work.fits(saturday, 12 * 60))
        val night = PagesByTime.Rule(22 * 60, 6 * 60, setOf(saturday))
        assertTrue(night.fits(saturday, 23 * 60))
        assertTrue("still Saturday's night", night.fits(sunday, 60))
        assertFalse("Friday's night isn't", night.fits(saturday, 60))
        assertFalse(night.fits(sunday, 23 * 60))
        assertTrue("a whole day", PagesByTime.Rule(60, 60).fits(3, 0))
    }

    @Test
    fun rulesStayWithTheirPages() {
        PagesByTime.set(1, PagesByTime.Rule(0, 1))
        PagesByTime.set(3, PagesByTime.Rule(1, 2, setOf(4)))
        PagesByTime.moved { if (it >= 1) it + 1 else it }
        assertEquals(setOf(2, 4), PagesByTime.rules().keys)
        assertEquals(PagesByTime.Rule(1, 2, setOf(4)), PagesByTime.rules()[4])
        PagesByTime.moved { if (it == 2) null else if (it > 2) it - 1 else it }
        assertEquals("one was removed", setOf(3), PagesByTime.rules().keys)
        assertEquals(setOf(3), PagesByTime.hidden(PagesByTime.rules(), 1, 600))
        Prefs.pages.value = 5
        Prefs.defaultPage.value = 3
        assertEquals(
            "the main page is always there",
            emptySet<Int>(),
            PagesByTime.hidden(PagesByTime.rules(), 1, 600),
        )
        PagesByTime.set(3, null)
        assertEquals("{}", Prefs.pageRules.value)
        Prefs.pageRules.value = "broken"
        assertEquals(emptyMap<Int, PagesByTime.Rule>(), PagesByTime.rules())
    }

    @Test
    fun newThingsDontLandOnHiddenPages() {
        Prefs.pages.value = 3
        PagesByTime.set(1, PagesByTime.Rule(0, 1))
        PagesByTime.hidden(PagesByTime.rules(), 1, 600)
        for (x in 0 until 5) for (y in 0 until 5) Store.save(
            Item(kind = Kind.APP, x = x * 2, y = y * 2)
        )
        val i = Item(kind = Kind.APP)
        Store.placeAnywhere(i)
        assertEquals(2, i.screen)
        Prefs.pageRules.reset()
        PagesByTime.hidden()
    }

    @Test
    fun appsGoInTheRightTab() {
        assertEquals(TabIdeas.Sort.CHAT, TabIdeas.sort("com.whatsapp"))
        assertEquals(TabIdeas.Sort.CHAT, TabIdeas.sort("org.telegram.messenger"))
        assertEquals(TabIdeas.Sort.TRAVEL, TabIdeas.sort("com.ubercab"))
        assertEquals("not the rides", TabIdeas.Sort.SHOPPING, TabIdeas.sort("com.ubercab.eats"))
        assertNull(TabIdeas.sort("com.whatsappy"))
    }

    @Test
    fun tabsAreSuggestedOnlyForEnoughApps() = withApps {
        Apps.set(
            listOf(
                app("com.whatsapp", "WhatsApp"),
                app("org.telegram.messenger", "Telegram"),
                app("com.discord", "Discord"),
                app("com.waze", "Waze"),
                app("a.odd", "Something"),
            )
        )
        val l = TabIdeas.all()
        assertEquals(listOf(TabIdeas.Sort.CHAT), l.map { it.first })
        assertEquals(3, l[0].second.size)
        Prefs.hidden.value = setOf(key("com.discord"))
        Apps.changed()
        assertEquals("a hidden app isn't counted", 0, TabIdeas.all().size)
        Prefs.hidden.value = emptySet()
        Apps.changed()
        Tab.save(listOf(Tab(words(R.string.chat), emptyList(), false)))
        assertEquals("there is one already", 0, TabIdeas.all().size)
    }

    @Test
    fun oldIconsAllGetTheShape() {
        Prefs.iconShape.value = "square"
        val round = drawn { k, p ->
            p.color = 0xFF00AA00.toInt()
            k.drawCircle(96f, 96f, 90f, p)
        }
        Icons.shape(of(round)).let {
            assertEquals("a circle grows into the shape", 0xFF00AA00.toInt(), color(it, .5f, .5f))
            val corner = color(it, .1f, .1f)
            assertEquals("in its own color", 255, corner ushr 24)
            assertTrue(corner shr 8 and 255 > 150)
        }
        val lens = drawn { k, p ->
            p.color = 0xFF3355FF.toInt()
            k.drawCircle(80f, 80f, 72f, p)
            p.strokeWidth = 24f
            k.drawLine(125f, 125f, 180f, 180f, p)
        }
        Icons.shape(of(lens)).let {
            assertEquals("a circle with a handle isn't one", -1, color(it, .1f, .1f))
        }
        // Several pieces: together they fill the place, and still there is no shape.
        val pieces = drawn { k, p ->
            p.color = 0xFFC9A24A.toInt()
            k.drawRect(40f, 4f, 152f, 110f, p)
            p.color = 0xFF442200.toInt()
            for (x in 0..5) k.drawRect(8f + x * 30, 130f, 28f + x * 30, 186f, p)
        }
        Icons.shape(of(pieces)).let {
            assertEquals("on a white one", -1, color(it, .07f, .5f))
            assertEquals(0xFFC9A24A.toInt(), color(it, .5f, .3f))
        }
        Prefs.iconReshape.value = false
        assertTrue("or as it came", clear(Icons.shape(of(pieces)), .05f, .5f))
    }

    @Test
    fun moonGrows() {
        fun area(lit: Float): Int {
            val all = android.graphics.Region(0, 0, 200, 200)
            val r =
                android.graphics.Region().apply {
                    setPath(Onboarding.moon(100f, 100f, 90f, lit), all)
                }
            return (0 until 200).sumOf { x -> (0 until 200).count { r.contains(x, it) } }
        }
        val l = listOf(.14f, .42f, .72f, 1f).map { area(it) }
        assertEquals("fuller every step", l.sorted(), l)
        assertEquals("full", (Math.PI * 90 * 90).toFloat(), l[3].toFloat(), 700f)
        assertEquals("a thin one", l[3] * .14f, l[0].toFloat(), l[3] * .05f)
    }
}
