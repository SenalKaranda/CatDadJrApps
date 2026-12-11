package studio.catdad.jr.core.storage.zip

import java.util.Locale

/**
 * The only entry names this module reads or writes: relative paths of `/`-separated segments, each made of
 * `A-Z a-z 0-9 . _ -` and not made of dots only. That rules out absolute paths, `..`, backslashes, drive letters
 * (`:`), NUL and every other control or non-ASCII character in one rule; CatDad formats need nothing else.
 */
internal object ZipNames {

    /** The name in [raw], or null if it breaks a rule. A trailing `/` marks a folder entry. */
    fun decode(raw: ByteArray, limits: ZipLimits): String? {
        if (raw.isEmpty() || raw.size > limits.maxNameBytes) return null
        for (byte in raw) if (!isAllowedByte(byte.toInt() and 0xFF)) return null
        val name = String(raw, Charsets.US_ASCII)
        return name.takeIf { hasValidSegments(it, limits) }
    }

    /** True if [name] is a valid file (not folder) entry name. */
    fun isFileName(name: String, limits: ZipLimits): Boolean {
        if (name.isEmpty() || name.endsWith("/")) return false
        if (name.length > limits.maxNameBytes) return false
        if (!name.all { it.code < 0x80 && isAllowedByte(it.code) }) return false
        return hasValidSegments(name, limits)
    }

    private fun isAllowedByte(b: Int): Boolean =
        b in 'a'.code..'z'.code || b in 'A'.code..'Z'.code || b in '0'.code..'9'.code ||
            b == '.'.code || b == '_'.code || b == '-'.code || b == '/'.code

    private fun hasValidSegments(name: String, limits: ZipLimits): Boolean {
        if (name.startsWith("/")) return false
        val path = name.removeSuffix("/")
        if (path.isEmpty()) return false
        val segments = path.split('/')
        if (segments.size > limits.maxNameDepth) return false
        return segments.all { segment -> segment.isNotEmpty() && segment.any { it != '.' } }
    }
}

/**
 * Entry names seen so far, ignoring case: catches duplicates (`a.png`, `A.png`) and names that are both a file and a
 * folder (`a` and `a/b`), whatever their order.
 */
internal class ZipPathSet {
    private val files = HashSet<String>()
    private val explicitFolders = HashSet<String>()
    private val folders = HashSet<String>()

    /** Adds [name] (a trailing `/` marks a folder); false if it clashes with an earlier name. */
    fun add(name: String): Boolean {
        val isFolder = name.endsWith("/")
        val path = name.removeSuffix("/").lowercase(Locale.ROOT)
        val parents = buildList {
            var index = path.indexOf('/')
            while (index >= 0) {
                add(path.substring(0, index))
                index = path.indexOf('/', index + 1)
            }
        }
        if (parents.any { it in files }) return false
        if (isFolder) {
            if (path in files || !explicitFolders.add(path)) return false
            folders += path
        } else {
            if (path in files || path in folders) return false
            files += path
        }
        folders += parents
        return true
    }
}
