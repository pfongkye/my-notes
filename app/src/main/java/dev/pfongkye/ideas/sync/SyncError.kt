package dev.pfongkye.ideas.sync

/**
 * Why a sync session ended without finishing. A session either returns a `SyncReport` or throws one of these, so the
 * screens can say what to do. Whatever was applied before the error stays applied: every batch is committed on its own
 * together with its cursor, so the next session resumes where this one stopped.
 */
sealed class SyncError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No protocol version both phones can speak: [ours] and [theirs] are the versions the phones announced. */
    class UnsupportedProtocol(val ours: Int, val theirs: Int) :
        SyncError("No common protocol version (ours $ours, theirs $theirs)")

    /** The other phone belongs to another household (its tag differs). Nothing was sent. */
    class WrongHousehold : SyncError("The other phone is in another household")

    /** The other phone showed our tag but could not prove it holds the key. Nothing was sent. */
    class AuthFailed : SyncError("The other phone did not prove it knows the household key")

    /** The connection ended or failed before the session was over. Retrying resumes. */
    class Interrupted(cause: Throwable? = null) : SyncError("The connection was interrupted", cause)

    /** A message could not be read, decrypted or applied: damaged or tampered with, or not from a phone we understand. */
    class Corrupt(detail: String, cause: Throwable? = null) : SyncError("Corrupt message: $detail", cause)
}
