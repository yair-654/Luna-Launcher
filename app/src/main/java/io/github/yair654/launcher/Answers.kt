package io.github.yair654.launcher

import android.content.Context
import com.ezylang.evalex.EvaluationException
import com.ezylang.evalex.Expression
import com.ezylang.evalex.config.ExpressionConfiguration
import com.ezylang.evalex.config.MapBasedFunctionDictionary
import com.ezylang.evalex.config.MapBasedOperatorDictionary
import com.ezylang.evalex.data.EvaluationValue
import com.ezylang.evalex.functions.FunctionIfc
import com.ezylang.evalex.functions.FunctionParameter
import com.ezylang.evalex.functions.basic.*
import com.ezylang.evalex.functions.trigonometric.*
import com.ezylang.evalex.operators.InfixOperator
import com.ezylang.evalex.operators.OperatorIfc
import com.ezylang.evalex.operators.arithmetic.*
import com.ezylang.evalex.parser.Token
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10

/** [asked] is how the question was understood, so a wrong guess is visible. */
class Answer(val asked: String, val result: String, val copy: String)

/**
 * Sums and unit conversions typed in the search. EvalEx does the math (decimal, so 0.1 + 0.2 is
 * 0.3) and the unit factors come from Unicode CLDR. This file handles the way people type them.
 */
object Answers {
    fun of(q: String): Answer? {
        val s = q.trim().removePrefix("=").trim()
        if (
            s.length !in 2..90 ||
                s.none { it.isDigit() } &&
                    !Regex("[a-zπ]", RegexOption.IGNORE_CASE).containsMatchIn(s) &&
                    !hebrew(s)
        )
            return null
        return try {
            convert(s) ?: math(s)
        } catch (_: Exception) {
            null
        } catch (_: StackOverflowError) {
            null
        }
    }

    private fun hebrew(s: String) = s.any { it in 'א'..'ת' }

    // Sums

    /** Refuses powers and factorials that would take minutes. */
    @InfixOperator(precedence = OperatorIfc.OPERATOR_PRECEDENCE_POWER, leftAssociative = false)
    class Power : InfixPowerOfOperator() {
        override fun evaluate(e: Expression, t: Token, vararg v: EvaluationValue): EvaluationValue {
            if (v.size == 2 && v.all { it.isNumberValue }) {
                val p = abs(v[1].numberValue.toDouble())
                if (
                    p > 100_000 ||
                        p * (abs(log10(abs(v[0].numberValue.toDouble()) + 1e-300)) + 1) > 4000
                )
                    throw EvaluationException(t, "too big")
            }
            return super.evaluate(e, t, *v)
        }
    }

    @FunctionParameter(name = "base")
    class Factorial : FactFunction() {
        override fun evaluate(e: Expression, t: Token, vararg v: EvaluationValue): EvaluationValue {
            val n = v[0].numberValue
            if (n.signum() < 0 || n > BigDecimal(1000) || n.stripTrailingZeros().scale() > 0)
                throw EvaluationException(t, "too big")
            return super.evaluate(e, t, *v)
        }
    }

    private val functions: Map<String, FunctionIfc> by lazy {
        mapOf(
            "SQRT" to SqrtFunction(),
            "ABS" to AbsFunction(),
            "ROUND" to RoundFunction(),
            "FLOOR" to FloorFunction(),
            "CEILING" to CeilingFunction(),
            "MIN" to MinFunction(),
            "MAX" to MaxFunction(),
            "SUM" to SumFunction(),
            "AVERAGE" to AverageFunction(),
            "FACT" to Factorial(),
            // As on a calculator: log is to the base of ten, ln the natural one, and angles are in
            // degrees.
            "LOG" to Log10Function(),
            "LN" to LogFunction(),
            "SIN" to SinFunction(),
            "COS" to CosFunction(),
            "TAN" to TanFunction(),
            "ASIN" to AsinFunction(),
            "ACOS" to AcosFunction(),
            "ATAN" to AtanFunction(),
        )
    }
    private val calls by lazy { Regex("(?i)\\b(?:${functions.keys.joinToString("|")})\\s*\\(") }
    private val rough = Regex("(?i)\\b(a?(sin|cos|tan)|log|ln)\\b")
    private val angles = Regex("(?i)\\ba?(sin|cos|tan)\\b")
    private val setup by lazy {
        fun <V> e(k: String, v: V): Map.Entry<String, V> =
            java.util.AbstractMap.SimpleImmutableEntry(k, v)
        ExpressionConfiguration.builder()
            .mathContext(MathContext(40, RoundingMode.HALF_EVEN))
            .arraysAllowed(false)
            .structuresAllowed(false)
            // -2^2 is -4, as in school books.
            .powerOfPrecedence(OperatorIfc.OPERATOR_PRECEDENCE_POWER_HIGHER)
            .functionDictionary(
                MapBasedFunctionDictionary.ofFunctions(
                    *functions.map { e(it.key, it.value) }.toTypedArray()
                )
            )
            .operatorDictionary(
                MapBasedOperatorDictionary.ofOperators(
                    e<OperatorIfc>("+", PrefixPlusOperator()),
                    e<OperatorIfc>("-", PrefixMinusOperator()),
                    e<OperatorIfc>("+", InfixPlusOperator()),
                    e<OperatorIfc>("-", InfixMinusOperator()),
                    e<OperatorIfc>("*", InfixMultiplicationOperator()),
                    e<OperatorIfc>("/", InfixDivisionOperator()),
                    e<OperatorIfc>("%", InfixModuloOperator()),
                    e<OperatorIfc>("^", Power()),
                )
            )
            .build()
    }

    /** Load it early, off the main thread. */
    fun warm(c: Context) {
        Thread {
                Units.load(c)
                of("1+1")
            }
            .start()
    }

    private val commaDecimals
        get() = DecimalFormatSymbols.getInstance().decimalSeparator == ','

    private fun plain(s: String): String {
        var t =
            s.replace('×', '*')
                .replace('·', '*')
                .replace('÷', '/')
                .replace('−', '-')
                .replace('–', '-')
                .replace("**", "^")
                .replace("²", "^2")
                .replace("³", "^3")
                .replace("π", "PI")
                .replace('[', '(')
                .replace(']', ')')
                .replace('\u00a0', ' ')
        // 1,250 is a thousand and more; 3,5 is three and a half. Between the numbers of a function
        // a comma stays what it is.
        if (!commaDecimals)
            while (true) {
                val u =
                    t.replace(Regex("(?<![\\d.])(\\d{1,3})((?:,\\d{3})+)(?!\\d)")) { m ->
                        m.groupValues[1] + m.groupValues[2].replace(",", "")
                    }
                if (u == t) break
                t = u
            }
        if (!Regex("(?i)(min|max|sum|average|round)\\s*\\(").containsMatchIn(t))
            t = t.replace(Regex("(?<=\\d),(?=\\d)"), ".")
        return t
    }

    /** The value of a sum, or null when it isn't one. */
    private fun work(s: String): BigDecimal? {
        var t = plain(s).trim().removeSuffix("=").trim()
        if (t.isEmpty() || !t.all { it.isLetterOrDigit() || it in " .,+-*/^%!()√" }) return null
        t =
            t.replace(Regex("(?i)(?<=[\\d)%])\\s*x\\s*(?=[\\d(.√-])"), "*")
                .replace(Regex("(?i)\\bmod\\b"), "%")
                .replace(Regex("\\^\\s*-\\s*(\\d+(?:\\.\\d+)?)"), "^(-$1)")
        t =
            t.replace(Regex("√\\s*(\\d+(?:\\.\\d+)?)"), "SQRT($1)")
                .replace("√", "SQRT")
                .replace(Regex("(?<![\\d.])(\\d+)\\s*!"), "FACT($1)")
        if ('!' in t) return null
        // Two numbers with just a space between them aren't a sum.
        if (Regex("[\\d.]\\s+[\\d.]").containsMatchIn(t)) return null
        // 20% of 150, and 80 + 15%, which adds 15% of the 80.
        t = t.replace(Regex("(?i)%\\s*of\\b"), "/100*")
        val n = "(\\d+(?:\\.\\d+)?|\\.\\d+)"
        while (true) {
            val m = Regex("^(.+?[\\d)])\\s*([+-])\\s*$n\\s*%(?=\\s*(?:[-+]|$))").find(t) ?: break
            val left = m.groupValues[1]
            if (left.count { it == '(' } != left.count { it == ')' }) break
            t =
                "(($left)*(1${m.groupValues[2]}${m.groupValues[3]}/100))" +
                    t.substring(m.range.last + 1)
        }
        t = t.replace(Regex("$n\\s*%(?!\\s*[\\d.(A-Za-z])"), "($1/100)")
        for (w in Regex("[A-Za-z]+").findAll(t)) if (
            w.value.uppercase(Locale.ROOT).let { it !in functions && it != "PI" && it != "E" }
        )
            return null
        val v = Expression(t, setup).evaluate()
        if (!v.isNumberValue) return null
        val r = v.numberValue
        if (angles.containsMatchIn(s)) {
            if (r.abs() < BigDecimal("1e-13")) return BigDecimal.ZERO
            if (r.abs() > BigDecimal("1e14")) return null
        }
        // Only about 15 digits are exact here, so round off the noise.
        return if (rough.containsMatchIn(s)) r.round(MathContext(14)) else r
    }

    private fun math(s: String): Answer? {
        // A number by itself, or a name with one in it, asks nothing.
        if (
            !Regex("[-+*/^%!√×÷·−–²³x]|(?i:\\bmod\\b)").containsMatchIn(s.drop(1)) &&
                '√' !in s &&
                !calls.containsMatchIn(s)
        )
            return null
        if (s.none { it.isDigit() } || Regex("\\d+(-\\d+){2,}").matches(s))
            return null // Nor does a phone number or a date.
        val v = work(s) ?: return null
        val (text, exact) = show(v, 12)
        return Answer(
            s.removeSuffix("=").trim().let {
                if (angles.containsMatchIn(s)) words(R.string.in_degrees, it) else it
            },
            (if (exact) "= " else "≈ ") + text,
            copyable(text),
        )
    }

    /** A number as it is read: grouped, without zeros at its end, and whether that is all of it. */
    fun show(v: BigDecimal, digits: Int): Pair<String, Boolean> {
        if (v.signum() == 0) return "0" to true
        val size = v.precision() - v.scale()
        val r =
            v.round(MathContext(maxOf(digits, minOf(size, 21)), RoundingMode.HALF_UP))
                .stripTrailingZeros()
        val exact = r.compareTo(v) == 0
        if (size > 21 || size < -6) {
            val u = r.unscaledValue().abs().toString()
            val e = u.length - 1 - r.scale()
            val sep = DecimalFormatSymbols.getInstance().decimalSeparator
            return ((if (r.signum() < 0) "-" else "") +
                u[0] +
                (if (u.length > 1) "$sep${u.drop(1).take(digits - 1)}" else "") +
                " × 10^$e") to exact
        }
        return DecimalFormat(
                "#,##0.################################",
                DecimalFormatSymbols.getInstance(),
            )
            .format(r) to exact
    }

    /** Without the marks between thousands, so it can be pasted into anything. */
    private fun copyable(s: String) =
        s.replace(DecimalFormatSymbols.getInstance().groupingSeparator.toString(), "")
            .replace(" × 10^", "e")

    // Conversions

    private class Part(val v: BigDecimal, val u: Units.U)

    private fun convert(q: String): Answer? {
        val s = q.trim().removeSuffix("=").removeSuffix("?").trim()
        // "5 in in cm": every place that could be the divide is tried.
        val cuts =
            Regex("(?i)\\s+(?:to|in|into|as)(?=\\s)|\\s*(?:->|→|=)\\s*|\\s+(?=[לב][-־]?\\S)")
                .findAll(s)
                .toList()
        for (m in cuts) {
            var right = s.substring(m.range.last + 1).trim()
            if (m.value.isBlank()) right = right.drop(1).trimStart('-', '־')
            val to = Units.find(right) ?: continue
            val from = parts(s.substring(0, m.range.first)) ?: continue
            if (from[0].u.kind == to.kind) return result(from, to, hebrew(s))
        }
        // No target unit: use the one people usually want.
        if (cuts.isNotEmpty() || s.none { it.isDigit() }) return null
        val from = parts(s) ?: return null
        if (from[0].u.id == "kelvin") return null // "4k" is a screen.
        return result(from, Units.byId(from[0].u.next) ?: return null, hebrew(s))
    }

    /**
     * "5 km", "2*3 km", "km" (one of them), or several that belong together: "5 ft 3 in", "1 h 30
     * min", 5'11.
     */
    private fun parts(t: String): List<Part>? {
        val s = t.trim()
        if (s.isEmpty()) return null
        Units.find(s)?.let {
            return listOf(Part(BigDecimal.ONE, it))
        }
        // The longest unit at the end, with a number or a sum before it.
        for (n in 1 until s.length) {
            if (s[n - 1].isLetter() && s[n].isLetter()) continue
            val u = Units.find(s.substring(n)) ?: continue
            val v = work(s.substring(0, n)) ?: continue
            return listOf(Part(v, u))
        }
        val out = ArrayList<Part>()
        var rest = s
        while (rest.isNotEmpty()) {
            val m =
                Regex("^(\\d+(?:[.,]\\d+)?)\\s*([^\\d\\s.,][^\\d,]*)?[\\s,]*").find(rest)
                    ?: return null
            val v = work(m.groupValues[1]) ?: return null
            val name = m.groupValues[2].trim().removeSuffix(" and").trim()
            val u =
                if (name.isEmpty())
                    (if (out.size == 1 && out[0].u.id == "foot") Units.byId("inch") else null)
                else Units.find(name)
            out += Part(v, u ?: return null)
            rest = rest.substring(m.range.last + 1)
        }
        if (
            out.size < 2 ||
                out.any { it.u.kind != out[0].u.kind || it.u.kind == "temperature" || it.u.flip }
        )
            return null
        // Each smaller than the one before, or it isn't one amount.
        return out.takeIf { l -> l.zipWithNext { a, b -> a.u.factor > b.u.factor }.all { it } }
    }

    private val mc = MathContext(40, RoundingMode.HALF_EVEN)

    private fun base(v: BigDecimal, u: Units.U) =
        v.multiply(u.top, mc).divide(u.low, mc).add(u.offset, mc)

    // km/l and l/100 km are inverses of each other.
    private fun off(b: BigDecimal, from: Units.U, to: Units.U) =
        ((if (from.flip != to.flip) BigDecimal.ONE.divide(b, mc) else b) - to.offset)
            .multiply(to.low, mc)
            .divide(to.top, mc)

    fun exact(v: BigDecimal, from: Units.U, to: Units.U): BigDecimal = off(base(v, from), from, to)

    /** Heights are shown in feet and inches too. */
    private fun inches(v: BigDecimal): String {
        val all = v.multiply(BigDecimal(120)).setScale(0, RoundingMode.HALF_UP).toLong()
        val i = all % 120
        return " (${all / 120}′ ${if (i % 10 == 0L) "${i / 10}" else "${i / 10}.${i % 10}"}″)"
    }

    private fun result(from: List<Part>, to: Units.U, he: Boolean): Answer? {
        // To what all units of a kind are counted in, and from there to the one asked for.
        val base = from.fold(BigDecimal.ZERO) { a, p -> a + base(p.v, p.u) }
        if (from[0].u.kind == "temperature" && base.signum() < 0) return null
        if (from[0].u.kind == "consumption" && base.signum() <= 0) return null
        val v = off(base, from[0].u, to)
        // Approximate units (a month in days) are never shown as exact.
        val warm = to.kind == "temperature"
        val r = if (warm) v.setScale(2, RoundingMode.HALF_UP) else v
        // All of a short result; of a long one, six digits and never less than hundredths.
        val (text, all) =
            show(
                r,
                if (r.stripTrailingZeros().precision() <= 9) 9
                else maxOf(6, r.precision() - r.scale() + 2),
            )
        val exact =
            all && r.compareTo(v.round(MathContext(30))) == 0 && from.all { it.u.rough == to.rough }
        val asked = from.joinToString(" ") { p -> show(p.v, 9).first + " " + p.u.name(p.v, he) }
        return Answer(
            asked,
            (if (exact) "= " else "≈ ") +
                text +
                " " +
                to.name(r, he) +
                (if (
                    to.id == "foot" &&
                        r > BigDecimal.ONE &&
                        r < BigDecimal(100) &&
                        r.stripTrailingZeros().scale() > 0
                )
                    inches(r)
                else ""),
            copyable(text),
        )
    }
}

/** The units the search knows, from a table made of Unicode's data by tools/units.py. */
object Units {
    class U(
        val id: String,
        val kind: String,
        val top: BigDecimal,
        val low: BigDecimal,
        val offset: BigDecimal,
        val rough: Boolean,
        val flip: Boolean,
        val next: String,
        private val names: List<String>,
    ) {
        val factor: BigDecimal = top.divide(low, MathContext(30))

        fun name(v: BigDecimal, he: Boolean): String {
            when (id) {
                "celsius" -> return "°C"
                "fahrenheit" -> return "°F"
                "kelvin" -> return "K"
            }
            val one = v.abs().compareTo(BigDecimal.ONE) == 0
            return names[(if (he && names[3].isNotEmpty()) 2 else 0) + if (one) 0 else 1]
        }
    }

    private var byId = HashMap<String, U>()
    private var exact = HashMap<String, U>()
    private var any = HashMap<String, U>()
    @Volatile private var ready = false
    val loaded
        get() = ready

    val all
        get() = byId.values.toList()

    fun load(c: Context) = read { c.assets.open("units.txt") }

    @Synchronized
    fun read(open: () -> java.io.InputStream) {
        if (ready) return
        val mc = MathContext(40)
        open().bufferedReader().useLines { l ->
            for (s in l) {
                val f = s.split('\t')
                if (s.startsWith("#") || f.size < 11) continue
                fun half(t: String, n: Int) = BigDecimal(t.split('/').getOrElse(n) { "1" })
                val u =
                    U(
                        f[0],
                        f[1],
                        half(f[2], 0),
                        half(f[2], 1),
                        half(f[3], 0).divide(half(f[3], 1), mc),
                        'r' in f[4],
                        'i' in f[4],
                        f[5],
                        f.subList(6, 10),
                    )
                byId[u.id] = u
                // "=" marks one where a capital matters: Mb is megabits and MB megabytes.
                for (n in f[10].split('\u001f')) if (n.startsWith("=")) exact[n.drop(1)] = u
                else any.putIfAbsent(plain(n), u)
            }
        }
        ready = true
    }

    private fun plain(s: String): String {
        var t =
            s.trim()
                .lowercase(Locale.ROOT)
                .replace('²', '2')
                .replace('³', '3')
                .replace("^2", "2")
                .replace("^3", "3")
                .replace('µ', 'μ')
                .replace(Regex("\\s+"), " ")
                .replace(Regex("\\s*/\\s*"), "/")
        // The marks in Hebrew short forms are typed in many ways, or not at all.
        if (t.any { it in 'א'..'ת' }) t = t.replace(Regex("[\"'׳״″′’”]"), "").replace('־', '-')
        return if (t.length > 1) t.removeSuffix(".") else t
    }

    fun find(s: String): U? {
        if (!ready) return null
        val t = s.trim()
        if (t.isEmpty() || t.length > 40) return null
        return exact[t]
            ?: any[plain(t)]
            ?: any["מעלות " + plain(t)]
            ?: any[
                plain(t)
                    .removePrefix("a ")
                    .removePrefix("an ")
                    .removePrefix("degrees ")
                    .removePrefix("ה")]
    }

    fun byId(id: String): U? = byId[id]
}
