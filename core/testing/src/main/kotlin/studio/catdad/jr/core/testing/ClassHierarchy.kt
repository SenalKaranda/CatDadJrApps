package studio.catdad.jr.core.testing

/**
 * What a class a compiled reference names **is**, for the compiled-class rules: its supertypes, read by loading it
 * (never initialising it) with the tested module's class loader, so that a class nobody listed is still judged by the
 * listed class it extends or implements. A class that does not load is kept in [unloadable]: a rule that could not
 * judge a class must fail, not pass.
 */
internal class ClassHierarchy(private val loader: ClassLoader) {
    private val loaded = HashMap<String, Class<*>?>()
    private val supertypes = HashMap<String, List<String>>()
    private val members = HashMap<String, Set<String>?>()

    /** Internal names of referenced classes that did not load. */
    val unloadable = sortedSetOf<String>()

    /** The class [owner] names (an array: its element type); null for primitive arrays and classes that do not load. */
    fun load(owner: String): Class<*>? {
        val element = owner.trimStart('[')
        val name = when {
            element == owner -> owner
            element.startsWith("L") && element.endsWith(";") -> element.substring(1, element.length - 1)
            else -> return null
        }
        return loaded.getOrPut(name) {
            try {
                Class.forName(name.replace('/', '.'), false, loader)
            } catch (e: ClassNotFoundException) {
                unloadable += name
                null
            } catch (e: LinkageError) {
                unloadable += name
                null
            }
        }
    }

    /** Every superclass and interface of [owner] (internal names, nearest first, not [owner] itself). */
    fun supertypes(owner: String): List<String> = supertypes.getOrPut(owner) {
        val out = LinkedHashSet<Class<*>>()
        val todo = ArrayDeque(listOfNotNull(load(owner)))
        while (todo.isNotEmpty()) {
            val type = todo.removeFirst()
            val parents = try {
                listOfNotNull(type.superclass) + type.interfaces
            } catch (e: LinkageError) {
                unloadable += type.name.replace('.', '/')
                emptyList()
            }
            for (parent in parents) if (out.add(parent)) todo += parent
        }
        out.map { it.name.replace('.', '/') }
    }

    /**
     * Whether the class [owner] itself declares a method or field called [member] (a constructor: always). When its
     * members cannot be read (a parameter type is missing), it counts as declared: in doubt the stricter answer.
     */
    fun declares(owner: String, member: String): Boolean {
        if (member == "<init>") return true
        val names = members.getOrPut(owner) {
            val type = load(owner) ?: return@getOrPut null
            try {
                type.declaredMethods.mapTo(HashSet()) { it.name } + type.declaredFields.map { it.name }
            } catch (e: LinkageError) {
                null
            }
        }
        return names == null || member in names
    }
}
