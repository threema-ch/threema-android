package ch.threema.app.backupcenter.usecases

import ch.threema.app.backupcenter.models.LocalDataBackupPassword
import ch.threema.app.preference.service.PreferenceService
import ch.threema.common.DispatcherProvider
import java.security.SecureRandom
import kotlinx.coroutines.withContext

class GetOrGenerateBackupPasswordUseCase(
    private val preferenceService: PreferenceService,
    private val secureRandom: SecureRandom,
    private val dispatcherProvider: DispatcherProvider,
) {
    data class PasswordWrapper(
        val password: LocalDataBackupPassword,
        val newlyGenerated: Boolean,
    )

    suspend fun call(): PasswordWrapper = withContext(dispatcherProvider.io) {
        preferenceService.getLocalDataBackupPassword()
            ?.let { existingPassword ->
                return@withContext PasswordWrapper(
                    password = existingPassword,
                    newlyGenerated = false,
                )
            }

        preferenceService.setLocalDataBackupPassword(null)
        return@withContext PasswordWrapper(
            password = LocalDataBackupPassword.generate(secureRandom),
            newlyGenerated = true,
        )
    }
}
