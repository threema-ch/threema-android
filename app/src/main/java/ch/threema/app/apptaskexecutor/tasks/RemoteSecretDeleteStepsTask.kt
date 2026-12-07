package ch.threema.app.apptaskexecutor.tasks

import ch.threema.app.services.UserService
import ch.threema.app.services.license.LicenseService
import ch.threema.app.startup.awaitAppReady
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.toCryptographicByteArray
import ch.threema.data.IdentityProvider
import ch.threema.domain.models.UserCredentials
import ch.threema.domain.protocol.ServerAddressProvider
import ch.threema.localcrypto.MasterKeyManager
import ch.threema.localcrypto.models.RemoteSecretAuthenticationToken
import ch.threema.localcrypto.models.RemoteSecretClientParameters
import kotlin.math.pow
import kotlin.time.Duration.Companion.seconds
import kotlin.time.times
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("RemoteSecretDeleteStepsTask")

class RemoteSecretDeleteStepsTask(
    private val authenticationToken: RemoteSecretAuthenticationToken,
) : PersistableAppTask, KoinComponent {

    private val masterKeyManager: MasterKeyManager by inject()
    private val identityProvider: IdentityProvider by inject()
    private val serverAddressProvider: ServerAddressProvider by inject()
    private val userService: UserService by inject()
    private val licenseService: LicenseService<*> by inject()

    override suspend fun run() {
        var attempt = 0
        while (true) {
            awaitAppReady()

            attempt++
            try {
                // Note that we need to collect the client parameters in every loop iteration as they might have changed.
                val clientParameters = getRemoteSecretClientParameters() ?: run {
                    // This will end this task and remove it from persistent storage.
                    error("Cannot delete remote secret due to missing client parameters")
                }
                logger.info("Deleting remote secret from server (attempt {})", attempt)
                masterKeyManager.deleteRemoteSecret(clientParameters, authenticationToken)
                break
            } catch (e: Exception) {
                logger.error("Failed to delete remote secret", e)
                delay(calculateRetryDelay(attempt))
            }
        }
    }

    private fun calculateRetryDelay(attempt: Int) =
        (1.5.pow(attempt.coerceAtMost(10))).toInt() * 5.seconds

    override fun serialize() = RemoteSecretDeleteStepsTaskData(
        authenticationToken = authenticationToken.value,
    )

    private fun getRemoteSecretClientParameters(): RemoteSecretClientParameters? {
        return RemoteSecretClientParameters(
            workServerBaseUrl = serverAddressProvider
                .getWorkServerUrlLegacy()
                ?: return null,
            userIdentity = identityProvider.getIdentity()
                ?: return null,
            clientKey = userService.privateKey
                ?.toCryptographicByteArray()
                ?: return null,
            credentials = licenseService.loadCredentials() as? UserCredentials
                ?: return null,
        )
    }

    @Serializable
    class RemoteSecretDeleteStepsTaskData(
        private val authenticationToken: ByteArray,
    ) : AppTaskData, KoinComponent {
        override fun createTask() = RemoteSecretDeleteStepsTask(
            authenticationToken = RemoteSecretAuthenticationToken(authenticationToken),
        )
    }
}
