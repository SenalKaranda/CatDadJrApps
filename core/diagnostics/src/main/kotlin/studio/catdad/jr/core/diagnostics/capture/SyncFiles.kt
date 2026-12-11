package studio.catdad.jr.core.diagnostics.capture

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Blocking, crash-safe writes of small files for the paths that cannot suspend: the uncaught-exception handler (a
 * pending crash record) and the crash-loop state. `AtomicFiles` of :core:storage does the same for everything else, but
 * only from a coroutine (it locks with a `Mutex` and switches to its IO dispatcher), which a crashing thread must not
 * rely on: the handler writes synchronously and then lets the process die.
 *
 * The bytes go to a temp file next to the target, which is flushed, `fsync`ed and closed, then renamed over the target in
 * one step; after a crash or a power cut the folder holds the old file or the new one, never a part of either.
 */
internal object SyncFiles {

    /** Suffix of the temp files [write] leaves behind if the process dies between writing and renaming. */
    const val TEMP_SUFFIX: String = ".tmp"

    /** Writes the first [length] bytes of [bytes] to [target] (temp file, fsync, atomic rename, folder sync). */
    @Throws(IOException::class)
    fun write(target: File, bytes: ByteArray, length: Int = bytes.size) {
        val dir = target.absoluteFile.parentFile ?: throw IOException("no folder")
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("cannot create the folder")
        val temp = File(dir, "." + target.name + TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes, 0, length)
                out.flush()
                out.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(dir)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /** Best effort `fsync` of [dir], so that the rename survives a power cut (the rename is atomic either way). */
    private fun syncDirectory(dir: File) {
        try {
            val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(fd)
            } finally {
                Os.close(fd)
            }
        } catch (e: Exception) {
            // ErrnoException where the file system cannot sync a folder; the data itself was synced before the rename.
        }
    }
}
