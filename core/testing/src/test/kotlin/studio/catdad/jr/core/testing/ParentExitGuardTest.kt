package studio.catdad.jr.core.testing

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.UserHandle
import android.text.util.Linkify
import android.widget.TextView
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.AndroidUriHandler
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.withLink
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ShareCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ParentExitGuard] on probes compiled with these tests: each way out of the app that parent UI must not name is found
 * in the compiled class; an allowed site passes only in the method it names; a stale or unexplained entry fails.
 */
class ParentExitGuardTest {

    /** The probes: Kotlin's and, from javac's own output folder, the two written in Java. */
    private val all: List<ClassFile> by lazy {
        CompiledClasses.of(ParentExitGuardTest::class.java) + CompiledClasses.of(SpannedProbe::class.java).filter { it.sourceFile.orEmpty().endsWith(".java") }
    }

    private fun probe(name: String): List<ClassFile> {
        val path = "studio/catdad/jr/core/testing/$name"
        return all.filter { it.name == path || it.name.startsWith("$path$") }.also { assertTrue("the probe $name was compiled", it.isNotEmpty()) }
    }

    private fun assertCaught(name: String, vararg references: String) {
        val found = ParentExitGuard.violations(probe(name))
        for (reference in references) assertTrue("$name: $reference in $found", found.any { reference in it })
    }

    @Test
    fun parentUiWithoutAWayOutPasses() {
        assertEquals(emptyList<String>(), ParentExitGuard.violations(probe("QuietExitProbe")))
    }

    @Test
    fun startingAnotherComponentIsCaught() {
        assertCaught(
            "StartExitProbe",
            "android/content/Intent.<init>", "android/content/Context.startActivity", "android/app/Activity.startActivityForResult",
            "android/content/Context.startService", "android/content/Context.sendBroadcast", "android/app/PendingIntent",
            "android/content/Intent.createChooser",
        )
    }

    @Test
    fun aUriHandlerALinkAndSelectableTextAreCaught() {
        // The reviewer's case: an ungated openUri button and a SelectionContainer in a parent section.
        assertCaught(
            "ComposeExitProbe",
            "androidx/compose/ui/platform/CompositionLocalsKt.getLocalUriHandler", "androidx/compose/ui/platform/UriHandler.openUri",
            "androidx/compose/foundation/text/selection/SelectionContainerKt", "androidx/compose/ui/text/LinkAnnotation\$Url",
        )
    }

    @Test
    fun aMethodReferenceIsCaughtAlthoughNoMethodBodyCallsIt() {
        val found = ParentExitGuard.violations(probe("ReferenceExitProbe"))
        assertTrue("$found", found.any { "android/content/Context.startActivity" in it })
    }

    private val mailClass = "studio/catdad/jr/core/testing/GatedExitProbe"
    private val mailReferences = setOf("android/content/Intent.<init>", "android/content/Context.startActivity")
    private val reason = "called only after requirePin(ExternalExit) in the probe"

    @Test
    fun anAllowedSitePassesOnlyInTheMethodItNames() {
        val classes = probe("GatedExitProbe")
        assertEquals(emptyList<String>(), ParentExitGuard.violations(classes, listOf(GatedExit(mailClass, "openMail", mailReferences, reason))))
        // The same references in another method of the same class are not covered.
        val other = ParentExitGuard.violations(probe("GatedExitProbe") + probe("StartExitProbe"), listOf(GatedExit(mailClass, "openMail", mailReferences, reason)))
        assertTrue("$other", other.isNotEmpty() && other.all { "StartExitProbe" in it })
        // An entry for another method excuses nothing, and is reported as unused.
        val wrongMethod = ParentExitGuard.violations(classes, listOf(GatedExit(mailClass, "somethingElse", mailReferences, reason)))
        assertTrue("$wrongMethod", wrongMethod.any { "GatedExitProbe.openMail" in it && "Intent.<init>" in it })
        assertTrue("$wrongMethod", wrongMethod.any { "remove the entry" in it })
    }

    @Test
    fun anAllowedMethodMayUseAClassThatIsAWayOutAsAWhole() {
        // PendingIntent: the class is in the constant pool as the owner of getActivity; the entry for the member covers it.
        val everything = GatedExit(
            "studio/catdad/jr/core/testing/StartExitProbe", "everything",
            setOf(
                "android/content/Intent.<init>", "android/content/Context.startActivity", "android/app/Activity.startActivityForResult",
                "android/content/Context.startService", "android/content/Context.sendBroadcast", "android/app/PendingIntent.getActivity",
                "android/content/Intent.createChooser",
            ),
            reason,
        )
        assertEquals(emptyList<String>(), ParentExitGuard.violations(probe("StartExitProbe"), listOf(everything)))
    }

    @Test
    fun anEntryNeedsAReasonAndMustMatchSomething() {
        val classes = probe("GatedExitProbe")
        val noReason = ParentExitGuard.violations(classes, listOf(GatedExit(mailClass, "openMail", mailReferences, " ")))
        assertTrue("$noReason", noReason.single().contains("needs a written reason"))
        val tooMuch = ParentExitGuard.violations(
            classes,
            listOf(GatedExit(mailClass, "openMail", mailReferences + "android/content/Context.sendBroadcast", reason)),
        )
        assertTrue("$tooMuch", tooMuch.single().contains("allowed to use android/content/Context.sendBroadcast, but does not"))
        val notAnExit = ParentExitGuard.violations(classes, listOf(GatedExit(mailClass, "openMail", mailReferences + "android/content/Intent.addFlags", reason)))
        assertTrue("$notAnExit", notAnExit.single().contains("is no way out"))
    }

    @Test
    fun theAssertionFailsWithEveryPlaceAndWhenItReadsNothing() {
        val error = assertThrows(AssertionError::class.java) {
            ParentExitGuard.assertGatedExits(GatedExitProbe::class.java, packagePath = "studio/catdad/jr/core/testing")
        }
        assertTrue(error.message.orEmpty(), "GatedExitProbe.openMail" in error.message.orEmpty() && "StartExitProbe" in error.message.orEmpty())
        assertThrows(IllegalStateException::class.java) {
            ParentExitGuard.assertGatedExits(GatedExitProbe::class.java, packagePath = "studio/catdad/jr/core/testing/nothing")
        }
    }

    // ---- review fix pass 2 (L1): each of these passed the rule from an app's `parent` package ----

    @Test
    fun aShareBuilderALauncherStartASearchAndTheAssistantAreCaught() {
        assertCaught("ShareCompatProbe", "androidx/core/app/ShareCompat\$IntentBuilder.startChooser", "androidx/core/app/ShareCompat\$IntentBuilder.from")
        assertCaught("LauncherAppsProbe", "android/content/pm/LauncherApps.startMainActivity")
        assertCaught("AssistProbe", "android/app/Activity.startSearch", "android/app/Activity.showAssist")
    }

    @Test
    fun aCallOnTheAppsOwnActivityIsJudgedAsTheActivitysMethod() {
        // `startSearch(…)` inside a subclass: the compiled call names the subclass, which only inherits it.
        val found = ParentExitGuard.violations(probe("OwnActivityProbe"))
        assertTrue("$found", found.any { "OwnActivityProbe.go" in it && "android/app/Activity.startSearch" in it })
        assertTrue("$found", found.any { "OwnActivityProbe.go" in it && "android/app/Activity.showAssist" in it })
        // Its own method of a like name is the app's own code: followed, not a way out by its name.
        assertFalse("$found", found.any { "startTheGame" in it })
        assertFalse("pinning keeps the child in: $found", found.any { "startLockTask" in it })
    }

    @Test
    fun theClipboardIsCaught() {
        assertCaught("ClipboardProbe", "android/content/ClipboardManager.setPrimaryClip", "android/content/ClipData.newPlainText")
        assertCaught("ComposeClipboardProbe", "androidx/compose/ui/platform/CompositionLocalsKt.getLocalClipboard")
    }

    @Test
    fun aPlatformViewInComposeWithLinksAndSelectableTextIsCaught() {
        assertCaught(
            "InteropProbe",
            "androidx/compose/ui/viewinterop/AndroidView_androidKt.AndroidView", "android/widget/TextView.setAutoLinkMask",
            "android/widget/TextView.setTextIsSelectable",
        )
    }

    @Test
    fun reflectionIsCaught() {
        assertCaught("ReflectionProbe", "java/lang/Class.forName", "java/lang/Class.getMethod", "java/lang/reflect/Method.invoke")
    }

    @Test
    fun anyStartSendOrBindOfThePlatformIsAWayOutExceptPinning() {
        for (ref in listOf(
            "android/app/Activity.startSearch", "android/content/pm/LauncherApps.startShortcut", "android/app/Activity.startLocalVoiceInteraction",
            "android/os/Messenger.send", "android/content/Context.sendStickyBroadcastAsUser", "android/content/Context.bindServiceAsUser",
            "androidx/core/content/ContextCompat.startForegroundService", "androidx/core/app/ActivityCompat.startIntentSenderForResult",
            "android/app/Activity.showAssist", "android/app/Activity.triggerSearch", "android/app/SearchManager.startSearch",
            "androidx/compose/ui/platform/Clipboard", "androidx/compose/ui/viewinterop/AndroidView_androidKt.AndroidView",
            "android/text/util/Linkify.addLinks", "java/lang/reflect/Method.invoke", "java/lang/Class.forName",
        )) {
            assertTrue(ref, ParentExitGuard.isExit(ref))
        }
        for (ref in listOf(
            "android/app/Activity.startLockTask", "androidx/compose/runtime/Composer.startRestartGroup",
            "androidx/compose/runtime/Composer.startReplaceGroup", "androidx/compose/foundation/layout/Arrangement.getStart",
            "kotlinx/coroutines/Job.start", "java/lang/Thread.start", "java/lang/Class.getName", "java/lang/Class.getSimpleName",
            "java/lang/invoke/LambdaMetafactory.metafactory", "android/content/Context.getSystemService",
        )) {
            assertFalse(ref, ParentExitGuard.isExit(ref))
        }
    }

    @Test
    fun aHelperOutsideTheCheckedPackageIsFollowed() {
        val parent = probe("FollowProbe")
        val module = parent + probe("OutsideHelper")
        // What the rule did before: the parent class names nothing but the app's own helper, and passed.
        assertEquals(emptyList<String>(), ParentExitGuard.violations(parent))
        val found = ParentExitGuard.violations(parent, module = module)
        // FollowProbe.section -> OutsideHelper.share -> OutsideHelper.deeper -> a lambda -> startActivity.
        assertTrue("$found", found.any { "OutsideHelper" in it && "android/content/Context.startActivity" in it && "reached from" in it })
        assertTrue("$found", found.any { "OutsideHelper" in it && "android/content/Intent.<init>" in it })
        // A method of the helper that the parent code does not reach is not its business.
        assertFalse("$found", found.any { "sendBroadcast" in it })
        assertTrue("every finding is in the helper: $found", found.all { it.startsWith("studio/catdad/jr/core/testing/OutsideHelper") })
    }

    @Test
    fun aCallThroughAnInterfaceAnObjectThatIsMadeAndAListenerObjectAreFollowed() {
        fun found(parent: String, vararg others: String): List<String> =
            ParentExitGuard.violations(probe(parent), module = probe(parent) + others.flatMap(::probe))
        // The parent code calls the interface; the module's implementation is what runs.
        val throughInterface = found("InterfaceFollowProbe", "OutsideSharer", "OutsideRealSharer")
        assertTrue("$throughInterface", throughInterface.any { "OutsideRealSharer.share" in it && "startActivity" in it })
        // The parent code only makes the object; whoever gets it calls run().
        val made = found("MadeFollowProbe", "OutsideRunnable")
        assertTrue("$made", made.any { "OutsideRunnable.run" in it && "sendBroadcast" in it })
        // A Kotlin object that is a listener, handed on.
        val listener = found("ListenerFollowProbe", "OutsideListener")
        assertTrue("$listener", listener.any { "OutsideListener.run" in it && "startActivity" in it })
    }

    @Test
    fun anAllowedPlaceOutsideTheCheckedPackageNeedsItsEntryToo() {
        val parent = probe("FollowProbe")
        val module = parent + probe("OutsideHelper")
        val places = ParentExitGuard.violations(parent, module = module).map { it.substringBefore(" (") }.toSet()
        val entries = places.map { place ->
            GatedExit(place.substringBeforeLast('.'), place.substringAfterLast('.'), mailReferences, reason)
        }
        assertEquals(emptyList<String>(), ParentExitGuard.violations(parent, entries, module))
    }

    // ---- review fix pass 3: the classes behind Compose's interfaces, and what a class is ----

    @Test
    fun theClassBehindTheUriHandlerIsCaught() {
        assertCaught("AndroidUriHandlerProbe", "androidx/compose/ui/platform/AndroidUriHandler.<init>", "androidx/compose/ui/platform/AndroidUriHandler.openUri")
    }

    @Test
    fun theClassesBehindTheClipboardAreCaught() {
        assertCaught("AndroidClipboardManagerProbe", "androidx/compose/ui/platform/AndroidClipboardManager.<init>", "androidx/compose/ui/platform/AndroidClipboardManager.setText")
        assertCaught("AndroidClipboardProbe", "androidx/compose/ui/platform/AndroidClipboard.getNativeClipboard")
    }

    @Test
    fun linksMadeFromHtmlAreCaught() {
        assertCaught("HtmlProbe", "androidx/compose/ui/text/Html_androidKt.fromHtml")
        assertCaught("SpannedProbe", "androidx/compose/ui/text/Html_androidKt.toAnnotatedString")
    }

    @Test
    fun aClassIsJudgedByWhatItExtendsOrImplementsWhoeverWroteIt() {
        // Not the module's own classes (the module here is the probe alone), and on no list: a library's handler.
        val handler = ParentExitGuard.violations(probe("LibraryHandlerProbe"))
        assertTrue("$handler", handler.any { "LibraryUriHandler.<init>" in it && "it is a androidx/compose/ui/platform/UriHandler" in it })
        assertTrue("$handler", handler.any { "LibraryUriHandler.open" in it })
        // An inherited member: LabeledIntent(…) is an Intent(…).
        val intent = ParentExitGuard.violations(probe("LabeledIntentProbe"))
        assertTrue("$intent", intent.any { "android/content/pm/LabeledIntent.<init>" in it && "it is a android/content/Intent" in it })
        // Naming a class is no reflection, although java.lang.Class implements interfaces of java.lang.reflect.
        assertEquals(emptyList<String>(), ParentExitGuard.violations(probe("ClassNameProbe")))
        // An allowed place lists the reference as the code names it.
        val allowed = GatedExit(
            "studio/catdad/jr/core/testing/LabeledIntentProbe", "make", setOf("android/content/pm/LabeledIntent.<init>"), reason,
        )
        assertEquals(emptyList<String>(), ParentExitGuard.violations(probe("LabeledIntentProbe"), listOf(allowed)))
    }

    @Test
    fun aClassThatCannotBeLoadedFailsTheRule() {
        val hierarchy = ClassHierarchy(javaClass.classLoader!!)
        assertEquals(null, ParentExitGuard.exitVia("no/such/Library.open", hierarchy))
        assertEquals(setOf("no/such/Library"), hierarchy.unloadable.toSet())
        assertEquals("androidx/compose/ui/platform/UriHandler", ParentExitGuard.exitVia("studio/catdad/jr/core/testing/LibraryUriHandler.open", hierarchy))
        assertEquals(null, ParentExitGuard.exitVia("java/lang/Class.getSimpleName", hierarchy))
        assertEquals(null, ParentExitGuard.exitVia("java/lang/Class.getAnnotation", hierarchy))
        // An inherited start*: only where the platform class declares it.
        assertEquals(
            "android/content/ContextWrapper.startInstrumentation",
            ParentExitGuard.exitVia("studio/catdad/jr/core/testing/LibraryContext.startInstrumentation", hierarchy),
        )
        assertEquals(null, ParentExitGuard.exitVia("studio/catdad/jr/core/testing/LibraryContext.startTheGame", hierarchy))
    }

    @Test
    fun whatStaysInTheAppIsNoWayOut() {
        for (ref in listOf(
            "android/app/Activity.startLockTask", "android/content/Intent", "android/content/Intent.addFlags", "android/net/Uri.parse",
            "studio/catdad/jr/core/parental/session/ParentSession.start", "kotlinx/coroutines/BuildersKt.launch",
        )) {
            assertFalse(ref, ParentExitGuard.isExit(ref))
        }
        for (ref in listOf(
            "android/content/Context.startActivities", "android/app/Activity.startIntentSenderForResult", "android/content/Context.bindService",
            "android/content/Context.sendOrderedBroadcast", "android/webkit/WebView", "androidx/browser/customtabs/CustomTabsIntent\$Builder",
            "androidx/activity/compose/ActivityResultRegistryKt.rememberLauncherForActivityResult", "android/content/pm/PackageManager.getLaunchIntentForPackage",
        )) {
            assertTrue(ref, ParentExitGuard.isExit(ref))
        }
    }
}

internal object QuietExitProbe {
    fun pin(activity: Activity) = activity.startLockTask()

    @Composable
    fun Section() {
        Text("Nothing here leads anywhere")
    }
}

internal object StartExitProbe {
    fun everything(context: Context, activity: Activity) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        context.startActivity(intent)
        activity.startActivityForResult(intent, 1)
        context.startService(intent)
        context.sendBroadcast(intent)
        PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        context.startActivity(Intent.createChooser(intent, null))
    }
}

internal object ComposeExitProbe {
    @Composable
    fun Help() {
        val uriHandler = LocalUriHandler.current
        SelectionContainer {
            Text("Select me", modifier = androidx.compose.ui.Modifier)
        }
        androidx.compose.material3.TextButton(onClick = { uriHandler.openUri("https://example.com") }) { Text("Open") }
        Text(buildAnnotatedString { withLink(LinkAnnotation.Url("https://example.com")) { append("a link") } })
    }
}

internal object ReferenceExitProbe {
    fun starter(context: Context): (Intent) -> Unit = context::startActivity
}

internal object GatedExitProbe {
    fun openMail(context: Context): Boolean {
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:someone@example.com")))
        return true
    }
}

internal object ShareCompatProbe {
    @Suppress("DEPRECATION")
    fun go(activity: Activity) {
        ShareCompat.IntentBuilder.from(activity).setType("text/plain").setText("hello").startChooser()
    }
}

internal object LauncherAppsProbe {
    fun go(apps: LauncherApps, component: ComponentName, user: UserHandle) {
        apps.startMainActivity(component, user, null, null)
    }
}

internal object AssistProbe {
    fun go(activity: Activity) {
        activity.startSearch("cats", false, null, true)
        activity.showAssist(null)
    }
}

internal class OwnActivityProbe : Activity() {
    fun go() {
        startSearch("cats", false, null, true)
        showAssist(null)
        startLockTask()
        startTheGame()
    }

    private fun startTheGame() = Unit
}

internal object ClipboardProbe {
    fun go(context: Context) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("label", "text"))
    }
}

internal object ComposeClipboardProbe {
    @Composable
    fun Section() {
        val clipboard = LocalClipboard.current
        Text("copy to $clipboard")
    }
}

internal object InteropProbe {
    @Composable
    fun Section() {
        AndroidView(factory = { context ->
            TextView(context).apply {
                autoLinkMask = Linkify.WEB_URLS
                setTextIsSelectable(true)
                text = "https://example.com"
            }
        })
    }
}

internal object ReflectionProbe {
    fun go(context: Context, intent: Intent) {
        Class.forName("android.content.Context").getMethod("startActivity", Intent::class.java).invoke(context, intent)
    }
}

internal object FollowProbe {
    fun section(context: Context) = OutsideHelper.share(context)

    fun label(): String = OutsideHelper.label()
}

internal object OutsideHelper {
    fun share(context: Context) = deeper(context)

    private fun deeper(context: Context) {
        val go: () -> Unit = { context.startActivity(Intent(Intent.ACTION_SEND)) }
        go()
    }

    fun label(): String = "a label"

    /** Not reached from [FollowProbe]. */
    fun unrelated(context: Context) = context.sendBroadcast(Intent("x"))
}

internal interface OutsideSharer {
    fun share(context: Context)
}

internal class OutsideRealSharer : OutsideSharer {
    override fun share(context: Context) = context.startActivity(Intent(Intent.ACTION_SEND))
}

internal object InterfaceFollowProbe {
    fun section(context: Context, sharer: OutsideSharer) = sharer.share(context)
}

internal class OutsideRunnable(private val context: Context) : Runnable {
    override fun run() = context.sendBroadcast(Intent("x"))
}

internal object MadeFollowProbe {
    fun section(context: Context): Runnable = OutsideRunnable(context)
}

internal object OutsideListener : Runnable {
    var context: Context? = null

    override fun run() {
        context?.startActivity(Intent(Intent.ACTION_VIEW))
    }
}

internal object ListenerFollowProbe {
    fun section(): Runnable = OutsideListener
}

internal object AndroidUriHandlerProbe {
    fun go(context: Context) {
        AndroidUriHandler(context).openUri("https://example.com")
    }
}

internal object AndroidClipboardProbe {
    fun go(clipboard: AndroidClipboard): Any = clipboard.nativeClipboard
}

internal object HtmlProbe {
    fun text(): AnnotatedString = AnnotatedString.fromHtml("<a href=\"https://example.com\">more</a>")
}

/** A handler as a library might bring one: on no list, a way out by what it implements. */
internal class LibraryUriHandler : UriHandler {
    override fun openUri(uri: String) = Unit

    fun open() = openUri("https://example.com")
}

internal object LibraryHandlerProbe {
    fun go() {
        LibraryUriHandler().open()
    }
}

internal object LabeledIntentProbe {
    fun make(origin: Intent): Any = LabeledIntent(origin, "studio.catdad.jr", 0, 0)
}

internal object ClassNameProbe {
    fun name(any: Any): String = any.javaClass.simpleName + String::class.java.name + (any.javaClass.getAnnotation(Deprecated::class.java) != null)
}

internal abstract class LibraryContext : android.content.ContextWrapper(null) {
    fun startTheGame() = Unit
}
