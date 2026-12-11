package studio.catdad.jr.core.storage.share

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.StrictMode
import android.os.strictmode.Violation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Clock

/**
 * StrictMode around the real share flow (00 §8.6, WP-C04 acceptance): with `detectImplicitUriPermissionGrant`,
 * `detectContentUriWithoutPermission` and `detectFileUriExposure` on, starting the share sheet is clean. Robolectric
 * runs the platform's own `Instrumentation.execStartActivity` (`migrateExtraStreamToClipData` and
 * `prepareToLeaveProcess`), and the negative controls prove the detectors fire in this environment.
 */
@RunWith(RobolectricTestRunner::class)
class ShareStrictModeTest {

    private val violations = mutableListOf<Violation>()
    private val context = RuntimeEnvironment.getApplication()
    private val authority = ShareUriProvider.authority(context)
    private val activity: Activity by lazy { Robolectric.buildActivity(Activity::class.java).setup().get() }

    private fun violationNames() = violations.map { it.javaClass.simpleName }

    @Before
    fun enableStrictMode() {
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectImplicitUriPermissionGrant()
                .detectContentUriWithoutPermission()
                .detectFileUriExposure()
                .penaltyListener({ it.run() }) { violations += it }
                .build(),
        )
    }

    @After
    fun resetStrictMode() {
        StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX)
    }

    @Test
    fun `starting the share sheet is clean`() {
        val root = File(context.cacheDir, ShareCache.DIRECTORY_NAME)
        val sharer = Sharer(ShareCache(root, Dispatchers.IO) { 0L }, "SketchPad", Clock.systemUTC()) { file ->
            Uri.parse("content://$authority/share/${file.parentFile!!.name}/${file.name}")
        }
        val outcome = runBlocking { sharer.prepare(ShareFormat.PNG, { true }) { it.write(byteArrayOf(1, 2, 3)) } }
        val chooser = (outcome as ShareOutcome.Ready).chooser

        activity.startActivity(chooser)

        assertEquals(emptyList<String>(), violationNames())
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, started.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun `control - a stream without an explicit grant is an implicit grant violation`() {
        val uri = Uri.parse("content://$authority/share/x/y.png")
        activity.startActivity(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri))
        assertEquals(listOf("ImplicitUriPermissionGrantViolation"), violationNames())
    }

    @Test
    fun `control - a content URI without any grant is a violation`() {
        // Another authority: Robolectric would ask our own FileProvider for the type of a share URI.
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("content://com.example.gallery/media/1")))
        assertEquals(listOf("ContentUriWithoutPermissionViolation"), violationNames())
    }

    @Test
    fun `control - a file URI is a violation`() {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.fromFile(File(context.cacheDir, "share/x/y.png"))))
        assertEquals(listOf("FileUriExposedViolation"), violationNames())
    }
}
