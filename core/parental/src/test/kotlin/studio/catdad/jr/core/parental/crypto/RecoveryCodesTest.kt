package studio.catdad.jr.core.parental.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/** The recovery code (00-shared-platform §6.2 step 3, §6.6): 12 Base32 characters, shown grouped, typed loosely. */
class RecoveryCodesTest {

    @Test
    fun codesAreTwelveBase32CharactersFromSecureRandom() {
        val random = SecureRandom()
        val codes = List(200) { RecoveryCodes.generate(random) }
        for (code in codes) {
            assertEquals(12, code.size)
            assertTrue(code.all { it in 'A'..'Z' || it in '2'..'7' })
        }
        // 60 bits each: 200 codes never repeat, and every character of the alphabet turns up.
        assertEquals(200, codes.map { String(it) }.toSet().size)
        assertEquals(RecoveryCodes.ALPHABET.toSet(), codes.flatMap { it.toList() }.toSet())
    }

    @Test
    fun theAlphabetIsRfc4648Base32() {
        assertEquals("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567", RecoveryCodes.ALPHABET)
        assertEquals(32, RecoveryCodes.ALPHABET.toSet().size)
    }

    @Test
    fun shownGroupedByFour() {
        assertEquals("ABCD-EFGH-2345", RecoveryCodes.grouped("ABCDEFGH2345".toCharArray()))
    }

    @Test
    fun inputIgnoresCaseDashesAndSpaces() {
        val expected = "ABCDEFGH2345".toCharArray()
        for (typed in listOf("ABCDEFGH2345", "abcd-efgh-2345", "AbCd EfGh 2345", " abcd--efgh  2345 ", "a-b-c-d-e-f-g-h-2-3-4-5")) {
            assertArrayEquals(typed, expected, RecoveryCodes.normalize(typed.toCharArray()))
        }
    }

    @Test
    fun anythingElseIsNotACode() {
        for (typed in listOf("", "ABCDEFGH234", "ABCDEFGH23456", "ABCDEFGH2341", "ABCDEFGH2340", "ABCDEFGH2348", "ABCDEFGH23_5", "ÄBCDEFGH2345", "ABCDEFGH234\u0000")) {
            assertNull(typed, RecoveryCodes.normalize(typed.toCharArray()))
        }
    }

    @Test
    fun inputIsNotChanged() {
        val typed = "abcd-efgh-2345".toCharArray()
        RecoveryCodes.normalize(typed)
        assertArrayEquals("abcd-efgh-2345".toCharArray(), typed)
    }
}
