package studio.catdad.jr.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The log stays out of every backup (00-shared-platform §8.8: "exclude … diagnostics"; WP-C06 scope 2): the app
 * template's backup rules (every app copies them; :sample's TemplatesTest keeps the copy identical) have an `<include>`
 * in every section, so only the included paths are backed up, and none of them reaches `filesDir/diagnostics/`.
 * No explicit `<exclude>` is needed for it (lint requires each exclude to sit inside an include). The crash-loop state
 * is in `noBackupFilesDir`, which Android never backs up; no rule may include it either.
 */
class BackupRulesTest {

    private val template = File("../../templates/app/src/main/res/xml/data_extraction_rules.xml")

    private fun sections(): List<Element> {
        assertTrue("run from the module directory: ${template.absolutePath}", template.isFile)
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isNamespaceAware = false
        }
        val root = factory.newDocumentBuilder().parse(template).documentElement
        assertEquals("data-extraction-rules", root.tagName)
        return (0 until root.childNodes.length).map { root.childNodes.item(it) }.filterIsInstance<Element>()
    }

    private fun Element.rules(tag: String): List<Pair<String, String>> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }.map { it.getAttribute("domain") to it.getAttribute("path") }
    }

    /** Whether a rule for ([domain], [path]) covers [folder] of `filesDir` (or the app's no-backup folder). */
    private fun reaches(domain: String, path: String, folder: String, inFiles: Boolean = true): Boolean {
        val normal = path.trim().removePrefix("./").trimEnd('/').let { if (it == ".") "" else it }
        val target = if (inFiles) folder else "no_backup/$folder"
        val rootTarget = if (inFiles) "files/$folder" else "no_backup/$folder"
        return when (domain) {
            "file" -> inFiles && (normal.isEmpty() || target == normal || target.startsWith("$normal/") || normal.startsWith("$target/"))
            "root" -> normal.isEmpty() || rootTarget == normal || rootTarget.startsWith("$normal/") || normal.startsWith("$rootTarget/")
            else -> false
        }
    }

    @Test
    fun noBackupOrTransferSectionReachesTheLogOrTheCrashLoopState() {
        val sections = sections()
        assertEquals(
            listOf("cloud-backup", "device-transfer", "cross-platform-transfer"),
            sections.map { it.tagName },
        )
        for (section in sections) {
            val includes = section.rules("include")
            assertTrue("${section.tagName} has includes (without one, everything would be copied)", includes.isNotEmpty())
            for ((domain, path) in includes) {
                assertTrue(
                    "${section.tagName}: <include domain=\"$domain\" path=\"$path\"> reaches filesDir/${Diagnostics.DIRECTORY_NAME}",
                    !reaches(domain, path, Diagnostics.DIRECTORY_NAME),
                )
                assertTrue(
                    "${section.tagName}: <include domain=\"$domain\" path=\"$path\"> reaches the crash-loop state",
                    !reaches(domain, path, CrashLoopDetector.DIRECTORY_NAME, inFiles = false),
                )
            }
        }
    }

    @Test
    fun theReachCheckSeesWhatWouldIncludeTheLog() {
        // The positive control: rules that would back the log up are seen.
        for ((domain, path) in listOf("file" to ".", "file" to "", "file" to "diagnostics", "file" to "diagnostics/log-0.jsonl", "root" to ".", "root" to "files", "root" to "files/diagnostics")) {
            assertTrue("$domain:$path", reaches(domain, path, Diagnostics.DIRECTORY_NAME))
        }
        for ((domain, path) in listOf("file" to "creations", "file" to "datastore", "database" to ".", "sharedpref" to ".", "file" to "diagnostics-old")) {
            assertTrue("$domain:$path", !reaches(domain, path, Diagnostics.DIRECTORY_NAME))
        }
        assertTrue(reaches("root", "no_backup", CrashLoopDetector.DIRECTORY_NAME, inFiles = false))
    }
}
