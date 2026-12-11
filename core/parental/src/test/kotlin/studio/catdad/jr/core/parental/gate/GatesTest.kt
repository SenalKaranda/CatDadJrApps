package studio.catdad.jr.core.parental.gate

import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.SettingChange
import studio.catdad.jr.core.parental.store.ParentalStore
import studio.catdad.jr.core.parental.store.PinCheck
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.FakeClock
import studio.catdad.jr.core.parental.testing.FakePepper
import studio.catdad.jr.core.parental.testing.loaded
import studio.catdad.jr.core.parental.testing.pin
import studio.catdad.jr.core.parental.testing.testStore
import studio.catdad.jr.core.parental.testing.withStore
import java.io.File

/**
 * The per-action gates (00-shared-platform §6.5; docs/build/README.md §3.3): a correct PIN approves exactly the one
 * request it was entered for, never the next share or import, never a time window; no PIN, no host, a store that
 * cannot be read, a cancel or leaving the app all mean no.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class GatesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val pepper = FakePepper()
    private val clock = FakeClock()

    private fun file(): File = File(folder.root, "datastore/parental.pb")

    private suspend fun TestScope.withGate(withPin: Boolean = true, block: suspend TestScope.(ParentalStore, PinGate) -> Unit) {
        withStore(StandardTestDispatcher(testScheduler), file(), pepper, clock) { store ->
            store.loaded()
            if (withPin) store.setUp(pin("2580"), CODE.toCharArray())
            val gate = PinGate(store)
            gate.attachHost()
            block(store, gate)
        }
    }

    private suspend fun PinGate.awaitRequest(after: PinGate.Request? = null): PinGate.Request =
        pending.first { it != null && it !== after }!!

    /** What `ParentGateHost` does with a typed PIN. */
    private suspend fun ParentalStore.answer(gate: PinGate, request: PinGate.Request, typed: String): Boolean {
        val check = checkPin(pin(typed))
        return if (check is PinCheck.Correct) gate.approve(request, check.grant) else false
    }

    @Test
    fun `the right PIN approves the one request it was entered for`() = runTest {
        withGate { store, gate ->
            val first = async { gate.requirePin(GateReason.DeleteAll) }
            val request = gate.awaitRequest()
            assertEquals(GateReason.DeleteAll, request.reason)
            assertFalse(store.answer(gate, request, "0000"))
            assertTrue(store.answer(gate, request, "2580"))
            assertTrue(first.await())
            assertNull(gate.pending.value)
        }
    }

    @Test
    fun `an approval is never reused for the next request`() = runTest {
        withGate { store, gate ->
            val first = async { gate.requirePin(GateReason.ExternalExit) }
            val request = gate.awaitRequest()
            val grant = (store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertTrue(gate.approve(request, grant))
            assertTrue(first.await())

            val second = async { gate.requirePin(GateReason.ExternalExit) }
            val next = gate.awaitRequest(after = request)
            assertFalse("a spent grant approves nothing", gate.approve(next, grant))
            assertTrue(second.isActive)
            gate.deny(next)
            assertFalse(second.await())
        }
    }

    @Test
    fun `a grant only approves the request that is showing`() = runTest {
        withGate { store, gate ->
            val stale = PinGate.Request(GateReason.Share)
            val call = async { gate.requirePin(GateReason.Share) }
            val request = gate.awaitRequest()
            val grant = (store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertFalse(gate.approve(stale, grant))
            assertTrue("the grant was not spent on the wrong request", gate.approve(request, grant))
            assertTrue(call.await())
        }
    }

    @Test
    fun `cancel, leaving the app and a caller that goes away all mean no`() = runTest {
        withGate { _, gate ->
            val cancelled = async { gate.requirePin(GateReason.Share) }
            gate.deny(gate.awaitRequest())
            assertFalse(cancelled.await())

            val backgrounded = async { gate.requirePin(GateReason.Share) }
            gate.awaitRequest()
            gate.cancelPending()
            assertFalse(backgrounded.await())

            val abandoned = async { gate.requirePin(GateReason.Share) }
            gate.awaitRequest()
            abandoned.cancel()
            runCurrent()
            assertNull("the prompt closes", gate.pending.value)
        }
    }

    @Test
    fun `a second prompt while one is showing is refused`() = runTest {
        withGate { _, gate ->
            val first = async { gate.requirePin(GateReason.DeleteAll) }
            val request = gate.awaitRequest()
            assertFalse(gate.requirePin(GateReason.Share))
            assertEquals(request, gate.pending.value)
            gate.deny(request)
            assertFalse(first.await())
        }
    }

    @Test
    fun `no PIN means no, without a prompt`() = runTest {
        withGate(withPin = false) { store, gate ->
            assertEquals(PinStatus.Unset, store.status.value)
            assertFalse(gate.requirePin(GateReason.OpenParentArea))
            assertFalse(PinShareGate(store, gate).approve())
            assertFalse(PinImportGate(store, gate).approve())
            assertNull(gate.pending.value)
        }
    }

    @Test
    fun `no host on screen means no`() = runTest {
        withGate { _, gate ->
            gate.detachHost()
            assertFalse(gate.requirePin(GateReason.DeleteAll))
            assertNull(gate.pending.value)
        }
    }

    @Test
    fun `a store that cannot be read means no`() = runTest {
        file().mkdirs() // every read fails: the store stays Loading
        val job = Job()
        try {
            val store = testStore(CoroutineScope(job), StandardTestDispatcher(testScheduler), file(), pepper, clock)
            val gate = PinGate(store, loadTimeoutMillis = 1_000)
            gate.attachHost()
            val answer = async { gate.requirePin(GateReason.DeleteAll) }
            advanceTimeBy(1_001)
            runCurrent()
            // Asked, not awaited: a gate that showed a prompt instead would wait for ever (and the store's retries
            // would keep the test scheduler busy for ever).
            assertTrue("no answer once the load timed out", answer.isCompleted)
            assertFalse(answer.await())
            assertNull(gate.pending.value)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `every share asks for the PIN, unless the parent turned that off`() = runTest {
        withGate { store, gate ->
            val share = PinShareGate(store, gate)
            val first = async { share.approve() }
            val request = gate.awaitRequest()
            assertEquals(GateReason.Share, request.reason)
            assertTrue(store.answer(gate, request, "2580"))
            assertTrue(first.await())

            // The next share asks again: the first approval covered only the first share.
            val second = async { share.approve() }
            val again = gate.awaitRequest(after = request)
            gate.deny(again)
            assertFalse(second.await())

            assertEquals(SettingChange.Saved, store.setAskPinForShare(false) { true })
            assertTrue(share.approve())
            assertNull(gate.pending.value)
        }
    }

    @Test
    fun `an import gate's approval covers its picker and its read, then asks again`() = runTest {
        withGate { store, gate ->
            val import = PinImportGate(store, gate)
            val picker = async { import.approve() }
            val request = gate.awaitRequest()
            assertEquals(GateReason.ImportPhoto, request.reason)
            assertTrue(store.answer(gate, request, "2580"))
            assertTrue(picker.await())
            assertEquals(PICKED, import.onPickerResult(PICKED))
            assertTrue("the read of the same import", import.approve())

            import.onPickerResult(PICKED) // a second result does not arm it again
            val nextImport = async { import.approve() }
            gate.deny(gate.awaitRequest(after = request))
            assertFalse("a third call asks again", nextImport.await())
        }
    }

    /** Approves [import]'s picker with the right PIN; returns the request it answered. */
    private suspend fun TestScope.approvePicker(store: ParentalStore, gate: PinGate, import: PinImportGate): PinGate.Request {
        val picker = async { import.approve() }
        val request = gate.awaitRequest()
        assertTrue(store.answer(gate, request, "2580"))
        assertTrue(picker.await())
        return request
    }

    /** The next [PinImportGate.approve] shows the prompt instead of answering: asserted, never waited for. */
    private fun TestScope.assertAsksAgain(gate: PinGate, import: PinImportGate, after: PinGate.Request) {
        val next = async { import.approve() }
        runCurrent()
        assertFalse("answered without the PIN", next.isCompleted)
        val again = gate.pending.value
        assertNotNull("no prompt", again)
        assertTrue(again !== after)
        gate.deny(again!!)
        runCurrent()
        assertTrue(next.isCompleted)
    }

    /** WP-C02 review L2: the spare approval lasts [PinImportGate.SPARE_APPROVAL_MILLIS] from the PIN, no longer. */
    @Test
    fun `an import approval runs out after two minutes`() = runTest {
        withGate { store, gate ->
            val import = PinImportGate(store, gate)
            val request = approvePicker(store, gate, import)
            clock.advance(PinImportGate.SPARE_APPROVAL_MILLIS + 1) // the picker stayed open
            import.onPickerResult(PICKED)
            assertAsksAgain(gate, import, after = request)

            val second = PinImportGate(store, gate)
            val secondRequest = approvePicker(store, gate, second)
            second.onPickerResult(PICKED)
            clock.advance(PinImportGate.SPARE_APPROVAL_MILLIS + 1) // the read came late
            assertAsksAgain(gate, second, after = secondRequest)
            assertEquals(120_000L, PinImportGate.SPARE_APPROVAL_MILLIS)
        }
    }

    /**
     * WP-C02 review L2: the two minutes count from the PIN, not from the picker's result. An item that comes back at
     * 1:59 is read with the approval until 2:00, and at 2:01 the PIN is asked again.
     */
    @Test
    fun `an import approval counts from the PIN, not from the picker result`() = runTest {
        withGate { store, gate ->
            val inTime = PinImportGate(store, gate)
            approvePicker(store, gate, inTime)
            clock.advance(119_000) // 1:59
            assertEquals(PICKED, inTime.onPickerResult(PICKED))
            clock.advance(1_000) // 2:00, the last moment
            assertTrue("read at 2:00", inTime.approve())

            val late = PinImportGate(store, gate)
            val request = approvePicker(store, gate, late)
            clock.advance(119_000) // 1:59
            assertEquals(PICKED, late.onPickerResult(PICKED))
            clock.advance(2_000) // 2:01
            assertAsksAgain(gate, late, after = request)
        }
    }

    /** WP-C02 review L2: a picker that comes back empty uses the approval up. */
    @Test
    fun `an empty picker result uses the import approval up`() = runTest {
        withGate { store, gate ->
            val import = PinImportGate(store, gate)
            val request = approvePicker(store, gate, import)
            assertNull(import.onPickerResult(null))
            import.onPickerResult(PICKED) // a late item cannot bring it back
            assertAsksAgain(gate, import, after = request)
        }
    }

    /** WP-C02 review L2: without a reported picker result there is no spare approval. */
    @Test
    fun `an import approval without a reported picker result is not kept`() = runTest {
        withGate { store, gate ->
            val import = PinImportGate(store, gate)
            val request = approvePicker(store, gate, import)
            assertAsksAgain(gate, import, after = request)
        }
    }

    @Test
    fun `an unused import approval is dropped and never shared between imports`() = runTest {
        withGate { store, gate ->
            val first = PinImportGate(store, gate)
            val picker = async { first.approve() }
            val request = gate.awaitRequest()
            assertTrue(store.answer(gate, request, "2580"))
            assertTrue(picker.await())
            first.onPickerResult(PICKED)

            val other = PinImportGate(store, gate)
            val otherCall = async { other.approve() }
            val otherRequest = gate.awaitRequest(after = request)
            gate.deny(otherRequest)
            assertFalse("another import's approval is not this one's", otherCall.await())

            first.discard() // the import was given up
            assertAsksAgain(gate, first, after = otherRequest)
        }
    }

    @Test
    fun `a denied import leaves nothing behind`() = runTest {
        withGate { store, gate ->
            val import = PinImportGate(store, gate)
            val picker = async { import.approve() }
            val request = gate.awaitRequest()
            gate.deny(request)
            assertFalse(picker.await())
            import.onPickerResult(PICKED)
            val read = async { import.approve() }
            runCurrent()
            assertFalse("a denied import approves nothing", read.isCompleted)
            val again = gate.pending.value
            assertNotNull("the read asks for the PIN", again)
            assertTrue(store.answer(gate, again!!, "2580"))
            assertTrue(read.await())
        }
    }

    private companion object {
        val PICKED: Uri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/1")
    }
}
