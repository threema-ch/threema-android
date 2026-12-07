package ch.threema.app.backupcenter

import androidx.compose.runtime.Immutable
import ch.threema.app.backupcenter.models.LocalDataBackupPassword

@Immutable
data class CreateLocalDataBackupViewState(
    val isFirstBackup: Boolean,
    val step: Step,
) {
    val currentStepNumber = when (step) {
        is Step1ConfirmKey,
        is Step1RecoveryKey,
        -> 1
        is Step2 -> if (isFirstBackup) 2 else 1
        is Step3Done,
        Step3Error,
        is Step3InProgress,
        -> if (isFirstBackup) 3 else 2
    }

    val lastStepNumber = if (isFirstBackup) 3 else 2

    @Immutable
    sealed interface Step {
        val isSensitive: Boolean
            get() = false

        val isAbortable: Boolean
            get() = false
    }

    @Immutable
    data class Step1RecoveryKey(
        val password: LocalDataBackupPassword,
    ) : Step {
        override val isSensitive = true
    }

    @Immutable
    data class Step1ConfirmKey(
        val input: String = "",
        private val expectedInput: String,
    ) : Step {
        val isMatch = input == expectedInput

        override val isSensitive = true
    }

    @Immutable
    data class Step2(
        val includeMedia: Boolean,
        val backupLocationName: String,
    ) : Step

    @Immutable
    data class Step3InProgress(
        val progress: Progress,
        val showAbortDialog: Boolean,
    ) : Step {
        override val isAbortable: Boolean
            get() = true

        data class Progress(
            val preparingStatus: Status,
            val chatsStatus: Status,
            val mediaFilesStatus: Status?,
            val finalizingStatus: Status,
        )

        enum class Status {
            WAITING,
            IN_PROGRESS,
            DONE,
        }
    }

    @Immutable
    data class Step3Done(
        val includeMedia: Boolean,
    ) : Step

    @Immutable
    data object Step3Error : Step
}
