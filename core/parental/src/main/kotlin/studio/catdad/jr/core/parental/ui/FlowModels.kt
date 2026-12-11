package studio.catdad.jr.core.parental.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import studio.catdad.jr.core.parental.PinRules
import studio.catdad.jr.core.parental.crypto.RecoveryCodes
import studio.catdad.jr.core.parental.gate.PinGate
import studio.catdad.jr.core.parental.store.ParentGrant
import studio.catdad.jr.core.parental.store.ParentalStore
import studio.catdad.jr.core.parental.store.PinCheck
import studio.catdad.jr.core.parental.store.SaveResult
import studio.catdad.jr.core.parental.store.SecretKind

/*
 * The state of the PIN screens while they run. It lives in ParentalControls (one per process), not in the composition,
 * so a rotation or a window resize keeps what was typed, and never in saved state (no rememberSaveable, no Bundle): a
 * PIN, a recovery code or a grant must not reach the disk. A flow is dropped (secrets zeroed, grant forgotten) when it
 * leaves the screen for real, and reset to its first step when the activity stops (00 §6.5: leaving the app ends
 * parent things). Main thread only.
 */

/** The line under the dots. */
internal sealed interface FlowMessage {
    data class WrongPin(val freeAttemptsLeft: Int) : FlowMessage
    data object WrongPinWait : FlowMessage
    data object WrongCode : FlowMessage
    data object WrongCodeWait : FlowMessage
    data object Error : FlowMessage
    data object NotSet : FlowMessage
    data object PinChanged : FlowMessage
    data object SaveFailed : FlowMessage
}

/** What the screen plays for an answer (kit rules: a gentle boop and a reject buzz, or a confirm buzz). */
internal enum class FlowFeedback { Wrong, Correct }

/** One running flow. */
internal abstract class FlowModel(parentScope: CoroutineScope) {
    private val job = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + job)

    /** Set while the flow is on screen: plays the kit's sound and haptic. */
    var feedback: ((FlowFeedback) -> Unit)? = null

    fun launch(block: suspend CoroutineScope.() -> Unit) {
        scope.launch(block = block)
    }

    fun emit(feedback: FlowFeedback) {
        this.feedback?.invoke(feedback)
    }

    /** Stops waiting for answers in flight (a queued store call still runs to its end, as the store guarantees). */
    protected fun cancelWork() {
        job.cancelChildren()
    }

    /** Back to the first step: every secret zeroed, every grant dropped, answers in flight ignored. */
    abstract fun reset()

    /** Gone for good. */
    fun close() {
        reset()
        job.cancel()
    }
}

/** Typing an existing PIN or recovery code and checking it (counted by the store, 00 §6.4). */
@Stable
internal class SecretEntry(
    val kind: SecretKind,
    private val owner: FlowModel,
    private val store: ParentalStore,
    private val onCorrect: (ParentGrant) -> Unit,
) {
    val buffer = SecretBuffer(if (kind == SecretKind.Pin) PinRules.MAX_LENGTH else RecoveryCodes.LENGTH)

    private val minLength = if (kind == SecretKind.Pin) PinRules.MIN_LENGTH else RecoveryCodes.LENGTH

    var checking: Boolean by mutableStateOf(false)
        private set

    var message: FlowMessage? by mutableStateOf(null)

    /** Time left of the running lockout, 0 when none. */
    var lockoutMillis: Long by mutableLongStateOf(0L)
        private set

    val isLockedOut: Boolean get() = lockoutMillis > 0

    val canType: Boolean get() = !checking && !isLockedOut

    val canSubmit: Boolean get() = canType && buffer.length >= minLength

    /** Checks what was typed; the pad is cleared at once. */
    fun submit() {
        if (!canSubmit) return
        val secret = buffer.copy()
        buffer.clear()
        checking = true
        message = null
        owner.launch {
            val result = try {
                if (kind == SecretKind.Pin) store.checkPin(secret) else store.checkRecoveryCode(secret)
            } finally {
                secret.fill(ZERO)
                checking = false
            }
            onResult(result)
        }
    }

    private fun onResult(result: PinCheck) {
        when (result) {
            is PinCheck.Correct -> {
                owner.emit(FlowFeedback.Correct)
                onCorrect(result.grant)
            }
            is PinCheck.Wrong -> {
                owner.emit(FlowFeedback.Wrong)
                lockoutMillis = result.lockoutMillis
                message = when {
                    kind == SecretKind.Pin && result.lockoutMillis > 0 -> FlowMessage.WrongPinWait
                    kind == SecretKind.Pin -> FlowMessage.WrongPin(result.freeAttemptsLeft)
                    result.lockoutMillis > 0 -> FlowMessage.WrongCodeWait
                    else -> FlowMessage.WrongCode
                }
            }
            is PinCheck.LockedOut -> lockoutMillis = result.remainingMillis
            PinCheck.NotSet -> message = FlowMessage.NotSet
            PinCheck.InvalidInput -> {
                owner.emit(FlowFeedback.Wrong)
                message = FlowMessage.WrongCode
            }
            PinCheck.Failed -> {
                owner.emit(FlowFeedback.Wrong)
                message = FlowMessage.Error
            }
        }
    }

    /** Asks the store how long the lockout still runs (the store's clock rules decide, 00 §6.4). */
    suspend fun refreshLockout() {
        val left = store.lockoutStatus().remainingMillis
        if (left <= 0 && lockoutMillis > 0 && message.isBreak()) message = null
        lockoutMillis = left
    }

    fun clear() {
        buffer.clear()
        checking = false
        message = null
        lockoutMillis = 0
    }

    private fun FlowMessage?.isBreak() = this == FlowMessage.WrongPinWait || this == FlowMessage.WrongCodeWait
}

/** Choosing a new PIN (00 §6.2): choose, a warning for an easy one (never a refusal), the same PIN again. */
@Stable
internal class NewPinEntry {
    enum class Stage { Choose, Trivial, Confirm }

    val first = SecretBuffer(PinRules.MAX_LENGTH)
    val second = SecretBuffer(PinRules.MAX_LENGTH)

    var stage: Stage by mutableStateOf(Stage.Choose)
        private set

    /** The second PIN did not match: the parent chooses again. */
    var mismatch: Boolean by mutableStateOf(false)
        private set

    fun submitFirst() {
        if (stage != Stage.Choose || first.length < PinRules.MIN_LENGTH) return
        mismatch = false
        val pin = first.copy()
        val trivial = try {
            PinRules.isTrivial(pin)
        } finally {
            pin.fill(ZERO)
        }
        stage = if (trivial) Stage.Trivial else Stage.Confirm
    }

    fun keepTrivial() {
        if (stage == Stage.Trivial) stage = Stage.Confirm
    }

    fun chooseAnother() {
        first.clear()
        stage = Stage.Choose
    }

    /** True when both PINs match ([pin] then gives it). Otherwise both are cleared and the parent chooses again. */
    fun submitSecond(): Boolean {
        if (stage != Stage.Confirm || second.length < PinRules.MIN_LENGTH) return false
        val a = first.copy()
        val b = second.copy()
        val same = try {
            sameChars(a, b)
        } finally {
            a.fill(ZERO)
            b.fill(ZERO)
        }
        if (!same) {
            first.clear()
            second.clear()
            mismatch = true
            stage = Stage.Choose
        }
        return same
    }

    /** Back to choosing; false when already there. */
    fun back(): Boolean {
        if (stage == Stage.Choose) return false
        clear()
        return true
    }

    /** The chosen PIN, for one save; the caller zeroes it. */
    fun pin(): CharArray = first.copy()

    fun clear() {
        first.clear()
        second.clear()
        stage = Stage.Choose
        mismatch = false
    }
}

/** A new recovery code on screen (00 §6.2 step 3), with "I wrote it down". */
@Stable
internal class CodeDisplay(private val store: ParentalStore) {
    var code: CharArray? by mutableStateOf(null)
        private set

    var written: Boolean by mutableStateOf(false)

    fun generate() {
        clear()
        code = store.newRecoveryCode()
    }

    fun clear() {
        code?.fill(ZERO)
        code = null
        written = false
    }
}

/** The per-action PIN prompt of `ParentGateHost`, with "Forgot PIN" (00 §6.6) inside it. */
internal class PromptModel(
    private val store: ParentalStore,
    private val gate: PinGate,
    val request: PinGate.Request,
    parentScope: CoroutineScope,
) : FlowModel(parentScope) {

    enum class Mode { Pin, Code, NewPin, ShowCode }

    var mode: Mode by mutableStateOf(Mode.Pin)
        private set

    val pin = SecretEntry(SecretKind.Pin, this, store) { grant -> gate.approve(request, grant) }
    val code = SecretEntry(SecretKind.Recovery, this, store) { grant ->
        recoveryGrant = grant
        mode = Mode.NewPin
    }
    val newPin = NewPinEntry()
    val newCode = CodeDisplay(store)

    var saving: Boolean by mutableStateOf(false)
        private set

    var saveMessage: FlowMessage? by mutableStateOf(null)
        private set

    private var recoveryGrant: ParentGrant? = null

    fun forgotPin() {
        if (mode != Mode.Pin || pin.checking) return
        pin.buffer.clear()
        code.clear()
        mode = Mode.Code
    }

    fun confirmNewPin() {
        if (newPin.submitSecond()) {
            newCode.generate()
            mode = Mode.ShowCode
        }
    }

    /** "Done" under the new recovery code: the new PIN and code replace the old ones, then the PIN is asked again. */
    fun commitReset() {
        val grant = recoveryGrant ?: return
        val shown = newCode.code ?: return
        if (!newCode.written || saving) return
        saving = true
        saveMessage = null
        val newPinCopy = newPin.pin()
        val codeCopy = shown.copyOf()
        launch {
            val result = try {
                store.resetWithRecoveryCode(grant, newPinCopy, codeCopy)
            } finally {
                newPinCopy.fill(ZERO)
                codeCopy.fill(ZERO)
                saving = false
            }
            when (result) {
                SaveResult.Saved -> backToPin(FlowMessage.PinChanged)
                SaveResult.Failed -> saveMessage = FlowMessage.SaveFailed
                SaveResult.NotAllowed, SaveResult.Invalid -> backToPin(FlowMessage.Error)
            }
        }
    }

    /** Back one step; false when the prompt itself should close (the parent cancelled). */
    fun back(): Boolean {
        if (saving) return true
        when (mode) {
            Mode.Pin -> return false
            Mode.Code -> backToPin(null)
            Mode.NewPin -> if (!newPin.back()) backToPin(null)
            Mode.ShowCode -> {
                newCode.clear()
                newPin.clear()
                mode = Mode.NewPin
            }
        }
        return true
    }

    private fun backToPin(message: FlowMessage?) {
        recoveryGrant = null
        code.clear()
        newPin.clear()
        newCode.clear()
        saveMessage = null
        mode = Mode.Pin
        pin.message = message
    }

    override fun reset() {
        cancelWork()
        pin.clear()
        backToPin(null)
        saving = false
    }
}

/** The first-run setup, 00 §6.2 steps 1–3. */
internal class FirstRunModel(private val store: ParentalStore, parentScope: CoroutineScope) : FlowModel(parentScope) {

    enum class Step { Welcome, Pin, Code, Done }

    var step: Step by mutableStateOf(Step.Welcome)
        private set

    val newPin = NewPinEntry()
    val code = CodeDisplay(store)

    var saving: Boolean by mutableStateOf(false)
        private set

    var message: FlowMessage? by mutableStateOf(null)
        private set

    private var delivered = false

    /** True once: the flow's end (completed, or nothing to set up) is reported a single time, also across a rotation. */
    fun deliver(): Boolean {
        if (delivered) return false
        delivered = true
        return true
    }

    fun start() {
        if (step == Step.Welcome) step = Step.Pin
    }

    fun confirmPin() {
        if (newPin.submitSecond()) {
            code.generate()
            step = Step.Code
        }
    }

    /** "Done" under the recovery code: the key, the PIN and the code are saved together. */
    fun commit() {
        val shown = code.code ?: return
        if (step != Step.Code || !code.written || saving) return
        saving = true
        message = null
        val pinCopy = newPin.pin()
        val codeCopy = shown.copyOf()
        launch {
            val result = try {
                store.setUp(pinCopy, codeCopy)
            } finally {
                pinCopy.fill(ZERO)
                codeCopy.fill(ZERO)
                saving = false
            }
            when (result) {
                SaveResult.Saved -> {
                    newPin.clear()
                    code.clear()
                    step = Step.Done
                }
                SaveResult.Failed, SaveResult.Invalid -> message = FlowMessage.SaveFailed
                SaveResult.NotAllowed -> message = FlowMessage.Error
            }
        }
    }

    fun back(): Boolean {
        if (saving) return true
        when (step) {
            Step.Welcome, Step.Done -> return false
            Step.Pin -> if (!newPin.back()) step = Step.Welcome
            Step.Code -> {
                code.clear()
                newPin.clear()
                message = null
                step = Step.Pin
            }
        }
        return true
    }

    override fun reset() {
        cancelWork()
        newPin.clear()
        code.clear()
        saving = false
        message = null
        if (step != Step.Done) step = Step.Welcome
    }
}

/** "Change PIN" (00 §6.5, §6.7 item 6): the current PIN, then a new one. The recovery code stays. */
internal class ChangePinModel(private val store: ParentalStore, parentScope: CoroutineScope) : FlowModel(parentScope) {

    enum class Step { Current, NewPin, Done }

    var step: Step by mutableStateOf(Step.Current)
        private set

    private var grant: ParentGrant? = null

    val current = SecretEntry(SecretKind.Pin, this, store) { grant ->
        this.grant = grant
        step = Step.NewPin
    }
    val newPin = NewPinEntry()

    var saving: Boolean by mutableStateOf(false)
        private set

    var message: FlowMessage? by mutableStateOf(null)
        private set

    fun confirmPin() {
        val held = grant ?: return
        if (saving || !newPin.submitSecond()) return
        saving = true
        message = null
        val pinCopy = newPin.pin()
        launch {
            val result = try {
                store.changePin(held, pinCopy)
            } finally {
                pinCopy.fill(ZERO)
                saving = false
            }
            when (result) {
                SaveResult.Saved -> {
                    grant = null
                    newPin.clear()
                    step = Step.Done
                }
                SaveResult.Failed -> {
                    newPin.clear()
                    message = FlowMessage.SaveFailed
                }
                SaveResult.NotAllowed, SaveResult.Invalid -> backToCurrent(FlowMessage.Error)
            }
        }
    }

    fun back(): Boolean {
        if (saving) return true
        when (step) {
            Step.Current, Step.Done -> return false
            Step.NewPin -> if (!newPin.back()) backToCurrent(null)
        }
        return true
    }

    private fun backToCurrent(message: FlowMessage?) {
        grant = null
        newPin.clear()
        this.message = null
        current.clear()
        current.message = message
        step = Step.Current
    }

    override fun reset() {
        cancelWork()
        backToCurrent(null)
        saving = false
    }
}

/** "New recovery code" (00 §6.7 item 6): the current PIN, then a new code; the old one stops working. */
internal class NewCodeModel(private val store: ParentalStore, parentScope: CoroutineScope) : FlowModel(parentScope) {

    enum class Step { Current, ShowCode, Done }

    var step: Step by mutableStateOf(Step.Current)
        private set

    private var grant: ParentGrant? = null

    val current = SecretEntry(SecretKind.Pin, this, store) { grant ->
        this.grant = grant
        code.generate()
        step = Step.ShowCode
    }
    val code = CodeDisplay(store)

    var saving: Boolean by mutableStateOf(false)
        private set

    var message: FlowMessage? by mutableStateOf(null)
        private set

    fun commit() {
        val held = grant ?: return
        val shown = code.code ?: return
        if (step != Step.ShowCode || !code.written || saving) return
        saving = true
        message = null
        val codeCopy = shown.copyOf()
        launch {
            val result = try {
                store.replaceRecoveryCode(held, codeCopy)
            } finally {
                codeCopy.fill(ZERO)
                saving = false
            }
            when (result) {
                SaveResult.Saved -> {
                    grant = null
                    code.clear()
                    step = Step.Done
                }
                SaveResult.Failed -> message = FlowMessage.SaveFailed
                SaveResult.NotAllowed, SaveResult.Invalid -> backToCurrent(FlowMessage.Error)
            }
        }
    }

    fun back(): Boolean {
        if (saving) return true
        return when (step) {
            Step.Current, Step.Done -> false
            Step.ShowCode -> {
                backToCurrent(null)
                true
            }
        }
    }

    private fun backToCurrent(message: FlowMessage?) {
        grant = null
        code.clear()
        this.message = null
        current.clear()
        current.message = message
        step = Step.Current
    }

    override fun reset() {
        cancelWork()
        backToCurrent(null)
        saving = false
    }
}

/**
 * The running flows of one [studio.catdad.jr.core.parental.ParentalControls]: at most one of each. Main thread only.
 */
internal class FlowStates(
    private val store: ParentalStore,
    private val gate: PinGate,
    private val scope: CoroutineScope,
) {
    private var prompt: PromptModel? = null
    private var firstRun: FirstRunModel? = null
    private var changePin: ChangePinModel? = null
    private var newCode: NewCodeModel? = null

    /** The prompt for [request]: the same one after a rotation, a new one for a new request. */
    fun prompt(request: PinGate.Request): PromptModel {
        prompt?.let { if (it.request === request) return it else it.close() }
        return PromptModel(store, gate, request, scope).also { prompt = it }
    }

    fun firstRun(): FirstRunModel = firstRun ?: FirstRunModel(store, scope).also { firstRun = it }

    fun changePin(): ChangePinModel = changePin ?: ChangePinModel(store, scope).also { changePin = it }

    fun newCode(): NewCodeModel = newCode ?: NewCodeModel(store, scope).also { newCode = it }

    /** Drops [model] for good: its secrets are zeroed and its grant forgotten. */
    fun discard(model: FlowModel) {
        model.close()
        if (prompt === model) prompt = null
        if (firstRun === model) firstRun = null
        if (changePin === model) changePin = null
        if (newCode === model) newCode = null
    }

    /** The flows that hold anything now (tests). */
    internal fun live(): List<FlowModel> = listOfNotNull(prompt, firstRun, changePin, newCode)
}

private const val ZERO = '\u0000'
