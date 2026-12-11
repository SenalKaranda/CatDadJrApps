package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import studio.catdad.jr.buildlogic.security.CompiledXml.Attr
import studio.catdad.jr.buildlogic.security.CompiledXml.Element
import studio.catdad.jr.buildlogic.security.CompiledXml.TYPE_INT_BOOLEAN
import studio.catdad.jr.buildlogic.security.CompiledXml.TYPE_INT_DEC
import studio.catdad.jr.buildlogic.security.CompiledXml.TYPE_INT_HEX
import studio.catdad.jr.buildlogic.security.CompiledXml.TYPE_REFERENCE
import studio.catdad.jr.buildlogic.security.CompiledXml.element
import studio.catdad.jr.buildlogic.security.CompiledXml.string
import studio.catdad.jr.buildlogic.security.CompiledXml.typed
import studio.catdad.jr.buildlogic.security.Fixtures.TARGET_SDK
import studio.catdad.jr.buildlogic.security.Fixtures.audit
import studio.catdad.jr.buildlogic.security.Fixtures.manifestXml
import studio.catdad.jr.buildlogic.security.Fixtures.rules

/**
 * `manifest.target-sdk` (WP-C07 re-review, NIT 3): a manifest that ships targets the catalog's `android-targetSdk`,
 * in the merged text manifest and in the compiled manifest of the APK and the AAB. Below 30 the platform does not
 * filter package visibility, so the `<queries>` default deny would mean nothing. A library's manifest has no target.
 */
class TargetSdkAuditTest {

    private fun usesSdk(attributes: String) = "\n    <uses-sdk $attributes />"

    private fun target(value: String) = usesSdk("""android:minSdkVersion="36" android:targetSdkVersion="$value"""")

    private fun targetRules(result: AuditResult): List<String> = result.rules().filter { it == RULE }

    private fun message(result: AuditResult): String = result.violations.single { it.rule == RULE }.what

    // --- The merged (text) manifest ------------------------------------------------------------------------------------

    @Test
    fun `an app that targets the catalog level passes`() {
        val result = audit(manifestXml())
        assertEquals(emptyList<Violation>(), result.violations)
        assertTrue("targetSdkVersion: $TARGET_SDK" in result.facts, result.facts.toString())
    }

    @ParameterizedTest
    @ValueSource(strings = ["29", "30", "36", "38", "10000", "037", " 37", "37 ", "+37", "0x25", "37.0", "@integer/target", "CinnamonBun", ""])
    fun `an app that targets anything else fails`(value: String) {
        val result = audit(manifestXml(usesSdk = target(value)))
        assertEquals(listOf(RULE), result.rules())
        assertEquals("<uses-sdk> has android:targetSdkVersion=\"$value\"; it must be exactly \"37\".", message(result))
        val violation = result.violations.single()
        assertTrue("below that, <queries> means nothing and every installed app is visible" in violation.why, violation.why)
        assertTrue("android-targetSdk = 37" in violation.why, violation.why)
        assertTrue("This cannot be allowlisted." in violation.fix, violation.fix)
        assertEquals("00-shared-platform §2 (targetSdk), §9.2", violation.spec)
    }

    @Test
    fun `the level is the policy's, not a constant of the audit`() {
        assertEquals(emptyList<String>(), audit(manifestXml(usesSdk = target("38")), targetSdk = 38).rules())
        val result = audit(manifestXml(), targetSdk = 38)
        assertEquals("<uses-sdk> has android:targetSdkVersion=\"37\"; it must be exactly \"38\".", message(result))
    }

    @Test
    fun `a catalog level below 30 fails, even when the manifest agrees with it`() {
        // Package visibility is filtered from target level 30 on: a catalog that pins less would pass every
        // manifest that follows it and switch the filter off.
        for (level in listOf(29, 23, 1, 0, -1)) {
            val result = audit(manifestXml(usesSdk = target("$level")), targetSdk = level)
            assertEquals(listOf(RULE), result.rules(), "level $level")
            assertEquals("The level that every manifest must target, android-targetSdk = $level in gradle/libs.versions.toml, is below 30.", message(result))
            assertTrue("Set android-targetSdk in gradle/libs.versions.toml" in result.violations.single().fix, result.violations.single().fix)
        }
        assertEquals(emptyList<String>(), audit(manifestXml(usesSdk = target("30")), targetSdk = 30).rules())

        // A library, whose manifest names no level, fails with such a catalog as well.
        val library = audit(manifestXml(topLevel = "", application = false, usesSdk = usesSdk("""android:minSdkVersion="23"""")), ModuleKind.LIBRARY, targetSdk = 29)
        assertEquals(listOf(RULE), library.rules())
    }

    @Test
    fun `an app without a target level fails`() {
        // The platform then takes minSdkVersion as the target (ParsingPackageUtils.parseUsesSdk).
        val noTarget = audit(manifestXml(usesSdk = usesSdk("""android:minSdkVersion="36"""")))
        assertEquals(listOf(RULE), noTarget.rules())
        assertTrue("<uses-sdk> has no android:targetSdkVersion; it must be \"37\"." in message(noTarget), message(noTarget))

        val noElement = audit(manifestXml(usesSdk = ""))
        assertEquals(listOf(RULE), noElement.rules())
        assertTrue("The manifest has no <uses-sdk> element" in message(noElement), message(noElement))

        // An attribute that is not in the android namespace is not the one the platform reads.
        val plain = audit(manifestXml(usesSdk = usesSdk("""android:minSdkVersion="36" targetSdkVersion="37"""")))
        assertEquals(listOf(RULE), plain.rules())
        assertTrue("has no android:targetSdkVersion" in message(plain), message(plain))

        // A <uses-sdk> anywhere else is not the manifest's.
        val nested = audit(manifestXml(usesSdk = "", components = Fixtures.KNOWN_SAFE_COMPONENTS + target("37")))
        assertEquals(listOf(RULE), nested.rules())
        assertTrue("The manifest has no <uses-sdk> element" in message(nested), message(nested))
    }

    @Test
    fun `more than one uses-sdk element fails, whatever they say`() {
        for (pair in listOf(target("37") + target("29"), target("29") + target("37"), target("37") + target("37"))) {
            val result = audit(manifestXml(usesSdk = pair))
            assertTrue(targetRules(result).isNotEmpty() && result.rules().all { it == RULE }, result.rules().toString())
            assertTrue(result.violations.any { "The manifest has 2 <uses-sdk> elements" in it.what }, result.violations.toString())
        }
    }

    @Test
    fun `a library or a split has no target level, and one that is there must be the same`() {
        for (kind in listOf(ModuleKind.LIBRARY, ModuleKind.FEATURE)) {
            // What AGP writes into a library's merged manifest: the minimum level only.
            val library = audit(manifestXml(topLevel = "", application = false, usesSdk = usesSdk("""android:minSdkVersion="36"""")), kind)
            assertEquals(emptyList<Violation>(), library.violations)
            assertTrue("targetSdkVersion: (none; a library or a split takes the level of its app)" in library.facts, library.facts.toString())

            val none = audit(manifestXml(topLevel = "", application = false, usesSdk = ""), kind)
            assertEquals(emptyList<Violation>(), none.violations)
            assertTrue("targetSdkVersion: (no <uses-sdk>)" in none.facts, none.facts.toString())

            val same = audit(manifestXml(topLevel = "", application = false), kind)
            assertEquals(emptyList<Violation>(), same.violations)
            assertTrue("targetSdkVersion: 37" in same.facts, same.facts.toString())

            val other = audit(manifestXml(topLevel = "", application = false, usesSdk = target("29")), kind)
            assertEquals(listOf(RULE), other.rules())
            val two = audit(manifestXml(topLevel = "", application = false, usesSdk = target("37") + target("37")), kind)
            assertEquals(listOf(RULE), two.rules())
        }
    }

    // --- The compiled manifest (APK, AAB) ------------------------------------------------------------------------------

    private val min = typed("minSdkVersion", TYPE_INT_DEC, 36, MIN_SDK)

    private fun compiled(vararg usesSdk: Element, kind: ModuleKind = ModuleKind.APPLICATION): Pair<ManifestModel, AuditResult> {
        val bytes = CompiledXml.encode(Element("manifest", listOf(string("package", "p.q", ns = null)), usesSdk.toList() + element("application")))
        val (model, result) = PackageAuditor.audit("app.apk", bytes, ManifestPolicy(kind, debuggable = false, allowlist = Allowlist.NONE, targetSdk = TARGET_SDK))
        return model!! to result
    }

    private fun compiledTarget(vararg attributes: Attr) = compiled(element("uses-sdk", *attributes))

    @Test
    fun `a compiled app manifest that targets the catalog level passes`() {
        // What aapt2 writes: both levels as decimal integers, without raw strings.
        val (model, result) = compiledTarget(min, typed("targetSdkVersion", TYPE_INT_DEC, 37, TARGET))
        assertEquals(emptyList<String>(), model.namespaceProblems)
        assertEquals(listOf(UsesSdkInfo("37")), model.usesSdk)
        assertEquals(emptyList<String>(), targetRules(result))
        assertTrue("targetSdkVersion: 37" in result.facts, result.facts.toString())
    }

    @Test
    fun `a compiled app manifest that targets another level, or none, fails`() {
        for (level in listOf(29, 30, 36, 38, 0, -1)) {
            val (_, result) = compiledTarget(min, typed("targetSdkVersion", TYPE_INT_DEC, level, TARGET))
            assertEquals(listOf(RULE), targetRules(result), "level $level")
            assertEquals("<uses-sdk> has android:targetSdkVersion=\"$level\"; it must be exactly \"37\".", message(result))
        }
        assertTrue("<uses-sdk> has no android:targetSdkVersion" in message(compiledTarget(min).second))
        assertTrue("The manifest has no <uses-sdk> element" in message(compiled().second))
        val twice = compiled(
            element("uses-sdk", min, typed("targetSdkVersion", TYPE_INT_DEC, 37, TARGET)),
            element("uses-sdk", min, typed("targetSdkVersion", TYPE_INT_DEC, 37, TARGET)),
        ).second
        assertTrue(twice.violations.any { it.rule == RULE && "The manifest has 2 <uses-sdk> elements" in it.what }, twice.violations.toString())
    }

    @Test
    fun `a compiled target level must be a plain decimal integer under its own resource id`() {
        // A string is a codename to the platform, even "37"; any other type is taken as a number, whatever it is.
        val asString = compiledTarget(min, string("targetSdkVersion", "37", TARGET)).second
        assertEquals(listOf(RULE), targetRules(asString))
        assertTrue("android:targetSdkVersion is compiled as type 0x03, not as a decimal integer" in message(asString), message(asString))
        for ((type, data) in listOf(TYPE_INT_HEX to 37, TYPE_INT_BOOLEAN to 37, TYPE_REFERENCE to 0x7f010000)) {
            val result = compiledTarget(min, typed("targetSdkVersion", type, data, TARGET)).second
            assertEquals(listOf(RULE), targetRules(result), "type $type")
            assertTrue("not as a decimal integer" in message(result), message(result))
        }

        // 37 as the typed value, 29 as the raw string that the installer's first look reads.
        val (twoReadings, result) = compiledTarget(min, typed("targetSdkVersion", TYPE_INT_DEC, 37, TARGET, raw = "29"))
        assertEquals(listOf("manifest.foreign-namespace", RULE), result.rules().filter { it == RULE || it == "manifest.foreign-namespace" }.sorted())
        assertTrue("android:targetSdkVersion has the raw value \"29\" beside a typed value that is not a string" in message(result), message(result))
        assertEquals(1, twoReadings.namespaceProblems.size)

        // Named targetSdkVersion, but under a framework id the audit has no name for: the platform does not read it
        // as the target level (which is then the minimum level).
        val otherId = compiledTarget(min, typed("targetSdkVersion", TYPE_INT_DEC, 37, 0x01019999)).second
        assertEquals(listOf(RULE), targetRules(otherId))
        assertTrue("it carries the framework attribute" in message(otherId) && "which the audit does not know" in message(otherId), message(otherId))

        // Named minSdkVersion in the string pool, but it carries the id of targetSdkVersion: that is the target level.
        val (forged, forgedResult) = compiledTarget(typed("minSdkVersion", TYPE_INT_DEC, 29, TARGET))
        assertEquals(listOf(UsesSdkInfo("29")), forged.usesSdk)
        assertEquals(listOf(RULE), targetRules(forgedResult))
        assertTrue(forged.namespaceProblems.any { "carries the resource id of android:targetSdkVersion" in it }, forged.namespaceProblems.toString())

        // The right name without any resource id is not what the platform reads either.
        val (noId, noIdResult) = compiledTarget(min, typed("targetSdkVersion", TYPE_INT_DEC, 37))
        assertEquals(listOf(RULE), targetRules(noIdResult))
        assertTrue("does not carry its resource id" in message(noIdResult), message(noIdResult))
        assertTrue(noId.namespaceProblems.any { "is in the android namespace but has no framework resource id" in it }, noId.namespaceProblems.toString())
    }

    @Test
    fun `a compiled split manifest may have no target level`() {
        // A configuration split, judged as a feature. bundletool writes its <uses-sdk> with the minimum level only
        // (measured on :sample's APK set); no <uses-sdk> at all and the app's level pass too.
        assertEquals(emptyList<String>(), targetRules(compiled(kind = ModuleKind.FEATURE).second))
        assertEquals(emptyList<String>(), targetRules(compiled(element("uses-sdk", min), kind = ModuleKind.FEATURE).second))
        val same = compiled(element("uses-sdk", min, typed("targetSdkVersion", TYPE_INT_DEC, 37, TARGET)), kind = ModuleKind.FEATURE).second
        assertEquals(emptyList<String>(), targetRules(same))
        val other = compiled(element("uses-sdk", min, typed("targetSdkVersion", TYPE_INT_DEC, 29, TARGET)), kind = ModuleKind.FEATURE).second
        assertEquals(listOf(RULE), targetRules(other))
    }

    private companion object {
        const val RULE = "manifest.target-sdk"

        // android.R.attr of android-37.1 (javap -constants android.R$attr).
        const val MIN_SDK = 0x0101020c
        const val TARGET = 0x01010270
    }
}
