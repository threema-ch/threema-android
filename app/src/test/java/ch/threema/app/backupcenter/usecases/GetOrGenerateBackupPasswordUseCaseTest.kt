package ch.threema.app.backupcenter.usecases

import ch.threema.app.backupcenter.models.LocalDataBackupPassword
import ch.threema.testhelpers.testDispatcherProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class GetOrGenerateBackupPasswordUseCaseTest {

    @Test
    fun `existing password is loaded`() = runTest {
        val passwordMock = mockk<LocalDataBackupPassword>()
        val useCase = GetOrGenerateBackupPasswordUseCase(
            preferenceService = mockk {
                coEvery { getLocalDataBackupPassword() } returns passwordMock
            },
            secureRandom = mockk(),
            dispatcherProvider = testDispatcherProvider(),
        )
        val wrapper = useCase.call()
        assertEquals(
            GetOrGenerateBackupPasswordUseCase.PasswordWrapper(
                password = passwordMock,
                newlyGenerated = false,
            ),
            wrapper,
        )
    }

    @Test
    fun `new password is generated`() = runTest {
        val useCase = GetOrGenerateBackupPasswordUseCase(
            preferenceService = mockk {
                coEvery { getLocalDataBackupPassword() } returns null
                coEvery { setLocalDataBackupPassword(null) } just runs
            },
            secureRandom = createSecureRandomMock(),
            dispatcherProvider = testDispatcherProvider(),
        )
        val wrapper = useCase.call()
        assertEquals(
            GetOrGenerateBackupPasswordUseCase.PasswordWrapper(
                password = LocalDataBackupPassword(PASSWORD_STRING),
                newlyGenerated = true,
            ),
            wrapper,
        )
    }

    companion object {
        private const val PASSWORD_STRING = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ABCDEFGHIJKLMNOPQR"

        private fun createSecureRandomMock() = mockk<SecureRandom> {
            var i = 0
            every { nextInt(36) } answers { (i++) % 36 }
        }
    }
}
