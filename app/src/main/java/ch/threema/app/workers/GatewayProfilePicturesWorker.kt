package ch.threema.app.workers

import android.content.Context
import androidx.annotation.WorkerThread
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ch.threema.android.buildOneTimeWorkRequest
import ch.threema.android.buildPeriodicWorkRequest
import ch.threema.android.setConstraints
import ch.threema.android.setInputData
import ch.threema.app.BuildFlavor
import ch.threema.app.GlobalAppState
import ch.threema.app.profilepicture.RawProfilePicture
import ch.threema.app.services.ApiService
import ch.threema.app.services.ContactService
import ch.threema.app.services.FileService
import ch.threema.app.startup.awaitAppReadyWithTimeout
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.Http
import ch.threema.common.HttpResponseException
import ch.threema.common.TimeProvider
import ch.threema.common.buildRequest
import ch.threema.common.contentEquals
import ch.threema.common.execute
import ch.threema.common.getExpiration
import ch.threema.common.getSuccessBodyOrThrow
import ch.threema.common.plus
import ch.threema.data.models.ContactModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.taskmanager.TriggerSource
import ch.threema.domain.types.IdentityString
import java.io.IOException
import kotlin.jvm.Throws
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import okhttp3.OkHttpClient

private val logger = getThreemaLogger("GatewayProfilePicturesWorker")

/**
 * This worker runs periodically to update the profile pictures of the gateway contacts. The worker runs every [REFRESH_INTERVAL] and updates all
 * gateway contact profile pictures that would expire in the next [EXPIRY_TOLERANCE]. This increases the frequency of profile picture fetches as the
 * delay between two executions of this worker can be smaller than [REFRESH_INTERVAL].
 */
class GatewayProfilePicturesWorker(
    context: Context,
    workerParams: WorkerParameters,
    private val timeProvider: TimeProvider,
    private val okHttpClient: OkHttpClient,
    private val contactService: ContactService,
    private val contactModelRepository: ContactModelRepository,
    private val fileService: FileService,
    private val apiService: ApiService,
    private val globalAppState: GlobalAppState,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        if (globalAppState.specialMode != null) {
            return Result.retry()
        }
        awaitAppReadyWithTimeout(20.seconds)
            ?: return Result.retry()

        val force = inputData.getBoolean(EXTRA_FORCE, false)
        logger.info("Running gateway profile picture worker (force = {})", force)

        val gatewayContacts = contactModelRepository
            .getAll()
            .filter { contactModel -> contactModel.data?.isGatewayContact() == true }

        var updated = 0
        var unchanged = 0
        var skipped = 0
        var failed = 0

        gatewayContacts.forEach { contactModel ->
            val contactModelData = contactModel.data
                ?: return@forEach
            if (!force && !contactModelData.isProfilePictureExpired(timeProvider.get(), EXPIRY_TOLERANCE)) {
                skipped++
                return@forEach
            }

            try {
                if (updateGatewayProfilePicture(contactModel)) {
                    updated++
                } else {
                    unchanged++
                }
            } catch (e: IOException) {
                logger.warn("Could not download the gateway profile picture. Retrying later.", e)
                failed++
            }
        }

        logger.info("Gateway profile picture update done ({} updated, {} unchanged, {} skipped, {} failed)", updated, unchanged, skipped, failed)

        return if (failed == 0) {
            Result.success()
        } else {
            Result.failure()
        }
    }

    /**
     * Update the gateway profile picture. Note that this does update the profile picture of the contact even if there is already a profile picture
     * that has not expired yet.
     */
    @Throws(IOException::class)
    @WorkerThread
    private fun updateGatewayProfilePicture(contactModel: ContactModel): Boolean {
        var updated = false
        val request = createRequest(contactModel.identity)
        try {
            okHttpClient.execute(request).use { response ->
                val expires = response.getExpiration() ?: (timeProvider.get() + 1.days)
                val newProfilePictureBytes = response.getSuccessBodyOrThrow().bytes()

                if (!fileService.getUserDefinedProfilePicture(contactModel.identity).contentEquals(newProfilePictureBytes)) {
                    val profilePicture = RawProfilePicture.getFromBytes(newProfilePictureBytes)

                    // Note that the profile picture of a gateway id is stored as user defined
                    // profile picture on purpose. This prevents that it is overwritten if the
                    // gateway would suddenly start distributing its own profile picture via csp
                    // messages.
                    contactService.setUserDefinedProfilePicture(
                        contactModel.identity,
                        profilePicture,
                        TriggerSource.LOCAL,
                    )

                    updated = true
                }

                contactModel.setLocalProfilePictureExpires(expires)
            }
        } catch (e: HttpResponseException) {
            when (e.code) {
                Http.StatusCode.NOT_FOUND -> {
                    // Remove existing profile picture
                    // Note that the profile picture of a gateway id is stored as user defined
                    // profile picture on purpose. This prevents that it is overwritten if the
                    // gateway would suddenly start distributing its own profile picture via csp
                    // messages.
                    contactService.removeUserDefinedProfilePicture(contactModel.identity, TriggerSource.LOCAL)

                    contactModel.setLocalProfilePictureExpires(timeProvider.get() + 1.days)

                    logger.info("Removed profile picture")
                    updated = true
                }

                Http.StatusCode.UNAUTHORIZED -> {
                    logger.warn("Unauthorized access to avatar server")

                    // TODO(ANDR-4201): Remove this explicit check and handle it centrally instead
                    if (BuildFlavor.IS_ON_PREM) {
                        logger.info("Invalidating auth token")
                        apiService.invalidateAuthToken()
                    }

                    throw IOException("Could not get gateway profile picture due to missing authorization", e)
                }

                else -> {
                    throw IOException("Failed to download gateway profile picture", e)
                }
            }
        }
        return updated
    }

    private fun createRequest(identity: IdentityString) =
        buildRequest {
            get()
            url(apiService.getAvatarURL(identity))
            apiService.getAuthToken()?.let { token ->
                header(Http.Header.AUTHORIZATION, "Token $token")
            }
        }

    class Scheduler(
        private val workManager: WorkManager,
    ) {
        fun schedulePeriodicSync() {
            workManager.enqueueUniquePeriodicWork(
                uniqueWorkName = WorkerNames.WORKER_GATEWAY_PROFILE_PICTURES,
                existingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP,
                request = buildPeriodicWorkRequest<GatewayProfilePicturesWorker>(repeatInterval = REFRESH_INTERVAL) {
                    setConstraints {
                        setRequiredNetworkType(NetworkType.CONNECTED)
                    }
                },
            )
        }

        fun scheduleOneTimeSync() {
            workManager.enqueueUniqueWork(
                uniqueWorkName = WorkerNames.WORKER_GATEWAY_PROFILE_PICTURES + "-force",
                existingWorkPolicy = ExistingWorkPolicy.REPLACE,
                request = buildOneTimeWorkRequest<GatewayProfilePicturesWorker> {
                    setConstraints {
                        setRequiredNetworkType(NetworkType.CONNECTED)
                    }
                    setInputData {
                        putBoolean(EXTRA_FORCE, true)
                    }
                },
            )
        }
    }

    companion object {
        private val REFRESH_INTERVAL = 24.hours
        private val EXPIRY_TOLERANCE = REFRESH_INTERVAL / 2
        private const val EXTRA_FORCE = "force"
    }
}
