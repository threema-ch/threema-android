package ch.threema.app.backupcenter

import ch.threema.app.backupcenter.models.LastLocalDataBackupInfo
import ch.threema.app.backupcenter.usecases.GetBackupFileForSharingUseCase
import ch.threema.app.framework.BaseViewModel
import ch.threema.app.preference.service.PreferenceService
import ch.threema.common.DispatcherProvider
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

class LocalDataBackupViewModel(
    private val preferenceService: PreferenceService,
    private val getBackupFileForSharingUseCase: GetBackupFileForSharingUseCase,
    private val dispatcherProvider: DispatcherProvider,
) : BaseViewModel<LocalDataBackupViewState, LocalDataBackupViewModelEvent>() {
    override suspend fun initialize(): LocalDataBackupViewState = withContext(dispatcherProvider.io) {
        val password = preferenceService.getLocalDataBackupPassword()
        val lastBackupInfo = preferenceService.getLastLocalDataBackupInfo()

        if (lastBackupInfo == null && password == null) {
            // If no backup has ever been created or restored, this screen will be skipped
            emitEvent(LocalDataBackupViewModelEvent.ProceedToBackupCreation)
            awaitCancellation()
        }

        runWhenActive {
            preferenceService.watchLastLocalDataBackupInfo()
                .collect { lastLocalDataBackupInfo ->
                    lastLocalDataBackupInfo
                        ?.toLastBackupData()
                        ?.let { newLastBackupData ->
                            val passwordSnippet = preferenceService.getLocalDataBackupPassword()?.snippet
                            updateViewState {
                                LocalDataBackupViewState(
                                    passwordSnippet = passwordSnippet,
                                    lastBackupData = newLastBackupData,
                                )
                            }
                        }
                }
        }

        LocalDataBackupViewState(
            passwordSnippet = password?.snippet,
            lastBackupData = lastBackupInfo?.toLastBackupData(),
        )
    }

    private fun LastLocalDataBackupInfo.toLastBackupData() =
        LocalDataBackupViewState.LastBackupData(
            time = createdAt,
            size = size,
            mediaIncluded = mediaIncluded,
            location = location,
        )

    fun onRequestNewPassword() = runAction {
        preferenceService.setLocalDataBackupPassword(null)
        emitEvent(LocalDataBackupViewModelEvent.ProceedToBackupCreation)
        updateViewState {
            copy(passwordSnippet = null)
        }
    }

    fun onClickShare() = runAction {
        val shareInfo = getBackupFileForSharingUseCase.call()
        if (shareInfo == null) {
            updateViewState {
                copy(shareErrorDialogVisible = true)
            }
            return@runAction
        }
        emitEvent(
            LocalDataBackupViewModelEvent.ShareBackup(
                uri = shareInfo.uri,
                mimeType = shareInfo.mimeType,
            ),
        )
    }

    fun onDismissShareErrorDialog() = runAction {
        updateViewState {
            copy(shareErrorDialogVisible = false)
        }
    }
}
