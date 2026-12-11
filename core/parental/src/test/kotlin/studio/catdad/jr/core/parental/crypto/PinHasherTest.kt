package studio.catdad.jr.core.parental.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.parental.testing.FakePepper
import studio.catdad.jr.core.parental.testing.TEST_ITERATIONS
import studio.catdad.jr.core.parental.testing.pin
import java.security.SecureRandom
import java.util.HexFormat

/**
 * The PIN scheme (00-shared-platform §6.3): the PBKDF2-HMAC-SHA256 stretch against published vectors, the pepper,
 * salts, the constant-time compare, scheme versions and upgrade on login, and no secret in a `toString`.
 */
class PinHasherTest {

    private val hex = HexFormat.of()

    /** RFC 7914 §11 (PBKDF2-HMAC-SHA256) and the widely published RFC 6070-style vectors for HMAC-SHA256. */
    @Test
    fun pbkdf2MatchesThePublishedVectors() {
        val vectors = listOf(
            Vector("passwd", "salt", 1, 64, "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783"),
            Vector("Password", "NaCl", 80_000, 64, "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d"),
            Vector("password", "salt", 1, 32, "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b"),
            Vector("password", "salt", 2, 32, "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"),
            Vector("password", "salt", 4_096, 32, "c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a"),
            Vector("passwordPASSWORDpassword", "saltSALTsaltSALTsaltSALTsaltSALTsalt", 4_096, 40, "348c89dbcbd32b2f32d814b8116e84cf2b17347ebc1800181c4e2a1fb8dd53e1c635518c7dac47e9"),
            Vector("pass\u0000word", "sa\u0000lt", 4_096, 16, "89b69d0516f829893c696226650a8687"),
        )
        for (v in vectors) {
            val out = Pbkdf2.hmacSha256(v.password.toCharArray(), v.salt.toByteArray(Charsets.UTF_8), v.iterations, v.bytes)
            assertEquals("PBKDF2(${v.password.length} chars, ${v.iterations})", v.expectedHex, hex.formatHex(out))
        }
    }

    @Test
    fun theSchemeIsTheSpecs() {
        assertEquals("PBKDF2WithHmacSHA256", Pbkdf2.ALGORITHM)
        assertEquals(600_000, PinHasher.ITERATIONS)
        assertEquals(16, PinHasher.SALT_BYTES)
        assertEquals(32, PinHasher.OUTPUT_BYTES)
        assertEquals(600_000, PinHasher(FakePepper(), SecureRandom()).iterations)
    }

    /** One real stretch at the production count: the scheme works at full strength (a few hundred ms on a JVM). */
    @Test
    fun aFullStrengthHashVerifies() {
        val pepper = FakePepper().apply { recreate() }
        val hasher = PinHasher(pepper, SecureRandom())
        val record = hasher.hash(pin("482916"))
        assertEquals(600_000, record.iterations)
        assertTrue(hasher.matches(pin("482916"), record))
    }

    @Test
    fun theVerifierIsTheHmacOfTheStretchUnderThePepper() {
        val pepper = FakePepper().apply { recreate() }
        val hasher = PinHasher(pepper, SecureRandom(), TEST_ITERATIONS)
        val record = hasher.hash(pin("2468"))
        val stretched = Pbkdf2.hmacSha256(pin("2468"), record.salt(), TEST_ITERATIONS, 32)
        assertArrayEquals(pepper.mac(stretched), record.verifier())
        assertEquals(16, record.salt().size)
        assertEquals(32, record.verifier().size)
    }

    @Test
    fun rightPinMatchesAndEveryOtherDoesNot() {
        val hasher = PinHasher(FakePepper().apply { recreate() }, SecureRandom(), TEST_ITERATIONS)
        val record = hasher.hash(pin("135790"))
        assertTrue(hasher.matches(pin("135790"), record))
        for (wrong in listOf("135791", "035790", "13579", "1357900", "", "135790 ")) {
            assertFalse(wrong, hasher.matches(pin(wrong), record))
        }
    }

    @Test
    fun aDifferentPepperNeverMatches() {
        val pepper = FakePepper().apply { recreate() }
        val record = PinHasher(pepper, SecureRandom(), TEST_ITERATIONS).hash(pin("2580"))
        pepper.recreate() // a new key, as after the first-run setup ran again
        assertFalse(PinHasher(pepper, SecureRandom(), TEST_ITERATIONS).matches(pin("2580"), record))
    }

    @Test
    fun saltsAreFreshEveryTime() {
        val hasher = PinHasher(FakePepper().apply { recreate() }, SecureRandom(), TEST_ITERATIONS)
        val a = hasher.hash(pin("2580"))
        val b = hasher.hash(pin("2580"))
        assertFalse(a.salt().contentEquals(b.salt()))
        assertFalse(a.verifier().contentEquals(b.verifier()))
        assertTrue(hasher.matches(pin("2580"), a) && hasher.matches(pin("2580"), b))
    }

    /**
     * The compare is by content, in constant time: a verifier that differs in its first or its last bit fails, the
     * same bytes in another array pass (`==` on arrays would fail them; [SourceGuardTest] checks it is
     * `MessageDigest.isEqual`).
     */
    @Test
    fun verifiersAreComparedByContent() {
        val hasher = PinHasher(FakePepper().apply { recreate() }, SecureRandom(), TEST_ITERATIONS)
        val record = hasher.hash(pin("7391"))
        val copy = HashRecord(record.scheme, record.iterations, record.salt(), record.verifier())
        assertTrue(hasher.matches(pin("7391"), copy))
        for (index in listOf(0, 31)) {
            val flipped = record.verifier().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertFalse(hasher.matches(pin("7391"), HashRecord(record.scheme, record.iterations, record.salt(), flipped)))
        }
        val short = record.verifier().copyOf(31)
        assertFalse(hasher.matches(pin("7391"), HashRecord(record.scheme, record.iterations, record.salt(), short)))
    }

    @Test
    fun theCallersSecretIsLeftAlone() {
        val hasher = PinHasher(FakePepper().apply { recreate() }, SecureRandom(), TEST_ITERATIONS)
        val secret = pin("9024")
        val record = hasher.hash(secret)
        assertArrayEquals(pin("9024"), secret)
        hasher.matches(secret, record)
        assertArrayEquals(pin("9024"), secret)
    }

    @Test
    fun recordsAreCopiedInAndOut() {
        val salt = ByteArray(16) { it.toByte() }
        val verifier = ByteArray(32) { it.toByte() }
        val record = HashRecord(1, 10, salt, verifier)
        salt.fill(0)
        record.verifier().fill(0)
        assertEquals(15.toByte(), record.salt()[15])
        assertEquals(31.toByte(), record.verifier()[31])
    }

    @Test
    fun unknownSchemesAndCountsNeverMatch() {
        val pepper = FakePepper().apply { recreate() }
        val hasher = PinHasher(pepper, SecureRandom(), TEST_ITERATIONS)
        val record = hasher.hash(pin("5173"))
        assertFalse(hasher.matches(pin("5173"), HashRecord(2, record.iterations, record.salt(), record.verifier())))
        assertFalse(hasher.matches(pin("5173"), HashRecord(1, 0, record.salt(), record.verifier())))
        assertFalse(hasher.matches(pin("5173"), HashRecord(1, PinHasher.MAX_ITERATIONS + 1, record.salt(), record.verifier())))
    }

    /** Upgrade on login: a record with fewer iterations (or an older scheme) still verifies, and is not current. */
    @Test
    fun olderRecordsVerifyAndAskForAnUpgrade() {
        val pepper = FakePepper().apply { recreate() }
        val old = PinHasher(pepper, SecureRandom(), TEST_ITERATIONS).hash(pin("6043"))
        val current = PinHasher(pepper, SecureRandom(), TEST_ITERATIONS * 2)
        assertTrue(current.matches(pin("6043"), old))
        assertFalse(current.isCurrent(old))
        assertTrue(current.isCurrent(current.hash(pin("6043"))))
        assertFalse(current.isCurrent(HashRecord(0, TEST_ITERATIONS * 2, old.salt(), old.verifier())))
    }

    @Test
    fun aPepperFailureIsNeverAMatch() {
        val pepper = FakePepper().apply { recreate() }
        val hasher = PinHasher(pepper, SecureRandom(), TEST_ITERATIONS)
        val record = hasher.hash(pin("8264"))
        pepper.failMac = true
        val thrown = runCatching { hasher.matches(pin("8264"), record) }.exceptionOrNull()
        assertTrue(thrown is PepperException)
    }

    @Test
    fun nothingSecretInToString() {
        val record = PinHasher(FakePepper().apply { recreate() }, SecureRandom(), TEST_ITERATIONS).hash(pin("4815"))
        val text = record.toString()
        assertEquals("HashRecord(scheme=1, iterations=$TEST_ITERATIONS)", text)
        assertFalse(text.contains(hex.formatHex(record.verifier())))
    }

    @Test(expected = IllegalArgumentException::class)
    fun absurdIterationCountsAreRefused() {
        PinHasher(FakePepper(), SecureRandom(), 0)
    }

    private class Vector(val password: String, val salt: String, val iterations: Int, val bytes: Int, val expectedHex: String)
}
