package ch.threema.app.androidcontactsync

import android.Manifest
import android.content.Context
import ch.threema.android.checkGrantedPermission
import ch.threema.app.GlobalAppState
import ch.threema.app.androidcontactsync.read.AndroidContactReadException
import ch.threema.app.androidcontactsync.read.AndroidContactReader
import ch.threema.app.androidcontactsync.synchronization.AndroidContactSynchronizer
import ch.threema.app.androidcontactsync.types.AndroidContact
import ch.threema.app.androidcontactsync.types.ContactSyncResult
import ch.threema.app.androidcontactsync.types.EmailAddress
import ch.threema.app.androidcontactsync.types.PhoneNumber
import ch.threema.app.androidcontactsync.types.RawContact
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.preference.service.SynchronizedSettingsService
import ch.threema.app.services.DeviceService
import ch.threema.app.services.UserService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.common.TimeProvider
import ch.threema.common.minus
import ch.threema.logging.logAndReportError
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("SynchronizeAndroidContactsProcess")

class SynchronizeAndroidContactsProcess(
    private val appContext: Context,
    private val androidContactReader: AndroidContactReader,
    private val androidContactSynchronizer: AndroidContactSynchronizer,
    private val preferenceService: PreferenceService,
    private val synchronizedSettingsService: SynchronizedSettingsService,
    private val timeProvider: TimeProvider,
    private val userService: UserService,
    private val deviceService: DeviceService,
    private val globalAppState: GlobalAppState,
    private val dispatcherProvider: DispatcherProvider,
) {
    suspend fun run(ignoreGraceTime: Boolean): ContactSyncResult = withContext(dispatcherProvider.worker) {
        try {
            logger.info("Preparing to sync")
            synchronizeAndroidContacts(ignoreGraceTime)
        } catch (e: CancellationException) {
            throw e
        } catch (_: InterruptedException) {
            // The executing thread was interrupted, e.g. because the surrounding sync was canceled.
            // This is not an error and must not be reported. The interruption is treated as handled: the sync
            // completes gracefully via onFinished, so the interrupt flag is intentionally left cleared (it was
            // cleared when the exception was thrown). Restoring it would leak interrupt state to the caller and
            // could fail unrelated work later scheduled on the same (possibly pooled) thread.
            logger.warn("Android contact synchronization was interrupted")
            ContactSyncResult.INTERRUPTED
        } catch (e: IOException) {
            logger.error("Could not synchronize android contacts due to network problems", e)
            ContactSyncResult.FAILED
        } catch (e: AndroidContactReadException) {
            when (e) {
                is AndroidContactReadException.MissingPermission -> logger.warn("Could not synchronize android contacts due to a missing permission")
                is AndroidContactReadException.MultipleLookupInfosPerRawContact,
                is AndroidContactReadException.MultipleLookupKeysPerContactId,
                -> {
                    // Inconsistent contact data is expected to occur (e.g. while other apps are synchronizing contacts) and is usually transient, so
                    // we do not report it.
                    logger.warn("Could not synchronize android contacts due to inconsistent contact data", e)
                }

                is AndroidContactReadException.MultipleContactIdsPerLookupKey,
                is AndroidContactReadException.Other,
                -> logger.logAndReportError("Could not synchronize android contacts due to android contact read exception", e)
            }
            ContactSyncResult.FAILED
        } catch (e: Exception) {
            logger.logAndReportError("Could not synchronize android contacts", e)
            ContactSyncResult.FAILED
        }
    }

    private suspend fun synchronizeAndroidContacts(ignoreGraceTime: Boolean): ContactSyncResult {
        if (!appContext.checkGrantedPermission(Manifest.permission.WRITE_CONTACTS)) {
            logger.warn("No contacts permission. Aborting.")
            return ContactSyncResult.PRECONDITION_FAILED
        }

        if (!deviceService.isOnline()) {
            logger.info("Device is offline. Aborting.")
            return ContactSyncResult.PRECONDITION_FAILED
        }

        if (!synchronizedSettingsService.isSyncContacts()) {
            logger.warn("Cannot synchronize android contacts as it is disabled")
            return ContactSyncResult.PRECONDITION_FAILED
        }

        globalAppState.specialMode?.let { specialMode ->
            logger.info("Not starting contact sync due to special mode '{}'", specialMode)
            return ContactSyncResult.PRECONDITION_FAILED
        }

        userService.getAccount()
            ?: run {
                logger.error("Cannot synchronize android contacts as no account exists")
                return ContactSyncResult.FAILED
            }

        val androidContacts = androidContactReader.readAllAndroidContacts()
        val phoneNumbersHash = androidContacts.getPhoneNumbersHash()
        val emailAddressesHash = androidContacts.getEmailAddressesHash()

        if (
            !ignoreGraceTime &&
            isUnchangedPhoneNumbersHash(phoneNumbersHash) &&
            isUnchangedEmailAddressesHash(emailAddressesHash) &&
            !isGraceTimeReached()
        ) {
            logger.info("Android contacts are unchanged and grace time is not yet reached. Aborting.")
            return ContactSyncResult.SKIPPED
        }

        preferenceService.setPhoneNumberSyncHashCode(phoneNumbersHash)
        preferenceService.setEmailSyncHashCode(emailAddressesHash)

        logger.info("Attempting to synchronize {} android contacts", androidContacts.size)

        androidContactSynchronizer.synchronize(androidContacts)

        preferenceService.setTimeOfLastContactSync(timeProvider.get())

        return ContactSyncResult.SUCCESSFULLY_SYNCED
    }

    private fun isUnchangedPhoneNumbersHash(phoneNumbersHash: Int): Boolean =
        preferenceService.getPhoneNumberSyncHashCode() == phoneNumbersHash

    private fun isUnchangedEmailAddressesHash(emailAddressesHash: Int): Boolean =
        preferenceService.getEmailSyncHashCode() == emailAddressesHash

    private fun isGraceTimeReached(): Boolean =
        timeProvider.get() - (preferenceService.getTimeOfLastContactSync() ?: Instant.EPOCH) >= 23.hours

    /**
     * Computes an order-independent hash of the distinct phone numbers across all raw contacts in this set, regardless of which
     * AndroidContact/RawContact each number belongs to. Numbers are deduplicated: moving a number between raw contacts, or having it appear on
     * multiple raw contacts, does not change the hash.
     */
    private fun Set<AndroidContact>.getPhoneNumbersHash(): Int = asSequence()
        .flatMap(AndroidContact::rawContacts)
        .flatMap(RawContact::phoneNumbers)
        .map(PhoneNumber::phoneNumber)
        .toSet()
        .hashCode()

    /**
     * Computes an order-independent hash of the distinct email addresses across all raw contacts in this set, regardless of which
     * AndroidContact/RawContact each email address belongs to. Email addresses are deduplicated: moving an email address between raw contacts, or
     * having it appear on multiple raw contacts, does not change the hash.
     */
    private fun Set<AndroidContact>.getEmailAddressesHash(): Int = asSequence()
        .flatMap(AndroidContact::rawContacts)
        .flatMap(RawContact::emailAddresses)
        .map(EmailAddress::emailAddress)
        .toSet()
        .hashCode()
}
