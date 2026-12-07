package ch.threema.app.backuprestore.libthreema

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class BackupRestoreStateManager {
    private val _backupRestoreState = MutableStateFlow<BackupRestoreState>(BackupRestoreState.Initial)

    val backupRestoreState = _backupRestoreState.asStateFlow()

    fun updateState(state: BackupRestoreState) {
        _backupRestoreState.value = state
    }
}
