package studio.catdad.jr.core.parental.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat

/**
 * The real Android Keystore pepper and the platform's PBKDF2 (00-shared-platform §6.3), on a device. Robolectric has no
 * AndroidKeyStore, so this is the only place they run. A test alias of its own; the app's key is never touched.
 */
@RunWith(AndroidJUnit4::class)
class AndroidKeyStorePepperTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pepper = AndroidKeyStorePepper(context, ALIAS)

    @After
    fun deleteKey() {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
    }

    @Test
    fun aNewKeyMacsTheSameInputTheSameWay() {
        assertFalse(pepper.exists())
        pepper.recreate()
        assertTrue(pepper.exists())

        val a = pepper.mac(byteArrayOf(1, 2, 3))
        val b = pepper.mac(byteArrayOf(1, 2, 3))

        assertEquals(32, a.size)
        assertTrue(MessageDigest.isEqual(a, b))
        assertFalse(MessageDigest.isEqual(a, pepper.mac(byteArrayOf(1, 2, 4))))
    }

    @Test
    fun recreatingMakesADifferentKey() {
        pepper.recreate()
        val before = pepper.mac(byteArrayOf(7))
        pepper.recreate()
        assertFalse(MessageDigest.isEqual(before, pepper.mac(byteArrayOf(7))))
    }

    @Test
    fun theKeyNeverLeavesTheKeystore() {
        pepper.recreate()
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null)
        assertNull("not exportable", key.encoded)
    }

    @Test
    fun aMissingKeyFailsClosed() {
        assertFalse(pepper.exists())
        assertThrows(PepperException::class.java) { pepper.mac(byteArrayOf(1)) }
    }

    @Test
    fun theDevicesPbkdf2MatchesThePublishedVectors() {
        val hex = HexFormat.of()
        assertEquals(
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            hex.formatHex(Pbkdf2.hmacSha256("password".toCharArray(), "salt".toByteArray(), 1, 32)),
        )
        assertEquals(
            "c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a",
            hex.formatHex(Pbkdf2.hmacSha256("password".toCharArray(), "salt".toByteArray(), 4_096, 32)),
        )
    }

    @Test
    fun aFullStrengthPinVerifiesWithTheRealKey() {
        pepper.recreate()
        val hasher = PinHasher(pepper, SecureRandom())
        assertEquals(PinHasher.ITERATIONS, hasher.iterations)

        val record = hasher.hash("482915".toCharArray())

        assertTrue(hasher.matches("482915".toCharArray(), record))
        assertFalse(hasher.matches("482916".toCharArray(), record))
        // A new key (a restore onto another device) makes every old verifier useless.
        pepper.recreate()
        assertFalse(hasher.matches("482915".toCharArray(), record))
    }

    private companion object {
        const val ALIAS = "studio.catdad.jr.parental.pepper.instrumented-test"
    }
}
