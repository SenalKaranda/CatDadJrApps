package studio.catdad.jr.core.parental.gate

import android.net.Uri
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import studio.catdad.jr.core.parental.store.ParentalStore
import studio.catdad.jr.core.storage.importer.ImportGate
import studio.catdad.jr.core.storage.share.ShareGate
import java.util.concurrent.atomic.AtomicReference

/**
 * The PIN gate for sharing (00-shared-platform §6.5; `Sharer.prepare` asks it once per share). It asks for the PIN for
 * every share while the parent's "Ask for PIN each time I share" is on (the default, and always while no PIN is set).
 * When the parent turned it off, sharing needs no PIN. An approval is never kept: the next share asks again.
 *
 * Whether sharing exists at all (`common.share`) is the caller's check, as before (docs/build/README.md §3.3).
 */
class PinShareGate internal constructor(
    private val store: ParentalStore,
    private val gate: ParentGate,
) : ShareGate {
    override suspend fun approve(): Boolean {
        if (!store.settings.value.askPinForShare) return true
        return gate.requirePin(GateReason.Share)
    }
}

/**
 * The PIN gate for **one** photo import (00-shared-platform §6.5; docs/build/README.md §3.3, §3.5).
 * `PhotoPicker.request` asks it before the picker opens and `PhotoImporter.importTo` / `decode` ask it again before
 * reading a byte. The first [approve] asks for the PIN. Its approval covers one more [approve] (that read) only when
 * the picker's result went through [onPickerResult] with an item, and only within [SPARE_APPROVAL_MILLIS] of the PIN.
 * Every other call asks again: after an empty result (cancelled picker), after the time is up, after the read, and when
 * no result was reported at all.
 *
 * Make a new gate for every import with `ParentalControls.newImportGate()`, keep it only until that import is done, and
 * pass every picker result through it: `rememberLauncherForActivityResult(PhotoPicker.contract()) { uri ->
 * gate.onPickerResult(uri)?.let(::import) }`. Never share one between imports.
 *
 * Whether an import needs the PIN at all is an owner decision (PROGRESS, WP-C04 decision 1). Until it is made the PIN is
 * always required: the stored `askPinForImport` setting (default on, and not settable from outside this module) is the
 * single switch that could relax it later.
 */
class PinImportGate internal constructor(
    private val store: ParentalStore,
    private val gate: ParentGate,
) : ImportGate {

    /** A PIN approval for the picker ([picked] once its result came back with an item), at [approvedAt]. */
    private class Approval(val approvedAt: Long, val picked: Boolean)

    private val lock = Mutex()
    private val approval = AtomicReference<Approval?>(null)

    override suspend fun approve(): Boolean = lock.withLock {
        val spare = approval.getAndSet(null)
        if (spare != null && spare.picked && isFresh(spare)) return@withLock true
        if (!store.settings.value.askPinForImport) return@withLock true
        val approved = gate.requirePin(GateReason.ImportPhoto)
        if (approved) approval.set(Approval(now(), picked = false))
        approved
    }

    /**
     * The picker's result, [uri] or null when the parent backed out; returns [uri] for the import. An item arms the
     * approval for its read (if the PIN was entered less than [SPARE_APPROVAL_MILLIS] ago); an empty result drops it.
     */
    fun onPickerResult(uri: Uri?): Uri? {
        if (uri == null) {
            approval.set(null)
        } else {
            approval.updateAndGet { current ->
                current?.takeIf { !it.picked && isFresh(it) }?.let { Approval(it.approvedAt, picked = true) }
            }
        }
        return uri
    }

    /** Drops an approval that was not used: the next call asks for the PIN again. */
    fun discard() {
        approval.set(null)
    }

    private fun isFresh(approval: Approval): Boolean = now() - approval.approvedAt in 0..SPARE_APPROVAL_MILLIS

    private fun now(): Long = store.clock.elapsedRealtime()

    companion object {
        /** How long after the PIN the picked item may still be read without asking again. */
        const val SPARE_APPROVAL_MILLIS: Long = 2 * 60_000L
    }
}
