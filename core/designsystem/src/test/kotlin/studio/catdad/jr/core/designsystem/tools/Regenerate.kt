package studio.catdad.jr.core.designsystem.tools

import java.io.File

/**
 * Generated files (colour schemes, sound clips) are committed and checked against their generators by tests.
 * `-Pcatdad.regenerate=true` makes those tests rewrite the files instead (core/designsystem/build.gradle.kts).
 */
internal object Regenerate {
    val requested: Boolean get() = System.getProperty("catdad.regenerate") == "true"

    /** The module directory: Gradle runs unit tests with the project directory as the working directory. */
    val moduleDir: File
        get() = File("").absoluteFile.also {
            check(File(it, "src/main").isDirectory) { "unit tests must run in the module directory, not in $it" }
        }
}
