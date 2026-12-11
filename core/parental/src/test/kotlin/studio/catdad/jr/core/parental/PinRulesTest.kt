package studio.catdad.jr.core.parental

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 00-shared-platform §6.2: 4–8 digits; easy PINs are warned about, never refused. */
class PinRulesTest {

    @Test
    fun fourToEightDigits() {
        for (ok in listOf("0000", "1357", "24680", "135792", "8642097", "13572468")) assertTrue(ok, PinRules.isValid(ok.toCharArray()))
        for (bad in listOf("", "123", "135792468", "12a4", "12 4", "１２３４", "-123")) assertFalse(bad, PinRules.isValid(bad.toCharArray()))
    }

    @Test
    fun easyPinsAreTrivial() {
        val easy = listOf(
            "1111", "000000", "99999999", // all the same
            "1234", "123456", "12345678", "0123", "7890", "8901", // ascending, also across 9 → 0
            "4321", "987654", "3210", "1098", // descending, also across 0 → 9
            "1987", "1999", "2000", "2024", "2049", // year-like
        )
        for (pin in easy) assertTrue(pin, PinRules.isTrivial(pin.toCharArray()))
    }

    @Test
    fun otherPinsAreNot() {
        for (pin in listOf("1357", "2580", "135792", "1990x", "19876", "20245", "1122", "1212", "8264", "0192")) {
            assertFalse(pin, PinRules.isTrivial(pin.toCharArray()))
        }
    }

    @Test
    fun theRecommendationIsSix() {
        assertTrue(PinRules.MIN_LENGTH == 4 && PinRules.MAX_LENGTH == 8 && PinRules.RECOMMENDED_LENGTH == 6)
    }
}
