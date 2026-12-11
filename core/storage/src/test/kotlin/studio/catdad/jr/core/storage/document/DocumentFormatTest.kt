package studio.catdad.jr.core.storage.document

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success

/** The `manifest.json` contract of 00 §8.2 and its hardened parser (00 §8.3). */
@RunWith(RobolectricTestRunner::class)
class DocumentFormatTest {

    private val format = DocumentFormat("sketch", currentVersion = 2, migration = { from, json ->
        // v1 → v2 renamed "paper" to "paperId".
        if (from == 1) JsonObject(json - "paper" + ("paperId" to (json["paper"] ?: JsonPrimitive("plain")))) else null
    })

    /** A raw JSON literal for [manifest]. */
    private class Raw(val text: String) {
        override fun toString() = text
    }

    private fun manifest(
        format: String = "catdad.sketch",
        formatVersion: Any = 2,
        minReaderVersion: Any = 1,
        app: Any = "1.0.0",
        created: Any = 1_765_190_000_000L,
        modified: Any = 1_765_190_100_000L,
        extra: String = "",
    ): ByteArray {
        fun lit(v: Any) = if (v is String) "\"$v\"" else v.toString()
        return """{"format":"$format","formatVersion":${lit(formatVersion)},"minReaderVersion":${lit(minReaderVersion)},"app":${lit(app)},"created":${lit(created)},"modified":${lit(modified)}$extra}"""
            .toByteArray()
    }

    @Test
    fun `a current manifest opens with its own fields kept`() {
        val opened = format.parseManifest(manifest(extra = ""","paperId":"dots","layers":[1,2]""")).success()
        assertEquals(DocumentManifest("catdad.sketch", 2, 1, "1.0.0", 1_765_190_000_000L, 1_765_190_100_000L), opened.manifest)
        assertEquals("dots", opened.json["paperId"]!!.jsonPrimitive.content)
        assertFalse(opened.migrated)
        assertFalse(opened.fromNewerVersion)
    }

    @Test
    fun `encode and parse round-trip`() {
        val manifest = format.newManifest("1.2.3", 42L)
        val bytes = format.encodeManifest(manifest, buildJsonObject { put("paperId", JsonPrimitive("grid")) })
        assertEquals(
            """{"format":"catdad.sketch","formatVersion":2,"minReaderVersion":2,"app":"1.2.3","created":42,"modified":42,"paperId":"grid"}""",
            bytes.decodeToString(),
        )
        assertEquals(manifest, format.parseManifest(bytes).success().manifest)
    }

    @Test
    fun `an unknown major version is refused`() {
        format.parseManifest(manifest(formatVersion = 3, minReaderVersion = 3)).assertRejected(Rejection.VERSION_UNSUPPORTED)
        // Even if the rest of a future manifest looks different.
        format.parseManifest("""{"format":"catdad.sketch","formatVersion":9,"minReaderVersion":9,"created":"2030-01-01"}""".toByteArray())
            .assertRejected(Rejection.VERSION_UNSUPPORTED)
    }

    @Test
    fun `a newer minor version opens, flagged`() {
        val opened = format.parseManifest(manifest(formatVersion = 3, minReaderVersion = 2, extra = ""","newThing":true""")).success()
        assertTrue(opened.fromNewerVersion)
        assertEquals(3, opened.manifest.formatVersion)
        assertTrue("newThing" in opened.json)
    }

    @Test
    fun `older versions are migrated step by step`() {
        val opened = format.parseManifest(manifest(formatVersion = 1, minReaderVersion = 1, extra = ""","paper":"dots"""")).success()
        assertTrue(opened.migrated)
        assertEquals(1, opened.storedVersion)
        assertEquals(2, opened.manifest.formatVersion)
        assertEquals(2, opened.json["formatVersion"]!!.jsonPrimitive.int)
        assertEquals("dots", opened.json["paperId"]!!.jsonPrimitive.content)
        assertFalse("paper" in opened.json)
    }

    @Test
    fun `a failing migration is a typed failure`() {
        val noMigration = DocumentFormat("sketch", currentVersion = 2)
        noMigration.parseManifest(manifest(formatVersion = 1)).assertRejected(Rejection.MIGRATION_FAILED)
        val throwing = DocumentFormat("sketch", currentVersion = 2, migration = { _, _ -> error("bug") })
        throwing.parseManifest(manifest(formatVersion = 1)).assertRejected(Rejection.MIGRATION_FAILED)
        val breaking = DocumentFormat("sketch", currentVersion = 2, migration = { _, json -> JsonObject(json - "app") })
        breaking.parseManifest(manifest(formatVersion = 1)).assertRejected(Rejection.MIGRATION_FAILED)
    }

    @Test
    fun `the format id must be this app's`() {
        format.parseManifest(manifest(format = "catdad.pixelpad")).assertRejected(Rejection.FORMAT_MISMATCH)
        format.parseManifest(manifest(format = "CATDAD.SKETCH")).assertRejected(Rejection.FORMAT_MISMATCH)
        format.parseManifest(manifest(format = "catdad.sketch ")).assertRejected(Rejection.FORMAT_MISMATCH)
    }

    @Test
    fun `fields with wrong types or ranges are invalid`() {
        val invalid = listOf(
            manifest(formatVersion = "2"),
            manifest(formatVersion = 2.0),
            manifest(formatVersion = 0, minReaderVersion = 0),
            manifest(formatVersion = 1, minReaderVersion = 2),
            manifest(minReaderVersion = -1),
            manifest(formatVersion = Raw("2e0")),
            manifest(formatVersion = Raw("true")),
            manifest(formatVersion = Raw("null")),
            manifest(formatVersion = Raw("99999999999")),
            manifest(formatVersion = Raw("[2]")),
            manifest(app = Raw("{}")),
            manifest(app = 100),
            manifest(app = ""),
            manifest(app = "1.0\\n"),
            manifest(app = "x".repeat(65)),
            manifest(created = "yesterday"),
            manifest(created = -5),
            manifest(modified = 99_999_999_999_999_999L),
            manifest(modified = 1.5),
            """{"format":"catdad.sketch","formatVersion":2,"minReaderVersion":1}""".toByteArray(),
            """[1,2,3]""".toByteArray(),
            """"just a string"""".toByteArray(),
            """{"format":"catdad.sketch",""".toByteArray(),
            """{format:"catdad.sketch"}""".toByteArray(),
            "".toByteArray(),
        )
        for (bytes in invalid) format.parseManifest(bytes).assertRejected(Rejection.MANIFEST_INVALID)
    }

    @Test
    fun `a key twice in one object is invalid, wherever it is and however it is written`() {
        val duplicated = listOf(
            // JSON readers disagree on which copy wins: this one would see "catdad.pixelpad", another "catdad.sketch".
            manifest(extra = ""","format":"catdad.pixelpad""""),
            manifest(extra = ""","format":"catdad.sketch""""),
            manifest(extra = ""","\u0066ormat":"catdad.sketch""""),
            manifest(extra = ""","paper":{"id":"dots","id":"grid"}"""),
            manifest(extra = ""","layers":[{"n":1},{"n":2,"n":3}]"""),
        )
        for (bytes in duplicated) format.parseManifest(bytes).assertRejected(Rejection.MANIFEST_INVALID)
        // The same key in different objects, and keys inside string values, are fine.
        format.parseManifest(
            manifest(extra = ""","layers":[{"n":1},{"n":2}],"names":["format","format"],"note":"\"format\":1,{""""),
        ).success()
    }

    @Test
    fun `invalid UTF-8 and deep nesting are invalid, a big file is too large`() {
        format.parseManifest(manifest().copyOf() + byteArrayOf(0xC3.toByte())).assertRejected(Rejection.MANIFEST_INVALID)
        format.parseManifest(("[".repeat(20_000) + "]".repeat(20_000)).toByteArray()).assertRejected(Rejection.MANIFEST_INVALID)
        format.parseManifest(manifest(extra = ""","pad":"${"x".repeat(70_000)}"""")).assertRejected(Rejection.MANIFEST_TOO_LARGE)
        DocumentFormat("sketch", 2, maxManifestBytes = 256 * 1024).parseManifest(manifest(extra = ""","pad":"${"x".repeat(70_000)}""""))
            .success()
    }

    @Test
    fun `bad app ids and manifests are programming errors`() {
        assertThrows(IllegalArgumentException::class.java) { DocumentFormat("Sketch", 1) }
        assertThrows(IllegalArgumentException::class.java) { DocumentFormat("../x", 1) }
        assertThrows(IllegalArgumentException::class.java) { DocumentFormat("sketch", 0) }
        assertThrows(IllegalArgumentException::class.java) { format.encodeManifest(format.newManifest("1", 0).copy(format = "catdad.other")) }
        assertThrows(IllegalArgumentException::class.java) {
            format.encodeManifest(format.newManifest("1", 0), buildJsonObject { put("formatVersion", JsonPrimitive(99)) })
        }
    }
}
