package dev.pfongkye.ideas.backup

enum class JobKind { BACKUP, RESTORE }

/** Where a restore reads from: a backup in the chosen folder, or a ZIP the user picked (a content Uri). */
sealed interface RestoreSource {
    data class InFolder(val name: String) : RestoreSource

    data class PickedFile(val uri: String) : RestoreSource

    fun encode(): String = when (this) {
        is InFolder -> "folder:$name"
        is PickedFile -> "file:$uri"
    }

    companion object {
        fun decode(text: String): RestoreSource? = when {
            text.startsWith("folder:") -> InFolder(text.removePrefix("folder:"))
            text.startsWith("file:") -> PickedFile(text.removePrefix("file:"))
            else -> null
        }
    }
}

/** How a job ended. Travels through WorkManager output data as text. */
sealed interface JobOutcome {
    data class BackupDone(val name: String, val zipBytes: Long) : JobOutcome

    /** The library was replaced. The process must restart. */
    data object RestoreDone : JobOutcome

    data class Failed(val failure: BackupFailure) : JobOutcome

    /** A restore failed in the swap. [rolledBack] says whether the previous library is back. */
    data class RestoreFailed(val rolledBack: Boolean) : JobOutcome

    data class Rejected(val reason: RejectReason) : JobOutcome

    data object Cancelled : JobOutcome

    fun encode(): String = when (this) {
        is BackupDone -> "ok"
        RestoreDone -> "restored"
        is Failed -> "failed:${failure.name}"
        is RestoreFailed -> "restore-failed:$rolledBack"
        is Rejected -> "rejected:${reason.name}"
        Cancelled -> "cancelled"
    }

    companion object {
        fun decode(text: String?, name: String = "", bytes: Long = 0): JobOutcome? = when {
            text == null -> null
            text == "ok" -> BackupDone(name, bytes)
            text == "restored" -> RestoreDone
            text == "cancelled" -> Cancelled
            text.startsWith("failed:") -> Failed(BackupFailure.entries.firstOrNull { it.name == text.removePrefix("failed:") } ?: BackupFailure.WRITE_FAILED)
            text.startsWith("restore-failed:") -> RestoreFailed(text.removePrefix("restore-failed:") == "true")
            text.startsWith("rejected:") -> Rejected(RejectReason.entries.firstOrNull { it.name == text.removePrefix("rejected:") } ?: RejectReason.NOT_A_BACKUP)
            else -> null
        }
    }
}

/** What the screen knows about the single backup or restore job. */
sealed interface JobStatus {
    data object Idle : JobStatus

    data class Running(
        val kind: JobKind,
        val phase: JobPhase,
        val filesDone: Int = 0,
        val filesTotal: Int = 0,
        val bytesDone: Long = 0,
        val bytesTotal: Long = 0,
    ) : JobStatus

    /** A job ended. [id] identifies it so the screen can dismiss the message once. */
    data class Finished(val id: String, val kind: JobKind, val outcome: JobOutcome) : JobStatus
}

enum class JobPhase { PREPARING, WRITING, VERIFYING, COPYING, CHECKING, APPLYING }

enum class StartResult { STARTED, BUSY }

/** The result of a restore that closed the database. The screen shows it and asks for a restart. */
data class RestoreFinished(val outcome: JobOutcome, val counts: ManifestCounts?, val files: Int = 0, val bytes: Long = 0)
