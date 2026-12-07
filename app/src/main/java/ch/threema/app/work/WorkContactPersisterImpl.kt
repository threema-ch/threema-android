package ch.threema.app.work

import ch.threema.app.BuildConfig
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.work.WorkContactPersister.Result
import ch.threema.base.crypto.NaCl
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.AvailabilityStatus
import ch.threema.data.datatypes.ContactCreateReason
import ch.threema.data.datatypes.ConversationCategory
import ch.threema.data.datatypes.ConversationVisibility
import ch.threema.data.datatypes.IdColor
import ch.threema.data.models.ContactModel
import ch.threema.data.models.ContactModelData
import ch.threema.data.repositories.ContactCreateException
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.models.AcquaintanceLevel
import ch.threema.domain.models.ContactSyncState
import ch.threema.domain.models.IdentityState
import ch.threema.domain.models.IdentityType
import ch.threema.domain.models.ReadReceiptPolicy
import ch.threema.domain.models.TypingIndicatorPolicy
import ch.threema.domain.models.VerificationLevel
import ch.threema.domain.models.WorkVerificationLevel
import ch.threema.domain.protocol.api.APIConnector
import ch.threema.domain.protocol.api.work.WorkContact
import ch.threema.domain.types.IdentityString
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("WorkContactPersisterImpl")

@Suppress("unused")
class WorkContactPersisterImpl(
    private val contactModelRepository: ContactModelRepository,
    private val apiConnector: APIConnector,
    private val identityProvider: IdentityProvider,
    private val preferenceService: PreferenceService,
    private val dispatcherProvider: DispatcherProvider,
) : WorkContactPersister {
    override suspend fun addOrUpdate(
        workContact: WorkContact,
        reason: ContactCreateReason,
    ): Result = addOrUpdate(workContact, reason, fetchIdentityData = false)

    override suspend fun addOrUpdateWithIdentityData(
        workContact: WorkContact,
        reason: ContactCreateReason,
    ): Result = addOrUpdate(workContact, reason, fetchIdentityData = true)

    private suspend fun addOrUpdate(
        workContact: WorkContact,
        reason: ContactCreateReason,
        fetchIdentityData: Boolean,
    ): Result = withContext(dispatcherProvider.io) {
        performAddOrUpdate(
            workContact = workContact,
            reason = reason,
            fetchIdentityData = fetchIdentityData,
        )
    }

    private suspend fun performAddOrUpdate(
        workContact: WorkContact,
        reason: ContactCreateReason,
        fetchIdentityData: Boolean,
    ): Result {
        logger.info("Adding or updating work contact with identity {}", workContact.threemaId)

        if (workContact.publicKey.size != NaCl.PUBLIC_KEY_BYTES) {
            // Ignore work contact with invalid public key
            logger.warn("Work contact has invalid public key of size {}", workContact.publicKey.size)
            return Result(null, null, null)
        }

        val myIdentity = identityProvider.getIdentityString()
        if (myIdentity != null && workContact.threemaId == myIdentity) {
            // Do not add our own ID as a contact
            logger.warn("Cannot add the user's identity as work contact")
            return Result(null, null, null)
        }

        val contactModel = contactModelRepository.getByIdentity(workContact.threemaId)

        return if (contactModel != null) {
            updateContact(contactModel, workContact)
        } else {
            val identityData = if (fetchIdentityData) {
                fetchIdentityData(workContact.threemaId)
            } else {
                null
            }
            Result(
                contactModel = createContact(workContact, identityData, reason),
                pendingWorkLastFullSyncAt = null,
                pendingAvailabilityStatus = null,
            )
        }
    }

    private suspend fun createContact(
        workContact: WorkContact,
        identityData: IdentityData?,
        reason: ContactCreateReason,
    ): ContactModel? {
        logger.info("Creating work contact {}", workContact.threemaId)

        return try {
            contactModelRepository.createFromLocal(
                contactModelData = ContactModelData(
                    identity = workContact.threemaId,
                    publicKey = workContact.publicKey,
                    createdAt = Instant.now(),
                    lastUpdateAt = null,
                    firstName = workContact.firstName ?: "",
                    lastName = workContact.lastName ?: "",
                    nickname = null,
                    idColor = IdColor.ofIdentity(workContact.threemaId),
                    verificationLevel = VerificationLevel.SERVER_VERIFIED,
                    workVerificationLevel = WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED,
                    identityType = identityData?.identityType ?: IdentityType.WORK,
                    acquaintanceLevel = AcquaintanceLevel.DIRECT,
                    activityState = identityData?.activityState ?: IdentityState.ACTIVE,
                    syncState = ContactSyncState.INITIAL,
                    featureMask = identityData?.featureMask?.toULong() ?: 0u,
                    readReceiptPolicy = ReadReceiptPolicy.DEFAULT,
                    typingIndicatorPolicy = TypingIndicatorPolicy.DEFAULT,
                    conversationVisibility = ConversationVisibility.NORMAL,
                    conversationCategory = ConversationCategory.DEFAULT,
                    androidContactLookupInfo = null,
                    localProfilePictureExpires = null,
                    isRestored = false,
                    profilePictureBlobId = null,
                    jobTitle = workContact.jobTitle,
                    department = workContact.department,
                    notificationTriggerPolicyOverride = null,
                    availabilityStatus = workContact.getAvailabilityStatusOrNone(),
                    workLastFullSyncAt = workContact.workLastFullSyncAt,
                ),
                reason = reason,
            )
        } catch (e: ContactCreateException) {
            logger.error("Could not create work contact", e)
            null
        }
    }

    private fun updateContact(
        contactModel: ContactModel,
        workContact: WorkContact,
    ): Result {
        logger.info("Updating work contact {}", contactModel.identity)

        val currentContactModelData: ContactModelData = contactModel.data ?: run {
            logger.error("Contact has already been deleted")
            return Result(contactModel, null, null)
        }

        // Update first and last name if the contact is not synchronized
        if (
            currentContactModelData.androidContactLookupInfo == null &&
            (workContact.firstName != null || workContact.lastName != null)
        ) {
            contactModel.setNameFromLocal(workContact.firstName ?: "", workContact.lastName ?: "")
        }

        // Update jobTitle if it changed
        if (currentContactModelData.jobTitle != workContact.jobTitle) {
            contactModel.setJobTitleFromLocal(workContact.jobTitle)
        }

        // Update department if it changed
        if (currentContactModelData.department != workContact.department) {
            contactModel.setDepartmentFromLocal(workContact.department)
        }

        // Update work verification level
        contactModel.setWorkVerificationLevelFromLocal(WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED)

        // Update acquaintance level
        contactModel.setAcquaintanceLevelFromLocal(AcquaintanceLevel.DIRECT)

        // Update verification level (except it would be a downgrade)
        if (currentContactModelData.verificationLevel == VerificationLevel.UNVERIFIED) {
            contactModel.setVerificationLevelFromLocal(VerificationLevel.SERVER_VERIFIED)
        }

        return Result(
            contactModel = contactModel,
            pendingWorkLastFullSyncAt = workContact.workLastFullSyncAt,
            pendingAvailabilityStatus = getPendingAvailabilityStatusUpdate(contactModel, workContact),
        )
    }

    /**
     * Returns the new [AvailabilityStatus] of the contact if it changed and the feature is supported by this build, otherwise null.
     */
    @Suppress("KotlinConstantConditions", "RedundantSuppression")
    private fun getPendingAvailabilityStatusUpdate(
        contactModel: ContactModel,
        workContact: WorkContact,
    ): AvailabilityStatus? {
        if (!BuildConfig.AVAILABILITY_STATUS_ENABLED) {
            return null
        }
        val availabilityStatus = workContact.getAvailabilityStatusOrNone()
        val contactAvailabilityStatus = contactModel.data?.availabilityStatus ?: return null
        return if (availabilityStatus != contactAvailabilityStatus) {
            availabilityStatus
        } else {
            null
        }
    }

    /**
     * Fetches the identity data (activity state, identity type, feature mask) of the given identity from the server.
     *
     * @return the identity data or null if the request failed.
     */
    private fun fetchIdentityData(identity: IdentityString): IdentityData? =
        try {
            val result = apiConnector.checkIdentityStates(arrayOf(identity))

            val activityState = when (result.states[0]) {
                IdentityState.ACTIVE.value -> IdentityState.ACTIVE
                IdentityState.INACTIVE.value -> IdentityState.INACTIVE
                IdentityState.INVALID.value -> IdentityState.INVALID

                else -> {
                    logger.warn("Received invalid state {} for identity {}", result.states[0], identity)
                    null
                }
            }

            val identityType = when (result.types[0]) {
                0 -> IdentityType.REGULAR
                1 -> IdentityType.WORK
                else -> {
                    logger.warn("Received invalid type {} for identity {}", result.types[0], identity)
                    IdentityType.REGULAR
                }
            }

            val featureMask: Long? = result.featureMasks[0]
            if (featureMask == null) {
                logger.warn("Feature mask for contact {} is null", identity)
            }

            if (result.checkInterval > 0) {
                preferenceService.setIdentityStateSyncInterval(result.checkInterval.seconds)
            }

            IdentityData(
                activityState = activityState,
                identityType = identityType,
                featureMask = featureMask,
            )
        } catch (e: Exception) {
            logger.error("Could not fetch identity data for contact {}", identity, e)
            null
        }

    private data class IdentityData(
        val activityState: IdentityState?,
        val identityType: IdentityType,
        val featureMask: Long?,
    )

    private fun WorkContact.getAvailabilityStatusOrNone(): AvailabilityStatus =
        availability
            ?.let(AvailabilityStatus::fromProtocolBase64)
            ?: AvailabilityStatus.None
}
