package studio.catdad.jr.sample

import org.junit.Assert.assertEquals
import org.junit.Test
import studio.catdad.jr.core.testing.DiagnosticsCallGuard

/**
 * The positive control of the app template's guard (`AppGuardsTest`, the copy of `templates/app/src/test/kotlin/`):
 * read the same way (every class of the module, `packagePath = ""`), the sample's one `DiagLog` call is found, so the
 * guard is looking at the app's code (00-shared-platform §9.3, docs/build/README.md §3.6).
 */
class SampleDiagnosticsGuardTest {

    @Test
    fun diagnosticsCallsAreConstant() {
        val sites = DiagnosticsCallGuard.assertConstantArguments(MainActivity::class.java, packagePath = "")
        assertEquals("the sample's one DiagLog call is found", listOf(listOf("CatDadSample", "sample: diaglog")), sites.map { it.constants })
    }
}
