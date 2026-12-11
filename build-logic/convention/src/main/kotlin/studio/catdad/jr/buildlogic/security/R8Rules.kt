package studio.catdad.jr.buildlogic.security

/*
 * R8 / ProGuard rules (00-shared-platform §3.1, §9.3, §9.6; WP-C01-fix2).
 *
 * Release builds strip `Log.v/d/i` and `DiagLog` with `-assumenosideeffects`, which only works while R8 optimises,
 * and they must stay shrunk and obfuscated. A rule from any source R8 reads can undo that, or worse: an
 * `-assumenosideeffects` rule on `android.view.Window` makes R8 delete the FLAG_SECURE calls, an `-assumevalues` rule
 * can make a parental gate always open. So every rule file is parsed and judged against an allowlist of directives,
 * and assume rules against an allowlist of exact rules ([R8Policy]). What cannot be parsed fails.
 */

/** One token of a rule file and the line it starts on (1-based). */
internal class R8Token(val text: String, val line: Int)

/**
 * Splits rule text into words the way R8 reads it: `#` starts a comment (R8 stops a name at `#` too), whitespace
 * separates, and `{ } ; , ( ) !` are tokens of their own.
 */
internal object R8Tokenizer {

    private const val PUNCTUATION = "{};,()!"

    fun tokenize(text: String): List<R8Token> {
        val tokens = ArrayList<R8Token>()
        val word = StringBuilder()
        var wordLine = 1
        var line = 1
        var i = 0
        fun flush() {
            if (word.isEmpty()) return
            tokens += R8Token(word.toString(), wordLine)
            word.setLength(0)
        }
        while (i < text.length) {
            val c = text[i]
            when {
                c == '#' -> {
                    flush()
                    while (i < text.length && text[i] != '\n') i++
                    continue
                }
                c == '\n' -> {
                    flush()
                    line++
                }
                c.isWhitespace() -> flush()
                c in PUNCTUATION -> {
                    flush()
                    tokens += R8Token(c.toString(), line)
                }
                else -> {
                    if (word.isEmpty()) wordLine = line
                    word.append(c)
                }
            }
            i++
        }
        flush()
        return tokens
    }

    /**
     * Splits a word where a directive or an include is glued to it. R8 stops a class name at `-` and `@`, so
     * `-dontwarn a.**-dontoptimize` is two directives to R8 and must be two here, not one odd class name. A `-`
     * followed by a letter starts a new token; an `@` starts a token that runs to the end of the word (an
     * annotation, or the file name of an `@file` include).
     */
    fun splitGlued(word: String): List<String> {
        if (word.startsWith("@")) return listOf(word)
        val parts = ArrayList<String>()
        var start = 0
        for (k in 1 until word.length) {
            if (word[k] == '@') {
                parts += word.substring(start, k)
                parts += word.substring(k)
                return parts
            }
            if (word[k] == '-' && word.getOrNull(k + 1)?.isLetter() == true && k > start) {
                parts += word.substring(start, k)
                start = k
            }
        }
        parts += word.substring(start)
        return parts
    }
}

/** A class specification: `[@Annotation] [modifiers] class|interface|enum|@interface names [extends|implements X] [{ members }]`. */
internal class R8ClassSpec(
    /** `@a.B`, or `!@a.B` when negated. */
    val annotations: List<String>,
    /** `class`, `interface`, `enum` or `@interface`, with a `!` in front when negated. */
    val type: String,
    /** Class name patterns, with a `!` in front when negated. */
    val names: List<String>,
    val inheritanceAnnotation: String?,
    val inheritance: String?,
    /** One token list per member (without the `;`); null when the rule has no `{ }`. */
    val members: List<List<String>>?,
    /** The tokens before `{`, after the directive and its modifiers. */
    val headerTokens: List<String>,
)

/** One parsed rule: a directive and what follows it, up to the next directive. */
internal class R8Rule(
    /** `-keep`, `-dontwarn`, …; `@` for the `@file` form of `-include`. */
    val directive: String,
    val line: Int,
    /** Keep-rule modifiers: `allowshrinking`, `allowobfuscation`, … */
    val modifiers: List<String>,
    val spec: R8ClassSpec?,
    /** Arguments of a directive without a class specification. */
    val arguments: List<String>,
    /** The `-if` rule this rule is the consequent of. */
    val condition: R8Rule?,
) {
    /** The rule without its member block, as written in reports: `-keep,allowshrinking class a.B`. */
    val header: String
        get() = R8Text.pretty(
            buildList {
                add(directive)
                modifiers.forEach { add(","); add(it) }
                if (spec != null) addAll(spec.headerTokens) else addAll(arguments)
            },
        )

    /** The member block, as written in reports: `{ public static int v(...); }`. */
    val body: String?
        get() = spec?.members?.let { members -> "{ " + members.joinToString(" ") { R8Text.pretty(it) + ";" } + " }" }

    val text: String get() = listOfNotNull(header, body).joinToString(" ")
}

/** Text that could not be read as a rule; it fails the check. */
internal class R8ParseProblem(val line: Int, val message: String)

internal class R8Configuration(val rules: List<R8Rule>, val problems: List<R8ParseProblem>)

internal object R8Text {
    /** Joins tokens the way rules are usually written: `v(...)`, `-keep,allowshrinking`, `a.B,c.D`, `!public`. */
    fun pretty(tokens: List<String>): String = buildString {
        var previous: String? = null
        for (token in tokens) {
            val tight = previous == null || token in setOf("(", ")", ",", ";") || previous in setOf("(", ",", "!")
            if (!tight) append(' ')
            append(token)
            previous = token
        }
    }
}

/**
 * Parses R8 / ProGuard rules (R8's grammar, as far as the policy needs it: directives, class specifications, member
 * blocks, `-if` and its consequent, `@file`). Anything it cannot place is a [R8ParseProblem], never skipped silently.
 */
internal object R8Parser {

    val KEEP_FAMILY = setOf(
        "-keep", "-keepclassmembers", "-keepclasseswithmembers", "-keepnames", "-keepclassmembernames", "-keepclasseswithmembernames",
    )

    /** Directives whose argument is a class specification (the `-assume*` family as well, see [isAssume]). */
    private val CLASS_SPEC_DIRECTIVES = KEEP_FAMILY + setOf(
        "-if", "-whyareyoukeeping", "-checkdiscard", "-identifiernamestring", "-convertchecknotnull", "-alwaysinline",
        "-neverinline", "-keepcode", "-checkenumunboxed", "-noreturn",
    )

    /** Directives whose argument is a file name; R8 reads it up to the next whitespace. */
    private val FILE_DIRECTIVES = setOf(
        "-include", "-basedirectory", "-applymapping", "-injars", "-outjars", "-libraryjars", "-printmapping", "-printseeds",
        "-printusage", "-printconfiguration", "-obfuscationdictionary", "-classobfuscationdictionary",
        "-packageobfuscationdictionary", "-dump", "-printblastradius",
    )

    private val CLASS_TYPES = setOf("class", "interface", "enum", "@interface")
    private val CLASS_FLAGS = setOf("public", "final", "abstract", "synthetic", "annotation")

    fun isAssume(directive: String): Boolean = directive.startsWith("-assume")

    fun isOption(token: String): Boolean = token.length > 1 && token[0] == '-' && token[1].isLetter()

    private fun isRuleStart(token: String): Boolean = isOption(token) || token.startsWith("@")

    /** A class name pattern: letters, digits and `. $ _ * ? < > [ ] %` (a `!` before it is a token of its own). */
    private fun isName(token: String): Boolean =
        token.isNotEmpty() && token.all { it.isLetterOrDigit() || it in ".\$_*?<>[]%" }

    private class Cursor(val tokens: List<R8Token>) {
        var index = 0
        fun peek(offset: Int = 0): R8Token? = tokens.getOrNull(index + offset)
        fun next(): R8Token = tokens[index++]
        val atEnd: Boolean get() = index >= tokens.size
    }

    /**
     * Words split where something is glued to them ([R8Tokenizer.splitGlued]), except the file name after a file
     * directive. Quotes are refused: no rule of the graph needs them (only `''`, the empty package of
     * `-repackageclasses`, passes), and a quoted `#` would end a line for this parser but not for R8.
     */
    private fun tokens(text: String, problems: MutableList<R8ParseProblem>): List<R8Token> {
        val tokens = ArrayList<R8Token>()
        var fileName = false
        for (word in R8Tokenizer.tokenize(text)) {
            if (fileName) {
                tokens += word
                fileName = false
                continue
            }
            if (('"' in word.text || '\'' in word.text) && word.text != "''" && word.text != "\"\"") {
                problems += R8ParseProblem(word.line, "quoted text ${word.text} cannot be audited")
            }
            for (part in R8Tokenizer.splitGlued(word.text)) {
                tokens += R8Token(part, word.line)
                fileName = part.lowercase() in FILE_DIRECTIVES
            }
        }
        return tokens
    }

    fun parse(text: String): R8Configuration {
        val problems = ArrayList<R8ParseProblem>()
        val cursor = Cursor(tokens(text, problems))
        val rules = ArrayList<R8Rule>()
        var pendingIf: R8Rule? = null
        fun endIf(next: String?) {
            val condition = pendingIf ?: return
            if (next == null || next !in KEEP_FAMILY) problems += R8ParseProblem(condition.line, "-if is not followed by a -keep rule")
        }
        while (!cursor.atEnd) {
            val token = cursor.next()
            when {
                isOption(token.text) -> {
                    val rule = parseOption(token, cursor, problems, pendingIf)
                    endIf(rule.directive)
                    pendingIf = rule.takeIf { it.directive == "-if" }
                    rules += rule
                }
                token.text.startsWith("@") -> {
                    // At the start of a rule, R8 reads `@file` as `-include file`.
                    val file = token.text.removePrefix("@").ifEmpty {
                        cursor.peek()?.text?.takeUnless { isRuleStart(it) }?.also { cursor.next() } ?: ""
                    }
                    endIf("@")
                    pendingIf = null
                    rules += R8Rule("@", token.line, emptyList(), null, listOf(file), null)
                }
                else -> {
                    problems += R8ParseProblem(token.line, "unexpected \"${token.text}\" where a directive (-…) must start")
                    skipToNextRule(cursor, if (token.text == "{") 1 else 0)
                }
            }
        }
        endIf(null)
        return R8Configuration(rules, problems)
    }

    private fun skipToNextRule(cursor: Cursor, startDepth: Int) {
        var depth = startDepth
        while (!cursor.atEnd) {
            val text = cursor.peek()!!.text
            if (depth == 0 && isRuleStart(text)) return
            if (text == "{") depth++
            if (text == "}") depth = (depth - 1).coerceAtLeast(0)
            cursor.next()
        }
    }

    private fun parseOption(token: R8Token, cursor: Cursor, problems: MutableList<R8ParseProblem>, condition: R8Rule?): R8Rule {
        val name = "-" + token.text.drop(1).takeWhile { it.isLetter() }
        val glued = token.text.substring(name.length)
        if (name in CLASS_SPEC_DIRECTIVES || isAssume(name)) {
            if (glued.isNotEmpty()) problems += R8ParseProblem(token.line, "text glued to $name: \"$glued\"")
            val modifiers = ArrayList<String>()
            while (cursor.peek()?.text == ",") {
                cursor.next()
                val modifier = cursor.peek()?.text
                if (modifier == null || !modifier.all { it.isLetter() }) {
                    problems += R8ParseProblem(token.line, "$name: a modifier is missing after \",\"")
                    break
                }
                modifiers += cursor.next().text
            }
            val spec = parseClassSpec(name, token.line, cursor, problems)
            if (spec == null) skipToNextRule(cursor, 0)
            return R8Rule(name, token.line, modifiers, spec, emptyList(), condition.takeIf { name in KEEP_FAMILY })
        }
        val arguments = ArrayList<String>()
        if (glued.isNotEmpty()) arguments += glued
        var depth = 0
        while (!cursor.atEnd) {
            val text = cursor.peek()!!.text
            if (depth == 0 && isRuleStart(text)) break
            if (text == "{") depth++
            if (text == "}") depth--
            if (depth < 0) {
                problems += R8ParseProblem(cursor.peek()!!.line, "unexpected \"}\"")
                cursor.next()
                depth = 0
                continue
            }
            arguments += cursor.next().text
        }
        if (depth > 0) problems += R8ParseProblem(token.line, "$name: { without }")
        return R8Rule(name, token.line, emptyList(), null, arguments, null)
    }

    private fun parseClassSpec(directive: String, line: Int, cursor: Cursor, problems: MutableList<R8ParseProblem>): R8ClassSpec? {
        val start = cursor.index
        fun fail(message: String): R8ClassSpec? {
            problems += R8ParseProblem(cursor.peek()?.line ?: line, "$directive: $message")
            return null
        }
        val annotations = ArrayList<String>()
        var type: String? = null
        while (type == null) {
            val text = cursor.peek()?.text ?: return fail("the class specification is missing")
            val negated = text == "!"
            val word = if (negated) cursor.peek(1)?.text ?: return fail("nothing after \"!\"") else text
            val prefix = if (negated) "!" else ""
            when {
                word in CLASS_TYPES -> type = prefix + word
                word.startsWith("@") -> {
                    if (!isName(word.drop(1))) return fail("\"$word\" is not an annotation name")
                    annotations += prefix + word
                }
                word in CLASS_FLAGS -> Unit
                else -> return fail("expected class, interface, enum or @interface, found \"$word\"")
            }
            if (negated) cursor.next()
            cursor.next()
        }
        fun readName(): String? {
            val negated = cursor.peek()?.text == "!"
            val word = cursor.peek(if (negated) 1 else 0)?.text ?: return null
            if (!isName(word)) return null
            if (negated) cursor.next()
            cursor.next()
            return (if (negated) "!" else "") + word
        }
        val names = ArrayList<String>()
        names += readName() ?: return fail("expected a class name after $type, found \"${cursor.peek()?.text ?: "the end of the file"}\"")
        while (cursor.peek()?.text == ",") {
            cursor.next()
            names += readName() ?: return fail("expected a class name after \",\"")
        }
        var inheritanceAnnotation: String? = null
        var inheritance: String? = null
        if (cursor.peek()?.text == "extends" || cursor.peek()?.text == "implements") {
            cursor.next()
            val next = cursor.peek()?.text
            if (next != null && next.startsWith("@")) {
                if (!isName(next.drop(1))) return fail("\"$next\" is not an annotation name")
                inheritanceAnnotation = cursor.next().text
            }
            inheritance = readName() ?: return fail("expected a class name after extends / implements")
        }
        val headerTokens = cursor.tokens.subList(start, cursor.index).map { it.text }
        var members: List<List<String>>? = null
        if (cursor.peek()?.text == "{") {
            cursor.next()
            val list = ArrayList<List<String>>()
            var current = ArrayList<String>()
            while (true) {
                val token = cursor.peek() ?: return fail("{ without }")
                cursor.next()
                when {
                    token.text == "}" -> {
                        if (current.isNotEmpty()) return fail("member \"${R8Text.pretty(current)}\" does not end with ;")
                        break
                    }
                    token.text == ";" -> {
                        if (current.isNotEmpty()) list += current
                        current = ArrayList()
                    }
                    token.text == "{" -> return fail("{ inside a member block")
                    isOption(token.text) -> return fail("directive ${token.text} inside a member block")
                    token.text.startsWith("@") && !isName(token.text.drop(1)) -> return fail("\"${token.text}\" is not an annotation name")
                    else -> current += token.text
                }
            }
            members = list
        }
        return R8ClassSpec(annotations, type, names, inheritanceAnnotation, inheritance, members, headerTokens)
    }
}

/**
 * The code that no keep, `-if` or assume rule may name (WP-C01-fix2): the parental-control code, the design system's
 * internal guards and the `Secure*` window wrappers. A keep rule keeps them readable for tampering; an assume rule
 * removes their checks. None is needed today (their `@Serializable` classes are covered by kotlinx.serialization's own
 * annotation-bound rules, which name no class of ours).
 *
 * A pattern names protected code when it can match a protected class *and* a literal part of it (not a wildcard)
 * matches a letter of the protected name: `studio.**`, `**.parental.**` and `**.Secure*` do; generic patterns such as
 * `**.R$*`, `**$$serializer` or `*` do not (they match the same way in every package). Keep-everything rules are
 * judged separately ([R8Policy.keepsEverything]).
 */
internal object ProtectedCode {

    private const val ROOT = "studio.catdad.jr."

    private interface Automaton {
        val chars: Set<Char>
        val start: Int
        fun step(state: Int, c: Char): Int?
        fun accepting(state: Int): Boolean

        /** Whether reading [c] in [state] reads a letter or digit of the protected name itself. */
        fun distinctive(state: Int, c: Char): Boolean
    }

    /** Every class name that starts with [prefix]. */
    private class Prefix(private val prefix: String) : Automaton {
        override val chars: Set<Char> = prefix.toSet()
        override val start = 0
        override fun step(state: Int, c: Char): Int? = when {
            state == prefix.length -> state
            prefix[state] == c -> state + 1
            else -> null
        }
        override fun accepting(state: Int) = state == prefix.length
        override fun distinctive(state: Int, c: Char) = state < prefix.length && c.isLetterOrDigit()
    }

    /** Every class under [ROOT] with a name segment (after `.` or `$`) that starts with `Secure`. */
    private object SecureWrapper : Automaton {
        private const val WORD = "Secure"
        private val segmentStart = ROOT.length // states 0 until ROOT.length: reading ROOT
        private val accepted = segmentStart + WORD.length
        private val inSegment = accepted + 1
        override val chars: Set<Char> = (ROOT + WORD + "$").toSet()
        override val start = 0
        override fun step(state: Int, c: Char): Int? = when {
            state < segmentStart -> if (ROOT[state] == c) state + 1 else null
            state == accepted -> accepted
            c == '.' || c == '$' -> segmentStart
            state == inSegment -> inSegment
            WORD[state - segmentStart] == c -> state + 1
            else -> inSegment
        }
        override fun accepting(state: Int) = state == accepted
        override fun distinctive(state: Int, c: Char) = c.isLetterOrDigit() &&
            (state < segmentStart || (state in segmentStart until accepted && WORD[state - segmentStart] == c))
    }

    private val PROTECTED: List<Pair<String, Automaton>> = listOf(
        "the parental-control code (studio.catdad.jr.core.parental.**)" to Prefix("studio.catdad.jr.core.parental."),
        "the design system's internal guards (studio.catdad.jr.core.designsystem.internal.**)" to Prefix("studio.catdad.jr.core.designsystem.internal."),
        "the Secure* window wrappers (studio.catdad.jr.**.Secure*)" to SecureWrapper,
    )

    private sealed interface Glob
    private class Literal(val c: Char) : Glob
    private object One : Glob // ?: one character but .
    private object Segment : Glob // *: anything but .
    private object Anything : Glob // **, ***, <n>
    private object Never : Glob // %: a primitive type, never a class

    private fun compile(pattern: String): List<Glob> {
        var p = pattern.removePrefix("!").removePrefix("@")
        while (p.endsWith("[]")) p = p.removeSuffix("[]")
        val glob = ArrayList<Glob>()
        var i = 0
        while (i < p.length) {
            val c = p[i]
            val close = if (c == '<') p.indexOf('>', i) else -1
            when {
                c == '*' -> {
                    var n = 0
                    while (i < p.length && p[i] == '*') {
                        n++
                        i++
                    }
                    glob += if (n == 1) Segment else Anything
                    continue
                }
                c == '?' -> glob += One
                c == '%' -> glob += Never
                close > i + 1 && p.substring(i + 1, close).all { it.isDigit() } -> {
                    glob += Anything
                    i = close + 1
                    continue
                }
                else -> glob += Literal(c)
            }
            i++
        }
        return glob
    }

    private class State(val position: Int, val automaton: Int, val hit: Boolean)

    /**
     * Whether a class name in [automaton]'s language matches [glob] with at least one distinctive character matched
     * by a literal of the glob (a search of the product automaton).
     */
    private fun names(glob: List<Glob>, automaton: Automaton): Boolean {
        val other = '\u0001' // every character that neither side names
        val alphabet = automaton.chars + glob.filterIsInstance<Literal>().map { it.c } + '.' + '$' + other
        val seen = HashSet<Triple<Int, Int, Boolean>>()
        val queue = ArrayDeque<State>()
        fun add(position: Int, state: Int, hit: Boolean) {
            if (seen.add(Triple(position, state, hit))) queue += State(position, state, hit)
        }
        add(0, automaton.start, false)
        while (queue.isNotEmpty()) {
            val s = queue.removeFirst()
            if (s.position == glob.size) {
                if (s.hit && automaton.accepting(s.automaton)) return true
                continue
            }
            val element = glob[s.position]
            if (element === Segment || element === Anything) add(s.position + 1, s.automaton, s.hit)
            for (c in alphabet) {
                val next = automaton.step(s.automaton, c) ?: continue
                when {
                    element is Literal -> if (element.c == c) add(s.position + 1, next, s.hit || automaton.distinctive(s.automaton, c))
                    element === One -> if (c != '.') add(s.position + 1, next, s.hit)
                    element === Segment -> if (c != '.') add(s.position, next, s.hit)
                    element === Anything -> add(s.position, next, s.hit)
                }
            }
        }
        return false
    }

    /** What protected code the class-name pattern [pattern] names, or null. */
    fun targetedBy(pattern: String): String? {
        val glob = compile(pattern)
        if (glob.isEmpty()) return null
        return PROTECTED.firstOrNull { (_, automaton) -> names(glob, automaton) }?.first
    }
}

/** An assume rule that may stay: its header and the members it may list (any non-empty subset). */
internal class AllowedAssumeRule(val source: String, val reason: String) {
    private val rule: R8Rule = R8Parser.parse(source).let { parsed ->
        require(parsed.problems.isEmpty() && parsed.rules.size == 1) { "R8Policy: allowlist entry does not parse: $source" }
        parsed.rules.single()
    }
    val header: String = rule.header
    val members: Set<String> = rule.spec!!.members!!.map { R8Text.pretty(it) }.toSet()

    fun allows(candidate: R8Rule): Boolean {
        val candidateMembers = candidate.spec?.members ?: return false
        return candidate.header == header && candidateMembers.isNotEmpty() && candidateMembers.all { R8Text.pretty(it) in members }
    }
}

/** What R8 rules may say in a CatDad Jr build (docs/build/README.md, "R8 rules"). */
internal object R8Policy {

    const val SPEC = "00-shared-platform §3.1, §9.3, §9.6"

    /** Never allowed, with the reason that goes into the build failure. */
    val FORBIDDEN: Map<String, String> = linkedMapOf(
        "-dontoptimize" to "It switches R8 optimisation off, which silently disables the -assumenosideeffects rules that strip " +
            "Log.v/d/i and DiagLog from release builds.",
        "-dontshrink" to "It switches code shrinking off; release builds must be shrunk (00 §3.1).",
        "-dontobfuscate" to "It switches obfuscation off; release builds run full R8 (00 §3.1).",
        "-include" to "It pulls in a rule file from outside the audited inputs.",
        "@" to "An @file line is -include: it pulls in a rule file from outside the audited inputs.",
        "-basedirectory" to "It redirects where R8 looks for included rule files.",
        "-applymapping" to "It makes R8 reuse a name mapping from a file outside the build.",
        "-injars" to "It adds program code that no other check of the build sees.",
        "-outjars" to "It writes R8's output somewhere packaging and the package check do not look.",
        "-libraryjars" to "It changes the library classes R8 links against, outside the build's own classpath.",
    )

    /** The other directives a rule file may use. Anything else fails until a security review adds it here. */
    val ALLOWED: Set<String> = R8Parser.KEEP_FAMILY + setOf(
        "-if", "-assumenosideeffects", "-assumevalues", "-whyareyoukeeping", "-checkdiscard",
        "-dontwarn", "-dontnote", "-keepattributes", "-renamesourcefileattribute",
        "-allowaccessmodification", "-repackageclasses", "-flattenpackagehierarchy", "-dontusemixedcaseclassnames",
        "-useuniqueclassmembernames", "-dontskipnonpubliclibraryclasses", "-dontskipnonpubliclibraryclassmembers",
        "-dontpreverify", "-optimizationpasses", "-optimizations", "-verbose",
    )

    /**
     * Every assume rule that may stay (WP-C01-fix2). Ours: the Log v/d/i and DiagLog stripping of 00 §9.3. The others
     * are the AndroidX, Compose and kotlinx rules of the release graph (`:sample`, R8's configuration.txt): each only
     * touches the library's own debug, tooling or platform-detection code. A rule may list any non-empty subset of an
     * entry's members; a new rule, a new member or another class needs a security review and an entry here.
     */
    val ASSUME_ALLOWLIST: List<AllowedAssumeRule> = listOf(
        AllowedAssumeRule(
            "-assumenosideeffects class android.util.Log { public static int v(...); public static int d(...); public static int i(...); }",
            "00 §9.3: Log.v/d/i are stripped from release builds (Log.w/e stay)",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class studio.catdad.jr.core.diagnostics.DiagLog { public static void d(...); public static void i(...); " +
                "public static void w(...); public static void e(...); }",
            "00 §9.3, WP-C06: DiagLog calls are stripped from release builds (core/diagnostics/consumer-rules.pro)",
        ),
        AllowedAssumeRule(
            "-assumevalues class androidx.compose.animation.IsLookaheadAnimationVisualDebuggingEnabledKt { " +
                "boolean isLookaheadAnimationVisualDebuggingEnabledDefault return false; }",
            "Compose animation: the lookahead-animation debug overlay is off",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class * { static androidx.compose.animation.LookaheadAnimationVisualDebugConfig *(...) return null; }",
            "Compose animation: only static methods that return the debug overlay's own config type, which return null",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class androidx.compose.animation.LookaheadAnimationVisualDebugHelperKt { " +
                "public static void LookaheadAnimationVisualDebugging(...); }",
            "Compose animation: calls of the debug overlay helper are removed",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects public class androidx.compose.runtime.ComposerKt { " +
                "void sourceInformation(androidx.compose.runtime.Composer,java.lang.String); " +
                "void sourceInformationMarkerStart(androidx.compose.runtime.Composer,int,java.lang.String); " +
                "void sourceInformationMarkerEnd(androidx.compose.runtime.Composer); }",
            "Compose runtime: tooling source information (read by Layout Inspector only) is removed",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects public class androidx.compose.runtime.Composer { void <clinit>(); }",
            "Compose runtime: the static initialiser has no side effects, so an unused class can go",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects public class androidx.compose.runtime.ComposerImpl { void <clinit>(); }",
            "Compose runtime: the static initialiser has no side effects, so an unused class can go",
        ),
        AllowedAssumeRule(
            "-assumevalues class androidx.compose.runtime.tooling.ComposeStackTraceMode { private static boolean isMinified return true; }",
            "Compose runtime: tells Compose's stack-trace support that the app is minified",
        ),
        AllowedAssumeRule(
            "-assumevalues public class androidx.compose.runtime.ComposeRuntimeFlags { private static boolean isMinified return true; }",
            "Compose runtime: tells the runtime that the app is minified",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class androidx.datastore.core.SharedCounter\$Factory { private boolean isDalvik() return true; }",
            "DataStore: an Android app always runs on ART",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class kotlinx.coroutines.internal.MainDispatcherLoader { boolean FAST_SERVICE_LOADER_ENABLED return false; }",
            "kotlinx-coroutines-android: the main dispatcher is found without ServiceLoader",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class kotlinx.coroutines.internal.FastServiceLoaderKt { boolean ANDROID_DETECTED return true; }",
            "kotlinx-coroutines-android: the app runs on Android",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class kotlinx.coroutines.internal.MainDispatchersKt { boolean SUPPORT_MISSING return false; }",
            "kotlinx-coroutines-android: the Android main dispatcher is present",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class kotlinx.coroutines.DebugKt { boolean getASSERTIONS_ENABLED() return false; " +
                "boolean getDEBUG() return false; boolean getRECOVER_STACK_TRACES() return false; }",
            "kotlinx-coroutines: debug, assertion and stack-trace-recovery modes are off",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class androidx.startup.StartupLogger { public static <methods>; }",
            "AndroidX Startup: its log calls are removed",
        ),
        AllowedAssumeRule(
            "-assumenosideeffects class androidx.tracing.ThreadTrack { public void assertThreadIdWhenNotOptimized(...); }",
            "AndroidX Tracing: a thread assertion meant for unoptimised builds only",
        ),
    )

    fun allowedAssume(rule: R8Rule): AllowedAssumeRule? = ASSUME_ALLOWLIST.firstOrNull { it.allows(rule) }

    // --- keep rules that keep everything -------------------------------------------------------------------------

    /** Types every class has: an annotation or supertype constraint with them constrains nothing. */
    private val UNIVERSAL_TYPES = setOf("java.lang.Object", "kotlin.Metadata")

    private val CONSTRAINING_MEMBER_MODIFIERS = setOf(
        "native", "synchronized", "volatile", "transient", "abstract", "strictfp", "synthetic", "bridge", "varargs",
    )
    private val MEMBER_MODIFIERS = CONSTRAINING_MEMBER_MODIFIERS + setOf("public", "private", "protected", "static", "final")
    private val CONSTRAINING_TYPES = setOf("interface", "enum", "@interface")
    private val BACK_REFERENCE = Regex("<\\d+>")

    /** Only wildcards (and back references): `*`, `**`, `***`, `...`, `<1>`, `**$*`. */
    fun universal(pattern: String): Boolean {
        val p = pattern.replace(BACK_REFERENCE, "*")
        return p.isNotEmpty() && p.all { it in "*?.\$" }
    }

    /** Whether the class names match every class: a wildcard-only name, or only negated names. */
    private fun everyName(names: List<String>): Boolean {
        val positive = names.filterNot { it.startsWith("!") }
        return positive.isEmpty() || positive.any { universal(it) }
    }

    private fun constrains(pattern: String?, condition: R8Rule?): Boolean {
        if (pattern == null || pattern.startsWith("!")) return false
        val name = pattern.removePrefix("@")
        if (name in UNIVERSAL_TYPES) return false
        if (!universal(name)) return true
        // A back reference names what the -if rule matched: it constrains as much as that rule does.
        return BACK_REFERENCE.containsMatchIn(name) && condition != null && conditionConstrains(condition)
    }

    private fun conditionConstrains(condition: R8Rule): Boolean {
        val spec = condition.spec ?: return false
        return !everyName(spec.names) || classConstrained(spec, null) || spec.members.orEmpty().any { !memberUniversal(it, null) }
    }

    private fun classConstrained(spec: R8ClassSpec, condition: R8Rule?): Boolean =
        spec.type in CONSTRAINING_TYPES ||
            spec.annotations.any { constrains(it, condition) } || constrains(spec.inheritanceAnnotation, condition) ||
            constrains(spec.inheritance, condition) ||
            spec.names.any { !it.startsWith("!") && universal(it) && constrains(it, condition) }

    /** A member with no annotation, no narrowing modifier, a wildcard name and only wildcard types: `*`, `<methods>`, `*** *(...)`. */
    private fun memberUniversal(tokens: List<String>, condition: R8Rule?): Boolean {
        val rest = ArrayList<String>()
        var negated = false
        for (token in tokens.takeWhile { it != "return" }) {
            when {
                token == "!" -> {
                    negated = true
                    continue
                }
                token.startsWith("@") -> if (!negated && constrains(token, condition)) return false
                token in MEMBER_MODIFIERS -> if (!negated && token in CONSTRAINING_MEMBER_MODIFIERS) return false
                else -> rest += token
            }
            negated = false
        }
        if (rest == listOf("*") || rest == listOf("<methods>") || rest == listOf("<fields>")) return true
        val open = rest.indexOf("(")
        val signature = if (open >= 0) rest.subList(0, open) else rest
        val arguments = if (open >= 0) rest.subList(open + 1, rest.size).filter { it != "," && it != ")" } else emptyList()
        val name = signature.lastOrNull() ?: return false
        val type = signature.getOrNull(signature.size - 2)
        val wildcardName = name == "<init>" || name == "<clinit>" || name.all { it == '*' || it == '?' }
        val wildcardType = type == null || (universal(type) && !constrains(type, condition))
        val wildcardArguments = arguments.all { universal(it) && !constrains(it, condition) }
        return wildcardName && wildcardType && wildcardArguments
    }

    /** Whether a keep rule keeps every class, or every member of every class (WP-C01-fix2). */
    fun keepsEverything(rule: R8Rule): Boolean {
        if (rule.directive !in R8Parser.KEEP_FAMILY) return false
        val spec = rule.spec ?: return false
        if (!everyName(spec.names) || classConstrained(spec, rule.condition)) return false
        val members = spec.members
        return when (rule.directive) {
            "-keep", "-keepnames" -> true
            "-keepclassmembers", "-keepclassmembernames" -> members.orEmpty().any { memberUniversal(it, rule.condition) }
            else -> members.isNullOrEmpty() || members.all { memberUniversal(it, rule.condition) }
        }
    }

    /** The protected code a keep, `-if` or assume rule names: (pattern, what it is). */
    fun protectedTargets(rule: R8Rule): List<Pair<String, String>> {
        val spec = rule.spec ?: return emptyList()
        if (rule.directive !in R8Parser.KEEP_FAMILY && rule.directive != "-if" && !R8Parser.isAssume(rule.directive)) return emptyList()
        val candidates = ArrayList<String>()
        candidates += spec.names.filterNot { it.startsWith("!") }
        candidates += spec.annotations.filterNot { it.startsWith("!") }
        candidates += listOfNotNull(spec.inheritance, spec.inheritanceAnnotation)
        for (member in spec.members.orEmpty()) candidates += member.filter { it.startsWith("@") || ('.' in it && it != "...") }
        return candidates.distinct().mapNotNull { pattern -> ProtectedCode.targetedBy(pattern)?.let { pattern to it } }
    }
}

/** The result of auditing one rule text: violations and facts, the files it includes, and its rules. */
internal class R8Inspection(val result: AuditResult, val includes: List<String>, val rules: List<R8Rule>)

/**
 * Audits R8 / ProGuard rule text against [R8Policy]: every rule file of a variant, the consumer rules of every
 * library on its runtime classpath, the rules inside dependency archives, and R8's printed configuration.
 */
internal object R8RulesAuditor {

    fun audit(label: String, text: String): AuditResult = inspect(label, text).result

    /**
     * [describeLine] turns a line number into the place shown in messages (`line 3`, or `line 3 (<source>)` in R8's
     * printed configuration). With [listRules], every rule and its verdict is written to the report.
     */
    fun inspect(label: String, text: String, describeLine: (Int) -> String = { "line $it" }, listRules: Boolean = false): R8Inspection {
        val out = AuditCollector()
        val parsed = R8Parser.parse(text)
        val includes = ArrayList<String>()
        fun where(line: Int) = "$label ${describeLine(line)}"
        for (problem in parsed.problems) {
            out.violation(
                rule = "r8.unparseable",
                what = "${where(problem.line)}: ${problem.message}",
                why = "Text that this audit cannot read as a rule could still be read by R8, and hide a directive.",
                fix = "Write plain ProGuard rules: one directive per rule, no \"-\" or \"@\" glued to a name, no quotes, " +
                    "every { closed. A library that ships such text: update or replace it.",
                spec = R8Policy.SPEC,
            )
        }
        for (rule in parsed.rules) {
            val verdicts = ArrayList<String>()
            fun violation(id: String, what: String, why: String, fix: String) {
                verdicts += id
                out.violation(id, "${where(rule.line)}: $what", why, fix, R8Policy.SPEC)
            }
            val directive = rule.directive
            val forbidden = R8Policy.FORBIDDEN[directive.lowercase()]
            val allowedAssume = if (R8Parser.isAssume(directive)) R8Policy.allowedAssume(rule) else null
            when {
                forbidden != null -> {
                    if (directive.lowercase() == "-include" || directive == "@") includes += rule.arguments.firstOrNull().orEmpty()
                    violation(
                        "r8.forbidden-directive",
                        if (directive == "@") "@${rule.arguments.joinToString(" ")} (an include)" else rule.header,
                        forbidden,
                        "Remove the directive. Keep specific classes with -keep rules instead.",
                    )
                }
                R8Parser.isAssume(directive) -> if (allowedAssume != null) {
                    verdicts += "allowlisted: ${allowedAssume.reason}"
                } else {
                    violation(
                        "r8.assume-not-allowed",
                        rule.text,
                        "-assumenosideeffects and -assumevalues make R8 delete calls or replace what they return: a rule " +
                            "like this can remove FLAG_SECURE (Window.setFlags), a PIN check or a gate. Only the Log v/d/i and " +
                            "DiagLog stripping (00 §9.3) and the reviewed AndroidX / Compose / kotlinx rules in " +
                            "R8Policy.ASSUME_ALLOWLIST may stay.",
                        "Remove the rule; if a dependency ships it, update or replace the dependency. A new library rule " +
                            "needs a security review and an entry in R8Policy.ASSUME_ALLOWLIST (docs/build/README.md).",
                    )
                }
                directive !in R8Policy.ALLOWED -> violation(
                    "r8.forbidden-directive",
                    "${rule.header} (not on the R8 directive allowlist)",
                    "Only reviewed directives may reach R8 (docs/build/README.md, \"R8 rules\"); an unknown one could switch " +
                        "optimisation, shrinking or obfuscation off, add code, or write files.",
                    "Remove the directive. If a library needs it, it needs a security review and an entry in R8Policy.ALLOWED.",
                )
            }
            if (R8Policy.keepsEverything(rule)) {
                violation(
                    "r8.keep-everything",
                    "${rule.text}: keeps every class (or every member of every class)",
                    "R8 can no longer shrink or obfuscate the app, the parental-control code included (00 §3.1).",
                    "Keep the specific classes that need it, or bind the rule to an annotation (@Keep) or a supertype.",
                )
            }
            if (allowedAssume == null) {
                for ((pattern, what) in R8Policy.protectedTargets(rule)) {
                    violation(
                        "r8.protected-target",
                        "${rule.header}: \"$pattern\" names $what",
                        "Keep rules on this code keep it readable for tampering; assume rules remove its checks. It needs " +
                            "no rule today.",
                        "Remove the rule. A real need must be reviewed and listed in R8Policy (docs/build/README.md).",
                    )
                }
            }
            if (listRules) {
                val members = rule.spec?.members?.size?.let { " { $it member(s) }" }.orEmpty()
                out.fact("  ${describeLine(rule.line)}: ${rule.header}$members  [${verdicts.ifEmpty { listOf("allowed") }.joinToString("; ")}]")
            }
        }
        return R8Inspection(out.result(), includes, parsed.rules)
    }

    private val SECTION_START = Regex("^# The proguard configuration file for the following section is (.*)$")
    private const val SECTION_END = "# End of content from "

    /**
     * Audits R8's printed configuration (`build/outputs/mapping/<variant>/configuration.txt`): the text of every rule
     * source R8 used, each between two comment lines that name it. The names only label the messages: a rule file
     * can write such comments itself, so no verdict depends on them.
     */
    fun auditPrintedConfiguration(label: String, text: String): R8Inspection {
        val sections = HashMap<Int, String>()
        var current = "outside any section"
        text.lineSequence().forEachIndexed { index, line ->
            val start = SECTION_START.find(line)
            if (start != null) current = start.groupValues[1].substringBefore(" (extracted file:").trim()
            sections[index + 1] = current
            if (line.startsWith(SECTION_END)) current = "outside any section"
        }
        return inspect(label, text, describeLine = { line -> "line $line (${sections[line] ?: "?"})" }, listRules = true)
    }
}
