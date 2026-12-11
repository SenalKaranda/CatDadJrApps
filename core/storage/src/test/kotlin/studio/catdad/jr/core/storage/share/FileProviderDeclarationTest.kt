package studio.catdad.jr.core.storage.share

import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The FileProvider that this library's manifest declares (00 §8.6, §9.2): not exported, per-URI grants, `share/` only,
 * and the same element as `templates/app` (so the manifest merger folds an app's copy into it).
 */
@RunWith(RobolectricTestRunner::class)
class FileProviderDeclarationTest {

    private val context = RuntimeEnvironment.getApplication()

    // Unit tests run in the module folder (Gradle's default working directory); the build declares these as inputs.
    private val libraryManifest = File("src/main/AndroidManifest.xml")
    private val libraryPaths = File("src/main/res/xml/file_paths.xml")
    private val templateManifest = File("../../templates/app/src/main/AndroidManifest.xml")
    private val templatePaths = File("../../templates/app/src/main/res/xml/file_paths.xml")

    private fun provider(): ProviderInfo {
        @Suppress("DEPRECATION") // the ComponentInfoFlags overload is not implemented by Robolectric
        return context.packageManager.resolveContentProvider(ShareUriProvider.authority(context), PackageManager.GET_META_DATA)!!
    }

    @Test
    fun `the merged manifest has a private FileProvider with per-URI grants`() {
        val info = provider()
        assertEquals("androidx.core.content.FileProvider", info.name)
        assertEquals(context.packageName + ".fileprovider", info.authority)
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
        assertNull(info.readPermission)
        assertNull(info.writePermission)
    }

    @Test
    fun `its paths expose cacheDir share and nothing else`() {
        val parser = context.resources.getXml(provider().metaData.getInt("android.support.FILE_PROVIDER_PATHS"))
        val elements = mutableListOf<String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            val attributes = (0 until parser.attributeCount).map { "${parser.getAttributeName(it)}=${parser.getAttributeValue(it)}" }
            elements += (listOf(parser.name) + attributes).joinToString(" ")
        }
        assertEquals(listOf("paths", "cache-path name=share path=share/"), elements)
        assertEquals("share", ShareCache.DIRECTORY_NAME)
    }

    @Test
    fun `the declaration is the app template's, attribute for attribute`() {
        assertTrue("template not found from ${File("").absolutePath}", templateManifest.isFile)
        assertEquals(fileProviderOf(templateManifest), fileProviderOf(libraryManifest))
        assertArrayEquals(templatePaths.readBytes(), libraryPaths.readBytes())
    }

    @Test
    fun `the library manifest asks for no permission`() {
        val document = parse(libraryManifest)
        for (tag in listOf("uses-permission", "uses-permission-sdk-23", "permission")) {
            assertEquals(tag, 0, document.getElementsByTagName(tag).length)
        }
        // What the unit-test app merges in from AndroidX: only androidx.core's own signature permission.
        @Suppress("DEPRECATION")
        val requested = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        assertTrue(requested.toString(), requested.all { it == context.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" })
    }

    @Test
    fun `the real FileProvider maps share files and refuses everything else`() {
        // androidx FileProvider compares canonical paths with a hard-coded '/', so its mapping only works on
        // '/'-separated hosts (Linux, macOS, devices); on Windows this test is skipped.
        assumeTrue("FileProvider path matching needs a '/' file separator", File.separatorChar == '/')
        val uris = ShareUriProvider.fileProvider(context)
        val export = File(context.cacheDir, "share/0123456789abcdef0123456789abcdef/SketchPad_20261208_093005.png")
        export.parentFile!!.mkdirs()
        export.writeBytes(byteArrayOf(1))
        assertEquals(
            "content://${context.packageName}.fileprovider/share/0123456789abcdef0123456789abcdef/SketchPad_20261208_093005.png",
            uris.uriFor(export).toString(),
        )
        for (outside in listOf(File(context.filesDir, "creations/doc.json"), File(context.cacheDir, "import/x.spool"), File(context.cacheDir, "shared/x.png"))) {
            assertThrows(outside.path, IllegalArgumentException::class.java) { uris.uriFor(outside) }
        }
    }

    /** The FileProvider `<provider>` of [manifest]: its attributes and its children's, in a stable order. */
    private fun fileProviderOf(manifest: File): List<String> {
        val providers = parse(manifest).getElementsByTagName("provider")
        val element = (0 until providers.length).map { providers.item(it) as Element }
            .single { it.getAttributeNS(ANDROID, "name") == "androidx.core.content.FileProvider" }
        return describe(element)
    }

    private fun describe(element: Element): List<String> {
        val attributes = (0 until element.attributes.length).map { element.attributes.item(it) }
            .map { "${element.tagName}@{${it.namespaceURI}}${it.localName}=${it.nodeValue}" }
            .sorted()
        val children = (0 until element.childNodes.length).map { element.childNodes.item(it) }.filterIsInstance<Element>().flatMap(::describe)
        return attributes + children
    }

    private fun parse(file: File) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    }.newDocumentBuilder().parse(file)

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
