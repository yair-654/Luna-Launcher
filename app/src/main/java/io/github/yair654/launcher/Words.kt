package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

/** Strings in the language chosen in the settings. */
@SuppressLint("StaticFieldLeak")
object Words {
    private lateinit var app: Context
    private var made = ""
    private var own: Resources? = null

    fun init(c: Context) {
        app = c
    }

    val res: Resources
        get() {
            val l = Prefs.language.value
            if (l == "phone") return app.resources
            if (l != made) {
                own = wrap(app).resources
                made = l
            }
            return own!!
        }

    /**
     * While this is set, it learns which text is which, so what is on a page can also be known by
     * its words in the other languages.
     */
    var heard: HashMap<String, Int>? = null

    private val others by lazy {
        listOf("en", "he").map { l ->
            app.createConfigurationContext(
                    Configuration().apply { setLocale(Locale.forLanguageTag(l)) }
                )
                .resources
        }
    }

    /** A text in English and in Hebrew. */
    fun everywhere(id: Int) = others.map { it.getString(id) }

    /** The same context, speaking the chosen language and laid out in its direction. */
    fun wrap(c: Context): Context {
        val l = Prefs.language.value
        if (l == "phone") return c
        return c.createConfigurationContext(
            Configuration().apply {
                // Only this is set, so everything else stays as the phone has it.
                fontScale = 0f
                setLocale(Locale.forLanguageTag(l))
            }
        )
    }

    /** For the parts that are laid out for reading. The home screen itself is never mirrored. */
    val direction
        get() = res.configuration.layoutDirection

    val locale: Locale
        get() = res.configuration.locales[0]
}

fun words(id: Int, vararg with: Any): String =
    if (with.isEmpty()) Words.res.getString(id).also { Words.heard?.put(it, id) }
    else Words.res.getString(id, *with)

/** "1 app", "3 apps". */
fun counted(id: Int, n: Int): String = Words.res.getQuantityString(id, n, n)
