package studio.catdad.jr.core.parental.store

import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.parental.LockoutStatus
import studio.catdad.jr.core.parental.ParentalSettings
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.SettingChange
import studio.catdad.jr.core.parental.crypto.PinHasher
import studio.catdad.jr.core.parental.lockout.ParentalClock
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.FakeClock
import studio.catdad.jr.core.parental.testing.FakePepper
import studio.catdad.jr.core.parental.testing.OTHER_CODE
import studio.catdad.jr.core.parental.testing.TEST_ITERATIONS
import studio.catdad.jr.core.parental.testing.loaded
import studio.catdad.jr.core.parental.testing.pin
import studio.catdad.jr.core.parental.testing.testStore
import studio.catdad.jr.core.parental.testing.withStore
import java.io.File
import java.io.FileInputStream

/**
 * `parental.pb` (00-shared-platform §6.3, §6.4, §6.6): setup and checks, the brute-force counter that is persisted
 * before the answer and survives a kill in the middle of a check, the lockout across clock changes and reboots, the
 * recovery code, single-use grants, upgrade on login, and a store that never reads as unlocked when it is missing,
 * corrupt, unreadable or its key is gone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ParentalStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val pepper = FakePepper()
    private val clock = FakeClock()

    private fun file(): File = File(folder.root, "datastore/parental.pb")

    private suspend fun <T> TestScope.store(iterations: Int = TEST_ITERATIONS, block: suspend (ParentalStore) -> T): T =
        withStore(StandardTestDispatcher(testScheduler), file(), pepper, clock, iterations, block)

    private suspend fun ParentalStore.setUpDefault(): SaveResult = setUp(pin("2580"), CODE.toCharArray())

    /** [times] wrong PINs in a row, each after any running lockout has passed. */
    private suspend fun ParentalStore.fail(times: Int) {
        repeat(times) {
            this@ParentalStoreTest.clock.advance(lockoutStatus().remainingMillis)
            assertTrue(checkPin(pin("0000")) is PinCheck.Wrong)
        }
    }

    private fun stored(): ParentalState = kotlinx.coroutines.runBlocking { FileInputStream(file()).use { ParentalFileSerializer.readFrom(it) } }

    // ---- unset, setup, checks ----

    @Test
    fun `no file means no PIN, every check says NotSet and nothing is written`() = runTest {
        store { store ->
            assertEquals(PinStatus.Unset, store.loaded())
            assertEquals(PinCheck.NotSet, store.checkPin(pin("2580")))
            assertEquals(PinCheck.NotSet, store.checkRecoveryCode(CODE.toCharArray()))
            assertEquals(LockoutStatus(0, 0), store.lockoutStatus())
            assertEquals(ParentalSettings.Defaults, store.settings.value)
            assertEquals(SettingChange.Unavailable, store.setAskPinForShare(false) { true })
            assertEquals(SettingChange.Unavailable, store.setAskPinForImport(false) { true })
        }
        assertFalse(file().exists())
    }

    @Test
    fun `setup stores a PIN and a recovery code that check, under a new key`() = runTest {
        store { store ->
            store.loaded()
            assertEquals(SaveResult.Saved, store.setUpDefault())
            assertEquals(PinStatus.Set, store.status.value)
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
            assertTrue(store.checkRecoveryCode("abcd-efgh-jk23".toCharArray()) is PinCheck.Correct)
            assertEquals(PinCheck.Wrong(4, 0), store.checkPin(pin("2581")))
        }
        val record = stored().pin
        assertNotNull(record)
        record!!
        assertEquals(PinHasher.SCHEME_VERSION, record.scheme)
        assertEquals(TEST_ITERATIONS, record.iterations)
        // Neither secret is in the file.
        val text = file().readText()
        assertFalse(text.contains("2580"))
        assertFalse(text.contains(CODE))
    }

    @Test
    fun `setup only runs while no PIN is set, and refuses invalid input`() = runTest {
        store { store ->
            store.loaded()
            assertEquals(SaveResult.Invalid, store.setUp(pin("123"), CODE.toCharArray()))
            assertEquals(SaveResult.Invalid, store.setUp(pin("2580"), "ABC".toCharArray()))
            assertEquals(SaveResult.Saved, store.setUpDefault())
            assertEquals(SaveResult.NotAllowed, store.setUp(pin("1357"), OTHER_CODE.toCharArray()))
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
        }
    }

    @Test
    fun `a failed setup leaves no PIN and can be tried again`() = runTest {
        store { store ->
            store.loaded()
            pepper.failRecreate = true
            assertEquals(SaveResult.Failed, store.setUpDefault())
            assertEquals(PinStatus.Unset, store.status.value)
            pepper.failRecreate = false
            assertEquals(SaveResult.Saved, store.setUpDefault())
        }
    }

    @Test
    fun `the caller's secrets are not changed and the store keeps no reference to them`() = runTest {
        store { store ->
            store.loaded()
            val typed = pin("2580")
            val code = CODE.toCharArray()
            store.setUp(typed, code)
            assertEquals("2580", String(typed))
            assertEquals(CODE, String(code))
            typed.fill('0') // the caller zeroes its own copy: the stored PIN is unaffected
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
        }
    }

    // ---- 00 §6.4: brute force ----

    @Test
    fun `five free attempts, then 30 s, 1 min, 5 min, 15 min and 60 min`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            for (left in listOf(4, 3, 2, 1)) assertEquals(PinCheck.Wrong(left, 0), store.checkPin(pin("0000")))
            for (lockout in listOf(30_000L, 60_000L, 300_000L, 900_000L, 3_600_000L, 3_600_000L)) {
                assertEquals(PinCheck.Wrong(0, lockout), store.checkPin(pin("0000")))
                assertEquals(PinCheck.LockedOut(lockout), store.checkPin(pin("2580")))
                clock.advance(lockout)
            }
            assertEquals(LockoutStatus(10, 0), store.lockoutStatus())
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
            assertEquals(LockoutStatus(0, 0), store.lockoutStatus())
        }
    }

    @Test
    fun `nothing is checked or counted during a lockout, not even the right PIN`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            repeat(5) { store.checkPin(pin("0000")) }
            val macs = pepper.macCalls
            clock.advance(10_000)
            assertEquals(PinCheck.LockedOut(20_000), store.checkPin(pin("2580")))
            assertEquals(PinCheck.LockedOut(20_000), store.checkRecoveryCode(CODE.toCharArray()))
            assertEquals(macs, pepper.macCalls)
            assertEquals(LockoutStatus(5, 20_000), store.lockoutStatus())
        }
    }

    @Test
    fun `the counter and the lockout survive a new process`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            repeat(5) { store.checkPin(pin("0000")) }
        }
        clock.advance(5_000)
        store { store ->
            assertEquals(PinStatus.Set, store.loaded())
            assertEquals(LockoutStatus(5, 25_000), store.lockoutStatus())
            assertEquals(PinCheck.LockedOut(25_000), store.checkPin(pin("2580")))
        }
    }

    /**
     * The attempt is persisted (with the lockout it starts) before anything is verified: killing the process while
     * the PIN is being checked leaves it counted (00 §6.4: increment → verify → reset).
     */
    @Test
    fun `killing the process in the middle of a check keeps the attempt counted`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            repeat(3) { store.checkPin(pin("0000")) }
        }
        // The next process: the kill comes while the PIN is verified (the key-store call), before any answer.
        val job = Job()
        val killed = testStore(CoroutineScope(job), StandardTestDispatcher(testScheduler), file(), pepper, clock)
        killed.loaded()
        pepper.onMac = {
            job.cancel()
            throw CancellationException("process killed")
        }
        val outcome = runCatching { killed.checkPin(pin("2580")) }.exceptionOrNull()
        assertTrue("$outcome", outcome is CancellationException)
        job.cancelAndJoin()
        pepper.onMac = null

        assertEquals(4, stored().failedAttempts)
        store { store ->
            store.loaded()
            assertEquals(LockoutStatus(4, 0), store.lockoutStatus())
            // The right PIN entered before the kill did not reset anything; now it does.
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
            assertEquals(LockoutStatus(0, 0), store.lockoutStatus())
        }
    }

    @Test
    fun `a kill during the fifth check keeps its lockout`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            repeat(4) { store.checkPin(pin("0000")) }
        }
        val job = Job()
        val killed = testStore(CoroutineScope(job), StandardTestDispatcher(testScheduler), file(), pepper, clock)
        killed.loaded()
        pepper.onMac = {
            job.cancel()
            throw CancellationException("process killed")
        }
        runCatching { killed.checkPin(pin("0000")) }
        job.cancelAndJoin()
        pepper.onMac = null
        store { store ->
            store.loaded()
            assertEquals(LockoutStatus(5, 30_000), store.lockoutStatus())
        }
    }

    @Test
    fun `a key-store failure during a check is counted, never a free attempt`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            pepper.failMac = true
            assertEquals(PinCheck.Failed, store.checkPin(pin("2580")))
            pepper.failMac = false
            assertEquals(LockoutStatus(1, 0), store.lockoutStatus())
        }
    }

    @Test
    fun `PIN and recovery code share the counter, and a right code resets it`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            repeat(3) { store.checkPin(pin("0000")) }
            assertEquals(PinCheck.Wrong(1, 0), store.checkRecoveryCode(OTHER_CODE.toCharArray()))
            assertEquals(PinCheck.Wrong(0, 30_000), store.checkRecoveryCode(OTHER_CODE.toCharArray()))
            assertEquals(PinCheck.LockedOut(30_000), store.checkRecoveryCode(CODE.toCharArray()))
            clock.advance(30_000)
            assertTrue(store.checkRecoveryCode(CODE.toCharArray()) is PinCheck.Correct)
            assertEquals(LockoutStatus(0, 0), store.lockoutStatus())
        }
    }

    @Test
    fun `malformed recovery input is not checked or counted`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            assertEquals(PinCheck.InvalidInput, store.checkRecoveryCode("ABCD-EFGH-JK2".toCharArray()))
            assertEquals(PinCheck.InvalidInput, store.checkRecoveryCode("ABCD-EFGH-JK21".toCharArray()))
            assertEquals(LockoutStatus(0, 0), store.lockoutStatus())
        }
    }

    // ---- 00 §6.4: clocks ----

    @Test
    fun `setting the wall clock does not end a lockout`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            store.fail(7) // the 7th failure in a row: 5 minutes
            clock.wall += 24 * 3_600_000L
            assertEquals(PinCheck.LockedOut(300_000), store.checkPin(pin("2580")))
            clock.wall -= 48 * 3_600_000L
            assertEquals(PinCheck.LockedOut(300_000), store.checkPin(pin("2580")))
        }
    }

    @Test
    fun `rebooting does not end a lockout, with or without a clock change`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            store.fail(8) // 15 minutes
            clock.advance(60_000)
            assertEquals(840_000, store.lockoutStatus().remainingMillis)
        }
        clock.reboot(upMillis = 20_000)
        clock.wall += 7 * 24 * 3_600_000L
        store { store ->
            store.loaded()
            // What was left at the last look (840 s), counted from boot.
            assertEquals(PinCheck.LockedOut(820_000), store.checkPin(pin("2580")))
        }
    }

    /** WP-C02 review M1: `BOOT_COUNT` written by hand (no reboot), the wall clock set ahead, a new process. */
    @Test
    fun `changing the boot count without a reboot does not end a lockout`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            store.fail(8) // 15 minutes
            clock.elapsed += 100_000
            clock.boot = 999
            clock.wall += 2 * 3_600_000L
            assertEquals(PinCheck.LockedOut(800_000), store.checkPin(pin("2580")))
        }
        clock.boot = 7
        store { store ->
            assertEquals(PinStatus.Set, store.loaded())
            assertEquals(PinCheck.LockedOut(800_000), store.checkPin(pin("2580")))
        }
    }

    /**
     * WP-C02 review H1, the reviewer's scenario: a device (or adb) reporting a negative `BOOT_COUNT`. Five wrong PINs
     * start a lockout; a new process must still find the PIN and the lockout (it used to read the file as corrupt, so
     * the PIN was gone and the first-run setup open to anyone).
     */
    @Test
    fun `a negative boot count keeps the PIN and the lockout`() = runTest {
        val clock = FakeClock(boot = -1)
        withStore(StandardTestDispatcher(testScheduler), file(), pepper, clock) { store ->
            store.loaded()
            store.setUpDefault()
            repeat(5) { store.checkPin(pin("0000")) }
        }
        withStore(StandardTestDispatcher(testScheduler), file(), pepper, clock) { store ->
            assertEquals(PinStatus.Set, store.loaded())
            assertEquals(PinCheck.LockedOut(30_000), store.checkPin(pin("2580")))
            assertEquals(SaveResult.NotAllowed, store.setUp(pin("1357"), OTHER_CODE.toCharArray()))
        }
        assertEquals(null, stored().lockout!!.bootCount)
    }

    @Test
    fun `the lockout is re-anchored as it runs, so a late reboot costs little`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            store.fail(9) // 60 minutes
            clock.advance(3_000_000)
            assertEquals(600_000, store.lockoutStatus().remainingMillis)
        }
        assertEquals(600_000, stored().lockout!!.duration)
        clock.reboot(upMillis = 20_000)
        store { store ->
            store.loaded()
            assertEquals(580_000, store.lockoutStatus().remainingMillis)
        }
    }

    // ---- 00 §6.6: recovery ----

    @Test
    fun `forgot PIN - the recovery code allows a new PIN and code, and the old ones stop working`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            val grant = (store.checkRecoveryCode(CODE.toCharArray()) as PinCheck.Correct).grant
            assertEquals(SecretKind.Recovery, grant.kind)
            assertFalse("a recovery grant is no gate approval", store.redeem(grant))
            assertEquals(SaveResult.Saved, store.resetWithRecoveryCode(grant, pin("7391"), OTHER_CODE.toCharArray()))
            assertEquals(PinCheck.Wrong(4, 0), store.checkPin(pin("2580")))
            assertEquals(PinCheck.Wrong(3, 0), store.checkRecoveryCode(CODE.toCharArray()))
            assertTrue(store.checkPin(pin("7391")) is PinCheck.Correct)
            assertTrue(store.checkRecoveryCode(OTHER_CODE.toCharArray()) is PinCheck.Correct)
            // A grant is spent by the change it was for.
            assertEquals(SaveResult.NotAllowed, store.resetWithRecoveryCode(grant, pin("1357"), CODE.toCharArray()))
        }
    }

    @Test
    fun `a reset needs a recovery grant, a new PIN and a new code`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            val pinGrant = (store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertEquals(SaveResult.NotAllowed, store.resetWithRecoveryCode(pinGrant, pin("7391"), OTHER_CODE.toCharArray()))
            val codeGrant = (store.checkRecoveryCode(CODE.toCharArray()) as PinCheck.Correct).grant
            assertEquals(SaveResult.Invalid, store.resetWithRecoveryCode(codeGrant, pin("73"), OTHER_CODE.toCharArray()))
            assertEquals(SaveResult.Invalid, store.resetWithRecoveryCode(codeGrant, pin("7391"), "NOPE".toCharArray()))
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
        }
    }

    @Test
    fun `change PIN keeps the recovery code, a new code keeps the PIN`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            val first = (store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertEquals(SaveResult.Saved, store.changePin(first, pin("864209")))
            assertTrue(store.checkPin(pin("864209")) is PinCheck.Correct)
            assertTrue(store.checkRecoveryCode(CODE.toCharArray()) is PinCheck.Correct)
            val second = (store.checkPin(pin("864209")) as PinCheck.Correct).grant
            assertEquals(SaveResult.Saved, store.replaceRecoveryCode(second, OTHER_CODE.toCharArray()))
            assertTrue(store.checkPin(pin("864209")) is PinCheck.Correct)
            assertTrue(store.checkRecoveryCode(CODE.toCharArray()) is PinCheck.Wrong)
            assertTrue(store.checkRecoveryCode(OTHER_CODE.toCharArray()) is PinCheck.Correct)
        }
    }

    // ---- grants ----

    @Test
    fun `a grant approves exactly once, only for its own store, and only for ten minutes`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            val grant = (store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertTrue(store.redeem(grant))
            assertFalse(store.redeem(grant))

            val late = (store.checkPin(pin("2580")) as PinCheck.Correct).grant
            clock.advance(ParentGrant.MAX_AGE_MILLIS + 1)
            assertFalse(store.redeem(late))
            assertEquals(SaveResult.NotAllowed, store.changePin(late, pin("1357")))

            val foreign = ParentGrant(SecretKind.Pin, Any(), clock.elapsed)
            assertFalse(store.redeem(foreign))
            assertEquals("ParentGrant(Pin)", foreign.toString())
        }
    }

    // ---- upgrade on login ----

    @Test
    fun `a record with fewer iterations is re-hashed after the next right PIN`() = runTest {
        store(iterations = TEST_ITERATIONS) { store ->
            store.loaded()
            store.setUpDefault()
        }
        assertEquals(TEST_ITERATIONS, stored().pin!!.iterations)
        store(iterations = TEST_ITERATIONS * 2) { store ->
            store.loaded()
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
        }
        val upgraded = stored()
        assertEquals(TEST_ITERATIONS * 2, upgraded.pin!!.iterations)
        assertEquals(TEST_ITERATIONS, upgraded.recovery!!.iterations) // only the secret that was entered
        store(iterations = TEST_ITERATIONS * 2) { store ->
            store.loaded()
            assertTrue(store.checkPin(pin("2580")) is PinCheck.Correct)
            assertTrue(store.checkRecoveryCode(CODE.toCharArray()) is PinCheck.Correct)
        }
        assertEquals(TEST_ITERATIONS * 2, stored().recovery!!.iterations)
    }

    // ---- never open ----

    @Test
    fun `a corrupt or unknown file is no PIN, never unlocked`() = runTest {
        val valid = run {
            store { store ->
                store.loaded()
                store.setUpDefault()
            }
            file().readText()
        }
        val versionTwo = valid.replace("\"version\":1", "\"version\":2")
        val schemeTwo = valid.replace("\"schemeVersion\":1", "\"schemeVersion\":2")
        val pinOnly = valid.replace(Regex("\"recovery[A-Za-z]+\":(\"[^\"]*\"|[0-9]+),?"), "")
        val noVerifier = valid.replace(Regex("\"verifier\":\"[^\"]*\","), "")
        val samples = listOf(
            "garbage".toByteArray(),
            byteArrayOf(0xC3.toByte(), 0x28), // not UTF-8
            "{}".toByteArray(),
            "[]".toByteArray(),
            versionTwo.toByteArray(),
            valid.replace("\"version\":1", "\"version\":\"1\"").toByteArray(),
            schemeTwo.toByteArray(),
            pinOnly.toByteArray(),
            noVerifier.toByteArray(),
            valid.replace("\"iterations\":$TEST_ITERATIONS", "\"iterations\":0").toByteArray(),
            valid.replace("\"iterations\":$TEST_ITERATIONS", "\"iterations\":\"$TEST_ITERATIONS\"").toByteArray(),
            (valid.dropLast(1) + ",\"pad\":\"" + "x".repeat(20_000) + "\"}").toByteArray(), // too big
            ByteArray(0),
        )
        assertTrue(listOf(pinOnly, noVerifier, versionTwo, schemeTwo).none { it == valid })
        for ((index, bytes) in samples.withIndex()) {
            file().writeBytes(bytes)
            store { store ->
                assertEquals("sample $index", PinStatus.Unset, store.loaded())
                assertEquals("sample $index", PinCheck.NotSet, store.checkPin(pin("2580")))
                assertEquals("sample $index", ParentalSettings.Defaults, store.settings.value)
                // Unset allows only the first-run setup, which needs no PIN.
                assertEquals("sample $index", SaveResult.Saved, store.setUp(pin("1357"), OTHER_CODE.toCharArray()))
            }
        }
    }

    /**
     * WP-C02 review H1: only a broken hash record may unset the PIN. A counter or lockout that fails its checks (a
     * hand edit, a bit flip, a device's odd clock) keeps the PIN and fails closed: the longest lockout, from now, with
     * at least five failures counted; the file is repaired at once.
     */
    @Test
    fun `a damaged counter or lockout keeps the PIN and locks out for an hour`() = runTest {
        val valid = run {
            store { store ->
                store.loaded()
                store.setUpDefault()
            }
            file().readText()
        }
        assertTrue(valid.contains("\"failedAttempts\":0") && valid.contains("\"lockout\":null"))
        fun lockout(body: String) = valid.replace("\"lockout\":null", "\"lockout\":$body")
        val samples = listOf(
            lockout("{\"elapsedDeadline\":1,\"wallDeadline\":1,\"duration\":-5}"),
            lockout("{\"bootCount\":-1,\"elapsedDeadline\":5030000,\"wallDeadline\":1800000030000,\"duration\":30000}"),
            lockout("{\"bootCount\":42,\"elapsedDeadline\":5030000,\"wallDeadline\":1800000030000,\"duration\":3600001}"),
            lockout("{\"bootCount\":42,\"elapsedDeadline\":\"5030000\",\"wallDeadline\":1800000030000,\"duration\":30000}"),
            lockout("{\"bootCount\":42,\"elapsedDeadline\":5030000.5,\"wallDeadline\":1800000030000,\"duration\":30000}"),
            lockout("{\"bootCount\":42,\"wallDeadline\":1800000030000,\"duration\":30000}"),
            lockout("30000"),
            lockout("[]"),
            valid.replace("\"lockout\":null,", "").replace(",\"lockout\":null", ""),
            valid.replace("\"failedAttempts\":0", "\"failedAttempts\":-1"),
            valid.replace("\"failedAttempts\":0", "\"failedAttempts\":\"3\""),
            valid.replace("\"failedAttempts\":0", "\"failedAttempts\":3.0"),
            valid.replace("\"failedAttempts\":0", "\"failedAttempts\":99999999999"),
            valid.replace("\"failedAttempts\":0", "\"failedAttempts\":null"),
            valid.replace("\"failedAttempts\":0,", "").replace(",\"failedAttempts\":0", ""),
        )
        for ((index, text) in samples.withIndex()) {
            assertTrue("sample $index", text != valid)
            file().writeText(text)
            store { store ->
                assertEquals("sample $index", PinStatus.Set, store.loaded())
                assertEquals("sample $index", LockoutStatus(5, 3_600_000), store.lockoutStatus())
                assertEquals("sample $index", PinCheck.LockedOut(3_600_000), store.checkPin(pin("2580")))
            }
            val repaired = stored()
            assertEquals("sample $index", 5, repaired.failedAttempts)
            assertEquals("sample $index", 3_600_000, repaired.lockout!!.duration)
            assertFalse("sample $index", repaired.attemptsDamaged)
            // Waited out, the PIN works again.
            clock.advance(3_600_000)
            store { store ->
                store.loaded()
                assertTrue("sample $index", store.checkPin(pin("2580")) is PinCheck.Correct)
            }
        }
    }

    /** A counter above five keeps its count when the lockout beside it is damaged. */
    @Test
    fun `a damaged lockout keeps a higher count`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            store.fail(7)
        }
        val text = file().readText()
        file().writeText(text.replace(Regex("\"lockout\":\\{[^}]*\\}"), "\"lockout\":{}"))
        store { store ->
            assertEquals(PinStatus.Set, store.loaded())
            assertEquals(LockoutStatus(7, 3_600_000), store.lockoutStatus())
        }
    }

    /** A setting the file holds in a damaged form reads as its safe default; the PIN and the count stay. */
    @Test
    fun `damaged settings read as the safe defaults`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            assertEquals(SettingChange.Saved, store.setAskPinForShare(false) { true })
            assertEquals(SettingChange.Saved, store.setAskPinForImport(false) { true })
            assertEquals(SettingChange.Saved, store.setReadPinKeysAloud(true) { true })
        }
        val valid = file().readText()
        assertTrue(valid.contains("\"askPinForShare\":false,\"askPinForImport\":false,\"readPinKeysAloud\":true"))
        val samples = listOf("\"false\"" to "\"true\"", "0" to "1", "null" to "null", "{}" to "[]")
        for ((index, values) in samples.withIndex()) {
            val (off, on) = values
            file().writeText(
                valid.replace("\"askPinForShare\":false", "\"askPinForShare\":$off")
                    .replace("\"askPinForImport\":false", "\"askPinForImport\":$off")
                    .replace("\"readPinKeysAloud\":true", "\"readPinKeysAloud\":$on"),
            )
            store { store ->
                assertEquals("sample $index", PinStatus.Set, store.loaded())
                assertEquals("sample $index", ParentalSettings.Defaults, store.settings.value)
                assertEquals("sample $index", LockoutStatus(0, 0), store.lockoutStatus())
            }
        }
        file().writeText(valid.replace(",\"askPinForShare\":false,\"askPinForImport\":false,\"readPinKeysAloud\":true", ""))
        store { store ->
            assertEquals(PinStatus.Set, store.loaded())
            assertEquals(ParentalSettings.Defaults, store.settings.value)
        }
    }

    @Test
    fun `a PIN whose key is gone (restore, transfer) is no PIN`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
        }
        pepper.lose()
        store { store ->
            assertEquals(PinStatus.Unset, store.loaded())
            assertEquals(PinCheck.NotSet, store.checkPin(pin("2580")))
            assertEquals(SaveResult.Saved, store.setUp(pin("1357"), OTHER_CODE.toCharArray()))
            assertTrue(store.checkPin(pin("1357")) is PinCheck.Correct)
        }
    }

    @Test
    fun `a file that cannot be read keeps the store loading (every gate says no) and is read again`() = runTest {
        file().mkdirs() // a directory where the file should be: every read is an IOException
        val job = Job()
        val store = testStore(CoroutineScope(job), StandardTestDispatcher(testScheduler), file(), pepper, clock)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(PinStatus.Loading, store.status.value)
        assertEquals(ParentalSettings.Defaults, store.settings.value)
        // It recovers once the file can be read.
        file().delete()
        advanceTimeBy(ParentalStore.MAX_READ_RETRY_MS + 1)
        runCurrent()
        assertEquals(PinStatus.Unset, store.status.value)
        job.cancelAndJoin()
    }

    @Test
    fun `a key store that cannot answer keeps the store loading`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
        }
        pepper.failExists = true
        val job = Job()
        val store = testStore(CoroutineScope(job), StandardTestDispatcher(testScheduler), file(), pepper, clock)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(PinStatus.Loading, store.status.value)
        pepper.failExists = false
        advanceTimeBy(ParentalStore.MAX_READ_RETRY_MS + 1)
        runCurrent()
        assertEquals(PinStatus.Set, store.status.value)
        job.cancelAndJoin()
    }

    // ---- settings ----

    @Test
    fun `ask for PIN each time I share is on by default and kept next to the PIN`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            assertTrue(store.settings.value.askPinForShare)
            assertEquals(SettingChange.Saved, store.setAskPinForShare(false) { true })
            assertFalse(store.settings.value.askPinForShare)
            assertTrue(store.settings.value.askPinForImport)
        }
        store { store ->
            store.loaded()
            assertFalse(store.settings.value.askPinForShare)
        }
        assertNotNull(stored())
    }

    /** WP-C02 review L1: a setting changes only when the caller says a parent session runs; nothing is written else. */
    @Test
    fun `no setting changes without a parent session`() = runTest {
        store { store ->
            store.loaded()
            store.setUpDefault()
            val before = file().readBytes()
            assertEquals(SettingChange.NoSession, store.setAskPinForShare(false) { false })
            assertEquals(SettingChange.NoSession, store.setAskPinForImport(false) { false })
            assertEquals(SettingChange.NoSession, store.setReadPinKeysAloud(true) { false })
            assertEquals(ParentalSettings.Defaults, store.settings.value)
            assertTrue(before.contentEquals(file().readBytes()))
        }
    }

    /**
     * "Read PIN keys aloud" (owner decision): off by default; before the PIN exists (the first-run screen) it can be
     * chosen without a session, is shown at once and is stored with the PIN; once a PIN is set it needs a session.
     */
    @Test
    fun `read PIN keys aloud is off by default, chosen before setup and stored with the PIN`() = runTest {
        store { store ->
            assertEquals(PinStatus.Unset, store.loaded())
            assertFalse(store.settings.value.readPinKeysAloud)
            assertEquals(SettingChange.Saved, store.setReadPinKeysAloud(true) { false })
            assertTrue(store.settings.value.readPinKeysAloud)
            assertFalse("nothing is written before the PIN", file().exists())
            store.setUpDefault()
            assertTrue(store.settings.value.readPinKeysAloud)
            assertTrue(stored().readPinKeysAloud)
            assertEquals(SettingChange.NoSession, store.setReadPinKeysAloud(false) { false })
            assertTrue(store.settings.value.readPinKeysAloud)
            assertEquals(SettingChange.Saved, store.setReadPinKeysAloud(false) { true })
            assertFalse(store.settings.value.readPinKeysAloud)
        }
        assertFalse(stored().readPinKeysAloud)
        store { store ->
            store.loaded()
            assertFalse(store.settings.value.readPinKeysAloud)
        }
    }

    /** The device's clock: a negative `BOOT_COUNT` (adb can write one) is no boot count. */
    @Test
    fun `the system clock drops a negative boot count`() {
        val context = RuntimeEnvironment.getApplication()
        val resolver = context.contentResolver
        Settings.Global.putInt(resolver, Settings.Global.BOOT_COUNT, 7)
        assertEquals(7, ParentalClock.system(context).bootCount())
        Settings.Global.putInt(resolver, Settings.Global.BOOT_COUNT, -1)
        assertEquals(null, ParentalClock.system(context).bootCount())
        Settings.Global.putInt(resolver, Settings.Global.BOOT_COUNT, 0)
        assertEquals(0, ParentalClock.system(context).bootCount())
    }

    @Test
    fun `calls on a closed store fail instead of hanging`() = runTest {
        val job = Job()
        val store = testStore(CoroutineScope(job), StandardTestDispatcher(testScheduler), file(), pepper, clock)
        store.loaded()
        job.cancelAndJoin()
        val error = runCatching { store.checkPin(pin("2580")) }.exceptionOrNull()
        assertTrue("$error", error is CancellationException)
    }

    @Test
    fun `nothing secret in toString`() {
        val state = ParentalState(failedAttempts = 2)
        assertEquals(
            "ParentalState(hasPin=false, failedAttempts=2, lockout=null, askPinForShare=true, askPinForImport=true, " +
                "readPinKeysAloud=false, attemptsDamaged=false)",
            state.toString(),
        )
        assertEquals("StoredParental(version=1)", state.toStored().toString())
    }
}
