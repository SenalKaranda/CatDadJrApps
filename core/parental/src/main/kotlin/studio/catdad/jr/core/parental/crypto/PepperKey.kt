package studio.catdad.jr.core.parental.crypto

/**
 * The device-bound secret of the PIN scheme (00-shared-platform §6.3): a non-exportable HMAC-SHA256 key in the
 * Android Keystore, the "pepper". Every PIN and recovery-code verifier is `HMAC-SHA256(pepper, PBKDF2(...))`, so a
 * copy of `parental.pb` is useless off the device: without the key no guess can be checked.
 *
 * Production uses [AndroidKeyStorePepper]. Robolectric has no AndroidKeyStore, so JVM tests use a fake.
 *
 * Every method may block (the Keystore talks to secure hardware): call them off the main thread. They never log and
 * their exceptions never carry key material, a PIN or a verifier.
 */
interface PepperKey {

    /**
     * Whether the key exists. False means it was never created or it is gone (the app's data was restored or
     * transferred to another device, where the key cannot follow): the PIN is then treated as unset (00 §6.6).
     *
     * @throws PepperException when the key store cannot answer. That is not "no key": the caller must not treat the
     *   PIN as unset because of it.
     */
    fun exists(): Boolean

    /**
     * Deletes the key, if there is one, and creates a new one. Only the first-run setup calls it: every verifier
     * made with the old key stops matching.
     *
     * @throws PepperException when no key could be created.
     */
    fun recreate()

    /**
     * The HMAC-SHA256 of [data] under the key: 32 bytes.
     *
     * @throws PepperException when the key is missing or the key store fails.
     */
    fun mac(data: ByteArray): ByteArray
}

/** The key store could not do what was asked. The message is a fixed description, never secret material. */
class PepperException(message: String, cause: Throwable? = null) : Exception(message, cause)
