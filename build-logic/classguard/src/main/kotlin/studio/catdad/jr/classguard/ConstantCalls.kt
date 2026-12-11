package studio.catdad.jr.classguard

/**
 * A method whose arguments must be string constants at every call site: the last [arguments] values a call passes are
 * each loaded by an `ldc` of a String right before it, in a straight line (no jump lands between them), and, with a
 * [format], each constant matches it. [owner] is an internal name (`studio/catdad/jr/core/diagnostics/DiagLog`).
 */
data class ConstantCall(val owner: String, val name: String, val arguments: Int, val format: Regex? = null) {
    val member: String get() = "$owner.$name"
}

/** One call site of a [ConstantCall]: where it is, the constants it passes, and what is wrong with it (null: nothing). */
data class CallSite(val where: String, val call: ConstantCall, val constants: List<String>, val problem: String?)

/**
 * The compiled-class check behind 00-shared-platform §9.3 (docs/build/README.md §3.6): the methods in a list of
 * [ConstantCall]s take **string constants only** (a literal or a `const val`), so nothing computed at run time (a
 * message, a name, a package name, a path, user text) can reach the diagnostics log or an event code.
 *
 * It reads compiled classes, so every spelling of a call is seen (an import alias, a fully qualified name, an inlined
 * function). A call fails when an argument is a variable, a parameter, a property, a template or any expression; when
 * another path can jump in between the constants and the call (`if (a) x else "c"`); and when the method is taken as a
 * reference (`DiagnosticsEvent::define`), whose arguments nobody can see. A constant must also match the call's format.
 */
object ConstantCallCheck {
    private const val REFERENCE = "taken as a method reference: its arguments cannot be checked"

    /** Every call site of [calls] in [classes], each with its problem, if any. The definitions themselves are skipped. */
    fun check(classes: List<ClassFile>, calls: List<ConstantCall>): List<CallSite> {
        val byMember = calls.associateBy { it.member }
        val owners = calls.mapTo(HashSet()) { it.owner }
        return classes.filter { it.name !in owners }.flatMap { file ->
            val references = file.methodHandles.mapNotNull { handle ->
                val call = byMember[handle] ?: return@mapNotNull null
                CallSite("${file.name}: a reference to $handle", call, emptyList(), REFERENCE)
            }
            references + file.methods.flatMap { method -> sitesIn(file, method, byMember) }
        }
    }

    private fun sitesIn(file: ClassFile, method: ClassFile.Method, byMember: Map<String, ConstantCall>): List<CallSite> {
        val instructions = method.instructions
        return instructions.withIndex().mapNotNull { (index, insn) ->
            if (insn.opcode !in ClassFile.INVOKES) return@mapNotNull null
            val member = file.memberAt(insn.poolIndex) ?: return@mapNotNull null
            val call = byMember[member] ?: return@mapNotNull null
            val where = "${file.name}.${method.name} (${file.sourceFile}) @${insn.offset}: $member"
            val loads = if (index >= call.arguments) instructions.subList(index - call.arguments, index) else emptyList()
            val constants = loads.mapNotNull { load ->
                if (load.opcode == ClassFile.LDC || load.opcode == ClassFile.LDC_W) file.stringAt(load.poolIndex) else null
            }
            val problem = when {
                constants.size != call.arguments -> "an argument is not a string constant"
                // The first constant may be a jump target; anything after it may not, or another path brings other values.
                (loads.drop(1) + insn).any { it.offset in method.jumpTargets } -> "another path jumps in between the constants and the call"
                call.format != null && constants.any { !call.format.matches(it) } -> "not a valid code: ${constants.filterNot(call.format::matches)}"
                else -> null
            }
            CallSite(where, call, constants, problem)
        }
    }
}

/** The calls of `:core:diagnostics` that [ConstantCallCheck] guards in every module and every app. */
object DiagnosticsCalls {
    const val DIAG_LOG: String = "studio/catdad/jr/core/diagnostics/DiagLog"
    const val DIAGNOSTICS_EVENT: String = "studio/catdad/jr/core/diagnostics/DiagnosticsEvent"

    /** The event code format of :core:diagnostics (`LogFormat.EVENT_CODE`; its tests check that the two agree). */
    val EVENT_CODE: Regex = Regex("[a-z0-9][a-z0-9._-]{0,63}")

    /** DiagLog's four methods (tag, message) and DiagnosticsEvent.define (code), static or through the companion. */
    val CALLS: List<ConstantCall> = listOf("d", "i", "w", "e").map { ConstantCall(DIAG_LOG, it, 2) } + listOf(
        ConstantCall(DIAGNOSTICS_EVENT, "define", 1, EVENT_CODE),
        ConstantCall("$DIAGNOSTICS_EVENT\$Companion", "define", 1, EVENT_CODE),
    )

    /** What a failing call breaks. */
    const val RULE: String = "DiagLog and DiagnosticsEvent.define take string constants only (00 §9.3, docs/build/README.md §3.6)"
}
