package studio.catdad.jr.buildlogic.security

import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** One runtime-classpath artifact as plain data: where it came from and the file Gradle resolved. */
data class ClasspathArtifact(
    /** `group:name:version`, `project :path`, or the file name for a `files()` / `fileTree()` dependency. */
    val component: String,
    /** `group:name` of a module component, else null. */
    val coordinates: String?,
    /** True for an artifact without coordinates: a local file dependency of this or any other module. */
    val localFile: Boolean,
    /** Key for `catdadSecurity { dependencies.allow("file:<key>") }`; set for local files. */
    val fileKey: String?,
    val file: File,
) : java.io.Serializable

/** A denied class-path family found inside an archive. */
internal data class ContentHit(val rule: ContentDenyRule, val entry: String)

/** What a scan of one archive found. */
internal class ArchiveScan(
    val hits: List<ContentHit>,
    /** Consumer R8 rule files shipped inside the archive: label -> text. */
    val consumerRules: List<Pair<String, String>>,
    /** Why the archive could not be scanned completely; non-empty fails the check. */
    val problems: List<String>,
)

/**
 * Looks inside jars and AARs (WP-C01 review M2, L3) without extracting anything.
 *
 * Every `.class` file is checked twice: by its entry name and by the class it declares (`this_class`, read
 * from the constant pool with a bounded parser), so a renamed entry cannot hide a denied class (WP-C01
 * re-review N6). APKs and AABs are scanned as nested archives too. Pre-compiled DEX and native code are
 * judged where they would ship, in the final package ([PackageContents]; owner decision, fix pass 3): AARs
 * carry tooling jars that are never packaged (Compose UI's App Inspection `inspector.jar` holds DEX).
 *
 * Archives are read as a stream (`ZipInputStream`), nested archives (`classes.jar` and `libs/` jars of an
 * AAR, jars inside jars) as a stream inside that stream. Entry names are data: they are split into segments
 * and compared, never used as a file path, so `../` names (zip-slip) are harmless. Caps on entries, bytes
 * and nesting depth stop zip bombs; an archive that exceeds them, or cannot be read, is reported as a
 * problem, which fails the check (fail closed).
 */
internal object ArchiveScanner {

    const val MAX_ENTRIES = 200_000
    const val MAX_BYTES = 1L shl 30 // 1 GiB of decompressed data per top-level archive
    const val MAX_DEPTH = 3
    const val MAX_RULE_FILE_BYTES = 1 shl 20

    private class Budget(var entries: Int = 0, var bytes: Long = 0)

    private class LimitExceeded(message: String) : Exception(message)

    fun scan(label: String, file: File): ArchiveScan {
        val hits = ArrayList<ContentHit>()
        val rules = ArrayList<Pair<String, String>>()
        val problems = ArrayList<String>()
        try {
            when {
                file.isDirectory -> scanDirectory(file, hits)
                file.isFile -> {
                    val seen = HashSet<String>()
                    file.inputStream().buffered().use { scanZip(label, it, depth = 0, Budget(), hits, rules, seen) }
                    crossCheckCentralDirectory(label, file, seen, hits, problems)
                }
                else -> problems += "$label: ${file.path} does not exist"
            }
        } catch (e: LimitExceeded) {
            problems += "$label: ${e.message}"
        } catch (e: Exception) {
            problems += "$label: cannot be read as a zip archive (${e.javaClass.simpleName}: ${e.message})"
        }
        return ArchiveScan(hits.distinctBy { it.rule.id }, rules, problems)
    }

    fun scan(label: String, input: InputStream): ArchiveScan {
        val hits = ArrayList<ContentHit>()
        val rules = ArrayList<Pair<String, String>>()
        val problems = ArrayList<String>()
        try {
            val seen = HashSet<String>()
            scanZip(label, input, depth = 0, Budget(), hits, rules, seen)
        } catch (e: LimitExceeded) {
            problems += "$label: ${e.message}"
        } catch (e: Exception) {
            problems += "$label: cannot be read as a zip archive (${e.javaClass.simpleName}: ${e.message})"
        }
        return ArchiveScan(hits.distinctBy { it.rule.id }, rules, problems)
    }

    /** Zip entry name -> path segments; separators of both kinds, empty and `.` segments dropped. */
    fun segments(name: String): List<String> = name.split('/', '\\').filter { it.isNotEmpty() && it != "." }

    private fun scanDirectory(dir: File, hits: MutableList<ContentHit>) {
        var count = 0
        dir.walkTopDown().forEach { file ->
            if (++count > MAX_ENTRIES) throw LimitExceeded("more than $MAX_ENTRIES files")
            val name = file.relativeTo(dir).invariantSeparatorsPath
            check(segments(name), hits)
            if (file.isFile && name.lowercase().endsWith(CLASS_SUFFIX)) {
                file.inputStream().buffered().use { checkClass(name, it, hits) }
            }
        }
    }

    private fun check(path: List<String>, hits: MutableList<ContentHit>, display: String = path.joinToString("/")) {
        if (path.isEmpty()) return
        for (rule in SecurityPolicy.contentDenyRules) {
            if (rule.matches(path)) hits += ContentHit(rule, display)
        }    }

    /** Checks the class that a `.class` entry declares, whatever the entry is called. */
    private fun checkClass(name: String, input: InputStream, hits: MutableList<ContentHit>) {
        val className = try {
            ClassFiles.thisClass(input)
        } catch (e: Exception) {
            throw LimitExceeded("class file $name cannot be read (${e.message}); unreadable classes are refused")
        }
        check(segments(className), hits, "$name (declares class $className)")
    }

    private fun scanZip(
        label: String,
        input: InputStream,
        depth: Int,
        budget: Budget,
        hits: MutableList<ContentHit>,
        rules: MutableList<Pair<String, String>>,
        seen: MutableSet<String>,
    ) {
        val zip = ZipInputStream(NonClosing(input))
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val entry = zip.nextEntry ?: break
            if (++budget.entries > MAX_ENTRIES) throw LimitExceeded("more than $MAX_ENTRIES zip entries (zip bomb?)")
            val name = entry.name
            seen += name
            val path = segments(name)
            check(path, hits)
            if (entry.isDirectory) continue
            val lower = name.lowercase()
            val nested = NESTED_SUFFIXES.any { lower.endsWith(it) }
            val ruleFile = isConsumerRuleFile(path)
            val before = budget.bytes
            var nestedEntries = -1
            when {
                nested -> {
                    if (depth + 1 > MAX_DEPTH) throw LimitExceeded("archives nested more than $MAX_DEPTH deep at $name")
                    val inner = HashSet<String>()
                    scanZip("$label!/$name", Counting(zip, budget), depth + 1, budget, hits, rules, inner)
                    nestedEntries = inner.size
                }
                ruleFile -> {
                    val bytes = readCapped(zip, budget, name)
                    rules += "$label!/$name" to String(bytes, Charsets.UTF_8)
                }
                lower.endsWith(CLASS_SUFFIX) -> checkClass(name, Counting(zip, budget), hits)
            }
            // Read the rest of the entry so that its decompressed size counts against the budget.
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) break
                budget.bytes += read
                if (budget.bytes > MAX_BYTES) throw LimitExceeded("more than $MAX_BYTES decompressed bytes (zip bomb?)")
            }
            // An empty zip is 22 bytes. More than that without a readable entry means data in front of the
            // first entry, which ZipFile-based tools (D8, R8) would still read: refuse it.
            if (nestedEntries == 0 && budget.bytes - before > EMPTY_ZIP_BYTES) {
                throw LimitExceeded("nested archive $name has data that a stream reader cannot see (prepended bytes?)")
            }
        }
    }

    private const val EMPTY_ZIP_BYTES = 22
    private const val CLASS_SUFFIX = ".class"
    private val NESTED_SUFFIXES = listOf(".jar", ".aar", ".zip", ".apk", ".aab")

    /** The tools that consume the archive read its central directory: every name there must have been scanned. */
    private fun crossCheckCentralDirectory(
        label: String,
        file: File,
        seen: Set<String>,
        hits: MutableList<ContentHit>,
        problems: MutableList<String>,
    ) {
        val central = try {
            java.util.zip.ZipFile(file).use { zip -> zip.entries().asSequence().take(MAX_ENTRIES + 1).map { it.name }.toList() }
        } catch (e: Exception) {
            if (seen.isNotEmpty() || file.length() > EMPTY_ZIP_BYTES) {
                problems += "$label: the zip central directory cannot be read (${e.javaClass.simpleName}: ${e.message})"
            }
            return
        }
        if (central.size > MAX_ENTRIES) problems += "$label: more than $MAX_ENTRIES zip entries (zip bomb?)"
        val unseen = central.filterNot { it in seen }
        if (unseen.isNotEmpty()) {
            unseen.forEach { check(segments(it), hits) }
            problems += "$label: ${unseen.size} entries in the central directory have no local entry that a stream " +
                "reader sees (first: ${unseen.first()}); the archive is malformed or crafted"
        }
    }

    /** `proguard.txt` at the root of an AAR, R8 rules under `META-INF/proguard/` or `META-INF/com.android.tools/` of a jar. */
    private fun isConsumerRuleFile(path: List<String>): Boolean =
        path == listOf("proguard.txt") ||
            (path.size >= 3 && path[0] == "META-INF" && (path[1] == "proguard" || path[1] == "com.android.tools"))

    private fun readCapped(input: InputStream, budget: Budget, name: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            budget.bytes += read
            if (out.size() > MAX_RULE_FILE_BYTES) throw LimitExceeded("R8 rule file $name is larger than $MAX_RULE_FILE_BYTES bytes")
        }
        return out.toByteArray()
    }

    /** Counts what a nested archive reads from its parent entry. */
    private class Counting(input: InputStream, private val budget: Budget) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it.toLong()) }
        private fun add(count: Long) {
            budget.bytes += count
            if (budget.bytes > MAX_BYTES) throw LimitExceeded("more than $MAX_BYTES decompressed bytes (zip bomb?)")
        }
        override fun close() = Unit
    }

    private class NonClosing(input: InputStream) : FilterInputStream(input) {
        override fun close() = Unit
    }
}

/**
 * Reads the name of the class a class file declares (`this_class`, JVMS §4.1) without loading it. Bounded:
 * at most [MAX_HEADER_BYTES] are read; unknown constant-pool tags and bad indices are errors.
 */
internal object ClassFiles {

    const val MAX_HEADER_BYTES = 16 shl 20

    class MalformedClassException(message: String) : Exception(message)

    /** The internal name (`a/b/C`) of the class that [input] declares. */
    fun thisClass(input: InputStream): String {
        val data = java.io.DataInputStream(Capped(input))
        if (data.readInt() != MAGIC) throw MalformedClassException("bad magic")
        data.readUnsignedShort() // minor
        data.readUnsignedShort() // major
        val count = data.readUnsignedShort()
        val utf8 = arrayOfNulls<String>(count)
        val classNameIndex = IntArray(count)
        var index = 1
        while (index < count) {
            when (val tag = data.readUnsignedByte()) {
                1 -> utf8[index] = data.readUTF() // u2 length + modified UTF-8, as in the class file
                3, 4 -> data.skipNBytes(4)
                5, 6 -> {
                    data.skipNBytes(8)
                    index++ // takes two slots
                }
                7 -> classNameIndex[index] = data.readUnsignedShort()
                8, 16, 19, 20 -> data.skipNBytes(2)
                9, 10, 11, 12, 17, 18 -> data.skipNBytes(4)
                15 -> data.skipNBytes(3)
                else -> throw MalformedClassException("unknown constant pool tag $tag at $index")
            }
            index++
        }
        data.readUnsignedShort() // access flags
        val thisClass = data.readUnsignedShort()
        val nameIndex = classNameIndex.getOrNull(thisClass)?.takeIf { it > 0 }
            ?: throw MalformedClassException("this_class $thisClass is not a class constant")
        return utf8.getOrNull(nameIndex) ?: throw MalformedClassException("this_class name $nameIndex is not a UTF-8 constant")
    }

    private const val MAGIC = 0xCAFEBABE.toInt()

    private class Capped(input: InputStream) : FilterInputStream(input) {
        private var read = 0L
        override fun read(): Int = super.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it.toLong()) }
        override fun skip(n: Long): Long = super.skip(n).also { add(it) }
        private fun add(count: Long) {
            read += count
            if (read > MAX_HEADER_BYTES) throw MalformedClassException("constant pool larger than $MAX_HEADER_BYTES bytes")
        }
        override fun close() = Unit
    }
}
