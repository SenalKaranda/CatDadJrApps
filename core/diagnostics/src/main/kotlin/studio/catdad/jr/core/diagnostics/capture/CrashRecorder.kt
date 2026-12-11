package studio.catdad.jr.core.diagnostics.capture

/**
 * The limits and the name rules of a crash record (00 §9.3: class names and stack frames only), shared by the writer
 * ([CrashRecorder]) and the reader's validation (`log/LogFormat.kt`).
 */
internal object CrashFormat {
    /** Bytes of one crash record, at most (the recorder's buffer). */
    const val RECORD_CAPACITY: Int = 12 * 1024

    /** Exceptions of one chain (the thrown one, its causes and suppressed ones), at most. */
    const val MAX_THROWABLES: Int = 8

    /** Frames of one exception, at most (the rest are counted, not recorded). */
    const val MAX_FRAMES: Int = 40

    /** Levels of suppressed exceptions, at most (causes stay on their exception's level). */
    const val MAX_DEPTH: Int = 4

    /** Suppressed exceptions recorded per exception, at most. */
    const val MAX_SUPPRESSED: Int = 4

    const val MAX_CLASS_NAME: Int = 256
    const val MAX_METHOD_NAME: Int = 128
    const val MAX_FILE_NAME: Int = 64

    /** What is recorded instead of a name that is not allowed. */
    const val HIDDEN: String = "?"

    /** Relations in a record: the thrown exception, a cause, a suppressed exception. */
    const val THROWN: String = "t"
    const val CAUSE: String = "c"
    const val SUPPRESSED: String = "s"

    /**
     * This app's code: its frames keep method, file and line. All CatDad Jr modules live under this package. Classes
     * without a package are R8-renamed code (release builds repackage into the default package), the app's or a
     * library's: they are kept too, since only the app's mapping file can read them.
     */
    val APP_PREFIXES: Array<String> = arrayOf("studio.catdad.jr.")

    /**
     * The platform's and the libraries' code: their frames keep the class name only. A class name outside these and
     * [APP_PREFIXES] (no app's code but this one runs in the process; a forged frame could name anything) is recorded
     * as [HIDDEN].
     */
    val LIBRARY_PREFIXES: Array<String> = arrayOf(
        "android.",
        "androidx.",
        "com.android.",
        "dalvik.",
        "java.",
        "javax.",
        "jdk.",
        "kotlin.",
        "kotlinx.",
        "libcore.",
        "org.apache.harmony.",
        "org.json.",
        "org.w3c.",
        "org.xml.",
        "org.xmlpull.",
        "sun.",
        "_COROUTINE.", // kotlinx.coroutines' stack-trace recovery frames
    )

    /** [classKind]: a name that is not kept (recorded as [HIDDEN]). */
    const val KIND_HIDDEN: Int = 0

    /** [classKind]: the platform's or a library's class; its frames keep the class name only. */
    const val KIND_LIBRARY: Int = 1

    /** [classKind]: this app's or R8-renamed code; its frames keep method, file and line. */
    const val KIND_APP: Int = 2

    /** Character sets of [isAllowed]. */
    const val NAME_CLASS: Int = 0
    const val NAME_METHOD: Int = 1
    const val NAME_FILE: Int = 2

    /**
     * Which rule applies to a class name: [KIND_APP], [KIND_LIBRARY] or [KIND_HIDDEN]. The recorder applies it when it
     * writes a record and the log's reader (`log/LogFormat.kt`) again to every line it reads, so an edited file cannot
     * bring in a name the recorder would have hidden. Allocates nothing (the crash handler calls it).
     */
    fun classKind(name: String): Int = when {
        !isAllowed(name, NAME_CLASS, MAX_CLASS_NAME) -> KIND_HIDDEN
        startsWithAny(name, APP_PREFIXES) -> KIND_APP
        name.indexOf('.') < 0 -> KIND_APP // R8-renamed (repackaged) code
        startsWithAny(name, LIBRARY_PREFIXES) -> KIND_LIBRARY
        else -> KIND_HIDDEN
    }

    /** True if [name] is 1 to [max] characters, each allowed in a name of [kind] ([NAME_CLASS], [NAME_METHOD], [NAME_FILE]). */
    fun isAllowed(name: String, kind: Int, max: Int): Boolean {
        val length = name.length
        if (length == 0 || length > max) return false
        for (i in 0 until length) if (!isAllowed(name[i], kind)) return false
        return true
    }

    private fun isAllowed(c: Char, kind: Int): Boolean = when {
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '$' || c == '-' -> true
        c == '.' -> kind != NAME_METHOD
        c == '<' || c == '>' -> kind == NAME_METHOD
        else -> false
    }

    private fun startsWithAny(name: String, prefixes: Array<String>): Boolean {
        for (prefix in prefixes) if (name.startsWith(prefix)) return true
        return false
    }
}

/**
 * Writes one uncaught exception as a crash record (one JSON line, `log/LogFormat.kt`) into a buffer allocated once, for
 * the crash handler: no message, no `toString()`, no localized message, no field of the exception, no thread name.
 * Only the class name of each exception of the cause / suppressed chain and its stack frames, under the name rules of
 * [CrashFormat]:
 *
 * - a class name is kept if it is made of `A-Z a-z 0-9 _ $ . -` (at most 256), and it is this app's or R8-renamed code
 *   or in a library namespace; anything else is `?`;
 * - an app frame is `class.method(File.kt:line)` with method names of `A-Z a-z 0-9 _ $ < > -` and file names of
 *   `A-Z a-z 0-9 _ $ . -` (else `?`); a library frame is its class name only;
 * - at most [CrashFormat.MAX_THROWABLES] exceptions, [CrashFormat.MAX_FRAMES] frames each (frames shared with the
 *   enclosing exception are counted, not repeated), [CrashFormat.MAX_DEPTH] levels of suppressed exceptions and
 *   [CrashFormat.RECORD_CAPACITY] bytes; a cycle in the chain stops the walk. What is left out is counted or flagged.
 *
 * No coroutines and no allocation beyond the platform's own copies (`getStackTrace()`, `getSuppressed()`): the work
 * stack, the buffer and the digit scratch are allocated once. Not thread-safe: the handler calls it under its lock. The
 * JSON needs no escaping: every byte written is one of the allowed characters or the format's own punctuation.
 */
internal class CrashRecorder(capacity: Int = CrashFormat.RECORD_CAPACITY) {

    init {
        require(capacity >= MIN_CAPACITY) { "capacity too small" }
    }

    private val buffer = ByteArray(capacity)
    private var size = 0
    private var limit = 0
    private var overflow = false
    private val digits = ByteArray(20)

    private val stack = arrayOfNulls<Throwable>(STACK_SIZE)
    private val stackRelation = IntArray(STACK_SIZE)
    private val stackDepth = IntArray(STACK_SIZE)
    private val stackEnclosing = arrayOfNulls<Array<out StackTraceElement?>>(STACK_SIZE)
    private val recorded = arrayOfNulls<Throwable>(CrashFormat.MAX_THROWABLES)

    /** The buffer: the record is its first [encode] bytes. */
    fun bytes(): ByteArray = buffer

    /** Encodes [root] as one crash record line, time [wallMillis] and id [id]; returns its length in [bytes]. */
    fun encode(root: Throwable, wallMillis: Long, id: Long): Int {
        try {
            return encodeChain(root, if (wallMillis < 0) 0 else wallMillis, id)
        } finally {
            // No reference to the exceptions survives the call.
            stack.fill(null)
            stackEnclosing.fill(null)
            recorded.fill(null)
        }
    }

    private fun encodeChain(root: Throwable, wallMillis: Long, id: Long): Int {
        size = 0
        overflow = false
        limit = buffer.size - RESERVE
        var truncated = false
        var full = false
        putAscii("{\"k\":\"c\",\"t\":")
        putLong(wallMillis)
        putAscii(",\"id\":\"")
        putHex(id)
        putAscii("\",\"x\":[")

        var count = 0
        var top = 0
        stack[0] = root
        stackRelation[0] = REL_THROWN
        stackDepth[0] = 0
        stackEnclosing[0] = null
        top++
        while (top > 0) {
            top--
            val throwable = stack[top]
            val relation = stackRelation[top]
            val depth = stackDepth[top]
            val enclosing = stackEnclosing[top]
            stack[top] = null
            stackEnclosing[top] = null
            if (throwable == null) continue
            if (wasRecorded(throwable, count)) {
                truncated = true // a cycle in the chain
                continue
            }
            if (count == CrashFormat.MAX_THROWABLES) {
                truncated = true
                break
            }
            val trace = traceOf(throwable)

            val start = size
            if (count > 0) put(','.code)
            putAscii("{\"c\":\"")
            putClassName(throwable.javaClass.name)
            putAscii("\",\"r\":\"")
            put(relationCode(relation))
            putAscii("\",\"d\":")
            putLong(depth.toLong())
            putAscii(",\"f\":[")
            if (overflow) {
                size = start
                overflow = false
                truncated = true
                break
            }
            val common = framesInCommon(trace, enclosing)
            val unique = trace.size - common
            var written = 0
            while (written < unique && written < CrashFormat.MAX_FRAMES) {
                val frameStart = size
                if (written > 0) put(','.code)
                put('"'.code)
                putFrame(trace[written])
                put('"'.code)
                if (overflow) {
                    size = frameStart
                    overflow = false
                    full = true
                    break
                }
                written++
            }
            // The reserve keeps room for these closing bytes.
            limit = buffer.size
            putAscii("],\"o\":")
            putLong((unique - written).toLong())
            putAscii(",\"m\":")
            putLong(common.toLong())
            put('}'.code)
            limit = buffer.size - RESERVE
            recorded[count] = throwable
            count++

            val cause = causeOf(throwable)
            val suppressed = suppressedOf(throwable)
            if (full) {
                if (cause != null || suppressed.isNotEmpty() || top > 0) truncated = true
                break
            }
            // Pushed in the reverse of the order printStackTrace writes them: the suppressed ones first, then the cause.
            if (cause != null) {
                if (top < STACK_SIZE) {
                    push(top++, cause, REL_CAUSE, depth, trace)
                } else {
                    truncated = true
                }
            }
            if (suppressed.isNotEmpty()) {
                val nested = depth + 1
                if (nested > CrashFormat.MAX_DEPTH || suppressed.size > CrashFormat.MAX_SUPPRESSED) truncated = true
                if (nested <= CrashFormat.MAX_DEPTH) {
                    var i = minOf(suppressed.size, CrashFormat.MAX_SUPPRESSED) - 1
                    while (i >= 0) {
                        val next = suppressed[i]
                        if (next != null) {
                            if (top < STACK_SIZE) {
                                push(top++, next, REL_SUPPRESSED, nested, trace)
                            } else {
                                truncated = true
                            }
                        }
                        i--
                    }
                }
            }
        }
        if (top > 0) truncated = true

        limit = buffer.size
        putAscii("],\"tr\":")
        putAscii(if (truncated) "true" else "false")
        putAscii("}\n")
        return size
    }

    private fun push(index: Int, throwable: Throwable, relation: Int, depth: Int, enclosing: Array<out StackTraceElement?>) {
        stack[index] = throwable
        stackRelation[index] = relation
        stackDepth[index] = depth
        stackEnclosing[index] = enclosing
    }

    private fun wasRecorded(throwable: Throwable, count: Int): Boolean {
        for (i in 0 until count) if (recorded[i] === throwable) return true
        return false
    }

    /** The frame, as an app frame (class, method, file, line) or a library frame (class only), or `?`. */
    private fun putFrame(element: StackTraceElement?) {
        if (element == null) {
            put('?'.code)
            return
        }
        val className = element.className
        val kind = CrashFormat.classKind(className)
        if (kind == CrashFormat.KIND_HIDDEN) {
            put('?'.code)
            return
        }
        putAscii(className)
        if (kind != CrashFormat.KIND_APP) return
        put('.'.code)
        putName(element.methodName, CrashFormat.NAME_METHOD, CrashFormat.MAX_METHOD_NAME)
        put('('.code)
        if (element.isNativeMethod) {
            putAscii("Native Method")
        } else {
            val file = element.fileName
            if (file == null) putAscii("Unknown Source") else putName(file, CrashFormat.NAME_FILE, CrashFormat.MAX_FILE_NAME)
            val line = element.lineNumber
            if (line >= 0) {
                put(':'.code)
                putLong(line.toLong())
            }
        }
        put(')'.code)
    }

    private fun putClassName(name: String?) {
        if (name == null || CrashFormat.classKind(name) == CrashFormat.KIND_HIDDEN) put('?'.code) else putAscii(name)
    }

    private fun putName(name: String?, kind: Int, max: Int) {
        if (name != null && CrashFormat.isAllowed(name, kind, max)) putAscii(name) else put('?'.code)
    }

    /** Only for text already checked against an allowed character set, or the format's own ASCII. */
    private fun putAscii(text: String) {
        for (i in 0 until text.length) put(text[i].code)
    }

    private fun putLong(value: Long) {
        if (value < 0) put('-'.code)
        var rest = if (value < 0) value else -value // non-positive, so Long.MIN_VALUE works too
        var count = 0
        do {
            digits[count++] = ('0'.code - (rest % 10).toInt()).toByte()
            rest /= 10
        } while (rest != 0L)
        while (count > 0) put(digits[--count].toInt())
    }

    private fun putHex(value: Long) {
        var shift = 60
        while (shift >= 0) {
            put(HEX[((value ushr shift) and 0xF).toInt()].code)
            shift -= 4
        }
    }

    private fun put(byte: Int) {
        if (size < limit) buffer[size++] = byte.toByte() else overflow = true
    }

    private companion object {
        const val RESERVE = 64
        const val MIN_CAPACITY = 1024
        const val STACK_SIZE = 1 + CrashFormat.MAX_THROWABLES * (1 + CrashFormat.MAX_SUPPRESSED)
        const val HEX = "0123456789abcdef"

        const val REL_THROWN = 0
        const val REL_CAUSE = 1
        const val REL_SUPPRESSED = 2

        val NO_FRAMES: Array<out StackTraceElement?> = arrayOfNulls(0)
        val NO_THROWABLES: Array<out Throwable?> = arrayOfNulls(0)

        fun relationCode(relation: Int): Int = when (relation) {
            REL_CAUSE -> CrashFormat.CAUSE[0].code
            REL_SUPPRESSED -> CrashFormat.SUPPRESSED[0].code
            else -> CrashFormat.THROWN[0].code
        }

        /** Frames at the bottom of [trace] that equal those at the bottom of [enclosing] (as printStackTrace counts them). */
        fun framesInCommon(trace: Array<out StackTraceElement?>, enclosing: Array<out StackTraceElement?>?): Int {
            if (enclosing == null) return 0
            var m = trace.size - 1
            var n = enclosing.size - 1
            while (m >= 0 && n >= 0 && trace[m] == enclosing[n]) {
                m--
                n--
            }
            return trace.size - 1 - m
        }

        // An exception class may override these; whatever it does, the walk goes on without it.
        fun traceOf(throwable: Throwable): Array<out StackTraceElement?> = try {
            throwable.stackTrace ?: NO_FRAMES
        } catch (e: Throwable) {
            NO_FRAMES
        }

        fun causeOf(throwable: Throwable): Throwable? = try {
            throwable.cause?.takeIf { it !== throwable }
        } catch (e: Throwable) {
            null
        }

        fun suppressedOf(throwable: Throwable): Array<out Throwable?> = try {
            throwable.suppressed ?: NO_THROWABLES
        } catch (e: Throwable) {
            NO_THROWABLES
        }
    }
}
