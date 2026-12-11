package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import studio.catdad.jr.buildlogic.SecurityAllowList
import studio.catdad.jr.buildlogic.security.Fixtures.KNOWN_SAFE_PERMISSIONS
import studio.catdad.jr.buildlogic.security.Fixtures.allowlist
import studio.catdad.jr.buildlogic.security.Fixtures.audit
import studio.catdad.jr.buildlogic.security.Fixtures.manifestXml
import studio.catdad.jr.buildlogic.security.Fixtures.rules

/**
 * `<queries>` (package visibility) is default deny: 00-shared-platform §9.2 as amended on 2026-12-09 (WP-C07 security
 * review, MEDIUM 2). Only the text-to-speech engine query of `:core:speech` is known-safe; every other `<package>`,
 * `<provider>` and `<intent>` query needs a `catdadSecurity { queries }` entry; what the audit cannot read exactly as
 * the platform does can never be allowlisted.
 */
class QueriesAuditTest {

    private val tts = intent("""<action android:name="android.intent.action.TTS_SERVICE" />""")

    private fun intent(children: String) = "<intent>$children</intent>"

    private fun action(name: String) = """<action android:name="android.intent.action.$name" />"""

    private fun category(name: String) = """<category android:name="android.intent.category.$name" />"""

    private fun withQueries(vararg entries: String, application: Boolean = true): String =
        manifestXml(topLevel = KNOWN_SAFE_PERMISSIONS.takeIf { application }.orEmpty() + "<queries>${entries.joinToString("")}</queries>", application = application)

    private fun allow(vararg entries: String): Allowlist = allowlist(*entries.map { AllowCategory.QUERY to it }.toTypedArray())

    private fun queryRules(result: AuditResult): List<String> = result.rules().filter { it.endsWith("-query") }

    // --- The known-safe entry ---------------------------------------------------------------------------------------

    @Test
    fun `the text-to-speech engine query of core speech is known-safe`() {
        val result = audit(withQueries(tts))
        assertEquals(emptyList<Violation>(), result.violations)
        assertTrue(
            "  - intent action=android.intent.action.TTS_SERVICE  [known-safe §9.2: text-to-speech engines, from :core:speech]" in result.facts,
            result.facts.toString(),
        )
        assertTrue(result.usedAllowlistEntries.isEmpty())
    }

    @Test
    fun `a manifest without queries says so`() {
        val result = audit(manifestXml())
        assertEquals(emptyList<Violation>(), result.violations)
        assertTrue("queries: (none)" in result.facts, result.facts.toString())
    }

    @Test
    fun `an allowlist entry for the known-safe query is never used`() {
        // So the allowlist.unused rule removes it: known-safe entries need no exception.
        val result = audit(withQueries(tts), allowlist = allow("intent action=android.intent.action.TTS_SERVICE"))
        assertEquals(emptyList<Violation>(), result.violations)
        assertTrue(result.usedAllowlistEntries.isEmpty())
    }

    @Test
    fun `the TTS action with anything added is not the known-safe entry`() {
        val ttsAction = """<action android:name="android.intent.action.TTS_SERVICE" />"""
        val withCategory = audit(withQueries(intent(ttsAction + category("DEFAULT"))))
        assertEquals(listOf("manifest.unlisted-query"), withCategory.rules())
        assertTrue(
            "intent action=android.intent.action.TTS_SERVICE category=android.intent.category.DEFAULT" in withCategory.violations.single().what,
        )
        for (data in listOf("""<data android:scheme="https" />""", """<data android:mimeType="*/*" />""", """<data android:host="example.com" />""")) {
            assertEquals(listOf("manifest.unlisted-query"), audit(withQueries(intent(ttsAction + data))).rules(), data)
        }
        // More than the audit accepts: these cannot even be allowlisted.
        assertEquals(listOf("manifest.malformed-query"), audit(withQueries(intent(ttsAction + ttsAction))).rules())
        assertEquals(listOf("manifest.malformed-query"), audit(withQueries("""<intent android:priority="1">$ttsAction</intent>""")).rules())
        assertEquals(listOf("manifest.malformed-query"), audit(withQueries(intent(ttsAction + """<data android:scheme="https" android:path="/x" />"""))).rules())
        // A different action that only starts the same way.
        assertEquals(
            listOf("manifest.unlisted-query"),
            audit(withQueries(intent("""<action android:name="android.intent.action.TTS_SERVICE_X" />"""))).rules(),
        )
    }

    // --- Default deny: <package>, <provider>, any other <intent> ----------------------------------------------------

    @Test
    fun `a package query fails unless allowlisted`() {
        val xml = withQueries(tts, """<package android:name="com.example.other" />""")
        val result = audit(xml)
        assertEquals(listOf("manifest.unlisted-query"), result.rules())
        val violation = result.violations.single()
        assertEquals("Package-visibility query not allowed for this module: package com.example.other", violation.what)
        assertTrue("""catdadSecurity { queries.allow("package com.example.other", reason = "<spec section>") }""" in violation.fix, violation.fix)
        assertTrue("§9.2" in violation.spec)

        val allowed = audit(xml, allowlist = allow("package com.example.other"))
        assertEquals(emptyList<Violation>(), allowed.violations)
        assertEquals(setOf("queries:package com.example.other"), allowed.usedAllowlistEntries)
        assertTrue("  - package com.example.other  [allowlisted: test reason]" in allowed.facts, allowed.facts.toString())

        // An entry for another package, or of another kind, permits nothing.
        assertEquals(listOf("manifest.unlisted-query"), audit(xml, allowlist = allow("package com.example.another")).rules())
        assertEquals(listOf("manifest.unlisted-query"), audit(xml, allowlist = allow("provider com.example.other")).rules())
        assertEquals(
            listOf("manifest.unlisted-query"),
            audit(xml, allowlist = allowlist(AllowCategory.PERMISSION to "package com.example.other")).rules(),
        )
    }

    @Test
    fun `a provider query fails unless allowlisted, each authority on its own`() {
        val one = withQueries("""<provider android:authorities="com.example.documents" />""")
        assertEquals(listOf("manifest.unlisted-query"), audit(one).rules())
        assertEquals("Package-visibility query not allowed for this module: provider com.example.documents", audit(one).violations.single().what)
        assertEquals(emptyList<Violation>(), audit(one, allowlist = allow("provider com.example.documents")).violations)

        // The platform splits the list on ';' and adds one query for each authority.
        val two = withQueries("""<provider android:authorities="com.example.documents;com.example.photos" />""")
        assertEquals(listOf("manifest.unlisted-query", "manifest.unlisted-query"), audit(two).rules())
        val half = audit(two, allowlist = allow("provider com.example.documents"))
        assertEquals(listOf("Package-visibility query not allowed for this module: provider com.example.photos"), half.violations.map { it.what })
        assertEquals(emptyList<Violation>(), audit(two, allowlist = allow("provider com.example.documents", "provider com.example.photos")).violations)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // The launcher's queries (04 §7.2) and some others: the element's children | the entry.
            "MAIN+LAUNCHER| intent action=android.intent.action.MAIN category=android.intent.category.LAUNCHER",
            "MAIN| intent action=android.intent.action.MAIN",
            "VIEW+BROWSABLE+https| intent action=android.intent.action.VIEW category=android.intent.category.BROWSABLE scheme=https",
            "SENDTO+mailto| intent action=android.intent.action.SENDTO scheme=mailto",
            "OPEN_DOCUMENT+any| intent action=android.intent.action.OPEN_DOCUMENT mimeType=*/*",
            "VIEW+host| intent action=android.intent.action.VIEW scheme=https host=example.com",
            "scheme-only| intent scheme=market",
        ],
    )
    fun `every other intent query fails unless allowlisted`(case: String, entry: String) {
        val children = when (case) {
            "MAIN+LAUNCHER" -> action("MAIN") + category("LAUNCHER")
            "MAIN" -> action("MAIN")
            "VIEW+BROWSABLE+https" -> action("VIEW") + category("BROWSABLE") + """<data android:scheme="https" />"""
            "SENDTO+mailto" -> action("SENDTO") + """<data android:scheme="mailto" />"""
            "OPEN_DOCUMENT+any" -> action("OPEN_DOCUMENT") + """<data android:mimeType="*/*" />"""
            "VIEW+host" -> action("VIEW") + """<data android:scheme="https" android:host="example.com" />"""
            "scheme-only" -> """<data android:scheme="market" />"""
            else -> error(case)
        }
        val xml = withQueries(tts, intent(children))
        val denied = audit(xml)
        assertEquals(listOf("manifest.unlisted-query"), denied.rules())
        assertEquals("Package-visibility query not allowed for this module: $entry", denied.violations.single().what)

        val allowed = audit(xml, allowlist = allow(entry))
        assertEquals(emptyList<Violation>(), allowed.violations)
        assertEquals(setOf("queries:$entry"), allowed.usedAllowlistEntries)
    }

    @Test
    fun `an intent query is the same entry however its children are ordered and split`() {
        val entry = "intent action=android.intent.action.VIEW category=android.intent.category.BROWSABLE " +
            "category=android.intent.category.DEFAULT scheme=https host=example.com mimeType=text/plain"
        val spellings = listOf(
            action("VIEW") + category("BROWSABLE") + category("DEFAULT") +
                """<data android:scheme="https" android:host="example.com" android:mimeType="text/plain" />""",
            """<data android:mimeType="text/plain" />""" + category("DEFAULT") + """<data android:host="example.com" />""" +
                action("VIEW") + """<data android:scheme="https" />""" + category("BROWSABLE"),
        )
        for (children in spellings) {
            assertEquals(listOf(QueryInfo(entry)), Fixtures.parse(withQueries(intent(children))).queries, children)
        }
    }

    @Test
    fun `every queries element is read and an entry is reported once`() {
        val xml = manifestXml(
            topLevel = KNOWN_SAFE_PERMISSIONS + "<queries>$tts</queries>" +
                """<queries><package android:name="com.example.other" /></queries>""" +
                """<queries>$tts<package android:name="com.example.other" /><package android:name="com.example.third" /></queries>""",
        )
        assertEquals(
            listOf("package com.example.other", "package com.example.third").map { "Package-visibility query not allowed for this module: $it" },
            audit(xml).violations.map { it.what },
        )
    }

    @Test
    fun `queries are judged in every kind of module, debuggable or not`() {
        for (kind in ModuleKind.entries) {
            // A library's merged manifest has no <application>; its queries end up in every app that uses it.
            val application = kind != ModuleKind.LIBRARY
            for (debuggable in listOf(false, true)) {
                val clean = audit(withQueries(tts, application = application), kind = kind, debuggable = debuggable)
                assertEquals(emptyList<String>(), queryRules(clean), "$kind debuggable=$debuggable")
                assertTrue(clean.facts.any { "TTS_SERVICE  [known-safe" in it })

                val planted = withQueries(tts, """<package android:name="com.example.other" />""", application = application)
                assertEquals(listOf("manifest.unlisted-query"), queryRules(audit(planted, kind = kind, debuggable = debuggable)), "$kind debuggable=$debuggable")
                val allowed = audit(planted, kind = kind, debuggable = debuggable, allowlist = allow("package com.example.other"))
                assertEquals(emptyList<String>(), queryRules(allowed), "$kind debuggable=$debuggable")
            }
        }
    }

    // --- What the audit cannot read exactly as the platform does ----------------------------------------------------

    @ParameterizedTest
    @ValueSource(
        strings = [
            // Not one of the three elements. The platform skips <foo> but still reads the <package> inside it.
            """<foo />""",
            """<foo><package android:name="com.example.hidden" /></foo>""",
            """<queries><package android:name="com.example.hidden" /></queries>""",
            // Nested where nothing belongs: the platform reads the inner element as one more query.
            """<package android:name="com.example.other"><intent><action android:name="android.intent.action.MAIN" /></intent></package>""",
            """<provider android:authorities="com.example.documents"><package android:name="com.example.hidden" /></provider>""",
            """<intent><action android:name="android.intent.action.VIEW" /><package android:name="com.example.hidden" /></intent>""",
            """<intent><action android:name="android.intent.action.VIEW" /><uri-relative-filter-group /></intent>""",
            // Missing, empty or unreadable values.
            """<package />""",
            """<package android:name="" />""",
            """<package name="com.example.other" />""",
            """<package android:name="@string/other_package" />""",
            """<package android:name="com.example other" />""",
            """<provider />""",
            """<provider android:authorities=";" />""",
            """<provider android:authorities="@string/authority" />""",
            """<intent><action /></intent>""",
            """<intent><action android:name="android.intent.action.VIEW" /><category /></intent>""",
            // A value with a space would read like two parts of an entry.
            """<intent><action android:name="android.intent.action.TTS_SERVICE category=x" /></intent>""",
            // Attributes that are not part of a query.
            """<package android:name="com.example.other" android:exported="true" />""",
            """<package android:name="com.example.other" android:featureFlag="some.flag" />""",
            """<provider android:authorities="com.example.documents" android:name="x" />""",
            """<intent android:priority="5"><action android:name="android.intent.action.VIEW" /></intent>""",
            """<intent><action android:name="android.intent.action.VIEW" android:featureFlag="some.flag" /></intent>""",
            """<intent><action android:name="android.intent.action.VIEW" /><data android:scheme="https" android:pathPrefix="/a" /></intent>""",
            """<intent><action android:name="android.intent.action.VIEW" /><data android:scheme="https" android:port="80" /></intent>""",
            """<intent><action android:name="android.intent.action.VIEW" /><data android:mimeGroup="g" /></intent>""",
            // Intents the platform refuses.
            """<intent><action android:name="android.intent.action.VIEW" /><action android:name="android.intent.action.SEND" /></intent>""",
            """<intent><action android:name="android.intent.action.VIEW" /><data android:scheme="http" /><data android:scheme="https" /></intent>""",
            """<intent><data android:mimeType="image/png" /><data android:mimeType="image/jpeg" /></intent>""",
            """<intent><category android:name="android.intent.category.LAUNCHER" /></intent>""",
            """<intent />""",
        ],
    )
    fun `an entry the audit cannot read exactly fails and cannot be allowlisted`(entry: String) {
        val xml = withQueries(tts, entry)
        val model = Fixtures.parse(xml)
        val malformed = model.queries.filter { it.problem != null }
        assertEquals(1, malformed.size, model.queries.toString())

        val result = audit(xml)
        assertEquals(listOf("manifest.malformed-query"), result.rules())
        val violation = result.violations.single()
        assertTrue(violation.what.startsWith("A <queries> entry that the audit cannot judge: ${malformed.single().entry} ("), violation.what)
        assertTrue("This cannot be allowlisted" in violation.fix)

        // Naming the entry in the allowlist changes nothing, and the allowlist entry stays unused.
        val allowed = audit(xml, allowlist = allow(malformed.single().entry))
        assertEquals(listOf("manifest.malformed-query"), allowed.rules())
        assertTrue(allowed.usedAllowlistEntries.isEmpty())
    }

    @Test
    fun `the problem says what is wrong`() {
        fun problem(entry: String): String = Fixtures.parse(withQueries(entry)).queries.single().problem.orEmpty()
        assertTrue("<foo> is not a <queries> entry" in problem("<foo />"))
        assertEquals("<package> has no android:name", problem("<package />"))
        assertEquals("<package> contains <intent>", problem("""<package android:name="a.b"><intent /></package>"""))
        assertEquals(
            "<data> has android:pathPrefix, which the audit does not accept on a <queries> entry",
            problem(intent(action("VIEW") + """<data android:scheme="https" android:pathPrefix="/a" />""")),
        )
        assertEquals(
            "android:name of <package> is a resource reference (@string/p); the audit needs the literal value",
            problem("""<package android:name="@string/p" />"""),
        )
        assertEquals("<intent> has more than one action (the platform refuses the manifest)", problem(intent(action("VIEW") + action("SEND"))))
    }

    @Test
    fun `tools attributes are merge instructions and do not change an entry`() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" xmlns:tools="http://schemas.android.com/tools" package="p.q">
                <queries>
                    <intent tools:node="merge"><action android:name="android.intent.action.TTS_SERVICE" tools:ignore="x" /></intent>
                    <package android:name="com.example.other" tools:node="remove" />
                </queries>
            </manifest>"""
        assertEquals(
            listOf(QueryInfo("intent action=android.intent.action.TTS_SERVICE"), QueryInfo("package com.example.other")),
            Fixtures.parse(xml).queries,
        )
    }

    // --- Compiled manifests (the APK and AAB check): an attribute is what its resource id says ----------------------

    private val android = SecurityPolicy.ANDROID_NS

    private fun attr(name: String, value: String, id: Int?) = XmlAttr(android, name, value, id)

    private fun node(name: String, attributes: List<XmlAttr> = emptyList(), vararg children: XmlNode) =
        XmlNode(null, name, attributes, children.toList())

    private fun compiled(vararg queries: XmlNode): ManifestModel = ManifestParser.parse(
        XmlNode(null, "manifest", listOf(XmlAttr(null, "package", "p.q")), listOf(node("queries", emptyList(), *queries))),
        compiled = true,
    )

    private fun compiledAction(name: String) = node("action", listOf(attr("name", name, NAME)))

    @Test
    fun `a compiled manifest gives the same entries`() {
        val model = compiled(
            node("intent", emptyList(), compiledAction("android.intent.action.TTS_SERVICE")),
            node("package", listOf(attr("name", "com.example.other", NAME))),
            node("provider", listOf(attr("authorities", "com.example.documents", AUTHORITIES))),
            node(
                "intent", emptyList(),
                compiledAction("android.intent.action.VIEW"),
                node("data", listOf(attr("mimeType", "text/plain", MIME_TYPE), attr("scheme", "https", SCHEME), attr("host", "example.com", HOST))),
            ),
        )
        assertEquals(emptyList<String>(), model.namespaceProblems)
        assertEquals(
            listOf(
                QueryInfo("intent action=android.intent.action.TTS_SERVICE"),
                QueryInfo("package com.example.other"),
                QueryInfo("provider com.example.documents"),
                QueryInfo("intent action=android.intent.action.VIEW scheme=https host=example.com mimeType=text/plain"),
            ),
            model.queries,
        )
        val result = ManifestAuditor.audit(model, ManifestPolicy(ModuleKind.LIBRARY, debuggable = false, allowlist = Allowlist.NONE, targetSdk = Fixtures.TARGET_SDK))
        assertEquals(listOf("manifest.unlisted-query", "manifest.unlisted-query", "manifest.unlisted-query"), queryRules(result))
    }

    @Test
    fun `a compiled attribute with a framework id the audit has no name for is refused`() {
        // The string pool calls it "scheme", but the platform reads resource id 0x0101002a: android:path.
        val forged = compiled(
            node("intent", emptyList(), compiledAction("android.intent.action.VIEW"), node("data", listOf(attr("scheme", "https", PATH)))),
        )
        val query = forged.queries.single()
        assertTrue("carries the framework attribute" in query.problem.orEmpty() && "which the audit does not know" in query.problem.orEmpty(), query.toString())
        val result = ManifestAuditor.audit(
            forged,
            ManifestPolicy(ModuleKind.LIBRARY, debuggable = false, allowlist = allow("intent action=android.intent.action.VIEW scheme=https"), targetSdk = Fixtures.TARGET_SDK),
        )
        assertEquals(listOf("manifest.malformed-query"), queryRules(result))

        // The same on the entry itself: an unknown framework attribute next to the name.
        val extra = compiled(node("package", listOf(attr("label", "x", 0x01010001), attr("name", "com.example.other", NAME))))
        assertTrue("which the audit does not know" in extra.queries.single().problem.orEmpty())
    }

    @Test
    fun `a compiled attribute is named by its resource id, whatever the string pool says`() {
        // Called "mimeType" in the string pool, but it carries the id of android:scheme: the platform reads a scheme.
        val model = compiled(
            node("intent", emptyList(), compiledAction("android.intent.action.VIEW"), node("data", listOf(attr("mimeType", "https", SCHEME)))),
        )
        assertEquals("intent action=android.intent.action.VIEW scheme=https", model.queries.single().entry)
        assertTrue(model.namespaceProblems.any { "carries the resource id of android:scheme" in it }, model.namespaceProblems.toString())
    }

    // --- The allowlist DSL --------------------------------------------------------------------------------------------

    @Test
    fun `a queries allowlist entry needs a name and a reason like every other`() {
        assertEquals(null, SecurityAllowList.validate("queries", "package com.example.other", "04 §7.2"))
        assertTrue("a reason is required" in SecurityAllowList.validate("queries", "package com.example.other", " ").orEmpty())
        assertTrue("must not be blank" in SecurityAllowList.validate("queries", " ", "04 §7.2").orEmpty())
        assertEquals("queries", AllowCategory.QUERY.dslName)
        assertEquals("queries:package com.example.other", AllowCategory.QUERY.key("package com.example.other"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "package com.example.other",
            "provider com.example.documents",
            "intent action=android.intent.action.MAIN",
            "intent action=android.intent.action.MAIN category=android.intent.category.HOME",
            "intent action=android.intent.action.VIEW category=android.intent.category.BROWSABLE category=android.intent.category.DEFAULT scheme=https",
            "intent action=android.intent.action.VIEW scheme=https host=example.com mimeType=text/plain",
            "intent action=android.intent.action.OPEN_DOCUMENT mimeType=*/*",
            "intent scheme=market",
            "intent mimeType=image/*",
        ],
    )
    fun `an allowlist entry in the form the audit prints is accepted`(entry: String) {
        assertEquals(null, SecurityAllowList.validate("queries", entry, "04 §7.2"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            // Not what the audit prints, so the entry could never match anything.
            "com.example.other",
            "android.intent.action.MAIN",
            "<package android:name=\"com.example.other\" />",
            "package",
            "package com.example.other com.example.third",
            "provider com.example.documents;com.example.photos",
            "intent",
            "intent android.intent.action.MAIN",
            "intent category=android.intent.category.LAUNCHER action=android.intent.action.MAIN",
            "intent action=android.intent.action.MAIN action=android.intent.action.VIEW",
            "intent action=android.intent.action.VIEW category=b category=a",
            "intent action=android.intent.action.VIEW mimeType=text/plain scheme=https",
            "intent action=android.intent.action.VIEW pathPrefix=/a",
            "intent  action=android.intent.action.MAIN",
            "Package com.example.other",
        ],
    )
    fun `an allowlist entry in any other form is refused where it is written`(entry: String) {
        val problem = SecurityAllowList.validate("queries", entry, "04 §7.2").orEmpty()
        assertTrue("A queries entry must be written the way the failure message and the security report print it" in problem, problem)
        assertTrue("got \"$entry\"" in problem, problem)
    }

    @Test
    fun `every entry the audit prints for a readable query has the form the allowlist accepts`() {
        val entries = Fixtures.parse(
            withQueries(
                tts,
                """<package android:name="com.example.other" />""",
                """<provider android:authorities="com.example.documents;com.example.photos" />""",
                intent(action("VIEW") + category("DEFAULT") + category("BROWSABLE") + """<data android:scheme="https" android:host="example.com" />"""),
                intent("""<data android:mimeType="image/*" />"""),
                intent(category("LAUNCHER") + action("MAIN")),
            ),
        ).queries
        assertEquals(7, entries.size)
        for (query in entries) {
            assertEquals(null, query.problem, query.entry)
            assertTrue(QueryInfo.isEntryForm(query.entry), query.entry)
        }
    }

    private companion object {
        // android.R.attr of android-37.1 (javap -constants android.R$attr).
        const val NAME = 0x01010003
        const val AUTHORITIES = 0x01010018
        const val MIME_TYPE = 0x01010026
        const val SCHEME = 0x01010027
        const val HOST = 0x01010028
        const val PATH = 0x0101002a
    }
}
