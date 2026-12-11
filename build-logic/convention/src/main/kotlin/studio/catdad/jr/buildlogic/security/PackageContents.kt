package studio.catdad.jr.buildlogic.security

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Where code may sit in the final package (00-shared-platform §4: no dynamic code loading, no native code
 * except the accepted libraries; owner decision (d), WP-C01 fix pass 3). Every entry is judged by its
 * content (magic bytes), not only its name:
 *
 *  - DEX (`dex\n`, and CompactDex / ODEX / VDEX / OAT by magic or name) only at the APK root as
 *    `classes.dex`, `classes2.dex`, `classes3.dex`, … (no `classes0`/`classes1`/leading zeros), or as
 *    `<module>/dex/classes*.dex` of an AAB module that may hold code (base, dynamic features).
 *  - Native code (ELF, or any `.so`) only as `lib/<abi>/<name>` (APK) or `<module>/lib/<abi>/<name>` (AAB),
 *    with `<name>` on the module's native-library list, ELF magic, and every LOAD segment aligned to at
 *    least 16 KB (00 §4). Nothing else may sit under `lib/`.
 *  - `<module>/root/` of an AAB is copied to the APK root by bundletool, so neither may appear there.
 *  - Asset packs and AI packs may hold neither.
 *  - Archives inside the package (zip, jar, apk, …, by magic) are scanned recursively with the
 *    [ArchiveScanner] caps; any DEX or native code inside one fails (only dynamic loading could run it).
 *
 * Anything that cannot be read fails (fail closed).
 */
internal object PackageContents {

    val DEFAULT_NATIVE_LIBRARIES: List<String> = listOf(
        "libandroidx.graphics.path.so", // Compose UI graphics (androidx.graphics:graphics-path)
        "libink.so", // androidx.ink:ink-nativeloader 1.0.0
        "libsqliteJni.so", // androidx.sqlite:sqlite-bundled 2.7.1 (Room's BundledSQLiteDriver)
    )
    val NATIVE_LIBRARY_NAME = Regex("lib[A-Za-z0-9._+-]+\\.so")
    val ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "riscv64")
    private val DEX_NAME = Regex("classes([2-9]|[1-9][0-9]+)?\\.dex")
    private val CODE_SUFFIXES = listOf(".dex", ".cdex", ".odex", ".vdex", ".oat")
    private const val MIN_LOAD_ALIGNMENT = 16 * 1024L
    private const val MAX_ELF_HEADER_BYTES = 1 shl 20
    private const val SPEC = "00-shared-platform §4, §9.6(6)"

    private enum class Content { DEX, OTHER_DEX, ELF, ZIP, OTHER }

    /** What a location of the package may hold. */
    private sealed interface Place {
        /** `classes<number>.dex` (`classes.dex` is 1) of [group]: the APK, or one AAB module. */
        data class DexSlot(val group: String, val number: Int) : Place
        data class NativeSlot(val abi: String, val name: String) : Place
        data object Other : Place
    }

    fun auditApk(label: String, apk: File, nativeLibraries: Set<String>): AuditResult =
        audit(label, apk, nativeLibraries) { name -> apkPlace(name.split('/'), mayHoldCode = true) }

    /** [codeModules]: AAB modules that may hold code (base and dynamic features); all others may not. */
    fun auditBundle(label: String, aab: File, nativeLibraries: Set<String>, codeModules: Set<String>): AuditResult =
        audit(label, aab, nativeLibraries) { name ->
            val segments = name.split('/')
            val module = segments.first()
            val mayHoldCode = module in codeModules
            when {
                segments.size == 3 && segments[1] == "dex" && mayHoldCode && DEX_NAME.matches(segments[2]) -> dexSlot(module, segments[2])
                segments.size >= 2 && segments[1] == "lib" -> apkPlace(segments.drop(1), mayHoldCode).takeIf { it is Place.NativeSlot } ?: Place.Other
                else -> Place.Other // root/ (bundletool copies it to the APK root), assets/, res/, metadata
            }
        }

    private fun apkPlace(segments: List<String>, mayHoldCode: Boolean): Place = when {
        !mayHoldCode -> Place.Other
        segments.size == 1 && DEX_NAME.matches(segments[0]) -> dexSlot("", segments[0])
        segments.size == 3 && segments[0] == "lib" && segments[1] in ABIS -> Place.NativeSlot(segments[1], segments[2])
        else -> Place.Other
    }

    /** SHA-256 of every root `classes*.dex` of an APK (or `<module>/dex/classes*.dex` of an AAB when [module] is set). */
    fun packagedDex(file: File, module: String? = null): List<String> = ZipFile(file).use { zip ->
        zip.entries().asSequence().filter { entry ->
            val segments = entry.name.split('/')
            !entry.isDirectory && if (module == null) {
                segments.size == 1 && DEX_ANY.matches(segments[0])
            } else {
                segments.size == 3 && segments[0] == module && segments[1] == "dex" && DEX_ANY.matches(segments[2])
            }
        }.map { entry -> zip.getInputStream(entry).use { sha256(it) } }.sorted().toList()
    }

    /** SHA-256 of every `.dex` file under the DEX output directories of the variant. */
    fun writtenDex(directories: Collection<File>): List<String> =
        directories.flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.name.endsWith(".dex") }.toList() }
            .map { file -> file.inputStream().use { sha256(it) } }.sorted()

    /**
     * WP-C01 fix pass 4: the DEX that ships must be exactly the DEX that D8 / R8 / L8 wrote: same number of
     * files, same SHA-256 each. Packaging renumbers files from several directories, so names are not compared.
     * A Java resource called `classes2.dex` (from the module or a dependency jar) is the case this catches.
     */
    fun compareDex(label: String, packaged: List<String>, written: List<String>): AuditResult {
        val out = AuditCollector()
        if (packaged != written) {
            val extra = packaged - written.toSet()
            out.violation(
                rule = "package.dex-mismatch",
                what = "$label: the package holds ${packaged.size} DEX file(s), but D8 / R8 wrote ${written.size}" +
                    (if (extra.isNotEmpty()) "; ${extra.size} of them were not written by D8 / R8 (sha256 ${extra.joinToString { it.take(16) }}…)" else "") + ".",
                why = "Every DEX in the package must come from the app's own compilation. Any other DEX at the root " +
                    "(a Java resource named classes2.dex, a dependency that ships one) is loaded by ART as app code (00 §4).",
                fix = "Remove the file that is packaged as DEX: look for classes*.dex in src/main/resources and in the " +
                    "Java resources of dependencies. This cannot be allowlisted.",
                spec = SPEC,
            )
        } else {
            out.fact("DEX matches the D8 / R8 output: ${written.size} file(s), same SHA-256")
        }
        return out.result()
    }

    /**
     * WP-C01 fix pass 4: the merged Java resources are copied to the APK root, so DEX or native code among
     * them would be packaged as code (DEX by magic or name, ELF / `.so`, and archives that hold either).
     */
    fun auditJavaResources(label: String, files: Collection<File>): AuditResult {
        val out = AuditCollector()
        fun violation(what: String) = out.violation(
            rule = "package.java-resource-code",
            what = "$label: $what is a Java resource that would be packaged as code.",
            why = "Java resources land at the root of the APK. A DEX there is loaded by ART as app code; a native " +
                "library or DEX anywhere else can only run through dynamic loading (00 §4).",
            fix = "Remove it from src/main/resources, or the dependency whose jar carries it. This cannot be allowlisted.",
            spec = SPEC,
        )
        var scanned = 0
        try {
            for (file in files) {
                when {
                    file.isDirectory -> file.walkTopDown().filter { it.isFile }.forEach { resource ->
                        scanned++
                        val name = resource.relativeTo(file).invariantSeparatorsPath
                        resource.inputStream().buffered().use { input -> javaResourceCode(name, input)?.let { violation("$name ($it)") } }
                    }
                    file.isFile -> ZipInputStream(file.inputStream().buffered()).use { zip ->
                        val budget = Budget()
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            if (++budget.entries > ArchiveScanner.MAX_ENTRIES) throw NestedLimit("more than ${ArchiveScanner.MAX_ENTRIES} entries")
                            if (entry.isDirectory) continue
                            scanned++
                            javaResourceCode(entry.name, NonClosing(zip))?.let { violation("${entry.name} ($it)") }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            out.violation(
                rule = "package.unreadable",
                what = "$label: the merged Java resources cannot be scanned (${e.javaClass.simpleName}: ${e.message}).",
                why = WHY_UNREADABLE,
                fix = "Rebuild from a clean checkout.",
                spec = SPEC,
            )
        }
        out.fact("Java resources: $scanned file(s) scanned, no code")
        return out.result()
    }

    /** What kind of code a Java resource is, or null. */
    private fun javaResourceCode(name: String, input: InputStream): String? {
        val lower = name.lowercase()
        val head = input.readNBytes(8)
        val content = classify(head)
        return when {
            content == Content.DEX || content == Content.OTHER_DEX || CODE_SUFFIXES.any { lower.endsWith(it) } -> "DEX or ART code"
            content == Content.ELF || lower.endsWith(".so") -> "native code"
            content == Content.ZIP -> nestedCode(NonClosing(java.io.SequenceInputStream(head.inputStream(), input)), Budget(), depth = 1)
                ?.let { "an archive that holds $it" }
            else -> null
        }
    }

    private fun sha256(input: InputStream): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private val DEX_ANY = Regex("classes[0-9]*\\.dex")

    private fun dexSlot(group: String, name: String): Place =
        Place.DexSlot(group, DEX_NAME.matchEntire(name)!!.groupValues[1].ifEmpty { "1" }.toInt())

    private fun audit(label: String, file: File, nativeLibraries: Set<String>, place: (String) -> Place): AuditResult {
        val out = AuditCollector()
        fun violation(rule: String, what: String, why: String) = out.violation(
            rule = rule,
            what = "$label: $what",
            why = why,
            fix = "Remove the file or the dependency that brings it. A native library that a spec accepts goes in " +
                "catdadSecurity { nativeLibraries.add(\"lib….so\") } (docs/build/README.md); DEX never does.",
            spec = SPEC,
        )
        var dex = 0
        val slots = HashMap<String, MutableSet<Int>>()
        var native = 0
        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().take(ArchiveScanner.MAX_ENTRIES + 1).toList()
                if (entries.size > ArchiveScanner.MAX_ENTRIES) throw IllegalStateException("more than ${ArchiveScanner.MAX_ENTRIES} entries")
                for (entry in entries) {
                    val name = entry.name
                    val lower = name.lowercase()
                    if (entry.isDirectory) continue
                    val head = zip.getInputStream(entry).use { it.readNBytes(8) }
                    val content = classify(head)
                    val namedCode = CODE_SUFFIXES.any { lower.endsWith(it) }
                    val namedNative = lower.endsWith(".so")
                    when (val at = place(name)) {
                        is Place.DexSlot -> if (content == Content.DEX) {
                            dex++
                            if (!slots.getOrPut(at.group) { HashSet() }.add(at.number)) {
                                violation("package.dex-location", "$name appears more than once.", WHY_DEX)
                            }
                        } else {
                            violation("package.dex-location", "$name is in a DEX slot but is not DEX (${content.name.lowercase()}).", WHY_DEX)
                        }
                        is Place.NativeSlot -> {
                            when {
                                content == Content.DEX || content == Content.OTHER_DEX || namedCode ->
                                    violation("package.dex-location", "$name is DEX or compiled ART code outside the DEX slots.", WHY_DEX)
                                !namedNative && content != Content.ELF -> violation(
                                    "package.native-location",
                                    "$name is not a native library, but lib/ may only hold those.",
                                    WHY_NATIVE,
                                )
                                at.name !in nativeLibraries -> violation(
                                    "package.native-library",
                                    "$name is not on the native-library list of this module ($nativeLibraries).",
                                    WHY_NATIVE,
                                )
                                content != Content.ELF -> violation("package.native-library", "$name is not an ELF library.", WHY_NATIVE)
                                else -> {
                                    native++
                                    elfProblem(zip.getInputStream(entry).use { it.readNBytes(MAX_ELF_HEADER_BYTES) })
                                        ?.let { violation("package.native-alignment", "$name: $it.", WHY_ALIGNMENT) }
                                }
                            }
                        }
                        Place.Other -> when {
                            content == Content.DEX || content == Content.OTHER_DEX || namedCode ->
                                violation("package.dex-location", "$name is DEX or compiled ART code outside the DEX slots.", WHY_DEX)
                            content == Content.ELF || namedNative ->
                                violation("package.native-location", "$name is native code outside lib/<abi>/.", WHY_NATIVE)
                            isUnder(name, "lib") ->
                                violation("package.native-location", "$name is not a native library, but lib/ may only hold those.", WHY_NATIVE)
                            content == Content.ZIP ->
                                zip.getInputStream(entry).use { nestedCode(it, Budget(), depth = 1) }?.let { found ->
                                    violation("package.nested-code", "$name is an archive that holds $found.", WHY_NESTED)
                                }
                        }
                    }
                }
            }
            // The platform loads classes.dex, classes2.dex, … up to the first gap; a DEX after a gap is only there
            // to be loaded some other way (or was slipped in as a Java resource).
            for ((group, numbers) in slots) {
                val expected = (1..numbers.size).toSet()
                if (numbers != expected) {
                    violation(
                        "package.dex-location",
                        "the DEX files ${if (group.isEmpty()) "at the root" else "of module $group"} are not classes.dex, " +
                            "classes2.dex, … without a gap: ${numbers.sorted().map { if (it == 1) "classes.dex" else "classes$it.dex" }}.",
                        WHY_DEX,
                    )
                }
            }
        } catch (e: NestedLimit) {
            violation("package.unreadable", "cannot be scanned completely: ${e.message}.", WHY_UNREADABLE)
        } catch (e: Exception) {
            violation("package.unreadable", "cannot be scanned for code (${e.javaClass.simpleName}: ${e.message}).", WHY_UNREADABLE)
        }
        out.fact("code: $dex DEX file(s) in DEX slots, $native native librar(ies) on the list, 16 KB aligned")
        return out.result()
    }

    /** `lib/…` at the APK root, or `<module>/lib/…` in an AAB. */
    private fun isUnder(name: String, dir: String): Boolean {
        val segments = name.split('/')
        return segments.firstOrNull() == dir || (segments.size > 2 && segments[1] == dir)
    }

    private fun classify(head: ByteArray): Content {
        fun starts(vararg magic: Int) = head.size >= magic.size && magic.indices.all { (head[it].toInt() and 0xff) == magic[it] }
        return when {
            starts(0x64, 0x65, 0x78, 0x0a) -> Content.DEX // "dex\n"
            starts(0x63, 0x64, 0x65, 0x78) || starts(0x64, 0x65, 0x79, 0x0a) || starts(0x76, 0x64, 0x65, 0x78) ||
                starts(0x6f, 0x61, 0x74, 0x0a) -> Content.OTHER_DEX // cdex, dey\n (odex), vdex, oat\n
            starts(0x7f, 0x45, 0x4c, 0x46) -> Content.ELF // OAT files are ELF too
            starts(0x50, 0x4b, 0x03, 0x04) || starts(0x50, 0x4b, 0x05, 0x06) -> Content.ZIP
            else -> Content.OTHER
        }
    }

    /** Null when every LOAD segment is aligned to at least 16 KB; else what is wrong. Malformed ELF is wrong. */
    internal fun elfProblem(bytes: ByteArray): String? {
        if (bytes.size < 52) return "truncated ELF header"
        val buffer = ByteBuffer.wrap(bytes).order(if (bytes[5].toInt() == 2) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
        val is64 = when (bytes[4].toInt()) {
            1 -> false
            2 -> true
            else -> return "unknown ELF class ${bytes[4]}"
        }
        if (is64 && bytes.size < 64) return "truncated ELF header"
        val phoff = if (is64) buffer.getLong(32) else (buffer.getInt(28).toLong() and 0xffffffffL)
        val phentsize = buffer.getShort(if (is64) 54 else 42).toInt() and 0xffff
        val phnum = buffer.getShort(if (is64) 56 else 44).toInt() and 0xffff
        if (phnum == 0) return "no program headers"
        if (phentsize < (if (is64) 56 else 32) || phoff < 0 || phoff + phnum.toLong() * phentsize > bytes.size) {
            return "program headers out of range"
        }
        var loads = 0
        for (i in 0 until phnum) {
            val at = (phoff + i.toLong() * phentsize).toInt()
            if (buffer.getInt(at) != 1) continue // PT_LOAD
            loads++
            val align = if (is64) buffer.getLong(at + 48) else (buffer.getInt(at + 28).toLong() and 0xffffffffL)
            if (align < MIN_LOAD_ALIGNMENT || align and (align - 1) != 0L) {
                return "LOAD segment $i is aligned to $align bytes, not at least 16 KB"
            }
        }
        return if (loads == 0) "no LOAD segment" else null
    }

    private class Budget(var entries: Int = 0, var bytes: Long = 0)

    private class NestedLimit(message: String) : Exception(message)

    /** The first code found inside a nested archive, or null. Caps as [ArchiveScanner]. */
    private fun nestedCode(input: InputStream, budget: Budget, depth: Int): String? {
        if (depth > ArchiveScanner.MAX_DEPTH) throw NestedLimit("archives nested more than ${ArchiveScanner.MAX_DEPTH} deep")
        val zip = ZipInputStream(input)
        while (true) {
            val entry = zip.nextEntry ?: break
            if (++budget.entries > ArchiveScanner.MAX_ENTRIES) throw NestedLimit("more than ${ArchiveScanner.MAX_ENTRIES} entries")
            if (entry.isDirectory) continue
            val lower = entry.name.lowercase()
            val head = zip.readNBytes(8)
            budget.bytes += head.size
            val content = classify(head)
            when {
                content == Content.DEX || content == Content.OTHER_DEX || CODE_SUFFIXES.any { lower.endsWith(it) } ->
                    return "DEX or ART code (${entry.name})"
                content == Content.ELF || lower.endsWith(".so") -> return "native code (${entry.name})"
                content == Content.ZIP -> {
                    val rest = java.io.SequenceInputStream(head.inputStream(), zip)
                    nestedCode(NonClosing(rest), budget, depth + 1)?.let { return "$it in ${entry.name}" }
                }
            }
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) break
                budget.bytes += read
                if (budget.bytes > ArchiveScanner.MAX_BYTES) throw NestedLimit("more than ${ArchiveScanner.MAX_BYTES} decompressed bytes")
            }
        }
        return null
    }

    private class NonClosing(input: InputStream) : java.io.FilterInputStream(input) {
        override fun close() = Unit
    }

    private const val WHY_DEX = "Only the DEX files the platform loads at install (classes*.dex at the APK root) may ship. DEX " +
        "anywhere else can only run through dynamic code loading, which 00 §4 forbids."
    private const val WHY_NATIVE = "No native code unless a spec accepts it (00 §4). Only lib/<abi>/ is loaded by the platform; " +
        "a library elsewhere can only run through dynamic loading."
    private const val WHY_ALIGNMENT = "All native libraries must be 16 KB page aligned (00 §4)."
    private const val WHY_NESTED = "Code inside an archive inside the package can only run through dynamic code loading (00 §4)."
    private const val WHY_UNREADABLE = "What cannot be read cannot be shown to be free of loadable code."
}
