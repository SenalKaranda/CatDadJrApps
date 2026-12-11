package studio.catdad.jr.core.testing

import studio.catdad.jr.classguard.ClassFile

/**
 * The window rule of parent UI (00-shared-platform §6.1, §9.4), checked on a module's **compiled** classes: FLAG_SECURE
 * is per window, so a module that shows parent UI outside `:core:parental` (the parent-area scaffold, the app shell;
 * WP-C08) opens windows only through that module's wrappers (`SecureDialog`, `SecureBottomSheet`, `SecurePopup`) and
 * never names a window itself. This is `:core:parental`'s `CompiledClassGuardTest` for modules that have no wrapper
 * file of their own (docs/build/README.md §3.5): what a source scan cannot see (a fully qualified name, an alias, an
 * inlined function from elsewhere) still ends up as a reference in a class file's constant pool.
 *
 * A class under the checked package may not refer to:
 * - a Compose window or window property (`Dialog`, `Popup`, `ModalBottomSheet`, `AlertDialog`, menus, tooltips, picker
 *   dialogs; `DialogProperties`, `PopupProperties`, `ModalBottomSheetProperties`, `SecureFlagPolicy`);
 * - a platform window, by name or by what it is: every class a class file refers to is loaded, and any
 *   `android.app.Dialog`, `android.widget.PopupWindow` or `android.app.Presentation` is a window (so is
 *   `androidx.activity.ComponentDialog`); `Toast`, `PopupMenu`, `ListPopupWindow`; `addView` / `updateViewLayout` on a
 *   window manager (or on a `ViewManager` that is not a plain `ViewGroup`);
 * - the kid kit's own windows and text field (`KidDialog`, `KidConfirm`, `KidTextField`: not FLAG_SECURE on purpose,
 *   and a text field brings the keyboard), any other text field, or a logger (`android.util.Log`, `println`,
 *   `System.out` / `err`, `printStackTrace`): parent UI logs through `DiagLog` only.
 *
 * The lists name every class of Material 3 and Foundation whose code reaches a window or a text field
 * (`MaterialWindowOwnersTest` reads the pinned libraries and fails when one is missing): also the components that only
 * bring a tooltip or an overflow menu with them (`Snackbar`, `Label`, `AppBarRow`, `ButtonGroup`, a date picker's
 * icon buttons, a bottom sheet's drag handle), and the search bar, date and time input, which bring a text field.
 *
 * **The rule follows the checked package's code into the rest of the module**, like the exit rule ([ModuleReach]): a
 * helper outside the package that opens the window for it is found, and the finding says where it was reached from.
 *
 * Run it from a unit test of the module: `ParentUiClassGuard.assertNoRawWindows(SomeClass::class.java)`.
 *
 * **Every other class of an app** follows the kit rule, [assertOnlyKitWindows]: kid UI and app code open windows and
 * text fields only through the kit (`KidDialog`, `KidTextField` and the kit's own menus in `:core:designsystem`; the
 * secure wrappers of `:core:parental`). A window the kit did not make has no exit-key guard where it is made
 * (docs/build/README.md §3.8), and a raw text field brings the platform's text menu (Share, Web search).
 */
object ParentUiClassGuard {

    private const val KID_DIALOG = "studio/catdad/jr/core/designsystem/components/KidDialogKt"
    private const val KID_TEXT_FIELD = "studio/catdad/jr/core/designsystem/components/KidTextFieldKt"

    /** Compose windows and their properties, the kit's unprotected windows: only `:core:parental`'s wrappers name them. */
    val WINDOW_OWNERS: List<String> = listOf(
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
        "androidx/compose/material3/ExposedDropdownMenuBoxScope",
        "androidx/compose/material3/ExposedDropdownMenuBoxScopeImpl",
        "androidx/compose/material3/TooltipKt",
        "androidx/compose/material3/LabelKt",
        "androidx/compose/material3/DatePickerDialog_androidKt",
        "androidx/compose/material3/TimePickerDialogKt",
        "androidx/compose/material3/TimePickerDialogDefaults",
        // Dialogs of their own (a ComponentDialog): the modal navigation rail and the full-screen search bar.
        "androidx/compose/material3/ModalBottomSheetDialogWrapper",
        "androidx/compose/material3/ModalWideNavigationRailDialogWrapper",
        "androidx/compose/material3/WideNavigationRailKt",
        "androidx/compose/material3/WideNavigationRail_androidKt",
        "androidx/compose/material3/SearchBarKt",
        "androidx/compose/material3/SearchBar_androidKt",
        "androidx/compose/material3/SearchBarDefaults",
        "androidx/compose/material3/internal/BasicEdgeToEdgeDialog_androidKt",
        "androidx/compose/material3/internal/DialogWrapper",
        "androidx/compose/material3/internal/BasicTooltipKt",
        // An overflow menu (DropdownMenu) or a tooltip comes with these.
        "androidx/compose/material3/AppBarRowKt",
        "androidx/compose/material3/AppBarRowScopeImpl",
        "androidx/compose/material3/AppBarColumnKt",
        "androidx/compose/material3/AppBarColumnScopeImpl",
        "androidx/compose/material3/AppBarDslKt",
        "androidx/compose/material3/AppBarScope",
        "androidx/compose/material3/AppBarScopeImpl",
        "androidx/compose/material3/ClickableAppBarItem",
        "androidx/compose/material3/ToggleableAppBarItem",
        "androidx/compose/material3/ButtonGroupKt",
        "androidx/compose/material3/ButtonGroupDefaults",
        "androidx/compose/material3/ButtonGroupScope",
        "androidx/compose/material3/ButtonGroupScopeImpl",
        "androidx/compose/material3/ClickableButtonGroupItem",
        "androidx/compose/material3/ToggleableButtonGroupItem",
        "androidx/compose/material3/EnlargeOnPressElement",
        "androidx/compose/material3/EnlargeOnPressNode",
        "androidx/compose/material3/SnackbarKt",
        "androidx/compose/material3/SnackbarHostKt",
        "androidx/compose/material3/BottomSheetKt",
        "androidx/compose/material3/BottomSheetScaffoldKt",
        "androidx/compose/material3/SheetDefaultsKt",
        "androidx/compose/material3/DatePickerKt",
        "androidx/compose/material3/DatePicker_jvmKt",
        "androidx/compose/material3/DateRangePickerKt",
        "androidx/compose/foundation/BasicTooltip_androidKt",
        "androidx/compose/foundation/BasicTooltipKt",
        // Foundation's context menu, selection handles and text menu: popups.
        "androidx/compose/foundation/contextmenu/ContextMenuAreaKt",
        "androidx/compose/foundation/contextmenu/ContextMenuScope",
        "androidx/compose/foundation/contextmenu/ContextMenuUiKt",
        "androidx/compose/foundation/contextmenu/ContextMenuUi_androidKt",
        "androidx/compose/foundation/text/AndroidCursorHandle_androidKt",
        "androidx/compose/foundation/text/CommonContextMenuAreaKt",
        "androidx/compose/foundation/text/ContextMenu_androidKt",
        "androidx/compose/foundation/text/contextmenu/internal/DefaultTextContextMenuDropdownProvider_androidKt",
        "androidx/compose/foundation/text/contextmenu/internal/PlatformDefaultTextContextMenuProviders_androidKt",
        "androidx/compose/foundation/text/selection/AndroidSelectionHandles_androidKt",
        "androidx/compose/foundation/text/selection/SelectionContainerKt",
        "androidx/compose/foundation/text/selection/TextFieldSelectionManagerKt",
        KID_DIALOG,
    )

    /** Platform windows outside `android/app/…Dialog…`. */
    private val PLATFORM_WINDOWS = setOf(
        "android/widget/PopupWindow",
        "android/widget/PopupMenu",
        "android/widget/ListPopupWindow",
        "android/widget/Toast",
        "androidx/appcompat/widget/PopupMenu",
        "androidx/appcompat/widget/ListPopupWindow",
    )

    /** What a platform window is: these and every subclass. */
    private val WINDOW_TYPES = listOf("android.app.Dialog", "android.widget.PopupWindow", "android.app.Presentation")

    private val WINDOW_MANAGER_CALLS = setOf("addView", "updateViewLayout")

    val TEXT_FIELD_OWNERS: List<String> = listOf(
        "androidx/compose/material3/TextFieldKt",
        "androidx/compose/material3/OutlinedTextFieldKt",
        "androidx/compose/material3/SecureTextFieldKt",
        "androidx/compose/foundation/text/BasicTextFieldKt",
        "androidx/compose/foundation/text/BasicSecureTextFieldKt",
        "androidx/compose/foundation/text/CoreTextFieldKt",
        "androidx/compose/foundation/text/CoreTextField_androidKt",
        "androidx/compose/foundation/text/TextFieldPointerModifier_androidKt",
        "androidx/compose/foundation/text/TextFieldPointerModifier_commonKt",
        "androidx/compose/foundation/text/input/TextFieldState",
        "androidx/compose/foundation/text/input/internal/CoreTextFieldSemanticsModifier",
        "androidx/compose/foundation/text/input/internal/CoreTextFieldSemanticsModifierNode",
        "androidx/compose/material3/TextFieldDefaults",
        "androidx/compose/material3/OutlinedTextFieldDefaults",
        "androidx/compose/material3/internal/TextFieldImplKt",
        "androidx/compose/material3/internal/TextFieldMeasurePolicy",
        "androidx/compose/material3/internal/OutlinedTextFieldMeasurePolicy",
        // Date and time input: text fields of their own.
        "androidx/compose/material3/DateInputKt",
        "androidx/compose/material3/DateRangeInputKt",
        "androidx/compose/material3/TimePickerKt",
        "android/widget/EditText",
        KID_TEXT_FIELD,
    )

    val LOGGING: List<String> = listOf(
        "android/util/Log",
        "kotlin/io/ConsoleKt",
        "java/lang/System.out",
        "java/lang/System.err",
        "java/lang/Throwable.printStackTrace",
    )

    /**
     * Checks the module that holds [anchor]: its classes under [packagePath] (by default [anchor]'s package and below)
     * and what they reach in the module's other classes. Fails with every reference that breaks the rule, or when a
     * referenced class cannot be loaded (the hierarchy rule could not judge it). Returns the number of classes under
     * [packagePath]; finding none is an error ([CompiledClasses.of]).
     */
    fun assertNoRawWindows(
        anchor: Class<*>,
        packagePath: String = anchor.name.substringBeforeLast('.', "").replace('.', '/'),
    ): Int {
        val classes = CompiledClasses.of(anchor, packagePath)
        val judge = Judge(anchor.classLoader ?: ClassLoader.getSystemClassLoader())
        val hits = violations(classes, judge, module = CompiledClasses.of(anchor, packagePath = ""), forbidden = PARENT_UI)
        if (hits.isNotEmpty()) {
            throw AssertionError(
                "parent UI opens windows only through :core:parental's SecureDialog / SecureBottomSheet / SecurePopup, has " +
                    "no text field and logs only through DiagLog (00 §6.1, §9.4; docs/build/README.md §3.5):\n" +
                    hits.joinToString("\n") { "  $it" },
            )
        }
        if (judge.unloadable.isNotEmpty()) {
            throw AssertionError("classes the window rule could not load, so could not judge: ${judge.unloadable}")
        }
        return classes.size
    }

    /**
     * The kit rule, for **every** class of the module that holds [anchor] (kid UI, the activity, helpers; with a
     * [packagePath], the classes under it): no Compose or Material window, no platform window and no text field but
     * the kit's own. Returns the number of classes checked.
     */
    fun assertOnlyKitWindows(anchor: Class<*>, packagePath: String = ""): Int {
        val classes = CompiledClasses.of(anchor, packagePath)
        val judge = Judge(anchor.classLoader ?: ClassLoader.getSystemClassLoader())
        val hits = violations(classes, judge, module = classes, forbidden = OUTSIDE_THE_KIT)
        if (hits.isNotEmpty()) {
            throw AssertionError(
                "app code opens windows and text fields only through the kit: KidDialog, KidTextField and the kit's menus " +
                    "(:core:designsystem), SecureDialog / SecureBottomSheet / SecurePopup (:core:parental). A window the kit did " +
                    "not make has no exit-key guard, and a raw text field brings the platform's text menu " +
                    "(docs/build/README.md §3.8):\n" + hits.joinToString("\n") { "  $it" },
            )
        }
        if (judge.unloadable.isNotEmpty()) {
            throw AssertionError("classes the kit rule could not load, so could not judge: ${judge.unloadable}")
        }
        return classes.size
    }

    /** What parent UI may not name. */
    private val PARENT_UI: List<String> = WINDOW_OWNERS + TEXT_FIELD_OWNERS + LOGGING

    /** What no app code may name: everything that opens a window or is a text field, except the kit's own. */
    private val OUTSIDE_THE_KIT: List<String> = (WINDOW_OWNERS + TEXT_FIELD_OWNERS) - setOf(KID_DIALOG, KID_TEXT_FIELD)

    /**
     * Every forbidden reference in [classes], as `class (source file): reference`, and in the methods of [module]'s
     * other classes that they reach (`class.method (source file): reference, reached from …`).
     */
    fun violations(
        classes: List<ClassFile>,
        loader: ClassLoader = ParentUiClassGuard::class.java.classLoader!!,
        module: List<ClassFile> = classes,
    ): List<String> = violations(classes, Judge(loader), module, PARENT_UI)

    /** [violations] of the kit rule ([assertOnlyKitWindows]); for this guard's own tests. */
    fun kitViolations(classes: List<ClassFile>, loader: ClassLoader = ParentUiClassGuard::class.java.classLoader!!): List<String> =
        violations(classes, Judge(loader), classes, OUTSIDE_THE_KIT)

    private fun violations(classes: List<ClassFile>, judge: Judge, module: List<ClassFile>, forbidden: List<String>): List<String> {
        fun breaks(ref: String): Boolean = forbidden.any { ref == it || ref.startsWith("$it.") || ref.startsWith("$it$") } || judge.isPlatformWindow(ref)
        val inPackage = classes.flatMap { file -> file.all.filter(::breaks).sorted().map { "${file.name} (${file.sourceFile}): $it" } }
        // What the package's code reaches in the module's other classes: a helper there that opens the window for it.
        val reach = ModuleReach((module + classes).associateBy { it.name }, roots = classes.mapTo(HashSet()) { it.name }, matters = ::breaks)
        for (file in classes) {
            for (method in file.methods) {
                for (insn in method.instructions) if (insn.poolIndex >= 0) reach.follow(file, insn, "${file.name}.${method.name}")
            }
        }
        val reached = ArrayList<String>()
        while (true) {
            val next = reach.next() ?: break
            val here = "${next.file.name}.${next.method.name}"
            for (insn in next.method.instructions) {
                if (insn.poolIndex < 0) continue
                reach.follow(next.file, insn, here)
                val named = next.file.memberAt(insn.poolIndex) ?: next.file.classAt(insn.poolIndex) ?: continue
                if (breaks(named)) reached += "$here (${next.file.sourceFile}): $named, reached from ${next.from}"
            }
        }
        return inPackage + reached.distinct()
    }

    /** Whether [ref] (`owner` or `owner.member`, internal names) is a platform window; for this guard's own tests. */
    fun isPlatformWindow(ref: String, loader: ClassLoader = ParentUiClassGuard::class.java.classLoader!!): Boolean =
        Judge(loader).isPlatformWindow(ref)

    private class Judge(private val loader: ClassLoader) {
        private val loaded = HashMap<String, Class<*>?>()
        private val windowTypes = WINDOW_TYPES.map { Class.forName(it, false, loader) }
        private val windowManager = Class.forName("android.view.WindowManager", false, loader)
        private val viewManager = Class.forName("android.view.ViewManager", false, loader)
        private val viewGroup = Class.forName("android.view.ViewGroup", false, loader)

        /** Names of referenced classes that did not load. */
        val unloadable = sortedSetOf<String>()

        fun isPlatformWindow(ref: String): Boolean {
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
            if (windowTypes.any { it.isAssignableFrom(type) }) return true
            return member in WINDOW_MANAGER_CALLS &&
                (windowManager.isAssignableFrom(type) || (viewManager.isAssignableFrom(type) && !viewGroup.isAssignableFrom(type)))
        }

        /** The class [owner] names (an array: its element type); null for primitive arrays and classes that do not load. */
        private fun load(owner: String): Class<*>? {
            val element = owner.trimStart('[')
            val name = when {
                element == owner -> owner
                element.startsWith("L") && element.endsWith(";") -> element.substring(1, element.length - 1)
                else -> return null
            }
            return loaded.getOrPut(name) {
                try {
                    Class.forName(name.replace('/', '.'), false, loader)
                } catch (e: ClassNotFoundException) {
                    unloadable += name
                    null
                } catch (e: LinkageError) {
                    unloadable += name
                    null
                }
            }
        }
    }
}
