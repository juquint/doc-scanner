package com.quint.docscanner.backup

import androidx.annotation.StringRes
import com.quint.docscanner.R

/** Why a backup is incomplete. Stored by name. The app tries again after each of them. */
enum class BackupProblem(@param:StringRes val text: Int) {
    NOT_REACHABLE(R.string.backup_problem_not_reachable),
    NOT_WRITABLE(R.string.backup_problem_not_writable),
    ACCESS_LOST(R.string.backup_problem_access_lost),
    OTHER_BACKUP(R.string.backup_problem_other_backup),
    DATA_NOT_READABLE(R.string.backup_problem_data_not_readable),
    ARCHIVE_UNAVAILABLE(R.string.backup_problem_archive_unavailable),
    DOCUMENTS_FAILED(R.string.backup_problem_documents_failed)
}

/** The size of a copy at whose path there is no file of the app's. */
internal const val NO_FILE = -1L

class BackupException(val problem: BackupProblem, cause: Throwable? = null) : Exception(cause)
