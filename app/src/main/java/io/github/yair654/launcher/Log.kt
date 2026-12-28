package io.github.yair654.launcher

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.io.FileNotFoundException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.system.exitProcess
import org.json.JSONException

/**
 * A log of what went wrong, for bug reports. It is a file on the phone, and it leaves it only when
 * the user shares it. App names, typed text and hidden apps are kept out of it.
 */
object Log {
    private const val MOST = 100_000
    private const val FRAMES = 25
    private const val REPEATS = 3

    private lateinit var file: File
    private val writer = Executors.newSingleThreadExecutor()
    private val seen = HashMap<String, Int>()
    private val on
        get() = Prefs.log.value

    /** Called after [Prefs] is ready and before everything else, so a crash at the start counts. */
    fun init(c: Context) {
        file = File(c.noBackupFilesDir, "log.txt")
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                if (on) write("CRASH on ${t.name}\n${trace(e)}")
            } catch (_: Throwable) {}
            before?.uncaughtException(t, e) ?: exitProcess(10)
        }
        note("Started")
        if (on && Build.VERSION.SDK_INT >= 30) writer.execute { exits(c) }
    }

    fun note(text: String) {
        if (on) writer.execute { write(text) }
    }

    /** An error that was handled. The same one isn't written more than a few times. */
    fun error(doing: String, e: Throwable) {
        if (!on) return
        val n =
            synchronized(seen) {
                seen.merge("$doing ${e.javaClass} ${e.stackTrace.firstOrNull()}", 1, Int::plus)!!
            }
        if (n <= REPEATS) note("Error while $doing\n${trace(e)}")
    }

    fun clear() = writer.execute { synchronized(this) { file.delete() } }

    /** The whole report, starting with what one has to ask about in every bug report. */
    fun read(c: Context): String {
        writer.submit {}.get()
        return about(c) + "\n\n" + if (file.exists()) file.readText() else ""
    }

    @Synchronized
    private fun write(text: String) {
        try {
            if (file.length() > MOST) {
                val kept = file.readText().takeLast(MOST / 2)
                file.writeText(kept.substring(kept.indexOf('\n') + 1))
            }
            file.appendText("${time(System.currentTimeMillis())}  $text\n")
        } catch (_: java.io.IOException) {}
    }

    private fun time(at: Long) =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(at))

    private fun about(c: Context): String {
        val d = c.resources.displayMetrics
        val conf = c.resources.configuration
        val app = c.packageManager.getPackageInfo(c.packageName, 0)
        val items = Store.items.groupingBy { it.kind }.eachCount()
        // Settings that hold text are left out, since they can name apps.
        val changed =
            Prefs.all.values
                .filter { it is BoolPref || it is IntPref || it is ChoicePref || it is ColorPref }
                .filter {
                    !it.key.startsWith("hidden") &&
                        !it.key.startsWith("private") &&
                        it != Prefs.firstRun
                }
                .filter { it.value != it.def }
                .joinToString { "${it.key}=${it.value}" }
        return """
            Luna ${app.versionName} (${app.longVersionCode})
            Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.DISPLAY}
            ${Build.MANUFACTURER} ${Build.MODEL}
            Screen ${d.widthPixels}x${d.heightPixels}, ${d.densityDpi} dpi, text ${conf.fontScale}
            Language ${conf.locales[0].language}
            Home screen: ${Kind.entries.joinToString { "${it.name.lowercase()} ${items[it] ?: 0}" }}
            Changed settings: ${changed.ifEmpty { "none" }}
        """
            .trimIndent()
    }

    fun trace(e: Throwable): String {
        val causes = generateSequence(e) { it.cause }.take(4)
        return causes.joinToString("\n  caused by ") { x ->
            val lines = x.stackTrace.take(FRAMES).joinToString("") { "\n    at $it" }
            x.javaClass.name + message(x) + lines
        }
    }

    // What these two say is a piece of the file they were reading, or its name.
    private fun message(e: Throwable) =
        if (e is JSONException || e is FileNotFoundException) ""
        else e.message?.let { ": " + plain(it).take(300) }.orEmpty()

    private val address = Regex("""\b[a-z][a-z+.-]*:/*[^\s/][^\s}]*""", RegexOption.IGNORE_CASE)
    private val path = Regex("""(?<![\w.])/[\w.-]+/\S*""")
    private val quoted = Regex(""""[^"]*"""")
    private val dotted = Regex("""\b[a-zA-Z_][\w-]*(\.[\w$-]+)+(/[\w.$]+)?""")
    private val ours =
        listOf(
            "android.",
            "androidx.",
            "com.android.internal.",
            "com.ezylang.",
            "dalvik.",
            "io.github.yair654.launcher",
            "java.",
            "javax.",
            "kotlin.",
            "libcore.",
            "org.json.",
        )

    /** An error's own words, without the apps, files and texts they may mention. */
    fun plain(s: String) =
        s.replace(quoted, "[text]").replace(address, "[address]").replace(path, "[file]").replace(
            dotted
        ) { m ->
            if (ours.any { m.value.startsWith(it) } && '/' !in m.value) m.value else "[app]"
        }

    /** Android remembers why it closed an app, also when that left the app no time to write it. */
    @androidx.annotation.RequiresApi(30)
    private fun exits(c: Context) {
        val last = Prefs.sp.getLong(LAST_EXIT, 0)
        val all =
            try {
                c.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(null, 0, 10)
                    .filter { it.timestamp > last }
            } catch (_: Exception) {
                return
            }
        for (x in all.sortedBy { it.timestamp }) {
            val why =
                when (x.reason) {
                    ApplicationExitInfo.REASON_ANR -> "it stopped responding"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "a crash in Android's own code"
                    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "it couldn't start"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "it used too much"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone needed the memory"
                    else -> continue
                }
            write("Closed by Android at ${time(x.timestamp)}: $why${stuck(x)}")
        }
        all.maxOfOrNull { it.timestamp }?.let { Prefs.sp.edit().putLong(LAST_EXIT, it).apply() }
    }

    /** Where the main thread was when it stopped responding. */
    @androidx.annotation.RequiresApi(30)
    private fun stuck(x: ApplicationExitInfo): String {
        if (x.reason != ApplicationExitInfo.REASON_ANR || x.pid == Process.myPid()) return ""
        val s = x.traceInputStream ?: return ""
        return s.bufferedReader().useLines { l ->
            l.dropWhile { !it.startsWith("\"main\"") }
                .drop(1)
                .takeWhile { it.isNotBlank() }
                .map { it.trim() }
                .filter { it.startsWith("at ") }
                .take(FRAMES)
                .joinToString("") { "\n    $it" }
        }
    }

    private const val LAST_EXIT = "last_exit"
}
