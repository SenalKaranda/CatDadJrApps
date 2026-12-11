package studio.catdad.jr.core.parental

import android.app.Dialog
import android.app.Presentation
import android.view.ViewGroup
import android.view.ViewManager
import android.view.WindowManager
import android.widget.PopupWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.net.JarURLConnection

/**
 * The window, text-field and logging rules, checked on this module's **compiled** classes (WP-C02 review M2): what
 * the source scan ([SourceGuardTest]) cannot see (a fully qualified name, a type alias, an import alias, an inline
 * function from elsewhere) still ends up as a reference in a class file's constant pool.
 *
 * - Every window (Compose Dialog, Popup, ModalBottomSheet, DropdownMenu, AlertDialog, Tooltip, picker dialogs; a
 *   platform Dialog or AlertDialog.Builder, PopupWindow, PopupMenu, ListPopupWindow, Toast; `WindowManager.addView`)
 *   and every window property (`DialogProperties`, `PopupProperties`, `ModalBottomSheetProperties`,
 *   `SecureFlagPolicy`) is referenced only by classes compiled from SecureWindows.kt, the secure wrappers.
 * - Platform windows are also known by what they are, not only by name: every class a class file refers to is loaded
 *   from the test classpath, and any [Dialog], [PopupWindow] or [Presentation] (`androidx.activity.ComponentDialog`,
 *   a library's dialog, a class of this module) is a window. So is `addView` / `updateViewLayout` on any
 *   [WindowManager], and on any other [ViewManager] that is not a plain [ViewGroup] (whose `addView` adds a child
 *   view, not a window). The wrappers may not use any of these either: they open Compose windows only.
 * - No class references a text field (00 §6.1: the pads have none) or a logger (`android.util.Log`, any level,
 *   `wtf` included; `println`; `System.out` / `err`; `printStackTrace`).
 */
class CompiledClassGuardTest {

    /** One compiled class: its name, the source file it came from, and every class and member it refers to. */
    private class ClassRefs(val name: String, val sourceFile: String?, val classes: Set<String>, val members: Set<String>) {
        /** Every reference as `owner` or `owner.member`, for matching. */
        val all: Set<String> get() = classes + members
    }

    private val compiled: List<ClassRefs> by lazy { classFiles().map { (name, bytes) -> parse(name, bytes) } }

    @Test
    fun theCompiledClassesAreRead() {
        assertTrue("too few classes: ${compiled.size}", compiled.size >= MIN_CLASSES)
        val wrappers = compiled.filter { it.sourceFile == WRAPPERS }
        assertTrue("the wrappers are found", wrappers.isNotEmpty())
        // The positive control: the wrappers do open the three Compose windows, each with SecureFlagPolicy.SecureOn.
        val used = wrappers.flatMap { it.members }.toSet()
        for (call in listOf(
            "androidx/compose/ui/window/AndroidDialog_androidKt.Dialog",
            "androidx/compose/ui/window/AndroidPopup_androidKt.Popup",
            "androidx/compose/material3/ModalBottomSheetKt.ModalBottomSheet",
            "androidx/compose/ui/window/SecureFlagPolicy.SecureOn",
        )) {
            assertTrue("the scan sees $call in $WRAPPERS", used.any { it == call || it.startsWith("$call-") })
        }
    }

    @Test
    fun windowsAreOpenedOnlyByTheSecureWrappers() {
        val hits = compiled.filter { it.sourceFile != WRAPPERS }.flatMap { refs ->
            refs.all.filter { ref -> WINDOW_OWNERS.any { ref == it || ref.startsWith("$it.") } || isPlatformWindow(ref) }
                .map { "${refs.name} (${refs.sourceFile}): $it" }
        }
        assertEquals("windows outside $WRAPPERS", emptyList<String>(), hits)
    }

    @Test
    fun theWrappersNeverOpenAWindowWithoutFlagSecure() {
        val policies = compiled.flatMap { it.members }.filter { it.startsWith("androidx/compose/ui/window/SecureFlagPolicy.") }
        assertEquals(setOf("androidx/compose/ui/window/SecureFlagPolicy.SecureOn"), policies.toSet())
        val platform = compiled.filter { it.sourceFile == WRAPPERS }.flatMap { refs -> refs.all.filter(::isPlatformWindow) }
        assertEquals("no platform window, even in the wrappers", emptyList<String>(), platform)
    }

    @Test
    fun noTextFieldAndNoLoggingAnywhere() {
        val hits = compiled.flatMap { refs ->
            refs.all.filter { ref -> (TEXT_FIELD_OWNERS + LOGGING).any { ref == it || ref.startsWith("$it.") } }
                .map { "${refs.name} (${refs.sourceFile}): $it" }
        }
        assertEquals(emptyList<String>(), hits)
    }

    /** The positive control of the class-hierarchy rule: what names alone miss, and that it misses no class. */
    @Test
    fun platformWindowsAreKnownByWhatTheyAre() {
        for (window in listOf(
            "androidx/activity/ComponentDialog",
            "androidx/activity/ComponentDialog.show",
            "[Landroid/app/Presentation;",
            "android/view/WindowManager.updateViewLayout",
            "android/view/ViewManager.updateViewLayout",
            "android/view/ViewManager.addView",
        )) {
            assertTrue(window, isPlatformWindow(window))
        }
        for (other in listOf("android/widget/FrameLayout.addView", "android/view/View", "[I", "android/view/WindowManager\$LayoutParams")) {
            assertFalse(other, isPlatformWindow(other))
        }
        // Every class the module refers to loads, so none is left to its name.
        compiled.forEach { refs -> refs.all.forEach(::isPlatformWindow) }
        assertEquals("classes the hierarchy rule could not load", emptySet<String>(), unloadable)
    }

    @Test
    fun theParserReadsThisClassFile() {
        // This test's companion (the parser itself): strings, fields, methods, interface methods and lambdas.
        val self = parse("CompiledClassGuardTest\$Companion", javaClass.getResourceAsStream("CompiledClassGuardTest\$Companion.class")!!.readBytes())
        assertEquals("CompiledClassGuardTest.kt", self.sourceFile)
        assertTrue("java/io/DataInputStream" in self.classes)
        assertTrue("java/io/DataInputStream.readUnsignedShort" in self.members)
    }

    private fun isPlatformWindow(ref: String): Boolean {
        val owner = ref.substringBefore('.')
        val member = ref.substringAfter('.', "")
        if ((owner.startsWith("android/app/") && "Dialog" in owner) ||
            owner.startsWith("androidx/appcompat/app/AlertDialog") ||
            owner == "androidx/fragment/app/DialogFragment" ||
            owner in PLATFORM_WINDOWS ||
            ref == "android/view/WindowManager.addView" || ref == "android/view/ViewManager.addView"
        ) {
            return true
        }
        val type = load(owner) ?: return false
        if (WINDOW_TYPES.any { it.isAssignableFrom(type) }) return true
        return member in WINDOW_MANAGER_CALLS && (WindowManager::class.java.isAssignableFrom(type) ||
            (ViewManager::class.java.isAssignableFrom(type) && !ViewGroup::class.java.isAssignableFrom(type)))
    }

    private val loaded = HashMap<String, Class<*>?>()

    /** Names of referenced classes that did not load (the hierarchy rule cannot judge them). */
    private val unloadable = sortedSetOf<String>()

    /** The class [owner] names, from the test classpath (an array: its element type); null for primitive arrays. */
    private fun load(owner: String): Class<*>? {
        val element = owner.trimStart('[')
        val name = when {
            element == owner -> owner
            element.startsWith("L") && element.endsWith(";") -> element.substring(1, element.length - 1)
            else -> return null
        }
        return loaded.getOrPut(name) {
            runCatching { Class.forName(name.replace('/', '.'), false, javaClass.classLoader) }
                .recoverCatching { failure -> if (failure is ClassNotFoundException || failure is LinkageError) null else throw failure }
                .getOrThrow()
                .also { if (it == null) unloadable += name }
        }
    }

    /** Every `.class` of this module's main code, by internal name (from the directory or jar the tests run against). */
    private fun classFiles(): List<Pair<String, ByteArray>> {
        val url = ParentalControls::class.java.getResource("ParentalControls.class") ?: error("no compiled ParentalControls")
        return when (url.protocol) {
            "file" -> {
                val packageDir = File(url.toURI()).parentFile
                val root = generateSequence(packageDir) { it.parentFile }.drop(PACKAGE.count { it == '/' } + 1).first()
                packageDir.walkTopDown().filter { it.isFile && it.extension == "class" }
                    .map { it.relativeTo(root).invariantSeparatorsPath.removeSuffix(".class") to it.readBytes() }.toList()
            }
            "jar" -> {
                val jar = (url.openConnection() as JarURLConnection).apply { useCaches = false }.jarFile
                jar.use { file ->
                    file.entries().asSequence().filter { it.name.startsWith("$PACKAGE/") && it.name.endsWith(".class") }
                        .map { it.name.removeSuffix(".class") to file.getInputStream(it).use(InputStream::readBytes) }.toList()
                }
            }
            else -> error("unexpected class location: $url")
        }
    }

    private companion object {
        const val PACKAGE = "studio/catdad/jr/core/parental"
        const val WRAPPERS = "SecureWindows.kt"
        const val MIN_CLASSES = 100

        /** Compose windows and their properties: only the wrappers may name them. */
        val WINDOW_OWNERS = listOf(
            "androidx/compose/ui/window/AndroidDialog_androidKt",
            "androidx/compose/ui/window/AndroidPopup_androidKt",
            "androidx/compose/ui/window/DialogProperties",
            "androidx/compose/ui/window/PopupProperties",
            "androidx/compose/ui/window/SecureFlagPolicy",
            "androidx/compose/ui/window/DialogWindowProvider",
            "androidx/compose/material3/ModalBottomSheetKt",
            "androidx/compose/material3/ModalBottomSheet_androidKt",
            "androidx/compose/material3/ModalBottomSheetProperties",
            "androidx/compose/material3/AlertDialogKt",
            "androidx/compose/material3/AndroidAlertDialog_androidKt",
            "androidx/compose/material3/AndroidMenu_androidKt",
            "androidx/compose/material3/MenuKt",
            "androidx/compose/material3/ExposedDropdownMenuKt",
            "androidx/compose/material3/ExposedDropdownMenu_androidKt",
            "androidx/compose/material3/TooltipKt",
            "androidx/compose/material3/DatePickerDialog_androidKt",
            "androidx/compose/material3/TimePickerDialogKt",
            "androidx/compose/foundation/BasicTooltip_androidKt",
            "androidx/compose/foundation/BasicTooltipKt",
        )

        /** What a platform window is: these and every subclass. */
        val WINDOW_TYPES = listOf(Dialog::class.java, PopupWindow::class.java, Presentation::class.java)

        /** The calls that open or change a window, on a window manager. */
        val WINDOW_MANAGER_CALLS = setOf("addView", "updateViewLayout")

        /** Platform windows outside `android/app/…Dialog…`. */
        val PLATFORM_WINDOWS = setOf(
            "android/widget/PopupWindow",
            "android/widget/PopupMenu",
            "android/widget/ListPopupWindow",
            "android/widget/Toast",
            "androidx/appcompat/widget/PopupMenu",
            "androidx/appcompat/widget/ListPopupWindow",
        )

        val TEXT_FIELD_OWNERS = listOf(
            "androidx/compose/material3/TextFieldKt",
            "androidx/compose/material3/OutlinedTextFieldKt",
            "androidx/compose/material3/SecureTextFieldKt",
            "androidx/compose/foundation/text/BasicTextFieldKt",
            "androidx/compose/foundation/text/BasicSecureTextFieldKt",
            "androidx/compose/foundation/text/CoreTextFieldKt",
            "androidx/compose/foundation/text/input/TextFieldState",
            "android/widget/EditText",
        )

        val LOGGING = listOf(
            "android/util/Log",
            "kotlin/io/ConsoleKt",
            "java/lang/System.out",
            "java/lang/System.err",
            "java/lang/Throwable.printStackTrace",
        )

        /**
         * The references in one class file (JVMS §4.1, §4.4): its constant pool's classes and its field, method and
         * interface-method references as `owner.name`, and its SourceFile attribute.
         */
        fun parse(name: String, bytes: ByteArray): ClassRefs {
            val input = DataInputStream(bytes.inputStream())
            check(input.readInt() == 0xCAFEBABE.toInt()) { "$name is not a class file" }
            input.readUnsignedShort() // minor
            input.readUnsignedShort() // major
            val count = input.readUnsignedShort()
            val utf8 = arrayOfNulls<String>(count)
            val classIndex = IntArray(count)
            val refs = ArrayList<Pair<Int, Int>>() // (class index, name-and-type index)
            val nameOfNameAndType = IntArray(count)
            var i = 1
            while (i < count) {
                when (val tag = input.readUnsignedByte()) {
                    1 -> utf8[i] = input.readUTF()
                    3, 4 -> input.readInt()
                    5, 6 -> {
                        input.readLong()
                        i++ // takes two slots
                    }
                    7 -> classIndex[i] = input.readUnsignedShort()
                    8, 16, 19, 20 -> input.readUnsignedShort()
                    9, 10, 11 -> refs += input.readUnsignedShort() to input.readUnsignedShort()
                    12 -> {
                        nameOfNameAndType[i] = input.readUnsignedShort()
                        input.readUnsignedShort()
                    }
                    15 -> {
                        input.readUnsignedByte()
                        input.readUnsignedShort()
                    }
                    17, 18 -> {
                        input.readUnsignedShort()
                        input.readUnsignedShort()
                    }
                    else -> error("$name: unknown constant tag $tag at $i")
                }
                i++
            }
            val classes = classIndex.filter { it != 0 }.mapNotNull { utf8[it] }.toSet()
            val members = refs.mapNotNull { (owner, nameAndType) ->
                val ownerName = utf8[classIndex[owner]] ?: return@mapNotNull null
                val member = utf8[nameOfNameAndType[nameAndType]] ?: return@mapNotNull null
                "$ownerName.$member"
            }.toSet()
            input.readUnsignedShort() // access
            input.readUnsignedShort() // this
            input.readUnsignedShort() // super
            repeat(input.readUnsignedShort()) { input.readUnsignedShort() } // interfaces
            repeat(2) { // fields, then methods
                repeat(input.readUnsignedShort()) {
                    repeat(3) { input.readUnsignedShort() } // access, name, descriptor
                    skipAttributes(input)
                }
            }
            var sourceFile: String? = null
            repeat(input.readUnsignedShort()) {
                val attribute = utf8[input.readUnsignedShort()]
                val length = input.readInt()
                if (attribute == "SourceFile") sourceFile = utf8[input.readUnsignedShort()] else input.skipFully(length)
            }
            return ClassRefs(name, sourceFile, classes, members)
        }

        private fun skipAttributes(input: DataInputStream) {
            repeat(input.readUnsignedShort()) {
                input.readUnsignedShort()
                input.skipFully(input.readInt())
            }
        }

        private fun DataInputStream.skipFully(length: Int) {
            var left = length
            while (left > 0) {
                val skipped = skipBytes(left)
                check(skipped > 0) { "truncated class file" }
                left -= skipped
            }
        }
    }
}
