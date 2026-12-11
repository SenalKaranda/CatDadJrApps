package studio.catdad.jr.core.storage.zip

import studio.catdad.jr.core.storage.SafeNames

/**
 * Caps for reading one ZIP container (00 §8.3). Every app may narrow or widen them for its own format, as its spec
 * says (SketchPad `.ora`: 64 entries; PixelPad `.cdpx`: 600 entries, no ratio cap but an exact per-cel cap passed to
 * [SafeZipArchive.read]). The defaults are safe for any format.
 */
data class ZipLimits(
    /** Largest archive file accepted, in bytes. */
    val maxArchiveBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
    /** Most entries (files and folders), checked before the central directory is parsed. */
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    /** Largest uncompressed entry. Calls on [SafeZipArchive] can pass a lower cap per entry. */
    val maxEntryBytes: Long = DEFAULT_MAX_ENTRY_BYTES,
    /** Most bytes inflated from the archive in total, counted as they are produced, re-reads included. */
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    /**
     * Largest uncompressed/compressed ratio of an entry larger than [ratioGraceBytes], or null for no ratio cap (only
     * for formats whose specs replace it with exact per-entry caps).
     */
    val maxCompressionRatio: Int? = DEFAULT_MAX_COMPRESSION_RATIO,
    /** Entries up to this uncompressed size are exempt from the ratio cap (tiny files compress very well). */
    val ratioGraceBytes: Long = DEFAULT_RATIO_GRACE_BYTES,
    /** Longest entry name, in bytes. */
    val maxNameBytes: Int = DEFAULT_MAX_NAME_BYTES,
    /** Most path segments in an entry name (`a/b/c` has 3). */
    val maxNameDepth: Int = DEFAULT_MAX_NAME_DEPTH,
    /** Largest extra field of one header, in bytes. */
    val maxExtraFieldBytes: Int = DEFAULT_MAX_EXTRA_FIELD_BYTES,
    /** Largest comment (archive or entry), in bytes. */
    val maxCommentBytes: Int = DEFAULT_MAX_COMMENT_BYTES,
) {
    init {
        require(maxArchiveBytes in 22..0xFFFF_FFFFL) { "maxArchiveBytes out of range" }
        require(maxEntries in 0..0xFFFE) { "maxEntries out of range" }
        require(maxEntryBytes in 0..0xFFFF_FFFEL) { "maxEntryBytes out of range" }
        require(maxTotalBytes >= 0) { "maxTotalBytes out of range" }
        require(maxCompressionRatio == null || maxCompressionRatio >= 1) { "maxCompressionRatio out of range" }
        require(ratioGraceBytes >= 0) { "ratioGraceBytes out of range" }
        require(maxNameBytes in 1..0xFFFF) { "maxNameBytes out of range" }
        require(maxNameDepth >= 1) { "maxNameDepth out of range" }
        require(maxExtraFieldBytes in 0..0xFFFF) { "maxExtraFieldBytes out of range" }
        require(maxCommentBytes in 0..0xFFFF) { "maxCommentBytes out of range" }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 512
        const val DEFAULT_MAX_ENTRY_BYTES: Long = 32L * 1024 * 1024
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 64L * 1024 * 1024
        const val DEFAULT_MAX_ARCHIVE_BYTES: Long = 80L * 1024 * 1024
        const val DEFAULT_MAX_COMPRESSION_RATIO: Int = 100
        const val DEFAULT_RATIO_GRACE_BYTES: Long = 64L * 1024
        const val DEFAULT_MAX_NAME_BYTES: Int = 255
        const val DEFAULT_MAX_NAME_DEPTH: Int = 8
        const val DEFAULT_MAX_EXTRA_FIELD_BYTES: Int = 1024
        const val DEFAULT_MAX_COMMENT_BYTES: Int = 1024
    }
}

/**
 * The format's entry names (its spec), mapped to keys the caller chooses. The reader passes only names that already
 * passed every check (relative, `/`-separated segments of `A-Z a-z 0-9 . _ -`, no `.` or `..` segments), and uses the
 * key, never the name, from then on: as the handle for [SafeZipArchive.read] and as the file name in
 * [SafeZipArchive.extractAll]. Keys must be 1–64 characters `a-z 0-9 . _ -`, start with a letter or digit, not end
 * with a dot, and be unique; an invalid or repeated key rejects the archive.
 *
 * Patterns are fine (`data/layer(\d{1,3})\.png` → `layer-<n>`), as long as the key is built from checked parts.
 */
fun interface ZipEntryAllowlist {

    /** The key for the entry [name], or null if the format has no such entry. */
    fun keyFor(name: String): String?

    companion object {
        /** Exactly these entry names, each with its key. */
        fun of(vararg entries: Pair<String, String>): ZipEntryAllowlist = of(entries.toMap())

        /** Exactly these entry names (map keys), each with its key (map values). */
        fun of(entries: Map<String, String>): ZipEntryAllowlist {
            require(entries.keys.all { ZipNames.isFileName(it, DEFAULT_LIMITS) }) { "invalid entry name in allowlist" }
            require(entries.values.all(SafeNames::isKey)) { "invalid key in allowlist" }
            require(entries.values.toSet().size == entries.size) { "duplicate key in allowlist" }
            val copy = entries.toMap()
            return ZipEntryAllowlist { copy[it] }
        }

        private val DEFAULT_LIMITS = ZipLimits()
    }
}

/** What to do with an entry that is not in the [ZipEntryAllowlist]. */
enum class UnknownEntries {
    /** Reject the archive ([studio.catdad.jr.core.storage.Rejection.ZIP_UNEXPECTED_ENTRY]). The default. */
    REJECT,

    /** Ignore the entry: it is still checked (name, layout, headers) but never inflated. */
    SKIP,
}

/** How [ZipWriter] stores an entry. */
enum class ZipMethod {
    /** Uncompressed: for data that is already compressed (PNG, WebP) and for an OpenRaster `mimetype`. */
    STORED,

    /** Deflate. */
    DEFLATED,
}
