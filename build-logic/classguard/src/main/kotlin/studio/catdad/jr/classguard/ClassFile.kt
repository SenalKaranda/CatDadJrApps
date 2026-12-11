package studio.catdad.jr.classguard

import java.io.DataInputStream

/**
 * A small class-file reader for compiled-class guards (JVMS §4): the constant pool's class, member and method-handle
 * references, string constants, the SourceFile attribute, and each method's bytecode with its instructions decoded and
 * its jump targets (branches, switches, exception handlers) known, so that a guard can ask what an instruction loads or
 * calls and whether another path can reach it.
 *
 * Pure JVM, and **one source for two builds**: this folder (`build-logic/classguard`) is compiled into the build logic
 * (`catdad.security` runs [ConstantCallCheck] on every app variant's classes) and into `:core:testing` (the guards
 * modules run from their unit tests; its `CompiledClasses` finds a module's compiled classes).
 */
class ClassFile private constructor(
    /** The internal name, e.g. `studio/catdad/jr/sample/MainActivity`. */
    val name: String,
    val sourceFile: String?,
    private val utf8: Array<String?>,
    private val tags: IntArray,
    private val classIndex: IntArray,
    private val refClass: IntArray,
    private val refNameAndType: IntArray,
    private val natName: IntArray,
    private val stringIndex: IntArray,
    private val handleRef: IntArray,
    val methods: List<Method>,
    /** The superclass (internal name; null for `java/lang/Object` itself and for a module descriptor). */
    val superName: String?,
    /** The interfaces the class declares it implements (internal names). */
    val interfaces: List<String>,
    /** The names of the fields the class declares. */
    val fieldNames: Set<String>,
) {
    /** Whether the class itself declares a method or a field called [member] (inherited ones do not count). */
    fun declares(member: String): Boolean = member in fieldNames || methods.any { it.name == member }

    /** One method: its name, descriptor, bytecode (null for an abstract or native method) and exception handlers. */
    class Method(val name: String, val descriptor: String, val code: ByteArray?, val handlerOffsets: Set<Int>) {
        /** The instructions of [code], in order (empty without code). */
        val instructions: List<Instruction> by lazy { code?.let(::instructions).orEmpty() }

        /** Every offset a jump, a switch or an exception handler can go to: no straight line runs through these. */
        val jumpTargets: Set<Int> by lazy { instructions.flatMapTo(HashSet(handlerOffsets)) { it.targets } }
    }

    /** One decoded instruction: where it is, its opcode, its constant-pool operand (or -1) and the offsets it jumps to. */
    class Instruction(val offset: Int, val opcode: Int, val poolIndex: Int, val targets: List<Int>)

    /** Every class the pool names (internal names). */
    val classes: Set<String> by lazy { classIndex.indices.filter { tags[it] == TAG_CLASS }.mapNotNull { utf8[classIndex[it]] }.toSet() }

    /** Every field, method and interface-method reference as `owner.member`. */
    val members: Set<String> by lazy { tags.indices.filter { tags[it] in REF_TAGS }.mapNotNull(::memberAt).toSet() }

    /** The `owner.member` of every method handle (a method reference, a lambda's target), in pool order. */
    val methodHandles: List<String> by lazy { tags.indices.filter { tags[it] == TAG_METHOD_HANDLE }.mapNotNull { memberAt(handleRef[it]) } }

    /** Classes and members together. */
    val all: Set<String> get() = classes + members

    /** The `owner.member` of the reference at pool [index], or null if it is not one. */
    fun memberAt(index: Int): String? {
        if (index <= 0 || index >= tags.size || tags[index] !in REF_TAGS) return null
        val owner = utf8[classIndex[refClass[index]]] ?: return null
        val member = utf8[natName[refNameAndType[index]]] ?: return null
        return "$owner.$member"
    }

    /** The internal name of the class at pool [index] (what `new`, `checkcast` or `ldc` of a class names), or null. */
    fun classAt(index: Int): String? =
        if (index > 0 && index < tags.size && tags[index] == TAG_CLASS) utf8[classIndex[index]] else null

    /** The string constant at pool [index] (what an `ldc` of a String loads), or null if it is something else. */
    fun stringAt(index: Int): String? =
        if (index > 0 && index < tags.size && tags[index] == TAG_STRING) utf8[stringIndex[index]] else null

    companion object {
        private const val TAG_UTF8 = 1
        private const val TAG_CLASS = 7
        private const val TAG_STRING = 8
        private const val TAG_METHOD_HANDLE = 15
        private val REF_TAGS = setOf(9, 10, 11)

        const val LDC: Int = 0x12
        const val LDC_W: Int = 0x13
        const val INVOKEVIRTUAL: Int = 0xb6
        const val INVOKESPECIAL: Int = 0xb7
        const val INVOKESTATIC: Int = 0xb8
        const val INVOKEINTERFACE: Int = 0xb9
        const val INVOKEDYNAMIC: Int = 0xba
        const val NEW: Int = 0xbb

        /** The opcodes that call a method named in the constant pool. */
        val INVOKES: Set<Int> = setOf(INVOKEVIRTUAL, INVOKESPECIAL, INVOKESTATIC, INVOKEINTERFACE)

        fun parse(name: String, bytes: ByteArray): ClassFile {
            val input = DataInputStream(bytes.inputStream())
            check(input.readInt() == 0xCAFEBABE.toInt()) { "$name is not a class file" }
            input.readUnsignedShort()
            input.readUnsignedShort()
            val count = input.readUnsignedShort()
            val utf8 = arrayOfNulls<String>(count)
            val tags = IntArray(count)
            val classIndex = IntArray(count)
            val refClass = IntArray(count)
            val refNameAndType = IntArray(count)
            val natName = IntArray(count)
            val stringIndex = IntArray(count)
            val handleRef = IntArray(count)
            var i = 1
            while (i < count) {
                val tag = input.readUnsignedByte()
                tags[i] = tag
                when (tag) {
                    TAG_UTF8 -> utf8[i] = input.readUTF()
                    3, 4 -> input.readInt()
                    5, 6 -> {
                        input.readLong()
                        i++
                    }
                    TAG_CLASS -> classIndex[i] = input.readUnsignedShort()
                    TAG_STRING -> stringIndex[i] = input.readUnsignedShort()
                    16, 19, 20 -> input.readUnsignedShort()
                    9, 10, 11 -> {
                        refClass[i] = input.readUnsignedShort()
                        refNameAndType[i] = input.readUnsignedShort()
                    }
                    12 -> {
                        natName[i] = input.readUnsignedShort()
                        input.readUnsignedShort()
                    }
                    TAG_METHOD_HANDLE -> {
                        input.readUnsignedByte()
                        handleRef[i] = input.readUnsignedShort()
                    }
                    17, 18 -> {
                        input.readUnsignedShort()
                        input.readUnsignedShort()
                    }
                    else -> error("$name: unknown constant tag $tag at $i")
                }
                i++
            }
            input.readUnsignedShort() // access
            input.readUnsignedShort() // this
            val superIndex = input.readUnsignedShort()
            val interfaceIndexes = List(input.readUnsignedShort()) { input.readUnsignedShort() }
            val fieldNames = HashSet<String>()
            repeat(input.readUnsignedShort()) { // fields
                input.readUnsignedShort() // access
                utf8[input.readUnsignedShort()]?.let(fieldNames::add)
                input.readUnsignedShort() // descriptor
                skipAttributes(input)
            }
            val methods = ArrayList<Method>()
            repeat(input.readUnsignedShort()) {
                input.readUnsignedShort() // access
                val methodName = utf8[input.readUnsignedShort()].orEmpty()
                val descriptor = utf8[input.readUnsignedShort()].orEmpty()
                var code: ByteArray? = null
                val handlers = HashSet<Int>()
                repeat(input.readUnsignedShort()) {
                    val attribute = utf8[input.readUnsignedShort()]
                    val length = input.readInt()
                    if (attribute == "Code") {
                        input.readUnsignedShort() // max stack
                        input.readUnsignedShort() // max locals
                        val codeLength = input.readInt()
                        code = ByteArray(codeLength).also(input::readFully)
                        val entries = input.readUnsignedShort()
                        repeat(entries) {
                            input.readUnsignedShort() // start
                            input.readUnsignedShort() // end
                            handlers += input.readUnsignedShort()
                            input.readUnsignedShort() // catch type
                        }
                        skipAttributes(input)
                    } else {
                        input.skipFully(length)
                    }
                }
                methods += Method(methodName, descriptor, code, handlers)
            }
            var sourceFile: String? = null
            repeat(input.readUnsignedShort()) {
                val attribute = utf8[input.readUnsignedShort()]
                val length = input.readInt()
                if (attribute == "SourceFile") sourceFile = utf8[input.readUnsignedShort()] else input.skipFully(length)
            }
            fun className(index: Int): String? = if (index > 0 && index < count && tags[index] == TAG_CLASS) utf8[classIndex[index]] else null
            return ClassFile(
                name, sourceFile, utf8, tags, classIndex, refClass, refNameAndType, natName, stringIndex, handleRef, methods,
                superName = className(superIndex),
                interfaces = interfaceIndexes.mapNotNull(::className),
                fieldNames = fieldNames,
            )
        }

        /** The instructions of [code] (JVMS §6.5), in order, with the offsets each one can jump to. */
        fun instructions(code: ByteArray): List<Instruction> {
            val out = ArrayList<Instruction>()
            var pc = 0
            while (pc < code.size) {
                val op = code[pc].toInt() and 0xFF
                val pool = when (op) {
                    LDC -> code[pc + 1].toInt() and 0xFF
                    LDC_W, 0x14, in 0xb2..0xb8, 0xb9, 0xba, 0xbb, 0xbd, 0xc0, 0xc1, 0xc5 -> u2(code, pc + 1)
                    else -> -1
                }
                out += Instruction(pc, op, pool, targets(code, pc, op))
                pc += length(code, pc, op)
            }
            check(pc == code.size) { "the last instruction runs past the code" }
            return out
        }

        private fun targets(code: ByteArray, pc: Int, op: Int): List<Int> = when (op) {
            in 0x99..0xa8, 0xc6, 0xc7 -> listOf(pc + s2(code, pc + 1))
            0xc8, 0xc9 -> listOf(pc + s4(code, pc + 1))
            0xaa -> {
                val start = pc + 1 + (3 - pc % 4)
                val low = s4(code, start + 4)
                val high = s4(code, start + 8)
                listOf(pc + s4(code, start)) + (0..high - low).map { pc + s4(code, start + 12 + it * 4) }
            }
            0xab -> {
                val start = pc + 1 + (3 - pc % 4)
                listOf(pc + s4(code, start)) + (0 until s4(code, start + 4)).map { pc + s4(code, start + 12 + it * 8) }
            }
            else -> emptyList()
        }

        private fun length(code: ByteArray, pc: Int, op: Int): Int = when (op) {
            in 0x00..0x0f -> 1
            0x10 -> 2
            0x11 -> 3
            0x12 -> 2
            0x13, 0x14 -> 3
            in 0x15..0x19 -> 2
            in 0x1a..0x35 -> 1
            in 0x36..0x3a -> 2
            in 0x3b..0x83 -> 1
            0x84 -> 3
            in 0x85..0x98 -> 1
            in 0x99..0xa8 -> 3
            0xa9 -> 2
            0xaa -> {
                val start = pc + 1 + (3 - pc % 4)
                val low = s4(code, start + 4)
                val high = s4(code, start + 8)
                start - pc + 12 + (high - low + 1) * 4
            }
            0xab -> {
                val start = pc + 1 + (3 - pc % 4)
                start - pc + 8 + s4(code, start + 4) * 8
            }
            in 0xac..0xb1 -> 1
            in 0xb2..0xb8 -> 3
            0xb9, 0xba -> 5
            0xbb -> 3
            0xbc -> 2
            0xbd -> 3
            0xbe, 0xbf -> 1
            0xc0, 0xc1 -> 3
            0xc2, 0xc3 -> 1
            0xc4 -> if ((code[pc + 1].toInt() and 0xFF) == 0x84) 6 else 4
            0xc5 -> 4
            0xc6, 0xc7 -> 3
            0xc8, 0xc9 -> 5
            else -> error("unknown opcode 0x${op.toString(16)} at $pc")
        }

        private fun u2(code: ByteArray, at: Int): Int = ((code[at].toInt() and 0xFF) shl 8) or (code[at + 1].toInt() and 0xFF)

        private fun s2(code: ByteArray, at: Int): Int = u2(code, at).toShort().toInt()

        private fun s4(code: ByteArray, at: Int): Int =
            ((code[at].toInt() and 0xFF) shl 24) or ((code[at + 1].toInt() and 0xFF) shl 16) or
                ((code[at + 2].toInt() and 0xFF) shl 8) or (code[at + 3].toInt() and 0xFF)

        private fun skipAttributes(input: DataInputStream) {
            repeat(input.readUnsignedShort()) {
                input.readUnsignedShort()
                input.skipFully(input.readInt())
            }
        }

        private fun DataInputStream.skipFully(length: Int) {
            var left = length
            while (left > 0) {
                val skipped = skipBytes(left)
                check(skipped > 0) { "truncated class file" }
                left -= skipped
            }
        }
    }
}
