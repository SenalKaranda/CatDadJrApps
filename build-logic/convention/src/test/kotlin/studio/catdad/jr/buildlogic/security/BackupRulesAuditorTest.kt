package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import studio.catdad.jr.buildlogic.security.Fixtures.rules

/** 00-shared-platform §6.6, §8.8, §9.6 check 4. */
class BackupRulesAuditorTest {

    private val includes = """
        <include domain="file" path="creations" />
        <include domain="file" path="datastore" />
        <include domain="database" path="." />"""
    private val exclude = """<exclude domain="file" path="datastore/parental.pb" />"""

    private fun rules(
        cloud: String? = includes + exclude,
        transfer: String? = includes + exclude,
        crossPlatform: String? = includes + exclude,
        crossPlatformAttributes: String = """ platform="ios"""",
        cloudAttributes: String = """ disableIfNoEncryptionCapabilities="true"""",
        extra: String = "",
    ): String = buildString {
        append("<data-extraction-rules>")
        if (cloud != null) append("<cloud-backup$cloudAttributes>$cloud</cloud-backup>")
        if (transfer != null) append("<device-transfer>$transfer</device-transfer>")
        if (crossPlatform != null) append("<cross-platform-transfer$crossPlatformAttributes>$crossPlatform</cross-platform-transfer>")
        append(extra)
        append("</data-extraction-rules>")
    }

    private fun audit(xml: String): AuditResult = BackupRulesAuditor.audit("res/xml/rules.xml", xml.byteInputStream())

    @Test
    fun `the template passes`() {
        val template = Fixtures.template("src/main/res/xml/data_extraction_rules.xml")
        val result = template.inputStream().use { BackupRulesAuditor.audit(template.name, it) }
        assertEquals(emptyList<Violation>(), result.violations)
    }

    @Test
    fun `equivalent rules pass`() {
        assertEquals(emptyList<Violation>(), audit(rules()).violations)
    }

    @Test
    fun `missing parental_pb exclusion fails for cloud backup`() {
        val result = audit(rules(cloud = includes))
        // Named exclusion missing AND the default DataStore location becomes reachable.
        assertEquals(listOf("backup.pin-not-excluded", "backup.pin-reachable"), result.rules())
        val violation = result.violations.first()
        assertTrue("<cloud-backup> does not exclude parental.pb" in violation.what)
        assertTrue("§8.8" in violation.spec && "§6.6" in violation.spec)
        assertTrue("<exclude domain=\"file\" path=\"datastore/parental.pb\"/>" in violation.fix)
    }

    @Test
    fun `missing parental_pb exclusion fails for device transfer`() {
        val result = audit(rules(transfer = includes))
        assertEquals(listOf("backup.pin-not-excluded", "backup.pin-reachable"), result.rules())
        assertTrue(result.violations.all { "<device-transfer>" in it.what })
    }

    @Test
    fun `an exclusion is required even when no include could reach the file`() {
        val narrow = """<include domain="file" path="creations" />"""
        assertEquals(listOf("backup.pin-not-excluded"), audit(rules(cloud = narrow)).rules())
    }

    @Test
    fun `a missing section fails because that mode would copy everything`() {
        assertEquals(listOf("backup.section-missing"), audit(rules(cloud = null)).rules())
        assertEquals(listOf("backup.section-missing"), audit(rules(transfer = null)).rules())
        assertEquals(listOf("backup.section-missing"), audit(rules(crossPlatform = null)).rules())
        assertEquals(List(3) { "backup.section-missing" }, audit("<data-extraction-rules/>").rules())
    }

    @Test
    fun `duplicate sections fail`() {
        val xml = rules(extra = "<device-transfer>$includes$exclude</device-transfer>")
        assertEquals(listOf("backup.duplicate-section"), audit(xml).rules())
    }

    @Test
    fun `cloud backup must require encryption`() {
        assertEquals(listOf("backup.encryption-flag"), audit(rules(cloudAttributes = "")).rules())
        assertEquals(
            listOf("backup.encryption-flag"),
            audit(rules(cloudAttributes = """ disableIfNoEncryptionCapabilities="false"""")).rules(),
        )
    }

    @Test
    fun `cross-platform transfer is required and judged like the other sections (WP-C01 review M4)`() {
        // UNCONFIRMED in the docs whether a missing section copies everything: required (fail-safe).
        val missing = audit(rules(crossPlatform = null))
        assertEquals(listOf("backup.section-missing"), missing.rules())
        assertTrue("UNCONFIRMED" in missing.violations.single().why)
        assertEquals(listOf("backup.pin-not-excluded", "backup.pin-reachable"), audit(rules(crossPlatform = includes)).rules())
        assertTrue("platform=" in audit(rules(crossPlatformAttributes = "")).violations.single().what)
        assertTrue("platform=" in audit(rules(crossPlatformAttributes = """ platform="android"""")).violations.single().what)
        val params = includes + exclude + """<platform-specific-params bundleId="x" teamId="y" contentVersion="0" />"""
        assertEquals(emptyList<Violation>(), audit(rules(crossPlatform = params)).violations)
    }

    @Test
    fun `other transfer sections are rejected`() {
        val xml = rules(extra = """<cloud-to-cloud-transfer>$includes$exclude</cloud-to-cloud-transfer>""")
        val result = audit(xml)
        assertEquals(listOf("backup.unknown-section"), result.rules())
        assertTrue("cloud-to-cloud-transfer" in result.violations.single().what)
    }

    @Test
    fun `exclude-only rules must cover every place the PIN file could be`() {
        // No <include>: everything is backed up, so excluding only the DataStore copy is not enough.
        val result = audit(rules(cloud = exclude))
        assertEquals(List(3) { "backup.pin-reachable" }, result.rules())
        assertTrue(result.violations.any { " file:parental.pb" in it.what })
        // Device-protected storage is a separate domain: the credential-protected exclude does not cover it.
        assertTrue(result.violations.any { " device_file:parental.pb" in it.what })
        assertTrue(result.violations.any { " device_file:datastore/parental.pb" in it.what })
    }

    @Test
    fun `including a whole storage root reaches the no-backup directory`() {
        val everything = """<include domain="root" path="." />$exclude"""
        val result = audit(rules(cloud = everything))
        assertTrue(result.rules().all { it == "backup.pin-reachable" })
        assertTrue(result.violations.any { "root:no_backup/parental.pb" in it.what })
        assertTrue(result.violations.any { "file:parental.pb" in it.what })
    }

    @Test
    fun `root and file domains are the same files`() {
        // root:files/datastore is filesDir/datastore.
        val viaRoot = """<include domain="root" path="files/datastore" />"""
        assertEquals(listOf("backup.pin-not-excluded", "backup.pin-reachable"), audit(rules(cloud = viaRoot)).rules())
        val excludedViaRoot = viaRoot + """<exclude domain="root" path="files/datastore/parental.pb" />"""
        assertEquals(emptyList<Violation>(), audit(rules(cloud = excludedViaRoot)).violations)
    }

    @Test
    fun `invalid rules fail instead of being skipped`() {
        for (bad in listOf(
            """<exclude domain="files" path="datastore/parental.pb" />""",
            """<exclude domain="file" path="../no_backup/parental.pb" />""",
            """<exclude domain="file" path="datastore/*.pb" />""",
            """<exclude domain="file" path="/datastore/parental.pb" />""",
            """<exclude domain="file" />""",
            """<exclude path="datastore/parental.pb" />""",
        )) {
            assertTrue("backup.invalid-rule" in audit(rules(cloud = includes + exclude + bad)).rules(), bad)
        }
        assertTrue("backup.invalid-rule" in audit(rules(cloud = "$includes$exclude<skip/>")).rules())
    }

    @Test
    fun `wrong root element and unreadable files fail`() {
        assertEquals(listOf("backup.not-data-extraction-rules"), audit("<full-backup-content/>").rules())
        assertEquals(listOf("backup.unreadable"), audit("<data-extraction-rules>").rules())
        assertEquals(
            listOf("backup.unreadable"),
            audit("""<!DOCTYPE x [<!ENTITY e "x">]><data-extraction-rules/>""").rules(),
        )
    }

    @Test
    fun `resource names are taken from xml references only`() {
        assertEquals("data_extraction_rules", BackupRulesAuditor.resourceName("@xml/data_extraction_rules"))
        assertNull(BackupRulesAuditor.resourceName("@raw/data_extraction_rules"))
        assertNull(BackupRulesAuditor.resourceName("data_extraction_rules"))
        assertNull(BackupRulesAuditor.resourceName("@xml/"))
    }
}
