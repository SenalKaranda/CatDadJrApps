package studio.catdad.jr.core.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the catdad.robolectric setup (WP-C03): Robolectric runs offline on the android-all jar that Gradle resolved
 * and verified, and its network resolver is not on the test classpath, so it cannot download anything.
 */
class RobolectricOfflineTest {

    @Test
    fun `Robolectric is offline and points at the verified jar`() {
        assertEquals("true", System.getProperty("robolectric.offline"))
        val directory = File(System.getProperty("robolectric.dependency.dir").orEmpty())
        val jars = directory.listFiles().orEmpty().filter { it.name.startsWith("android-all-instrumented-") && it.name.endsWith(".jar") }
        assertEquals("$directory", 1, jars.size)
        assertTrue(jars.single().length() > 0)
        // Gradle's cache layout: .../org.robolectric/android-all-instrumented/<version>/<sha1>/<jar>
        assertTrue("$directory", directory.invariantSeparatorsPath.contains("org.robolectric/android-all-instrumented/"))
    }

    @Test
    fun `the network resolver is not on the classpath`() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("org.robolectric.internal.dependency.MavenDependencyResolver")
        }
    }
}
