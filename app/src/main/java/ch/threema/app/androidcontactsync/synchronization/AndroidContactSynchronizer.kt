package ch.threema.app.androidcontactsync.synchronization

import android.Manifest
import android.content.Context
import androidx.annotation.RequiresPermission
import ch.threema.app.androidcontactsync.types.AndroidContact
import ch.threema.app.androidcontactsync.usecases.GetAndroidContactNameUseCase
import ch.threema.app.protocolsteps.Contact
import ch.threema.app.protocolsteps.ContactOrInit
import ch.threema.app.protocolsteps.Init
import ch.threema.app.protocolsteps.Invalid
import ch.threema.app.protocolsteps.PredefinedContactPublicKeyMismatch
import ch.threema.app.protocolsteps.SpecialContact
import ch.threema.app.protocolsteps.UserContact
import ch.threema.app.protocolsteps.ValidContactsLookupSteps
import ch.threema.app.services.ContactService
import ch.threema.app.services.ExcludedSyncIdentitiesService
import ch.threema.app.services.notification.NotificationService
import ch.threema.app.utils.AndroidContactUtil
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.AndroidContactLookupInfo
import ch.threema.data.datatypes.ContactCreateReason
import ch.threema.data.models.ContactModel
import ch.threema.data.repositories.ContactCreateException
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.models.ContactSyncState
import ch.threema.domain.models.VerificationLevel
import ch.threema.domain.types.Identity
import ch.threema.domain.types.IdentityString

private val logger = getThreemaLogger("AndroidContactSynchronizer")

class AndroidContactSynchronizer(
    private val appContext: Context,
    private val androidContactMatcher: AndroidContactMatcher,
    private val androidContactUtil: AndroidContactUtil,
    private val contactModelRepository: ContactModelRepository,
    private val contactService: ContactService,
    private val excludedSyncIdentitiesService: ExcludedSyncIdentitiesService,
    private val getAndroidContactNameUseCase: GetAndroidContactNameUseCase,
    private val identityProvider: IdentityProvider,
    private val notificationService: NotificationService,
    private val threemaRawContactManager: ThreemaRawContactManager,
    private val validContactsLookupSteps: ValidContactsLookupSteps,
) {

    @RequiresPermission(allOf = [Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS])
    suspend fun synchronize(androidContacts: Set<AndroidContact>) {
        val androidContactMatch = androidContactMatcher.matchContacts(androidContacts)

        val preSynchronizedIdentities = contactService.synchronizedIdentities
            .map(::Identity)
            .toSet()

        val appliedMatchResult = applyMatchResults(
            androidContactMatch.groupToMatchResults(),
        )

        val synchronizedIdentities = appliedMatchResult.allLinkedContactModels
            .map(ContactModel::identity)
            .map(::Identity)
            .toSet()

        // We need to remove the android contact links for all identities that used to be synchronized but are not synchronized anymore now
        (preSynchronizedIdentities - synchronizedIdentities)
            .also { identities ->
                if (identities.isNotEmpty()) {
                    logger.info("{} previously linked contacts are no longer linked", identities.size)
                }
            }
            .mapNotNull(contactModelRepository::getByIdentity)
            .forEach { contactModel ->
                contactModel.removeAndroidContactLink()
            }

        threemaRawContactManager.updateThreemaRawContacts(
            androidContactMatch.androidContactMatches
                .filterValues { matchedIdentity -> synchronizedIdentities.contains(matchedIdentity.identity) },
        )

        appliedMatchResult.allLinkedContactModels.forEach { contactModel ->
            androidContactUtil.updateAvatarByAndroidContact(contactModel, appContext)
        }

        notificationService.showNewSyncedContactsNotification(appliedMatchResult.newlyCreatedContactModels)
    }

    private suspend fun applyMatchResults(matchResults: Set<MatchResult>): AppliedMatchResult {
        val allIdentities = matchResults
            .map(MatchResult::identity)
            .map(Identity::value)
            .toSet()

        val newLinkedContacts = mutableMapOf<MatchResult, Init>()
        val existingLinkedContacts = mutableMapOf<MatchResult, Contact>()

        val matchResultWithLookup = associateMatchResultsWithContactLookupResult(
            matchResults = matchResults,
            contactLookupResult = validContactsLookupSteps.run(allIdentities),
        )

        matchResultWithLookup.forEach { (matchResult, contactOrInit) ->
            when (contactOrInit) {
                is Contact -> existingLinkedContacts[matchResult] = contactOrInit
                is Init -> newLinkedContacts[matchResult] = contactOrInit
                is Invalid -> logger.warn("Ignoring invalid contact {} for synchronization", contactOrInit.identity)
                is PredefinedContactPublicKeyMismatch -> logger.error("Ignoring predefined contact {}", contactOrInit.identity)
                is SpecialContact -> logger.error("Ignoring special contact {}", contactOrInit.identity)
                is UserContact -> logger.error("Ignoring user identity")
            }
        }

        val updatedContactModels = updateContacts(existingLinkedContacts)
        val newlyCreatedContactModels = createContacts(newLinkedContacts)

        return AppliedMatchResult(
            newlyCreatedContactModels = newlyCreatedContactModels,
            existingContactModels = updatedContactModels,
        )
    }

    private fun AndroidContactMatcher.AndroidContactMatch.groupToMatchResults(): Set<MatchResult> =
        androidContactMatches
            .filterValues { matchedIdentity ->
                val identity = matchedIdentity.identity
                when {
                    identity == identityProvider.getIdentity() -> false

                    excludedSyncIdentitiesService.isExcluded(identity.value) -> {
                        logger.info("Identity {} is excluded from sync", identity)
                        false
                    }

                    else -> true
                }
            }
            .mapNotNull { (androidContact, matchedIdentity) ->
                val publicKey = identityToPublicKey[matchedIdentity.identity]
                    ?: run {
                        logger.warn("No public key provided for identity {}", matchedIdentity.identity)
                        return@mapNotNull null
                    }

                MatchResult(
                    identity = matchedIdentity.identity,
                    publicKey = publicKey,
                    androidContact = androidContact,
                )
            }
            .toSet()

    private fun associateMatchResultsWithContactLookupResult(
        matchResults: Set<MatchResult>,
        contactLookupResult: Map<IdentityString, ContactOrInit>,
    ): Map<MatchResult, ContactOrInit> = buildMap {
        matchResults.forEach { matchResult ->
            val contactOrInit = contactLookupResult[matchResult.identity.value]
                ?: return@forEach
            put(matchResult, contactOrInit)
        }
    }

    private fun updateContacts(existingContacts: Map<MatchResult, Contact>): Set<ContactModel> = existingContacts
        .mapNotNull { (matchResult, contact) ->
            logger.info(
                "Updating contact {} as a result of the android contact synchronization (android contact {}, raw contacts [{}])",
                matchResult.identity,
                matchResult.androidContact.lookupInfo.contactId.id,
                matchResult.androidContact.rawContacts.joinToString { rawContact -> rawContact.rawContactId.id.toString() },
            )
            val contactModel = contact.contactModel
            if (contactModel.data?.publicKey?.contentEquals(matchResult.publicKey) != true) {
                logger.warn("Cannot update contact due to different public keys")
                return@mapNotNull null
            }

            val androidContact = matchResult.androidContact
            contactModel.setAndroidContactLookupKey(androidContact.getAndroidContactLookupInfo())
            val contactName = getAndroidContactNameUseCase.call(androidContact)
            if (contactName != null) {
                contactModel.setNameFromLocal(
                    firstName = contactName.firstName,
                    lastName = contactName.lastName,
                )
            } else {
                logger.warn("Could get contact name for identity {}", contactModel.identity)
            }
            if (contactModel.data?.verificationLevel == VerificationLevel.UNVERIFIED) {
                contactModel.setVerificationLevelFromLocal(VerificationLevel.SERVER_VERIFIED)
            }
            contactModel
        }
        .toSet()

    private suspend fun createContacts(newContacts: Map<MatchResult, Init>): Set<ContactModel> = newContacts.mapNotNull { (matchResult, init) ->
        logger.info(
            "Creating new contact for identity {} as result from android contact synchronization (android contact {}, raw contacts [{}])",
            matchResult.identity,
            matchResult.androidContact.lookupInfo.contactId.id,
            matchResult.androidContact.rawContacts.joinToString { rawContact -> rawContact.rawContactId.id.toString() },
        )

        if (!matchResult.publicKey.contentEquals(init.contactModelData.publicKey)) {
            logger.warn("Public keys of contact match and contact fetch calls do not match")
            return@mapNotNull null
        }

        val androidContact = matchResult.androidContact
        val contactName = getAndroidContactNameUseCase.call(androidContact)
        if (contactName == null) {
            logger.warn("Could not get contact name for identity {}", matchResult.identity)
        }

        val newContactModelData = init.contactModelData.copy(
            firstName = contactName?.firstName ?: "",
            lastName = contactName?.lastName ?: "",
            verificationLevel = if (init.contactModelData.verificationLevel == VerificationLevel.FULLY_VERIFIED) {
                VerificationLevel.FULLY_VERIFIED
            } else {
                VerificationLevel.SERVER_VERIFIED
            },
            syncState = ContactSyncState.IMPORTED,
            androidContactLookupInfo = androidContact.getAndroidContactLookupInfo(),
        )

        try {
            contactModelRepository.createFromLocal(newContactModelData, ContactCreateReason.ANDROID_CONTACT_SYNC)
        } catch (e: ContactCreateException) {
            logger.error("Could not create contact", e)
            null
        }
    }
        .toSet()

    private class MatchResult(
        val identity: Identity,
        val publicKey: ByteArray,
        val androidContact: AndroidContact,
    )

    private data class AppliedMatchResult(
        /**
         * Contains the contact models that have been newly created due to the android contact synchronization.
         */
        val newlyCreatedContactModels: Set<ContactModel>,

        /**
         * Contains the contact models that are linked to an android contact, but already existed before.
         */
        val existingContactModels: Set<ContactModel>,
    ) {
        /**
         * Contains all contact models that are linked to an android contact.
         */
        val allLinkedContactModels: Set<ContactModel> = newlyCreatedContactModels + existingContactModels
    }

    private fun AndroidContact.getAndroidContactLookupInfo() = AndroidContactLookupInfo(
        lookupKey = lookupInfo.lookupKey.key,
        contactId = lookupInfo.contactId.id.toLong(),
    )
}
