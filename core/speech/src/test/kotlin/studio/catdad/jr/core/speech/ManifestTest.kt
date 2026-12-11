package studio.catdad.jr.core.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The library manifest, which every app merges (00-shared-platform §9.1, §9.2, §13 WP-C07): exactly one `<queries>`
 * entry, the TTS service intent, and nothing else. No permission (in particular no `QUERY_ALL_PACKAGES`), no
 * component, no `<package>` or `<provider>` query.
 */
class ManifestTest {

    private val manifest: Element by lazy {
        val file = File("src/main/AndroidManifest.xml")
        assertTrue("manifest not found from ${File("").absolutePath}", file.isFile)
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filter { it.nodeType == Node.ELEMENT_NODE }.map { it as Element }

    private fun Element.describe(): String =
        tagName + (0 until attributes.length).joinToString("") { " ${attributes.item(it).nodeName}=${attributes.item(it).nodeValue}" }

    @Test
    fun theOnlyEntryIsTheTtsServiceQuery() {
        assertEquals("manifest", manifest.tagName)
        assertEquals("no attribute but the namespace", listOf("xmlns:android"), (0 until manifest.attributes.length).map { manifest.attributes.item(it).nodeName })
        val top = manifest.children()
        assertEquals("one <queries> and nothing else (no permission, no component)", listOf("queries"), top.map { it.tagName })

        val queries = top.single().children()
        assertEquals("one intent query, no <package> or <provider>", listOf("intent"), queries.map { it.tagName })
        val intent = queries.single().children()
        assertEquals(listOf("action android:name=android.intent.action.TTS_SERVICE"), intent.map { it.describe() })
    }

    @Test
    fun theQueryIsTheEngineIntentOfTextToSpeech() {
        // The literal in the manifest is the constant TextToSpeech uses to find engines (checked against the SDK).
        val action = manifest.getElementsByTagName("action").item(0) as Element
        assertEquals(android.speech.tts.TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE, action.getAttributeNS(ANDROID, "name"))
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
