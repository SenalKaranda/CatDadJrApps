package studio.catdad.jr.core.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.classguard.ClassFile
import java.io.File
import java.util.zip.ZipFile

/**
 * Keeps [ParentUiClassGuard]'s lists honest against the Compose libraries the build pins (WP-C08 fix pass 3): every
 * class of Material 3 and Foundation that an app can name and whose code opens a window (a `Dialog`, a `Popup`, a
 * platform dialog, a view on the window manager) or brings a text field is on a list. It reads the two libraries'
 * class files and follows calls through them, method by method ([ModuleReach]); a library update that adds a
 * component with a window fails here until the component is listed.
 */
@RunWith(RobolectricTestRunner::class)
class MaterialWindowOwnersTest {

    /** The jar on the test classpath that holds [className]. */
    private fun jarOf(className: String): File {
        val url = checkNotNull(ClassLoader.getSystemClassLoader().getResource(className.replace('.', '/') + ".class")) { "$className is not on the classpath" }
        check(url.protocol == "jar") { "$className does not come from a jar: $url" }
        return File(java.net.URI(url.path.substringBefore("!/")))
    }

    private val library: List<ClassFile> by lazy {
        listOf("androidx.compose.material3.AlertDialogKt", "androidx.compose.foundation.BasicTooltipKt").map(::jarOf).distinct().flatMap { jar ->
            ZipFile(jar).use { zip ->
                zip.entries().asSequence().filter { it.name.endsWith(".class") && !it.name.startsWith("META-INF/") }
                    .map { entry -> ClassFile.parse(entry.name.removeSuffix(".class"), zip.getInputStream(entry).use { it.readBytes() }) }.toList()
            }
        }
    }

    /** The top-level classes whose methods reach a reference that [primitive] accepts, by calls through the library. */
    private fun ownersReaching(primitive: (String) -> Boolean): Set<String> {
        val reach = ModuleReach(library.associateBy { it.name }, roots = emptySet()) { false }
        val callers = HashMap<String, MutableSet<String>>()
        val hits = ArrayDeque<String>()
        fun key(file: ClassFile, method: ClassFile.Method) = "${file.name} ${method.name}${method.descriptor}"
        for (file in library) {
            for (method in file.methods) {
                val here = key(file, method)
                var direct = false
                for (insn in method.instructions) {
                    if (insn.poolIndex < 0) continue
                    val named = file.memberAt(insn.poolIndex) ?: file.classAt(insn.poolIndex)
                    if (named != null && primitive(named)) direct = true
                    reach.targets(file, insn) { target, reached -> callers.getOrPut(key(target, reached)) { HashSet() } += here }
                }
                if (direct) hits += here
            }
        }
        val reaching = HashSet(hits)
        while (hits.isNotEmpty()) {
            for (caller in callers[hits.removeFirst()].orEmpty()) if (reaching.add(caller)) hits += caller
        }
        // `a/b/FooKt$lambda$1` and the compiler's `a/b/ComposableSingletons$FooKt` belong to `a/b/FooKt`.
        return reaching.mapTo(sortedSetOf()) { it.substringBefore(' ').replace("ComposableSingletons$", "").substringBefore('$') }
    }

    private fun listed(owner: String, list: List<String>): Boolean = list.any { owner == it || owner.startsWith("$it$") }

    private val listedOwners = ParentUiClassGuard.WINDOW_OWNERS + ParentUiClassGuard.TEXT_FIELD_OWNERS

    @Test
    fun everyLibraryClassThatOpensAWindowIsListed() {
        val owners = ownersReaching { ref ->
            ref.startsWith("androidx/compose/ui/window/AndroidDialog_androidKt.") || ref.startsWith("androidx/compose/ui/window/AndroidPopup_androidKt.") ||
                ParentUiClassGuard.isPlatformWindow(ref, javaClass.classLoader!!)
        }
        // The analysis sees what it should: a dialog, a menu, a sheet, a tooltip, and what only brings one along.
        for (known in listOf("AlertDialogKt", "AndroidMenu_androidKt", "ModalBottomSheetKt", "TooltipKt", "SnackbarKt", "WideNavigationRailKt", "SearchBarKt")) {
            assertTrue(known, "androidx/compose/material3/$known" in owners)
        }
        assertEquals("classes of Material 3 and Foundation that open a window and are on no list", emptyList<String>(), owners.filterNot { listed(it, listedOwners) })
        // And what opens none stays usable.
        for (free in listOf("ButtonKt", "TextKt", "AppBarKt", "ScaffoldKt", "SurfaceKt", "SwitchKt", "IconButtonKt", "NavigationBarKt")) {
            assertTrue(free, "androidx/compose/material3/$free" !in owners && !listed("androidx/compose/material3/$free", listedOwners))
        }
    }

    @Test
    fun everyLibraryClassThatBringsATextFieldIsListed() {
        val owners = ownersReaching { ref ->
            listOf("BasicTextFieldKt", "CoreTextFieldKt", "BasicSecureTextFieldKt").any { ref.startsWith("androidx/compose/foundation/text/$it.") }
        }
        for (known in listOf("TextFieldKt", "OutlinedTextFieldKt", "SearchBarDefaults", "TimePickerKt", "DateInputKt")) {
            assertTrue(known, "androidx/compose/material3/$known" in owners)
        }
        assertEquals("classes of Material 3 and Foundation that bring a text field and are on no list", emptyList<String>(), owners.filterNot { listed(it, listedOwners) })
    }
}
