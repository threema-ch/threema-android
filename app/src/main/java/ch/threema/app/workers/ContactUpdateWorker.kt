package ch.threema.app.workers

import android.content.Context
import androidx.annotation.WorkerThread
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.Operation
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ch.threema.android.buildOneTimeWorkRequest
import ch.threema.android.buildPeriodicWorkRequest
import ch.threema.android.setConstraints
import ch.threema.android.setInitialDelay
import ch.threema.app.GlobalAppState
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.PollingHelper
import ch.threema.app.services.UserService
import ch.threema.app.startup.awaitAppReadyWithTimeout
import ch.threema.app.utils.ContactUtil
import ch.threema.app.utils.WorkManagerUtil
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.models.ContactModel
import ch.threema.data.models.ModelDeletedException
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.models.IdentityState
import ch.threema.domain.models.IdentityType
import ch.threema.domain.protocol.api.APIConnector
import ch.threema.domain.types.toIdentityOrNull
import kotlin.time.Duration.Companion.seconds

private val logger = getThreemaLogger("ContactUpdateWorker")

/**
 * The contact update worker sends the feature mask (if necessary) and updates all contacts. This
 * includes fetching the states, types, and features masks.
 */
class ContactUpdateWorker(
    private val context: Context,
    workerParameters: WorkerParameters,
    private val contactModelRepository: ContactModelRepository,
    private val apiConnector: APIConnector,
    private val userService: UserService,
    private val preferenceService: PreferenceService,
    private val globalAppState: GlobalAppState,
) : CoroutineWorker(context, workerParameters) {

    override suspend fun doWork(): Result {
        if (globalAppState.specialMode != null) {
            return Result.retry()
        }
        awaitAppReadyWithTimeout(timeout = 20.seconds)
            ?: return Result.retry()

        val success = sendFeatureMaskAndUpdateContacts(
            contactModelRepository,
            apiConnector,
            userService,
            preferenceService,
            PollingHelper(context, "contactUpdateWorker"),
        )

        return if (success) {
            Result.success()
        } else {
            Result.failure()
        }
    }

    class Scheduler(
        private val workManager: WorkManager,
        private val preferenceService: PreferenceService,
    ) {
        fun schedulePeriodicSync() {
            // We use the sync interval from the previously named IdentityStatesWorker
            val schedulePeriod = preferenceService.getIdentityStateSyncInterval()

            logger.info(
                "Initializing contact update sync. Requested schedule period: {}",
                schedulePeriod,
            )

            try {
                if (WorkManagerUtil.shouldScheduleNewWorkManagerInstance(
                        workManager,
                        WorkerNames.WORKER_CONTACT_UPDATE_PERIODIC_NAME,
                        schedulePeriod.inWholeMilliseconds,
                    )
                ) {
                    logger.debug("Scheduling new job")

                    // Schedule the start of the service according to schedule period
                    val workRequest = buildPeriodicWorkRequest<ContactUpdateWorker>(
                        repeatInterval = schedulePeriod,
                    ) {
                        setConstraints {
                            setRequiredNetworkType(NetworkType.CONNECTED)
                        }
                        addTag(schedulePeriod.inWholeMilliseconds.toString())
                        setInitialDelay(1.seconds)
                    }

                    workManager.enqueueUniquePeriodicWork(
                        WorkerNames.WORKER_CONTACT_UPDATE_PERIODIC_NAME,
                        ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
                        workRequest,
                    )
                }
            } catch (e: IllegalStateException) {
                logger.error("Unable to schedule ContactUpdateWorker", e)
            }
        }

        fun performOneTimeSync() {
            workManager.enqueue(buildOneTimeWorkRequest<ContactUpdateWorker>())
        }

        fun cancelPeriodicSync(): Operation =
            workManager.cancelUniqueWork(WorkerNames.WORKER_CONTACT_UPDATE_PERIODIC_NAME)
    }

    companion object {
        @WorkerThread
        fun sendFeatureMaskAndUpdateContacts(
            contactModelRepository: ContactModelRepository,
            apiConnector: APIConnector,
            userService: UserService,
            preferenceService: PreferenceService,
            pollingHelper: PollingHelper?,
        ): Boolean {
            logger.info("Starting contact update")

            if (!userService.hasIdentity()) {
                logger.warn("No identity found. Contact update not needed.")
                // Treat a contact update as successful if no identity is available to prevent
                // unnecessary retries
                return true
            }

            if (!userService.sendFeatureMask()) {
                logger.warn("Feature mask could not be sent. Aborting contact update")
                return false
            }

            val contactModels = contactModelRepository
                .getAll()
                .filter { contactModel ->
                    // We only update active and inactive contacts as invalid contacts stay invalid anyway.
                    when (contactModel.data?.activityState) {
                        IdentityState.ACTIVE -> true
                        IdentityState.INACTIVE -> true
                        IdentityState.INVALID -> false
                        null -> false
                    }
                }

            val success = if (contactModels.isNotEmpty()) {
                fetchAndUpdateContactModels(
                    contactModels,
                    apiConnector,
                    preferenceService,
                )
            } else {
                true
            }

            // Force a quick poll
            pollingHelper?.poll(false)

            logger.debug("Finished contact update; success={}", success)

            return success
        }

        fun fetchAndUpdateContactModels(
            contactModels: List<ContactModel>,
            apiConnector: APIConnector,
            preferenceService: PreferenceService,
        ): Boolean {
            val identities = contactModels.map { it.identity }.toTypedArray()
            val contactModelMap = contactModels.associateBy { it.identity }

            try {
                val result = apiConnector.checkIdentityStates(identities)

                for ((i, identity) in result.identities.withIndex()) {
                    val contactModel = contactModelMap[identity] ?: continue

                    val newState = when (result.states[i]) {
                        IdentityState.ACTIVE.value -> IdentityState.ACTIVE
                        IdentityState.INACTIVE.value -> IdentityState.INACTIVE
                        IdentityState.INVALID.value -> IdentityState.INVALID

                        // In case we receive an unexpected value from the server, we set the new
                        // state to null. We should not abort these steps as this contact update
                        // routine is required to be run when setting up the app. We do not consider
                        // an invalid state to be a failure that should prevent using the app.
                        else -> null
                    }

                    if (newState == null) {
                        logger.warn(
                            "Received invalid state {} for identity {}",
                            result.states[i],
                            identity,
                        )
                    }

                    val newIdentityType = when (result.types[i]) {
                        0 -> IdentityType.REGULAR
                        1 -> IdentityType.WORK
                        else -> {
                            logger.warn(
                                "Received invalid type {} for identity {}",
                                result.types[i],
                                identity,
                            )
                            IdentityType.REGULAR
                        }
                    }

                    val newFeatureMask: Long? = result.featureMasks[i]

                    updateContactModel(
                        contactModel,
                        newState,
                        newIdentityType,
                        newFeatureMask,
                    )

                    if (result.checkInterval > 0) {
                        // Save new interval duration
                        preferenceService.setIdentityStateSyncInterval(result.checkInterval.seconds)
                    }
                }

                return true
            } catch (e: Exception) {
                logger.error("Could not fetch contact updates", e)
                return false
            }
        }

        private fun updateContactModel(
            contactModel: ContactModel,
            newState: IdentityState?,
            newIdentityType: IdentityType,
            newFeatureMask: Long?,
        ) {
            try {
                val data = contactModel.data ?: return

                // Only update the state if it is a valid state change. Note that changing to null is
                // not allowed and will not result in any change.
                if (newState != null &&
                    ContactUtil.allowedChangeToState(
                        data.activityState,
                        newState,
                    )
                ) {
                    contactModel.setActivityStateFromLocal(newState)
                }

                contactModel.setIdentityTypeFromLocal(newIdentityType)

                if (newFeatureMask == null) {
                    logger.warn("Feature mask for contact {} is null", contactModel.identity)
                } else {
                    if (contactModel.identity.toIdentityOrNull()?.isGatewayIdentity() == false && newFeatureMask == 0L) {
                        logger.warn("Feature mask for contact {} is 0", contactModel.identity)
                    }

                    contactModel.setFeatureMaskFromLocal(newFeatureMask)
                }
            } catch (e: ModelDeletedException) {
                logger.warn(
                    "Could not update contact {} because the model has been deleted",
                    contactModel.identity,
                    e,
                )
            }
        }
    }
}
