package studio.catdad.jr.core.storage

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** File primitives shared by this module. All of them block: call them on an IO dispatcher. */
internal object FileOps {

    /** Suffix of the temp files that [writeTemp] creates next to their target. */
    const val TEMP_SUFFIX: String = ".tmp"

    /**
     * Writes [writer]'s bytes to a new temp file in [target]'s folder (created if missing), flushes, `fsync`s and
     * closes it, and returns it. The caller renames it over the target with [moveAtomically] or deletes it. The temp
     * file is deleted if anything fails.
     */
    @Throws(IOException::class)
    fun writeTemp(target: File, writer: (FileOutputStream) -> Unit): File {
        val dir = target.absoluteFile.parentFile ?: throw IOException("no parent folder")
        ensureDirectory(dir)
        val temp = File(dir, ".${target.name}.${SafeNames.randomHex(8)}$TEMP_SUFFIX")
        var done = false
        try {
            FileOutputStream(temp).use { out ->
                writer(out)
                out.flush()
                out.fd.sync()
            }
            done = true
            return temp
        } finally {
            if (!done) temp.delete()
        }
    }

    /**
     * Renames [from] to [to] in one step, replacing [to] if it exists (`rename(2)` on Android). Both must be in the
     * same folder or at least on the same file system.
     */
    @Throws(IOException::class)
    fun moveAtomically(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    /**
     * Moves [from] to [to] (a file or a whole folder), atomically when the file system allows it. [to] must not exist.
     */
    @Throws(IOException::class)
    fun move(from: File, to: File) {
        if (exists(to)) throw IOException("target exists")
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath())
        }
    }

    /**
     * Best effort `fsync` of a folder, so that a rename in it survives a power cut. The rename is atomic either way:
     * after a crash the folder holds the old file or the new one, never a mix.
     */
    fun syncDirectory(dir: File) {
        try {
            val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(fd)
            } finally {
                Os.close(fd)
            }
        } catch (e: ErrnoException) {
            // Not possible on this file system or platform; the data itself was synced before the rename.
        }
    }

    @Throws(IOException::class)
    fun ensureDirectory(dir: File) {
        if (dir.isDirectory) return
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("cannot create folder")
    }

    /** True if [file] exists, without following a symlink. */
    fun exists(file: File): Boolean = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    /** True if [file] is a regular file, without following a symlink. */
    fun isRegularFile(file: File): Boolean = Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    /** True if [file] is a folder, without following a symlink. */
    fun isDirectory(file: File): Boolean = Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    /**
     * Deletes [file], and for a folder everything in it. A symlink is deleted itself, never followed. Returns false if
     * something could not be deleted.
     */
    fun deleteRecursively(file: File): Boolean {
        val root = file.toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return true
        return try {
            Files.walkFileTree(
                root,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.deleteIfExists(path)
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(path: Path, exc: IOException): FileVisitResult {
                        Files.deleteIfExists(path)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        if (exc != null) throw exc
                        Files.deleteIfExists(dir)
                        return FileVisitResult.CONTINUE
                    }
                },
            )
            true
        } catch (e: IOException) {
            false
        }
    }

    /** Size and file count of [file] (a file or a folder), counting at most [maxFiles] files. Symlinks are not followed. */
    fun measure(file: File, maxFiles: Int): Pair<Long, Int> {
        var bytes = 0L
        var files = 0
        try {
            Files.walkFileTree(
                file.toPath(),
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                        bytes += attrs.size()
                        files++
                        return if (files >= maxFiles) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(path: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
                },
            )
        } catch (e: IOException) {
            // Report what could be measured.
        }
        return bytes to files
    }

    /** All bytes of [file], or null if it has more than [limit] bytes. */
    @Throws(IOException::class)
    fun readAtMost(file: File, limit: Int): ByteArray? = FileInputStream(file).use { it.readAtMost(limit) }
}

/** All bytes of this stream, or null as soon as there are more than [limit]. Does not close the stream. */
@Throws(IOException::class)
internal fun InputStream.readAtMost(limit: Int): ByteArray? {
    require(limit >= 0)
    val out = ByteArrayOutputStream(minOf(limit, 8 * 1024))
    val buffer = ByteArray(8 * 1024)
    var total = 0L
    while (true) {
        val want = minOf(buffer.size.toLong(), limit + 1L - total).toInt()
        val read = read(buffer, 0, want)
        if (read < 0) break
        total += read
        if (total > limit) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

/** [bytes] as UTF-8, or null if they are not valid UTF-8 (no replacement characters). */
internal fun decodeUtf8Strictly(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (e: CharacterCodingException) {
    null
}

/**
 * The JSON configuration for everything this module reads (00 §8.3): unknown keys ignored, nothing lenient, no
 * special floating-point values, no structured map keys, no coercion and no polymorphism (generated serializers only).
 */
internal val StrictJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = false
    allowSpecialFloatingPointValues = false
    allowStructuredMapKeys = false
    coerceInputValues = false
    prettyPrint = false
}

/** Generated names: this module never uses a name it was given by a file, a ZIP entry or a content provider. */
internal object SafeNames {

    private val random = SecureRandom()

    /**
     * Keys and generated file names: 1–64 characters `a-z 0-9 . _ -`, starting with a letter or digit and not ending
     * with a dot. They are safe as a single path segment on every file system.
     */
    private val KEY = Regex("[a-z0-9][a-z0-9._-]{0,63}")

    /** App names in public file names and folders (`SketchPad`): a letter, then letters and digits, at most 32. */
    private val APP_NAME = Regex("[A-Za-z][A-Za-z0-9]{0,31}")

    /** Names of exported files (`SketchPad_20261208_101500.png`): letters, digits, `_` and `-`, then one extension. */
    private val PUBLIC_FILE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}[.][a-z0-9]{1,8}")

    private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)

    fun isKey(value: String): Boolean = KEY.matches(value) && !value.endsWith(".")

    fun isAppName(value: String): Boolean = APP_NAME.matches(value)

    fun isShareFileName(value: String): Boolean = PUBLIC_FILE_NAME.matches(value)

    /** `<app>_<yyyyMMdd_HHmmss>.<extension>` (00 §8.5), in [zone]. */
    fun timestamped(appName: String, instant: Instant, zone: ZoneId, extension: String): String {
        require(isAppName(appName)) { "invalid app name" }
        require(isKey(extension)) { "invalid extension" }
        return "${appName}_${TIMESTAMP.format(instant.atZone(zone))}.$extension"
    }

    /** [bytes] random bytes (SecureRandom) as lowercase hex. */
    fun randomHex(bytes: Int): String {
        val raw = ByteArray(bytes)
        synchronized(random) { random.nextBytes(raw) }
        return raw.joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xFF) }
    }
}
