package ch.threema.app.setupwizard

import androidx.compose.runtime.Immutable
import ch.threema.android.ResolvableString
import ch.threema.app.backupcenter.models.LocalDataBackupPassword

@Immutable
sealed interface RestoreLocalDataBackupViewState {

    val isSensitive: Boolean
        get() = false

    val isAbortable: Boolean
        get() = false

    @Immutable
    data class EnterPassword(
        val passwordInput: String,
    ) : RestoreLocalDataBackupViewState {
        val continueButtonEnabled: Boolean = passwordInput.length == LocalDataBackupPassword.LENGTH

        override val isSensitive: Boolean
            get() = passwordInput.isNotEmpty()
    }

    @Immutable
    data class Restoring(
        val progress: Progress,
        val showAbortDialog: Boolean = false,
    ) : RestoreLocalDataBackupViewState {
        override val isAbortable: Boolean
            get() = true

        data class Progress(
            val preparingStatus: Status,
            val chatsStatus: Status,
            val mediaFilesStatus: Status,
            val finalizingStatus: Status,
        )

        enum class Status {
            WAITING,
            IN_PROGRESS,
            DONE,
        }
    }

    @Immutable
    data object Done : RestoreLocalDataBackupViewState

    @Immutable
    data class Failure(
        val errorMessage: ResolvableString? = null,
    ) : RestoreLocalDataBackupViewState
}
