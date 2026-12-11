package studio.catdad.jr.core.testing

import studio.catdad.jr.classguard.ClassFile

/** A method outside the checked package that the checked code reaches, and one place it is reached from. */
internal class Reached(val file: ClassFile, val method: ClassFile.Method, val from: String)

/**
 * A module's classes for the compiled-class rules ([ParentExitGuard], [ParentUiClassGuard]): who declares a member, who
 * overrides it, and the methods outside the checked classes ([roots]) that the checked code reaches, still to be judged.
 * [matters] says whether a reference is one the rule looks for; it picks the supertype an inherited member belongs to.
 */
internal class ModuleReach(
    private val byName: Map<String, ClassFile>,
    private val roots: Set<String>,
    private val matters: (String) -> Boolean,
) {
    private val queue = ArrayDeque<Reached>()
    private val seen = HashSet<String>()

    /** The module's supertypes of [name], nearest first (not [name] itself). */
    private fun moduleAncestors(name: String): List<String> {
        val out = LinkedHashSet<String>()
        val todo = ArrayDeque(listOf(name))
        while (todo.isNotEmpty()) {
            val file = byName[todo.removeFirst()] ?: continue
            for (parent in listOfNotNull(file.superName) + file.interfaces) if (parent in byName && out.add(parent)) todo += parent
        }
        return out.toList()
    }

    private val descendants: Map<String, List<String>> by lazy {
        val out = HashMap<String, MutableList<String>>()
        for (name in byName.keys) for (ancestor in moduleAncestors(name)) out.getOrPut(ancestor) { ArrayList() } += name
        out
    }

    /**
     * [named] as the platform sees it: a member that one of the module's classes declares is the module's own (null:
     * its body is followed, the call itself is no way out); a member a module class only inherits belongs to the
     * first supertype outside the module on which the rule looks for it (`MainActivity.startSearch` is
     * `android/app/Activity.startSearch`). Everything else is what it says.
     */
    fun declared(named: String): String? {
        val owner = named.substringBefore('.')
        if ('.' !in named) return if (owner in byName) null else named
        if (owner !in byName) return named
        val member = named.substringAfter('.')
        val chain = listOf(owner) + moduleAncestors(owner)
        if (chain.any { byName.getValue(it).declares(member) }) return null
        val outside = chain.flatMap { listOfNotNull(byName.getValue(it).superName) + byName.getValue(it).interfaces }.filter { it !in byName }
        return outside.map { "$it.$member" }.firstOrNull(matters) ?: outside.firstOrNull()?.let { "$it.$member" }
    }

    fun next(): Reached? = queue.removeFirstOrNull()

    /** What the instruction [insn] of [file] reaches in the module's other classes: queued, once each, for [next]. */
    fun follow(file: ClassFile, insn: ClassFile.Instruction, from: String) = targets(file, insn) { target, method ->
        if (target.name !in roots && seen.add("${target.name}.${method.name}${method.descriptor}")) queue += Reached(target, method, from)
    }

    /**
     * The methods of the module's classes that the instruction [insn] of [file] can run, each handed to [sink]: a call
     * reaches the method and every override of it in the module; making an object (`new`, a class literal) reaches all
     * of its methods, as does reading a static field of a class that has supertypes; a lambda reaches its body.
     */
    fun targets(file: ClassFile, insn: ClassFile.Instruction, sink: (ClassFile, ClassFile.Method) -> Unit) {
        fun reach(target: ClassFile, select: (ClassFile.Method) -> Boolean) = target.methods.filter(select).forEach { sink(target, it) }

        fun reachMember(owner: ClassFile, member: String, self: Boolean) {
            reach(owner) { it.name == "<clinit>" }
            when {
                // An object that a class makes of itself (a Kotlin object's INSTANCE) reaches nothing new: what is
                // called on it is reached by its name.
                member == "<init>" -> if (self) reach(owner) { it.name == "<init>" } else reach(owner) { true }
                // A static field of a class with supertypes (a Kotlin object that is a listener): it can be handed on
                // and called through a type the module does not own.
                member in owner.fieldNames && (owner.interfaces.isNotEmpty() || owner.superName != "java/lang/Object") -> reach(owner) { true }
                else -> {
                    val related = listOf(owner.name) + moduleAncestors(owner.name) + descendants[owner.name].orEmpty()
                    for (name in related) reach(byName.getValue(name)) { it.name == member }
                }
            }
        }

        val member = file.memberAt(insn.poolIndex)
        if (member != null) {
            byName[member.substringBefore('.')]?.let { reachMember(it, member.substringAfter('.'), self = it.name == file.name) }
        } else {
            val target = file.classAt(insn.poolIndex)?.let(byName::get)
            if (target != null) {
                // A new object or a class literal: whatever gets it can call any of its methods.
                val makes = insn.opcode == ClassFile.NEW || insn.opcode == ClassFile.LDC || insn.opcode == ClassFile.LDC_W
                if (makes && target.name != file.name) reach(target) { true } else reach(target) { it.name == "<clinit>" }
            }
        }
        // A lambda or a method reference: its target is one of the class's method handles.
        if (insn.opcode == ClassFile.INVOKEDYNAMIC) {
            for (handle in file.methodHandles) {
                byName[handle.substringBefore('.')]?.let { reachMember(it, handle.substringAfter('.'), self = false) }
            }
        }
    }
}
