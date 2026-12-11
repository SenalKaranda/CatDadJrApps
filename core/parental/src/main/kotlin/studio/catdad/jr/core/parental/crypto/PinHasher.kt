package studio.catdad.jr.core.parental.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * One stored secret (the PIN or the recovery code) as `parental.pb` keeps it (00-shared-platform §6.3): the scheme,
 * the iteration count, the salt and the verifier. Never the secret itself.
 *
 * The arrays are copied in and out, so nobody can change a record after the fact. [toString] shows no bytes.
 */
internal class HashRecord(
    val scheme: Int,
    val iterations: Int,
    salt: ByteArray,
    verifier: ByteArray,
) {
    private val saltBytes: ByteArray = salt.copyOf()
    private val verifierBytes: ByteArray = verifier.copyOf()

    fun salt(): ByteArray = saltBytes.copyOf()

    fun verifier(): ByteArray = verifierBytes.copyOf()

    override fun toString(): String = "HashRecord(scheme=$scheme, iterations=$iterations)"
}

/**
 * The PIN scheme of 00-shared-platform §6.3, scheme version [SCHEME_VERSION]:
 *
 * ```
 * salt      = 16 bytes from SecureRandom
 * stretched = PBKDF2-HMAC-SHA256(secret, salt, 600,000 iterations, 32 bytes)   (SecretKeyFactory "PBKDF2WithHmacSHA256")
 * verifier  = HMAC-SHA256(pepper, stretched)                                    (the Keystore key, [PepperKey])
 * ```
 *
 * The same scheme stores the recovery code. Every call blocks for the whole stretch (about 0.3–1.5 s on a phone):
 * run it on `Dispatchers.Default`, never on the main thread. A secret is only ever a `CharArray`, which this class
 * never changes or keeps; the caller zeroes it. The stretched bytes and every candidate verifier are zeroed here.
 *
 * **Platform limit.** Zeroing stops at the JCA boundary: the provider behind `SecretKeyFactory` turns the password
 * into bytes of its own, and the `SecretKey` it returns keeps the stretched bytes in its own array; neither is
 * reachable from here, so both stay on the heap until they are collected ([Pbkdf2] clears the `PBEKeySpec`'s copy of
 * the password, the only one the API exposes). The Keystore HMAC ([PepperKey]) never leaves the key store.
 *
 * Verifiers are compared with [MessageDigest.isEqual] (constant time), never with `==` or `contentEquals`.
 *
 * [iterations] is the count for new records; tests lower it, production uses [ITERATIONS]. A record made with an older
 * scheme or fewer iterations still verifies with its own parameters; [isCurrent] tells the store to re-hash it after
 * the next successful check ("upgrade on login").
 */
internal class PinHasher(
    private val pepper: PepperKey,
    private val random: SecureRandom,
    val iterations: Int = ITERATIONS,
) {
    init {
        require(iterations in 1..MAX_ITERATIONS) { "iterations out of range" }
    }

    /** A new record for [secret] with a fresh salt. */
    fun hash(secret: CharArray): HashRecord {
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        return HashRecord(SCHEME_VERSION, iterations, salt, verifierOf(secret, salt, iterations))
    }

    /**
     * Whether [secret] is the secret of [record]. False for a scheme this version does not know (the store never
     * passes one: such a file is treated as corrupt).
     */
    fun matches(secret: CharArray, record: HashRecord): Boolean {
        if (record.scheme != SCHEME_VERSION || record.iterations !in 1..MAX_ITERATIONS) return false
        val expected = record.verifier()
        val candidate = verifierOf(secret, record.salt(), record.iterations)
        try {
            return MessageDigest.isEqual(candidate, expected)
        } finally {
            candidate.fill(0)
            expected.fill(0)
        }
    }

    /** True when [record] uses this scheme with at least [iterations]; otherwise re-hash it after a successful check. */
    fun isCurrent(record: HashRecord): Boolean = record.scheme == SCHEME_VERSION && record.iterations >= iterations

    private fun verifierOf(secret: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val stretched = Pbkdf2.hmacSha256(secret, salt, iterations, OUTPUT_BYTES)
        try {
            return pepper.mac(stretched)
        } finally {
            stretched.fill(0)
        }
    }

    companion object {
        /** The scheme described above. A later scheme (e.g. Argon2id) gets the next number. */
        const val SCHEME_VERSION: Int = 1

        /** PBKDF2 iterations for new records (00 §6.3; OWASP's figure for PBKDF2-HMAC-SHA256). */
        const val ITERATIONS: Int = 600_000

        /** Highest iteration count the store accepts from a file: more would only make a check hang. */
        const val MAX_ITERATIONS: Int = 10_000_000

        /** Salt size (00 §6.3). */
        const val SALT_BYTES: Int = 16

        /** PBKDF2 output size, and the size of an HMAC-SHA256 verifier. */
        const val OUTPUT_BYTES: Int = 32
    }
}

/** PBKDF2 through the platform's JCA provider: no third-party crypto (00 §6.3). */
internal object Pbkdf2 {

    /** The `SecretKeyFactory` algorithm of 00 §6.3. */
    const val ALGORITHM: String = "PBKDF2WithHmacSHA256"

    /**
     * PBKDF2-HMAC-SHA256 of [secret] (its characters as UTF-8) and [salt]: [bytes] bytes. The spec's copy of the secret
     * is cleared before this returns; [secret] itself is left to the caller.
     */
    fun hmacSha256(secret: CharArray, salt: ByteArray, iterations: Int, bytes: Int): ByteArray {
        val spec = PBEKeySpec(secret, salt, iterations, bytes * 8)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
