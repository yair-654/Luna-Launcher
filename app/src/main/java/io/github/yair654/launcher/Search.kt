package io.github.yair654.launcher

import android.content.Context
import android.content.res.Configuration
import android.util.LruCache
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Finding apps by typing. An app is looked for under its name, the names the user gave it, its name
 * in Hebrew and in English, the names of its folders, and what it can do ("browser"). Spelling
 * mistakes, the wrong keyboard language and English names written in Hebrew letters are allowed
 * for.
 */
object Search {
    /** What [score] gives at least when the name itself, or one of its words, begins that way. */
    const val STARTS = 90
    const val WORD = 65
    /** And when it does so only with a spelling mistake. */
    const val GUESS = 25

    private val marks = Regex("\\p{Mn}+")
    private val ends = mapOf('ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ')
    private val split = Regex("[\\s\\-_.:/&+,|()]+")
    private val quotes = Regex("['\"’׳״`]")

    // A name is made plain and split once, not at every letter typed.
    private val plains = LruCache<String, String>(6000)

    /**
     * Lower case, without accents, vowel points and quotes, and with final letters as plain ones.
     */
    fun plain(s: String): String = plains.get(s) ?: simple(s).also { plains.put(s, it) }

    private fun simple(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKD)
            .replace(marks, "")
            .replace(quotes, "")
            .lowercase(Locale.ROOT)
            .map { ends[it] ?: it }
            .filterNot { Character.isIdentifierIgnorable(it) }
            .joinToString("")
            .trim()

    private val parts = LruCache<String, List<String>>(6000)

    private fun split(plain: String): List<String> =
        parts.get(plain)
            ?: plain.split(split).filter { it.isNotEmpty() }.also { parts.put(plain, it) }

    /** How well [query] fits [label], from 0 for not at all to 100 for the very same. */
    fun score(label: String, query: String): Int =
        maxOf(fit(label, query), if (alike(label, query)) 45 else 0).let {
            if (it == 0 && guess(label, query)) GUESS else it
        }

    fun guess(label: String, query: String): Boolean {
        val w = split(plain(label))
        val asked = split(plain(query))
        return asked.isNotEmpty() && asked.all { a -> w.any { near(it, a) } }
    }

    /** Whether it is an English name written in Hebrew letters, or the other way round. */
    private fun alike(label: String, query: String): Boolean {
        val q = plain(query)
        return q.length > 2 && sounds(plain(label), q)
    }

    /** As [score], letter by letter: without mistakes and without how it sounds. */
    fun fit(label: String, query: String): Int {
        val l = plain(label)
        val q = plain(query)
        if (q.isEmpty() || l.isEmpty()) return 0
        if (l == q) return 100
        if (l.startsWith(q)) return 90
        val w = split(l)
        val asked = split(q)
        if (asked.isEmpty()) return 0
        if (w.indices.any { w.drop(it).joinToString(" ").startsWith(asked.joinToString(" ")) })
            return 80
        if (asked.size > 1 && asked.all { a -> w.any { it.startsWith(a) } }) return 76
        val tight = asked.joinToString("")
        if (w.size > 1 && tight.length > 1 && w.joinToString("") { it.take(1) }.startsWith(tight))
            return 70
        if (w.size > 1 && tight.length > 2 && pieces(tight, w)) return 68
        if (w.joinToString("").startsWith(tight)) return 65
        if (q.length > 1 && l.contains(q)) return 50
        return 0
    }

    /** Whether every word of [query] begins one of the words of a longer [text]. */
    fun mentions(text: String, query: String): Boolean {
        val w = split(plain(text))
        val q = split(plain(query))
        // In Hebrew "the", "in" and "to" are written as part of the word.
        return q.isNotEmpty() &&
            q.all { a -> w.any { it.startsWith(a) || a.length > 2 && hebrew(a) && it.contains(a) } }
    }

    /** "gmaps" is the start of "google" and then of "maps". */
    private fun pieces(q: String, w: List<String>): Boolean {
        if (q.isEmpty()) return true
        for (n in w.indices) for (k in minOf(q.length, w[n].length) downTo 1) if (
            w[n].startsWith(q.take(k)) && pieces(q.drop(k), w.drop(n + 1))
        )
            return true
        return false
    }

    /** Whether [q] begins [word] with a mistake: one in a short word, two in a long one. */
    fun near(word: String, q: String): Boolean {
        if (word.startsWith(q)) return true
        val most = if (q.length < 4) 0 else if (q.length < 8) 1 else 2
        if (most == 0 || word.length < q.length - most) return false
        return (q.length - most..q.length + most).any { n ->
            n <= word.length && mistakes(word.take(n), q) <= most
        }
    }

    /** Damerau-Levenshtein distance. */
    private fun mistakes(a: String, b: String): Int {
        val d =
            Array(a.length + 1) { i ->
                IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 }
            }
        for (i in 1..a.length) for (j in 1..b.length) {
            val same = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + same)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1])
                d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    private fun hebrew(s: String) = s.any { it in 'א'..'ת' }

    private fun latin(s: String) = s.any { it in 'a'..'z' }

    /** A name written in the letters of the other language, compared by its consonants. */
    private fun sounds(l: String, q: String): Boolean {
        if (hebrew(l) == hebrew(q) || latin(l) == latin(q)) return false
        val a = consonants(q)
        if (a.length < 2) return false
        val name = consonants(l)
        return name == a ||
            a.length > 2 && name.startsWith(a) ||
            split(l).any { consonants(it) == a }
    }

    private fun consonants(s: String): String {
        val out = StringBuilder()
        split(s).forEach { w ->
            var n = 0
            var last = ' '
            while (n < w.length) {
                val two = w.drop(n).take(2)
                val c = w[n]
                val next = w.getOrNull(n + 1)
                val to =
                    when {
                        n == 0 && (c == 'w' || two == "וו" || c == 'ו') -> "w"
                        two == "ch" -> "k"
                        two == "sh" -> "s"
                        two == "ts" || two == "tz" || c == 'צ' -> "ts"
                        two == "ph" -> "p"
                        c == 'c' && next != null && next in "eiy" -> "s"
                        c == 'x' -> "ks"
                        c in "bvב" -> "b"
                        c in "gjג" -> "g"
                        c in "dד" -> "d"
                        c in "szזסש" -> "s"
                        c in "tטת" -> "t"
                        c in "ckqכקח" -> "k"
                        c in "lל" -> "l"
                        c in "mמ" -> "m"
                        c in "nנ" -> "n"
                        c in "pfפ" -> "p"
                        c in "rר" -> "r"
                        c.isDigit() -> c.toString()
                        else -> ""
                    }
                if (c != last || c.isDigit()) out.append(to)
                last = c
                n +=
                    if (to.isNotEmpty() && two in listOf("ch", "sh", "ts", "tz", "ph", "וו")) 2
                    else 1
            }
        }
        return out.toString()
    }

    // The same keys on a Hebrew and on an English keyboard.
    private const val LATIN = "qwertyuiopasdfghjkl;zxcvbnm,."
    private const val HEBREW = "/'קראטוןםפשדגכעיחלךףזסבהנמצתץ"

    /** [q] as it would be, had the keyboard been in the other language, or null. */
    fun otherKeyboard(q: String): String? {
        val s = q.lowercase(Locale.ROOT)
        val (from, to) =
            if (hebrew(s)) HEBREW to LATIN else if (latin(s)) LATIN to HEBREW else return null
        return s.map { c -> from.indexOf(c).let { if (it < 0) c else to[it] } }.joinToString("")
    }

    /**
     * The apps that fit, best first: by their name, then by their name in the other language, by
     * the folder they are in, and by what they can do. Guesses at a spelling mistake come only when
     * nothing else fits.
     */
    fun apps(query: String, from: List<AppInfo> = Apps.visible): List<AppInfo> {
        val q = plain(query)
        if (q.isEmpty()) return emptyList()
        val given = given()
        val folders = folders()
        val swapped = otherKeyboard(query)?.let { plain(it) }
        val found =
            from.mapNotNull { a ->
                val names = listOf(a.label, a.name) + given[a.key].orEmpty()
                val others = others[a.cn.packageName].orEmpty()
                val inside = folders[a.key].orEmpty()
                val here = names.maxOf { score(it, q) }
                val there = others.maxOfOrNull { score(it, q) } ?: 0
                val wrongKeys = swapped?.let { s -> (names + others).maxOf { score(it, s) } } ?: 0
                val folder =
                    maxOf(
                        inside.maxOfOrNull { score(it, q) } ?: 0,
                        swapped?.let { s -> inside.maxOfOrNull { score(it, s) } } ?: 0,
                    )
                val fit =
                    when {
                        here >= STARTS -> 600 + here
                        here >= WORD -> 500 + here
                        maxOf(there, wrongKeys) >= WORD -> 400 + maxOf(there, wrongKeys)
                        maxOf(here, there) > GUESS -> 400 + maxOf(here, there)
                        // A single letter would match whole folders.
                        folder == 100 || folder >= WORD && q.length > 1 -> 300 + folder
                        Abilities.has(a, q) || swapped != null && Abilities.has(a, swapped) -> 200
                        q.length > 2 && inPackage(a, q) -> 190
                        maxOf(here, there, wrongKeys, folder) > 0 ->
                            maxOf(here, there, wrongKeys, folder)
                        Abilities.nearly(a, q) -> GUESS - 5
                        else -> return@mapNotNull null
                    }
                a to fit
            }
        val sure = found.any { it.second > 100 }
        return found
            .filter { !sure || it.second > 100 }
            .sortedWith(
                compareByDescending<Pair<AppInfo, Int>> { it.second }
                    .thenByDescending { Apps.openCount(it.first.key) }
            )
            .map { it.first }
    }

    /** "org.fdroid.fdroid" is found by "fdroid", also when it calls itself something else. */
    private fun inPackage(a: AppInfo, q: String) =
        a.cn.packageName.lowercase(Locale.ROOT).split('.').drop(1).any { it.startsWith(q) }

    /** The names of the folders each app is in. A folder with a lock doesn't tell what it holds. */
    private fun folders(): Map<String, List<String>> {
        val names =
            Store.items
                .filter { it.isFolder && !it.locked && !it.title.isNullOrBlank() }
                .associate { it.id to it.title!! }
        return Store.items
            .filter { it.kind == Kind.APP && it.container in names }
            .groupBy({ Apps.of(it)?.key ?: it.appKey }, { names.getValue(it.container) })
    }

    /** Names given to apps on the home screen and in folders, by app. */
    private fun given(): Map<String, List<String>> =
        Store.items
            .filter { it.kind == Kind.APP && !it.title.isNullOrBlank() }
            .groupBy({ Apps.of(it)?.key ?: it.appKey }, { it.title!! })

    // Names in other languages

    private val others = ConcurrentHashMap<String, List<String>>()

    /**
     * Reads what apps are called in Hebrew, English and the phone's languages. Slow, so never on
     * the main thread.
     */
    fun learn(c: Context, apps: List<AppInfo>) {
        val phone = android.content.res.Resources.getSystem().configuration.locales
        val languages =
            (listOf(Locale.forLanguageTag("he"), Locale.ENGLISH) +
                    (0 until phone.size()).map { phone[it] })
                .distinctBy { it.language }
        for (a in apps) {
            val pkg = a.cn.packageName
            if (a.secret || others.containsKey(pkg)) continue
            others[pkg] =
                try {
                    val info = c.packageManager.getActivityInfo(a.cn, 0)
                    val id = info.labelRes.takeIf { it != 0 } ?: info.applicationInfo.labelRes
                    if (id == 0) emptyList()
                    else {
                        val its = c.createPackageContext(pkg, 0)
                        languages
                            .map { l ->
                                its.createConfigurationContext(
                                        Configuration().apply { setLocale(l) }
                                    )
                                    .getString(id)
                            }
                            .distinct()
                            .filter { it != a.name }
                    }
                } catch (_: Exception) {
                    emptyList()
                }
        }
    }

    fun forget(pkg: String) {
        others.remove(pkg)
    }

    fun forget() = others.clear()
}
