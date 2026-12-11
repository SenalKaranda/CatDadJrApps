package studio.catdad.jr.core.testing

import studio.catdad.jr.classguard.ClassFile

/**
 * One place in parent UI that may lead out of the app: the method [method] of the class [className] (internal name,
 * `studio/catdad/jr/core/parentarea/SectionsKt`) may refer to [references] (`owner.member`), because [reason]: where
 * the PIN is asked before it runs. A reason is required, and an entry that matches nothing fails the guard, so the list
 * cannot outlive the code it excuses.
 */
data class GatedExit(val className: String, val method: String, val references: Set<String>, val reason: String)

/**
 * The exit rule of parent UI (00-shared-platform §6.5: every way out of the app asks for the PIN each time, also inside
 * a parent session), checked on a module's **compiled** classes like [ParentUiClassGuard]: parent UI (the parent-area
 * scaffold, the app shell, an app's own parent sections) names nothing that can start another app or hand text to one,
 * except at the sites listed as [GatedExit], each with the reason why it is behind the gate.
 *
 * **What counts as a way out** ([isExit]):
 * - on a platform or AndroidX class (not Compose's own), every member whose name begins with `start`, `send` or `bind`
 *   (`startActivity…`, `startSearch`, `LauncherApps.startMainActivity`, `ShareCompat…startChooser`, `startService`,
 *   `sendBroadcast…`, `bindService`), except `startLockTask` (screen pinning keeps the child in);
 * - on any class, the usual names of those calls (`startActivity…`, `startIntentSender…`, `startService`,
 *   `sendBroadcast…`, `bindService`, …), `showAssist` and `triggerSearch`;
 * - the making of an intent: `Intent(…)` and `Intent`'s factories, `PackageManager.getLaunchIntentForPackage`, anything
 *   of `PendingIntent`, `IntentSender`, `ShareCompat`, `LauncherApps` or `SearchManager`;
 * - the clipboard, which every other app reads: `ClipboardManager`, `ClipData`, Compose's `Clipboard` /
 *   `ClipboardManager` / `LocalClipboard`, and the text toolbar;
 * - Compose's own ways out: `UriHandler` / `LocalUriHandler` and the classes behind them (`AndroidUriHandler`,
 *   `AndroidClipboardManager`, `AndroidClipboard`), a link in a text (`LinkAnnotation`, `UrlAnnotation`, and
 *   `AnnotatedString.fromHtml` / `Spanned.toAnnotatedString`, which make one from every `<a href>`),
 *   anything of the text-selection package (`SelectionContainer`: selected text has "Share" and "Web search"), an
 *   activity-result launcher, and every platform view in Compose (`androidx.compose.ui.viewinterop`: an `AndroidView`
 *   can hold a `TextView` with links and selectable text, or a `WebView`);
 * - links and selection in platform text: `Linkify`, `LinkMovementMethod`, `URLSpan`, `TextView.setAutoLinkMask`,
 *   `setTextIsSelectable`, `setLinksClickable`, `setMovementMethod`;
 * - a web view or a browser tab (`android.webkit`, `androidx.browser`);
 * - reflection, which can reach all of the above unseen: `java.lang.reflect`, `Class.forName` and the `Class` lookups,
 *   `ClassLoader.loadClass`, method handles.
 *
 * A call is also judged by what its owner **is**: every class a reference names is loaded, and a class that extends or
 * implements one of the above is one of them (`AndroidUriHandler(context).openUri(…)` is a `UriHandler`, a library's
 * `WebView` subclass is a `WebView`, `LabeledIntent(…)` is an `Intent(…)`), whoever wrote it. A class that cannot be
 * loaded fails the rule. A call on one of the module's own classes is judged by the class that declares the member:
 * `startSearch(…)` inside a subclass of `Activity` is `Activity.startSearch`.
 *
 * **What is checked.** Every class under the checked package, whole (every method body and every reference outside
 * one: a method reference, a supertype). And from there, **what that code reaches in the rest of the module**
 * (`module`): a call to a function or method of another class of the module is followed into its body, and on from
 * there. A call through one of the module's own types reaches every override of it in the module; making an object
 * (`new`, a class literal) reaches all of its methods, as does reading a static field of a class that has supertypes
 * (a Kotlin `object` handed on as a listener); a lambda reaches its body. A helper outside the parent package
 * therefore does not hide a way out.
 *
 * **What it cannot see**, and what the module's UI tests are for: whether an allowed method is only reached after the
 * PIN; what an intent holds; and an object or a lambda that was made by code outside the checked package and is only
 * handed in (a `() -> Unit` parameter that the kid UI's code passes to a parent section). Keep such callbacks out of
 * parent sections, or make them in the parent package.
 *
 * Run it from a unit test of the module: `ParentExitGuard.assertGatedExits(SomeClass::class.java, allowed = …)`.
 */
object ParentExitGuard {

    /** Member names that start or reach another component, on any class that is not the module's own. */
    private val CALL_PREFIXES = listOf(
        "startActivit", "startIntentSender", "startNextMatchingActivity", "startService", "startForegroundService",
        "bindService", "bindIsolatedService", "sendBroadcast", "sendOrderedBroadcast", "sendStickyBroadcast", "sendStickyOrderedBroadcast",
        "startSearch", "triggerSearch", "showAssist",
    )

    /** On a platform or AndroidX class, a member whose name begins like this is a way out. */
    private val PLATFORM_PREFIXES = listOf("start", "send", "bind")

    /** `Activity.startLockTask` pins the app: the opposite of a way out. */
    private val NOT_EXITS = setOf("startLockTask")

    /** Classes of which every use is a way out. A trailing `/` is a package. */
    private val OWNERS = listOf(
        "android/app/PendingIntent",
        "android/content/IntentSender",
        "android/content/pm/LauncherApps",
        "android/app/SearchManager",
        "android/content/ClipboardManager",
        "android/content/ClipData",
        "android/text/util/Linkify",
        "android/text/method/LinkMovementMethod",
        "android/text/style/URLSpan",
        "androidx/core/app/ShareCompat",
        "androidx/compose/ui/platform/UriHandler",
        "androidx/compose/ui/platform/AndroidUriHandler",
        "androidx/compose/ui/platform/ClipboardManager",
        "androidx/compose/ui/platform/AndroidClipboardManager",
        "androidx/compose/ui/platform/AndroidClipboardManager_androidKt",
        "androidx/compose/ui/platform/Clipboard",
        "androidx/compose/ui/platform/AndroidClipboard",
        "androidx/compose/ui/platform/AndroidClipboard_androidKt",
        "androidx/compose/ui/platform/ClipboardExtensions_androidKt",
        "androidx/compose/ui/platform/ClipEntry",
        "androidx/compose/ui/platform/TextToolbar",
        "androidx/compose/ui/platform/AndroidTextToolbar",
        // AnnotatedString.fromHtml and Spanned.toAnnotatedString: an <a href> becomes a LinkAnnotation.Url.
        "androidx/compose/ui/text/Html_androidKt",
        "androidx/compose/ui/text/LinkAnnotation",
        "androidx/compose/ui/text/UrlAnnotation",
        "androidx/activity/result/ActivityResultLauncher",
        "androidx/activity/compose/ActivityResultRegistryKt",
        "androidx/activity/compose/ManagedActivityResultLauncher",
        "androidx/compose/foundation/text/selection/",
        "androidx/compose/ui/viewinterop/",
        "android/webkit/",
        "androidx/browser/",
        "java/lang/reflect/",
    )

    /**
     * Not looked for among a class's supertypes: `java.lang.Class` itself implements interfaces of
     * `java.lang.reflect`, and naming a class is no reflection.
     */
    private const val BY_NAME_ONLY = "java/lang/reflect/"

    private val MEMBERS = setOf(
        "android/content/Intent.<init>",
        "android/content/Intent.createChooser",
        "android/content/Intent.parseUri",
        "android/content/Intent.getIntent",
        "android/content/Intent.getIntentOld",
        "android/content/Intent.makeMainActivity",
        "android/content/Intent.makeMainSelectorActivity",
        "android/content/Intent.makeRestartActivityTask",
        "android/content/pm/PackageManager.getLaunchIntentForPackage",
        "android/content/pm/PackageManager.getLeanbackLaunchIntentForPackage",
        "androidx/compose/ui/platform/CompositionLocalsKt.getLocalUriHandler",
        "androidx/compose/ui/platform/CompositionLocalsKt.getLocalClipboardManager",
        "androidx/compose/ui/platform/CompositionLocalsKt.getLocalClipboard",
        "androidx/compose/ui/platform/CompositionLocalsKt.getLocalTextToolbar",
        "android/widget/TextView.setAutoLinkMask",
        "android/widget/TextView.setTextIsSelectable",
        "android/widget/TextView.setLinksClickable",
        "android/widget/TextView.setMovementMethod",
        "java/lang/ClassLoader.loadClass",
        "java/lang/invoke/MethodHandles.lookup",
        "java/lang/invoke/MethodHandles.publicLookup",
        "java/lang/invoke/MethodHandle.invoke",
        "java/lang/invoke/MethodHandle.invokeExact",
        "java/lang/invoke/MethodHandle.invokeWithArguments",
    ) + listOf(
        "forName", "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods", "getConstructor", "getConstructors",
        "getDeclaredConstructor", "getDeclaredConstructors", "getField", "getFields", "getDeclaredField", "getDeclaredFields", "newInstance",
    ).map { "java/lang/Class.$it" }

    private const val MIN_REASON_LENGTH = 20

    /**
     * Whether [ref] is a way out of the app by what its owner **is** ([hierarchy] loads the class): the owner extends
     * or implements a listed class (`AndroidUriHandler` is a `UriHandler`, a library's `WebView` subclass is a
     * `WebView`), or it inherits the member from a class on which it is a way out (`LabeledIntent(…)` is an
     * `Intent(…)`). Returns the reference that makes it one, or null.
     */
    internal fun exitVia(ref: String, hierarchy: ClassHierarchy): String? {
        if (isExit(ref)) return ref
        val owner = ref.substringBefore('.')
        val member = ref.substringAfter('.', "")
        if (member in NOT_EXITS) return null
        for (parent in hierarchy.supertypes(owner)) {
            if (parent.startsWith(BY_NAME_ONLY)) continue
            if (isListedOwner(parent, bySupertype = true)) return parent
            if (member.isNotEmpty() && isExit("$parent.$member") && hierarchy.declares(parent, member)) return "$parent.$member"
        }
        return null
    }

    private fun isListedOwner(owner: String, bySupertype: Boolean = false): Boolean = OWNERS.any {
        if (bySupertype && it == BY_NAME_ONLY) return@any false
        if (it.endsWith("/")) owner.startsWith(it) else owner == it || owner.startsWith("$it$")
    }

    /** Whether [ref] (`owner` or `owner.member`, internal names) is a way out of the app, by its name alone. */
    fun isExit(ref: String): Boolean {
        val owner = ref.substringBefore('.').trimStart('[').removePrefix("L").removeSuffix(";")
        val member = ref.substringAfter('.', "")
        if (member in NOT_EXITS) return false
        val platform = owner.startsWith("android/") || (owner.startsWith("androidx/") && !owner.startsWith("androidx/compose/"))
        return ref in MEMBERS ||
            isListedOwner(owner) ||
            CALL_PREFIXES.any { member.startsWith(it) } ||
            (platform && PLATFORM_PREFIXES.any { member.startsWith(it) })
    }

    /**
     * Checks the module that holds [anchor]: its classes under [packagePath] (by default [anchor]'s package and below),
     * and what they reach in the module's other classes. Fails with every way out that is not in [allowed], with every
     * entry of [allowed] that matches nothing, and with an entry without a reason. Returns the number of classes under
     * [packagePath]; finding none is an error ([CompiledClasses.of]).
     */
    fun assertGatedExits(
        anchor: Class<*>,
        packagePath: String = anchor.name.substringBeforeLast('.', "").replace('.', '/'),
        allowed: List<GatedExit> = emptyList(),
    ): Int {
        val classes = CompiledClasses.of(anchor, packagePath)
        val hierarchy = ClassHierarchy(anchor.classLoader ?: ClassLoader.getSystemClassLoader())
        val problems = violations(classes, allowed, module = CompiledClasses.of(anchor, packagePath = ""), hierarchy = hierarchy) +
            hierarchy.unloadable.map { "$it could not be loaded, so nobody can say what it is" }
        if (problems.isNotEmpty()) {
            throw AssertionError(
                "parent UI leads out of the app only where the PIN is asked first, and each such place is listed with its " +
                    "reason (00 §6.5; docs/build/README.md §3.8):\n" + problems.joinToString("\n") { "  $it" },
            )
        }
        return classes.size
    }

    /**
     * Every problem in [classes], and in what they reach in [module] (the module's classes; [classes] alone when
     * nothing else is given), against [allowed]: unlisted ways out, entries that match nothing, missing reasons.
     */
    fun violations(
        classes: List<ClassFile>,
        allowed: List<GatedExit> = emptyList(),
        module: List<ClassFile> = classes,
        loader: ClassLoader = ParentExitGuard::class.java.classLoader!!,
    ): List<String> = violations(classes, allowed, module, ClassHierarchy(loader))

    private fun violations(classes: List<ClassFile>, allowed: List<GatedExit>, module: List<ClassFile>, hierarchy: ClassHierarchy): List<String> {
        fun exit(ref: String): String? = exitVia(ref, hierarchy)

        /** [reference], and what makes it a way out when that is not its own name. */
        fun described(reference: String, via: String): String = if (via == reference) reference else "$reference (it is a ${via.substringBefore('.')})"

        val problems = ArrayList<String>()
        val used = HashSet<Pair<GatedExit, String>>()
        for (entry in allowed) {
            if (entry.reason.trim().length < MIN_REASON_LENGTH) {
                problems += "${entry.className}.${entry.method}: an allowed way out needs a written reason (where the PIN is asked)"
            }
            for (reference in entry.references.filter { exit(it) == null }) {
                problems += "${entry.className}.${entry.method}: $reference is no way out, so it needs no entry"
            }
        }
        val world = ModuleReach((module + classes).associateBy { it.name }, roots = classes.mapTo(HashSet()) { it.name }) { exit(it) != null }

        fun judge(file: ClassFile, method: ClassFile.Method, from: String?, inBodies: MutableSet<String>?) {
            val here = "${file.name}.${method.name}"
            for (insn in method.instructions) {
                if (insn.poolIndex < 0) continue
                world.follow(file, insn, here)
                val named = file.memberAt(insn.poolIndex) ?: file.classAt(insn.poolIndex) ?: continue
                val reference = world.declared(named) ?: continue
                val via = exit(reference) ?: continue
                inBodies?.add(named)
                val entry = allowed.firstOrNull { it.className == file.name && it.method == method.name && reference in it.references }
                if (entry != null) {
                    used += entry to reference
                } else {
                    problems += "$here (${file.sourceFile}): ${described(reference, via)}" + if (from == null) "" else ", reached from $from"
                }
            }
        }

        for (file in classes) {
            val inBodies = HashSet<String>()
            for (method in file.methods) judge(file, method, from = null, inBodies)
            // What no method body uses: a method reference, a supertype. A class named only as the owner of a member
            // that a body uses was judged with that member.
            val owners = inBodies.mapTo(HashSet()) { it.substringBefore('.') }
            val outside = (file.all - inBodies).filterNot { '.' !in it && it in owners }
            for (named in outside.sorted()) {
                val reference = world.declared(named) ?: continue
                val via = exit(reference) ?: continue
                problems += "${file.name} (${file.sourceFile}): ${described(reference, via)}, outside a method body (a method reference or a supertype)"
            }
        }
        while (true) {
            val next = world.next() ?: break
            judge(next.file, next.method, next.from, inBodies = null)
        }
        for (entry in allowed) {
            for (reference in entry.references.filter { exit(it) != null }.filterNot { (entry to it) in used }) {
                problems += "${entry.className}.${entry.method}: allowed to use $reference, but does not: remove the entry"
            }
        }
        return problems
    }
}
