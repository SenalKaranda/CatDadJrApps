package studio.catdad.jr.core.storage.share

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import studio.catdad.jr.core.storage.FileOps
import studio.catdad.jr.core.storage.SafeNames
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import java.io.File
import java.io.OutputStream
import java.time.Clock

/** What an export is; its MIME type and the extension of its generated name. */
enum class ShareFormat(val mimeType: String, val extension: String) {
    PNG("image/png", "png"),
    GIF("image/gif", "gif"),
    WEBP("image/webp", "webp"),
    ZIP("application/zip", "zip"),
    ;

    /** `<App>_<yyyyMMdd_HHmmss>.<ext>`: no child's name or text (00 §8.5, §8.6). */
    fun fileName(appName: String, clock: Clock): String = SafeNames.timestamped(appName, clock.instant(), clock.zone, extension)
}

/**
 * The parent gate in front of every share (00 §6.5, §8.6, §9.4). `:core:parental` (WP-C02) provides the
 * implementation: it shows the PIN gate unless the parent turned the per-use PIN off for sharing, and returns true
 * only if sharing may go ahead. [Sharer] calls it before it writes anything.
 */
fun interface ShareGate {
    suspend fun approve(): Boolean
}

/** What [Sharer.prepare] produced. */
sealed interface ShareOutcome {
    /** Start [chooser] from the activity (`startActivity(chooser)`). Nothing is deleted when the sheet returns. */
    data class Ready(val chooser: Intent) : ShareOutcome

    /** The [ShareGate] said no; nothing was written. */
    data object Denied : ShareOutcome

    /** Writing the export failed; [error] says why. */
    data class Failed(val error: StorageError) : ShareOutcome
}

/** The content URI of an export in `cacheDir/share/`. */
fun interface ShareUriProvider {
    fun uriFor(file: File): Uri

    companion object {
        /** The app's FileProvider authority, as the library manifest declares it: `${applicationId}.fileprovider`. */
        fun authority(context: Context): String = context.packageName + ".fileprovider"

        /** URIs from the FileProvider that this library's manifest declares. */
        fun fileProvider(context: Context): ShareUriProvider {
            val appContext = context.applicationContext
            return ShareUriProvider { file -> FileProvider.getUriForFile(appContext, authority(appContext), file) }
        }
    }
}

/**
 * The share intents (00 §8.6): `ACTION_SEND` with the content URI in both `EXTRA_STREAM` and `ClipData`, and
 * `FLAG_GRANT_READ_URI_PERMISSION` as the only flag, wrapped by `Intent.createChooser` (which copies the ClipData and
 * the read grant to the chooser). Never a write, persistable or prefix grant, never a `file://` URI, no
 * `PendingIntent`, and nothing taken from another intent.
 */
object ShareIntents {

    /** The `ACTION_SEND` intent for [uri]. */
    fun send(uri: Uri, mimeType: String): Intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData(ClipDescription(null, arrayOf(mimeType)), ClipData.Item(uri))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** The system share sheet for [uri]; [title] is a string resource of the app, never user content. */
    fun chooser(uri: Uri, mimeType: String, title: CharSequence?): Intent = Intent.createChooser(send(uri, mimeType), title)
}

/**
 * The whole share flow (00 §8.6): [ShareGate] first, then the export is written to `cacheDir/share/<random>/<App>_<time>.<ext>`
 * ([ShareCache]), exposed through the FileProvider and wrapped in the share sheet intent ([ShareIntents]).
 *
 * **Feature gate:** the Share button exists only while `common.share` is on (`CommonFeatures.Share`); callers check it
 * again before calling. **Parent gate:** pass WP-C02's [ShareGate].
 */
class Sharer internal constructor(
    private val cache: ShareCache,
    private val appName: String,
    private val clock: Clock,
    private val uris: ShareUriProvider,
) {
    init {
        require(SafeNames.isAppName(appName)) { "invalid app name" }
    }

    /**
     * Asks [gate], writes the export with [write] and returns the chooser to start. [chooserTitle] is an app string
     * (or null for the system's default title).
     */
    suspend fun prepare(
        format: ShareFormat,
        gate: ShareGate,
        chooserTitle: CharSequence? = null,
        write: (OutputStream) -> Unit,
    ): ShareOutcome {
        if (!gate.approve()) return ShareOutcome.Denied
        val file = when (val written = cache.write(format.fileName(appName, clock), write)) {
            is StorageResult.Success -> written.value
            is StorageResult.Failure -> return ShareOutcome.Failed(written.error)
        }
        val uri = try {
            uris.uriFor(file)
        } catch (e: IllegalArgumentException) {
            // The file is outside the FileProvider's paths: a configuration error, never shared.
            file.parentFile?.let(FileOps::deleteRecursively)
            return ShareOutcome.Failed(StorageError.Io)
        }
        return ShareOutcome.Ready(ShareIntents.chooser(uri, format.mimeType, chooserTitle))
    }

    companion object {
        /** The app's sharer for app [appName] (letters and digits, e.g. `SketchPad`), using [cache] for its exports. */
        fun create(context: Context, appName: String, cache: ShareCache, clock: Clock = Clock.systemDefaultZone()): Sharer =
            Sharer(cache, appName, clock, ShareUriProvider.fileProvider(context))
    }
}
