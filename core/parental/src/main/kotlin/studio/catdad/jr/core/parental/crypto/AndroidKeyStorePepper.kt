package studio.catdad.jr.core.parental.crypto

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * The production [PepperKey]: a non-exportable HMAC-SHA256 key in the Android Keystore (00-shared-platform §6.3),
 * `KeyProperties.PURPOSE_SIGN`, 256 bits. It lives in StrongBox when the device has one
 * ([PackageManager.FEATURE_STRONGBOX_KEYSTORE]); when StrongBox cannot create it (`StrongBoxUnavailableException` or
 * any other failure) it is created in the TEE instead, as the Keystore documentation advises.
 *
 * The key needs no user authentication (the PIN is the authentication) and no device unlock state; it is deleted with
 * the app's data and never leaves the device, so after a restore or a device transfer [exists] is false and the PIN is
 * unset (00 §6.6). Every call talks to the Keystore: never call it on the main thread.
 */
class AndroidKeyStorePepper(
    context: Context,
    private val alias: String = ALIAS,
) : PepperKey {

    private val strongBoxPresent: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

    override fun exists(): Boolean = keyStoreCall { keyStore().containsAlias(alias) }

    override fun recreate() = keyStoreCall {
        val store = keyStore()
        if (store.containsAlias(alias)) store.deleteEntry(alias)
        if (strongBoxPresent && tryGenerate(strongBox = true)) return@keyStoreCall
        // No StrongBox, or StrongBox could not make the key: the TEE makes it. A half-made entry goes first.
        if (store.containsAlias(alias)) store.deleteEntry(alias)
        generate(strongBox = false)
    }

    override fun mac(data: ByteArray): ByteArray = keyStoreCall {
        val key = keyStore().getKey(alias, null) as? SecretKey ?: throw PepperException("The pepper key is missing.")
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(key)
        mac.doFinal(data)
    }

    /** True when the key was created; false when this kind of storage could not create it (whatever it threw). */
    private fun tryGenerate(strongBox: Boolean): Boolean = try {
        generate(strongBox)
        true
    } catch (e: ProviderException) {
        false // StrongBoxUnavailableException is a ProviderException
    } catch (e: GeneralSecurityException) {
        false
    } catch (e: RuntimeException) {
        false
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setKeySize(KEY_BITS)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, PROVIDER)
        generator.init(spec)
        generator.generateKey()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    /** Runs [block]; every key-store failure becomes a [PepperException] with a fixed message. */
    private inline fun <T> keyStoreCall(block: () -> T): T = try {
        block()
    } catch (e: PepperException) {
        throw e
    } catch (e: GeneralSecurityException) {
        throw PepperException("The key store refused the operation.", e)
    } catch (e: IOException) {
        throw PepperException("The key store could not be loaded.", e)
    } catch (e: RuntimeException) {
        // ProviderException (StrongBoxUnavailableException included), IllegalStateException, …: fail closed.
        throw PepperException("The key store failed.", e)
    }

    companion object {
        /** The key's alias. Versioned: a future scheme with another key takes another alias. */
        const val ALIAS: String = "studio.catdad.jr.parental.pepper.v1"

        /** The Android Keystore provider. */
        private const val PROVIDER = "AndroidKeyStore"

        /** `KeyProperties.KEY_ALGORITHM_HMAC_SHA256` as a `Mac` algorithm. */
        private const val MAC_ALGORITHM = "HmacSHA256"

        /** HMAC-SHA256 key size: the digest's size, within StrongBox's 8–64 bytes. */
        private const val KEY_BITS = 256
    }
}
