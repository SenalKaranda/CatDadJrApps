package studio.catdad.jr.core.testing

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac

/**
 * The test support WP-C08 added, tested on itself: a watch that cannot fail proves nothing.
 * - [SecureWindowWatch]: the walk and the hook each catch a window without FLAG_SECURE while parent UI shows, and
 *   neither complains about kid UI;
 * - [TestProcessLifecycle]: the process lifecycle follows the test's activities, and a rotation does not stop it;
 * - [FakeAndroidKeyStore]: a key made under the "AndroidKeyStore" name is found again, and gone after a "transfer".
 */
@RunWith(RobolectricTestRunner::class)
class SecureWindowWatchTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val secure = WindowManager.LayoutParams.FLAG_SECURE

    private fun setSecure(on: Boolean) = compose.runOnUiThread {
        if (on) compose.activity.window.addFlags(secure) else compose.activity.window.clearFlags(secure)
    }

    @Test
    fun kidUiNeedsNoSecureWindow() {
        SecureWindowWatch.start(setOf(PARENT))
        SecureWindowWatch.watch(compose)
        compose.setContent { Text("kid", Modifier.testTag("kid")) }
        compose.waitForIdle()
        assertFalse(SecureWindowWatch.parentUiShows())
        assertTrue(SecureWindowWatch.anyShown(setOf("kid")))
        assertNull(SecureWindowWatch.insecureParentWindows())
        SecureWindowWatch.assertSecure()
    }

    @Test
    fun theWalkCatchesParentUiOnAnInsecureActivityWindow() {
        SecureWindowWatch.start(setOf(PARENT))
        compose.setContent { Text("parent", Modifier.testTag(PARENT)) }
        compose.waitForIdle()
        assertTrue(SecureWindowWatch.parentUiShows())
        val error = assertThrows(AssertionError::class.java) { SecureWindowWatch.assertSecure() }
        assertTrue(error.message.orEmpty(), "without FLAG_SECURE while parent UI shows" in error.message.orEmpty())
        // With the flag it passes.
        setSecure(true)
        compose.waitForIdle()
        SecureWindowWatch.start(setOf(PARENT))
        SecureWindowWatch.assertSecure()
    }

    @Test
    fun theWalkAtASyncPointIsRememberedAfterTheScreenHasChanged() {
        SecureWindowWatch.start(setOf(PARENT))
        SecureWindowWatch.watch(compose)
        var shown by mutableIntStateOf(1)
        compose.setContent { if (shown == 1) Text("parent", Modifier.testTag(PARENT)) else Text("kid") }
        compose.waitForIdle()
        shown = 0
        compose.waitForIdle()
        assertFalse("nothing to see any more", SecureWindowWatch.parentUiShows())
        assertThrows(AssertionError::class.java) { SecureWindowWatch.assertSecure() }
    }

    @Test
    fun theHookCatchesAnInsecureDialogOverSecureParentUiEvenAfterItClosed() {
        setSecure(true)
        SecureWindowWatch.start(setOf(PARENT))
        var dialog by mutableIntStateOf(0)
        compose.setContent {
            Text("parent", Modifier.testTag(PARENT))
            when (dialog) {
                1 -> Dialog(onDismissRequest = {}, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) { Text("secure") }
                2 -> Dialog(onDismissRequest = {}, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOff)) { Text("open") }
            }
        }
        compose.waitForIdle()
        SecureWindowWatch.assertSecure()
        dialog = 1
        compose.waitForIdle()
        assertEquals(2, SecureWindowWatch.windowViews().size)
        SecureWindowWatch.assertSecure()
        dialog = 0
        compose.waitForIdle()
        SecureWindowWatch.assertSecure()

        // An insecure one, opened and closed again before anybody looks.
        dialog = 2
        compose.waitForIdle()
        dialog = 0
        compose.waitForIdle()
        assertEquals(1, SecureWindowWatch.windowViews().size)
        assertNull("the walk sees nothing now", SecureWindowWatch.insecureParentWindows())
        assertTrue("the hook recorded it: ${SecureWindowWatch.recorded()}", SecureWindowWatch.recorded().any { "without FLAG_SECURE" in it })
        assertThrows(AssertionError::class.java) { SecureWindowWatch.assertSecure() }
    }

    @Test
    fun theHookCatchesAFlagClearedWhileParentUiShows() {
        setSecure(true)
        SecureWindowWatch.start(setOf(PARENT))
        compose.setContent { Text("parent", Modifier.testTag(PARENT)) }
        compose.waitForIdle()
        SecureWindowWatch.assertSecure()
        setSecure(false)
        setSecure(true)
        compose.waitForIdle()
        assertNull(SecureWindowWatch.insecureParentWindows())
        assertTrue("${SecureWindowWatch.recorded()}", SecureWindowWatch.recorded().isNotEmpty())
    }

    @Test
    fun aWatchThatWasNotStartedIsAnError() {
        assertThrows(IllegalArgumentException::class.java) { SecureWindowWatch.start(emptySet()) }
    }

    @Test
    fun theProcessLifecycleFollowsTheActivitiesAndARotationDoesNotStopIt() {
        // The activity of this test started before the driver: stop it first, so the driver sees it start.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        val events = ArrayList<Lifecycle.Event>()
        val observer = LifecycleEventObserver { _, event -> events += event }
        TestProcessLifecycle.install(RuntimeEnvironment.getApplication()).use { process ->
            assertEquals(Lifecycle.State.CREATED, process.state)
            ProcessLifecycleOwner.get().lifecycle.addObserver(observer)
            events.clear()
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertEquals(Lifecycle.State.RESUMED, process.state)
            assertEquals(listOf(Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME), events)

            events.clear()
            compose.activityRule.scenario.recreate()
            assertEquals("a rotation is not the app leaving", emptyList<Lifecycle.Event>(), events.filter { it == Lifecycle.Event.ON_STOP })
            assertEquals(Lifecycle.State.RESUMED, process.state)

            events.clear()
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            assertEquals(listOf(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP), events)
            assertEquals(Lifecycle.State.CREATED, process.state)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertEquals(Lifecycle.State.RESUMED, process.state)
            ProcessLifecycleOwner.get().lifecycle.removeObserver(observer)
        }
        assertEquals("put back for the next test", Lifecycle.State.CREATED, ProcessLifecycleOwner.get().lifecycle.currentState)
    }

    @Test
    fun aKeyOfTheFakeKeyStoreIsFoundAgainAndGoneAfterATransfer() {
        FakeAndroidKeyStore.install()
        FakeAndroidKeyStore.install() // twice is once
        val alias = "catdad.test.key"
        FakeAndroidKeyStore.deleteAllKeys()
        assertFalse(FakeAndroidKeyStore.hasKey(alias))
        val spec = android.security.keystore.KeyGenParameterSpec
            .Builder(alias, android.security.keystore.KeyProperties.PURPOSE_SIGN)
            .build()
        val made = KeyGenerator.getInstance("HmacSHA256", FakeAndroidKeyStore.NAME).apply { init(spec) }.generateKey()
        assertTrue(FakeAndroidKeyStore.hasKey(alias))
        val store = KeyStore.getInstance(FakeAndroidKeyStore.NAME).apply { load(null) }
        val found = store.getKey(alias, null)
        fun mac(key: java.security.Key) = Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal("x".toByteArray()).toList()
        assertEquals("the same key every time it is loaded", mac(made), mac(found))
        FakeAndroidKeyStore.deleteAllKeys()
        assertFalse(FakeAndroidKeyStore.hasKey(alias))
        assertNull(KeyStore.getInstance(FakeAndroidKeyStore.NAME).apply { load(null) }.getKey(alias, null))
    }

    private companion object {
        const val PARENT = "test:parent"
    }
}
