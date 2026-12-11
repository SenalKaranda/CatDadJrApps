package studio.catdad.jr.core.parental

/**
 * Whether a parent PIN exists (00-shared-platform §6.2, §6.6). None of these states unlocks anything: only a correct
 * PIN, entered for the one action that asked for it, does.
 */
enum class PinStatus {
    /**
     * `parental.pb` has not been read yet, or reading it keeps failing with an IO error (it is retried). Every gate
     * says no and no setup can start: the store never guesses.
     */
    Loading,

    /**
     * No PIN: the first run, a corrupt or unknown `parental.pb`, or a Keystore key that is gone (after a restore or a
     * device transfer, 00 §6.6). Every gate says no. The parent button leads to the first-run setup (§6.2), which needs
     * no PIN; the child's creations are untouched.
     */
    Unset,

    /** A PIN is set. Gates ask for it. */
    Set,
}

/**
 * The lockout as the parent area's Security section shows it (00-shared-platform §6.7 item 6): failures in a row and
 * how long the current lockout still runs (0 when none).
 */
data class LockoutStatus(
    val failedAttempts: Int,
    val remainingMillis: Long,
)

/**
 * The parent's settings kept in `parental.pb`, next to the PIN (never in the kid-reachable features store). A value
 * the file holds in a damaged form reads as the safe default.
 */
data class ParentalSettings(
    /** "Ask for PIN each time I share" (00-shared-platform §6.5): default on. */
    val askPinForShare: Boolean,
    /**
     * Whether a photo import needs the PIN: default on. Whether a parent may turn it off is an owner decision
     * (WP-C04 decision 1), so nothing outside `:core:parental` can change it yet.
     */
    val askPinForImport: Boolean,
    /**
     * "Read PIN keys aloud (for screen-reader users)": default **off** (owner decision, WP-C02). Off, the keys of the
     * PIN pad and the recovery-code pad tell accessibility services nothing about which key they are (only "PIN key"),
     * so TalkBack cannot announce a typed PIN to a child nearby; how many characters were typed is still announced.
     * On, each key says its digit or letter. While no PIN is set this is the first-run screen's choice, stored with
     * the PIN at setup.
     */
    val readPinKeysAloud: Boolean = false,
) {
    companion object {
        /**
         * The safe side: the PIN for every share and every import, silent keys. Also what applies while no PIN is
         * set (apart from [readPinKeysAloud], which the first-run screen may turn on before the PIN exists).
         */
        val Defaults: ParentalSettings = ParentalSettings(askPinForShare = true, askPinForImport = true, readPinKeysAloud = false)
    }
}

/** The answer to a change of a parent setting ([ParentalControls.setAskPinForShare], [ParentalControls.setReadPinKeysAloud]). */
enum class SettingChange {
    /** Saved: [ParentalControls.settings] shows it. */
    Saved,

    /** Refused: no parent session runs. A setting changes only inside the parent area (00 §6.5). Nothing changed. */
    NoSession,

    /** Refused: no PIN is set (nothing to protect yet) or `parental.pb` is not read yet. Nothing changed. */
    Unavailable,

    /** It could not be written (storage): nothing changed. */
    Failed,
}
